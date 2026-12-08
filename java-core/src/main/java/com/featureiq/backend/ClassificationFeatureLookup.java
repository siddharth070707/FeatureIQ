package com.featureiq.backend;

import com.featureiq.model.ClassificationResult;
import com.featureiq.model.WaveformFeatures;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * HashMap-backed O(1) lookup store mapping frame IDs to extracted features,
 * classification results, and cumulative class label distributions.
 */
public class ClassificationFeatureLookup {

    private final HashMap<String, WaveformFeatures> featuresByFrameId = new HashMap<>();
    private final HashMap<String, ClassificationResult> classificationsByFrameId = new HashMap<>();
    private final HashMap<String, Integer> labelCounts = new HashMap<>();

    public synchronized void put(WaveformFeatures features, ClassificationResult classification) {
        if (features != null) {
            featuresByFrameId.put(features.getFrameId(), features);
        }
        if (classification != null) {
            classificationsByFrameId.put(classification.getFrameId(), classification);
            labelCounts.merge(classification.getPredictedLabel(), 1, Integer::sum);
        }
    }

    public synchronized Optional<WaveformFeatures> findFeatures(String frameId) {
        return Optional.ofNullable(featuresByFrameId.get(frameId));
    }

    public synchronized Optional<ClassificationResult> findClassification(String frameId) {
        return Optional.ofNullable(classificationsByFrameId.get(frameId));
    }

    public synchronized Map<String, Integer> getLabelDistribution() {
        return Collections.unmodifiableMap(new HashMap<>(labelCounts));
    }

    public synchronized int size() {
        return classificationsByFrameId.size();
    }

    public synchronized void clear() {
        featuresByFrameId.clear();
        classificationsByFrameId.clear();
        labelCounts.clear();
    }
}
