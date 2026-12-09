-- FeatureIQ Dedicated MySQL Database Schema
-- Safe to run repeatedly; does not drop or alter unrelated databases.

CREATE DATABASE IF NOT EXISTS featureiq
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE featureiq;

CREATE TABLE IF NOT EXISTS devices (
    device_id VARCHAR(64) NOT NULL,
    device_name VARCHAR(128) NOT NULL,
    hardware_model VARCHAR(64) NOT NULL,
    firmware_version VARCHAR(32) NOT NULL,
    registered_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_seen_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (device_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS waveform_sessions (
    session_id VARCHAR(64) NOT NULL,
    device_id VARCHAR(64) NOT NULL,
    pipeline_type ENUM('ACOUSTIC', 'SEISMIC') NOT NULL,
    data_origin ENUM('LIVE_HARDWARE', 'RECORDED_DATASET', 'SYNTHETIC_TEST', 'REPLAY_SIMULATED') NOT NULL,
    sample_rate_hz DOUBLE NOT NULL,
    source_name VARCHAR(255) NOT NULL,
    started_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ended_at TIMESTAMP NULL DEFAULT NULL,
    PRIMARY KEY (session_id),
    INDEX idx_sessions_device (device_id),
    INDEX idx_sessions_pipeline_origin (pipeline_type, data_origin),
    CONSTRAINT fk_sessions_device
        FOREIGN KEY (device_id) REFERENCES devices (device_id)
        ON DELETE RESTRICT ON UPDATE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS waveform_features (
    frame_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    sequence_number BIGINT NOT NULL,
    captured_at TIMESTAMP(3) NOT NULL,
    sample_rate_hz DOUBLE NOT NULL,
    sample_count INT NOT NULL,
    mean_val DOUBLE NOT NULL,
    rms_amplitude DOUBLE NOT NULL,
    peak_amplitude DOUBLE NOT NULL,
    variance_val DOUBLE NOT NULL,
    std_deviation DOUBLE NOT NULL,
    zero_crossing_rate DOUBLE NOT NULL,
    crest_factor DOUBLE NOT NULL,
    dominant_frequency_hz DOUBLE NOT NULL,
    dominant_magnitude DOUBLE NOT NULL,
    spectral_centroid_hz DOUBLE NOT NULL,
    spectral_bandwidth_hz DOUBLE NOT NULL,
    spectral_energy DOUBLE NOT NULL,
    band_energy_low_ratio DOUBLE NOT NULL,
    band_energy_mid_ratio DOUBLE NOT NULL,
    band_energy_high_ratio DOUBLE NOT NULL,
    active_segment_ratio DOUBLE NOT NULL,
    PRIMARY KEY (frame_id),
    INDEX idx_features_session_time (session_id, captured_at),
    INDEX idx_features_dom_freq (dominant_frequency_hz),
    CONSTRAINT fk_features_session
        FOREIGN KEY (session_id) REFERENCES waveform_sessions (session_id)
        ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS classification_results (
    result_id BIGINT NOT NULL AUTO_INCREMENT,
    frame_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    pipeline_type ENUM('ACOUSTIC', 'SEISMIC') NOT NULL,
    data_origin ENUM('LIVE_HARDWARE', 'RECORDED_DATASET', 'SYNTHETIC_TEST', 'REPLAY_SIMULATED') NOT NULL,
    predicted_label VARCHAR(64) NOT NULL,
    confidence DOUBLE NULL,
    model_name VARCHAR(128) NOT NULL,
    model_source VARCHAR(64) NOT NULL,
    classified_at TIMESTAMP(3) NOT NULL,
    PRIMARY KEY (result_id),
    UNIQUE KEY uk_classification_frame (frame_id),
    INDEX idx_class_label_time (predicted_label, classified_at),
    INDEX idx_class_session (session_id),
    CONSTRAINT fk_class_frame
        FOREIGN KEY (frame_id) REFERENCES waveform_features (frame_id)
        ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT fk_class_session
        FOREIGN KEY (session_id) REFERENCES waveform_sessions (session_id)
        ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS anomaly_events (
    event_id VARCHAR(64) NOT NULL,
    frame_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    device_id VARCHAR(64) NOT NULL,
    pipeline_type ENUM('ACOUSTIC', 'SEISMIC') NOT NULL,
    data_origin ENUM('LIVE_HARDWARE', 'RECORDED_DATASET', 'SYNTHETIC_TEST', 'REPLAY_SIMULATED') NOT NULL,
    severity ENUM('LOW', 'MEDIUM', 'HIGH', 'CRITICAL') NOT NULL,
    severity_score DOUBLE NOT NULL,
    anomaly_type VARCHAR(64) NOT NULL,
    description VARCHAR(512) NOT NULL,
    metric_value DOUBLE NOT NULL,
    threshold_value DOUBLE NOT NULL,
    detected_at TIMESTAMP(3) NOT NULL,
    PRIMARY KEY (event_id),
    INDEX idx_anomaly_severity_time (severity, detected_at),
    INDEX idx_anomaly_session (session_id),
    CONSTRAINT fk_anomaly_frame
        FOREIGN KEY (frame_id) REFERENCES waveform_features (frame_id)
        ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT fk_anomaly_session
        FOREIGN KEY (session_id) REFERENCES waveform_sessions (session_id)
        ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT fk_anomaly_device
        FOREIGN KEY (device_id) REFERENCES devices (device_id)
        ON DELETE RESTRICT ON UPDATE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS baseline_profiles (
    profile_id VARCHAR(64) NOT NULL,
    profile_name VARCHAR(128) NOT NULL,
    pipeline_type ENUM('ACOUSTIC', 'SEISMIC') NOT NULL,
    source_label VARCHAR(255) NOT NULL,
    sample_rate_hz DOUBLE NOT NULL,
    frame_count INT NOT NULL,
    created_at TIMESTAMP(3) NOT NULL,
    mean_rms DOUBLE NOT NULL,
    std_rms DOUBLE NOT NULL,
    mean_peak DOUBLE NOT NULL,
    mean_dom_freq_hz DOUBLE NOT NULL,
    mean_centroid_hz DOUBLE NOT NULL,
    low_band_ratio DOUBLE NOT NULL,
    mid_band_ratio DOUBLE NOT NULL,
    high_band_ratio DOUBLE NOT NULL,
    stability_score DOUBLE NOT NULL,
    dominant_label VARCHAR(64) NOT NULL,
    notes VARCHAR(512) NOT NULL,
    PRIMARY KEY (profile_id),
    INDEX idx_baseline_created (created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS anomaly_episodes (
    episode_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    device_id VARCHAR(64) NOT NULL,
    pipeline_type ENUM('ACOUSTIC', 'SEISMIC') NOT NULL,
    data_origin ENUM('LIVE_HARDWARE', 'RECORDED_DATASET', 'SYNTHETIC_TEST', 'REPLAY_SIMULATED') NOT NULL,
    severity ENUM('LOW', 'MEDIUM', 'HIGH', 'CRITICAL') NOT NULL,
    anomaly_type VARCHAR(64) NOT NULL,
    frame_count INT NOT NULL,
    first_seen_at TIMESTAMP(3) NOT NULL,
    last_seen_at TIMESTAMP(3) NOT NULL,
    peak_score DOUBLE NOT NULL,
    peak_metric_value DOUBLE NOT NULL,
    threshold_value DOUBLE NOT NULL,
    explanation VARCHAR(512) NOT NULL,
    PRIMARY KEY (episode_id),
    INDEX idx_episode_session_last (session_id, last_seen_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS analysis_reports (
    report_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    generated_at TIMESTAMP(3) NOT NULL,
    generation_mode VARCHAR(32) NOT NULL,
    window_seconds INT NOT NULL,
    pipeline_type ENUM('ACOUSTIC', 'SEISMIC') NOT NULL,
    data_origin ENUM('LIVE_HARDWARE', 'RECORDED_DATASET', 'SYNTHETIC_TEST', 'REPLAY_SIMULATED') NOT NULL,
    source_name VARCHAR(255) NOT NULL,
    dominant_label VARCHAR(64) NOT NULL,
    stability_score DOUBLE NOT NULL,
    mean_rms DOUBLE NOT NULL,
    max_peak DOUBLE NOT NULL,
    mean_dom_freq_hz DOUBLE NOT NULL,
    anomaly_count INT NOT NULL,
    baseline_profile_name VARCHAR(128) NULL,
    report_json MEDIUMTEXT NOT NULL,
    PRIMARY KEY (report_id),
    INDEX idx_reports_generated (generated_at),
    INDEX idx_reports_session (session_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS frame_research_metrics (
    frame_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    spectral_flatness DOUBLE NOT NULL,
    spectral_rolloff_hz DOUBLE NOT NULL,
    subband_ratios_json VARCHAR(256) NOT NULL,
    explanation_summary VARCHAR(512) NOT NULL,
    top_contributions_json VARCHAR(512) NOT NULL,
    captured_at TIMESTAMP(3) NOT NULL,
    PRIMARY KEY (frame_id),
    INDEX idx_research_session_time (session_id, captured_at)
) ENGINE=InnoDB;
