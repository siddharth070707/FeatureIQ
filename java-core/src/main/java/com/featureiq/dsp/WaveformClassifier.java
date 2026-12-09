package com.featureiq.dsp;

import com.featureiq.model.ClassificationResult;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformFeatures;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Classifies extracted waveform features using the trained pipeline-specific Decision Tree models
 * with exact path-based Saabas/TreeSHAP feature attribution explanations.
 * Keeps acoustic and seismic models strictly separated.
 */
public class WaveformClassifier {

    private volatile DecisionTreeModel acousticModel;
    private volatile DecisionTreeModel seismicModel;

    public WaveformClassifier() {
        loadDefaultModels();
    }

    public WaveformClassifier(DecisionTreeModel acousticModel, DecisionTreeModel seismicModel) {
        this.acousticModel = acousticModel;
        this.seismicModel = seismicModel;
    }

    public final void loadDefaultModels() {
        DecisionTreeModel enhancedAcoustic = tryLoadModel(
                Path.of("edge-ai/models/acoustic_enhanced_tree.json"),
                Path.of("../edge-ai/models/acoustic_enhanced_tree.json"),
                "/models/acoustic_enhanced_tree.json"
        );
        this.acousticModel = enhancedAcoustic != null
                ? enhancedAcoustic
                : tryLoadModel(
                        Path.of("edge-ai/models/acoustic_tree.json"),
                        Path.of("../edge-ai/models/acoustic_tree.json"),
                        "/models/acoustic_tree.json"
                );
        this.seismicModel = tryLoadModel(
                Path.of("edge-ai/models/seismic_tree.json"),
                Path.of("../edge-ai/models/seismic_tree.json"),
                "/models/seismic_tree.json"
        );
    }

    private DecisionTreeModel tryLoadModel(Path primary, Path secondary, String resourcePath) {
        if (Files.exists(primary)) {
            return DecisionTreeModel.loadFromFile(primary);
        }
        if (Files.exists(secondary)) {
            return DecisionTreeModel.loadFromFile(secondary);
        }
        if (WaveformClassifier.class.getResource(resourcePath) != null) {
            return DecisionTreeModel.loadFromResource(resourcePath);
        }
        return null;
    }

    public void setAcousticModel(DecisionTreeModel acousticModel) {
        this.acousticModel = acousticModel;
    }

    public void setSeismicModel(DecisionTreeModel seismicModel) {
        this.seismicModel = seismicModel;
    }

    public boolean hasModel(PipelineType pipelineType) {
        return pipelineType == PipelineType.ACOUSTIC ? acousticModel != null : seismicModel != null;
    }

    public ClassificationResult classify(WaveformFeatures features) {
        DecisionTreeModel model = features.getPipelineType() == PipelineType.ACOUSTIC
                ? acousticModel
                : seismicModel;

        if (model == null) {
            return new ClassificationResult(
                    features.getFrameId(),
                    features.getSessionId(),
                    features.getPipelineType(),
                    features.getDataOrigin(),
                    "MODEL_UNLOADED",
                    null,
                    "UNLOADED",
                    "JAVA_CORE_UNINITIALIZED",
                    Map.of(),
                    Map.of(),
                    "No model loaded for pipeline " + features.getPipelineType(),
                    features.getTimestampMillis()
            );
        }

        boolean useEnhanced = model.getFeatureCount() >= 18;
        double[] vector = useEnhanced ? features.toEnhancedFeatureVector() : features.toFeatureVector();
        String[] fallbackNames = useEnhanced ? WaveformFeatures.ENHANCED_ML_FEATURE_NAMES : WaveformFeatures.ML_FEATURE_NAMES;

        DecisionTreeModel.Prediction pred = model.predictWithExplanation(vector, fallbackNames);
        String modelSource = features.getPipelineType() == PipelineType.ACOUSTIC
                ? (useEnhanced ? "JAVA_ACOUSTIC_ENHANCED_TREE" : "JAVA_ACOUSTIC_TREE")
                : "JAVA_SEISMIC_TREE";

        return new ClassificationResult(
                features.getFrameId(),
                features.getSessionId(),
                features.getPipelineType(),
                features.getDataOrigin(),
                pred.label(),
                pred.confidence(),
                pred.modelName(),
                modelSource,
                pred.probabilities(),
                pred.featureContributions(),
                pred.explanationSummary(),
                features.getTimestampMillis()
        );
    }
}
