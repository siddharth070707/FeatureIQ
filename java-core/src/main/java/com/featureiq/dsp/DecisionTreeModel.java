package com.featureiq.dsp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Evaluates a trained Decision Tree exported from Python scikit-learn in JSON format.
 * Computes the predicted class label, leaf probability distribution, and exact
 * path-based Saabas/TreeSHAP-style local feature contributions.
 */
public class DecisionTreeModel {

    public static final class TreeNode {
        int featureIndex = -1;
        String featureName = "";
        double threshold;
        int samples = 1;
        TreeNode left;
        TreeNode right;
        String predictedClass;
        double confidence;
        Map<String, Double> probabilities = Map.of();
    }

    private final String modelName;
    private final List<String> featureNames;
    private final TreeNode root;

    public DecisionTreeModel(String modelName, TreeNode root) {
        this(modelName, List.of(), root);
    }

    public DecisionTreeModel(String modelName, List<String> featureNames, TreeNode root) {
        this.modelName = modelName;
        this.featureNames = featureNames == null ? List.of() : List.copyOf(featureNames);
        this.root = root;
        ensureInternalProbabilities(this.root);
    }

    public static DecisionTreeModel loadFromFile(Path path) {
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return parse(reader);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load decision tree model from " + path, e);
        }
    }

    public static DecisionTreeModel loadFromResource(String resourcePath) {
        InputStream in = DecisionTreeModel.class.getResourceAsStream(resourcePath);
        if (in == null) {
            throw new IllegalStateException("Model resource not found on classpath: " + resourcePath);
        }
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return parse(reader);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse model resource: " + resourcePath, e);
        }
    }

    private static DecisionTreeModel parse(Reader reader) {
        JsonObject rootObj = new Gson().fromJson(reader, JsonObject.class);
        String name = rootObj.has("model_name") ? rootObj.get("model_name").getAsString() : "DecisionTree";
        List<String> fNames = new ArrayList<>();
        if (rootObj.has("feature_names") && rootObj.get("feature_names").isJsonArray()) {
            JsonArray arr = rootObj.getAsJsonArray("feature_names");
            for (JsonElement el : arr) {
                fNames.add(el.getAsString());
            }
        }
        TreeNode tree = parseNode(rootObj.getAsJsonObject("tree"));
        return new DecisionTreeModel(name, fNames, tree);
    }

    private static TreeNode parseNode(JsonObject obj) {
        TreeNode node = new TreeNode();
        node.samples = obj.has("samples") ? Math.max(1, obj.get("samples").getAsInt()) : 1;
        if (obj.has("probabilities") && obj.get("probabilities").isJsonObject()) {
            Map<String, Double> probs = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : obj.getAsJsonObject("probabilities").entrySet()) {
                probs.put(entry.getKey(), entry.getValue().getAsDouble());
            }
            node.probabilities = Collections.unmodifiableMap(probs);
        }

        boolean isLeaf = obj.has("leaf") && obj.get("leaf").getAsBoolean();
        if (isLeaf || !obj.has("left")) {
            node.predictedClass = obj.get("class").getAsString();
            node.confidence = obj.has("confidence") ? obj.get("confidence").getAsDouble() : 1.0;
            return node;
        }
        node.featureIndex = obj.get("feature_index").getAsInt();
        node.featureName = obj.has("feature_name")
                ? obj.get("feature_name").getAsString()
                : ("f" + node.featureIndex);
        node.threshold = obj.get("threshold").getAsDouble();
        node.left = parseNode(obj.getAsJsonObject("left"));
        node.right = parseNode(obj.getAsJsonObject("right"));
        return node;
    }

    private static void ensureInternalProbabilities(TreeNode node) {
        if (node == null || (node.left == null && node.right == null)) {
            return;
        }
        ensureInternalProbabilities(node.left);
        ensureInternalProbabilities(node.right);
        if (node.probabilities == null || node.probabilities.isEmpty()) {
            double lw = node.left != null ? node.left.samples : 0.0;
            double rw = node.right != null ? node.right.samples : 0.0;
            double total = Math.max(1.0, lw + rw);
            Map<String, Double> merged = new LinkedHashMap<>();
            if (node.left != null) {
                for (var e : node.left.probabilities.entrySet()) {
                    merged.merge(e.getKey(), e.getValue() * (lw / total), Double::sum);
                }
            }
            if (node.right != null) {
                for (var e : node.right.probabilities.entrySet()) {
                    merged.merge(e.getKey(), e.getValue() * (rw / total), Double::sum);
                }
            }
            node.probabilities = Collections.unmodifiableMap(merged);
        }
    }

    public Prediction predict(double[] features) {
        return predictWithExplanation(features, null);
    }

    /**
     * Traverses the decision tree and computes exact path-based Saabas feature attributions:
     * each split contributes (P_child(predictedClass) - P_parent(predictedClass)) to its split feature.
     */
    public Prediction predictWithExplanation(double[] features, String[] fallbackNames) {
        TreeNode current = root;
        List<PathStep> steps = new ArrayList<>();
        while (current.left != null && current.right != null) {
            if (current.featureIndex < 0 || current.featureIndex >= features.length) {
                throw new IllegalArgumentException("Feature index out of bounds: " + current.featureIndex);
            }
            String fName = resolveFeatureName(current, fallbackNames);
            TreeNode next = (features[current.featureIndex] <= current.threshold) ? current.left : current.right;
            steps.add(new PathStep(fName, current.featureIndex, features[current.featureIndex], current, next));
            current = next;
        }

        String target = current.predictedClass;
        Map<String, Double> rawContribs = new LinkedHashMap<>();
        Map<String, Double> valLookup = new LinkedHashMap<>();
        for (PathStep step : steps) {
            double pParent = step.parent.probabilities.getOrDefault(target, 0.0);
            double pChild = step.child.probabilities.getOrDefault(target, 0.0);
            rawContribs.merge(step.featureName, pChild - pParent, Double::sum);
            valLookup.put(step.featureName, step.value);
        }

        List<Map.Entry<String, Double>> sorted = new ArrayList<>(rawContribs.entrySet());
        sorted.sort(Comparator.comparingDouble((Map.Entry<String, Double> e) -> Math.abs(e.getValue())).reversed());

        Map<String, Double> orderedContribs = new LinkedHashMap<>();
        StringBuilder expl = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Double> e : sorted) {
            orderedContribs.put(e.getKey(), e.getValue());
            if (shown < 3 && Math.abs(e.getValue()) >= 1e-4) {
                if (shown > 0) {
                    expl.append(", ");
                }
                expl.append(String.format(Locale.US, "%s=%.3f (%+.2f)",
                        e.getKey(), valLookup.getOrDefault(e.getKey(), 0.0), e.getValue()));
                shown++;
            }
        }
        String summary = expl.isEmpty()
                ? "Leaf decision depth 0 (prior class boundary)"
                : ("Key drivers for " + target + ": " + expl);

        return new Prediction(
                target,
                current.confidence,
                current.probabilities,
                modelName,
                Collections.unmodifiableMap(orderedContribs),
                summary
        );
    }

    private String resolveFeatureName(TreeNode node, String[] fallbackNames) {
        if (node.featureIndex >= 0 && node.featureIndex < featureNames.size()) {
            return featureNames.get(node.featureIndex);
        }
        if (fallbackNames != null && node.featureIndex >= 0 && node.featureIndex < fallbackNames.length) {
            return fallbackNames[node.featureIndex];
        }
        return (node.featureName != null && !node.featureName.isBlank())
                ? node.featureName
                : ("feature_" + node.featureIndex);
    }

    public String getModelName() {
        return modelName;
    }

    public List<String> getFeatureNames() {
        return featureNames;
    }

    public int getFeatureCount() {
        return featureNames.isEmpty() ? 10 : featureNames.size();
    }

    private record PathStep(String featureName, int featureIndex, double value, TreeNode parent, TreeNode child) {
    }

    public record Prediction(
            String label,
            double confidence,
            Map<String, Double> probabilities,
            String modelName,
            Map<String, Double> featureContributions,
            String explanationSummary
    ) {
        public Prediction(String label, double confidence, Map<String, Double> probabilities, String modelName) {
            this(label, confidence, probabilities, modelName, Map.of(), "");
        }
    }
}
