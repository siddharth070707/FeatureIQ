package com.featureiq.dsp;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Evaluates a trained Decision Tree exported from Python scikit-learn in JSON format.
 * Computes both the predicted class label and genuine leaf class probability distribution.
 */
public class DecisionTreeModel {

    public static final class TreeNode {
        int featureIndex = -1;
        double threshold;
        TreeNode left;
        TreeNode right;
        String predictedClass;
        double confidence;
        Map<String, Double> probabilities = Map.of();
    }

    private final String modelName;
    private final TreeNode root;

    public DecisionTreeModel(String modelName, TreeNode root) {
        this.modelName = modelName;
        this.root = root;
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
        TreeNode tree = parseNode(rootObj.getAsJsonObject("tree"));
        return new DecisionTreeModel(name, tree);
    }

    private static TreeNode parseNode(JsonObject obj) {
        TreeNode node = new TreeNode();
        boolean isLeaf = obj.has("leaf") && obj.get("leaf").getAsBoolean();
        if (isLeaf || !obj.has("left")) {
            node.predictedClass = obj.get("class").getAsString();
            node.confidence = obj.has("confidence") ? obj.get("confidence").getAsDouble() : 1.0;
            if (obj.has("probabilities")) {
                Map<String, Double> probs = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> entry : obj.getAsJsonObject("probabilities").entrySet()) {
                    probs.put(entry.getKey(), entry.getValue().getAsDouble());
                }
                node.probabilities = Collections.unmodifiableMap(probs);
            }
            return node;
        }
        node.featureIndex = obj.get("feature_index").getAsInt();
        node.threshold = obj.get("threshold").getAsDouble();
        node.left = parseNode(obj.getAsJsonObject("left"));
        node.right = parseNode(obj.getAsJsonObject("right"));
        return node;
    }

    public Prediction predict(double[] features) {
        TreeNode current = root;
        while (current.left != null && current.right != null) {
            if (current.featureIndex < 0 || current.featureIndex >= features.length) {
                throw new IllegalArgumentException("Feature index out of bounds: " + current.featureIndex);
            }
            if (features[current.featureIndex] <= current.threshold) {
                current = current.left;
            } else {
                current = current.right;
            }
        }
        return new Prediction(current.predictedClass, current.confidence, current.probabilities, modelName);
    }

    public String getModelName() {
        return modelName;
    }

    public record Prediction(
            String label,
            double confidence,
            Map<String, Double> probabilities,
            String modelName
    ) {
    }
}
