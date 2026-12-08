package com.featureiq.model;

/**
 * Identifies the origin of waveform data so live, recorded, test, and simulated streams
 * remain clearly distinguished across the backend, database, and dashboard.
 */
public enum DataOrigin {
    LIVE_HARDWARE,
    RECORDED_DATASET,
    SYNTHETIC_TEST,
    REPLAY_SIMULATED
}
