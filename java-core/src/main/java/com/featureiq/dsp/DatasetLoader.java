package com.featureiq.dsp;

import com.featureiq.model.DataOrigin;
import com.featureiq.model.PipelineType;
import com.featureiq.model.WaveformSampleFrame;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Loads recorded WAV (acoustic) and CSV (seismic or general waveform) datasets
 * into standardized 512-sample {@link WaveformSampleFrame} streams.
 */
public final class DatasetLoader {

    public static final int DEFAULT_FRAME_SIZE = 512;

    private DatasetLoader() {
    }

    public static List<WaveformSampleFrame> loadFrames(
            Path filePath,
            PipelineType pipelineType,
            String sessionId,
            String deviceId,
            int frameSize) throws IOException {
        String name = filePath.getFileName().toString().toLowerCase();
        if (name.endsWith(".wav")) {
            return loadWavFrames(filePath, pipelineType, sessionId, deviceId, frameSize);
        } else if (name.endsWith(".csv")) {
            return loadCsvFrames(filePath, pipelineType, sessionId, deviceId, frameSize);
        }
        throw new IllegalArgumentException("Unsupported dataset file format: " + filePath);
    }

    public static List<WaveformSampleFrame> loadWavFrames(
            Path wavPath,
            PipelineType pipelineType,
            String sessionId,
            String deviceId,
            int frameSize) throws IOException {
        try (AudioInputStream ais = AudioSystem.getAudioInputStream(wavPath.toFile())) {
            AudioFormat fmt = ais.getFormat();
            int channels = fmt.getChannels();
            int sampleSizeBits = fmt.getSampleSizeInBits();
            boolean bigEndian = fmt.isBigEndian();
            double sampleRate = fmt.getSampleRate();

            if (sampleSizeBits != 16 && sampleSizeBits != 8) {
                throw new IOException("Unsupported WAV bit depth: " + sampleSizeBits);
            }

            byte[] raw = ais.readAllBytes();
            int bytesPerSample = sampleSizeBits / 8;
            int totalFrames = raw.length / (bytesPerSample * channels);
            double[] mono = new double[totalFrames];

            ByteBuffer bb = ByteBuffer.wrap(raw).order(bigEndian ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < totalFrames; i++) {
                double sum = 0.0;
                for (int ch = 0; ch < channels; ch++) {
                    if (sampleSizeBits == 16) {
                        sum += bb.getShort() / 32768.0;
                    } else {
                        sum += ((bb.get() & 0xFF) - 128) / 128.0;
                    }
                }
                mono[i] = sum / channels;
            }
            return sliceIntoFrames(
                    mono,
                    sampleRate,
                    frameSize,
                    pipelineType,
                    DataOrigin.RECORDED_DATASET,
                    sessionId,
                    deviceId,
                    wavPath.getFileName().toString()
            );
        } catch (Exception e) {
            if (e instanceof IOException io) {
                throw io;
            }
            throw new IOException("Failed to read WAV dataset: " + wavPath, e);
        }
    }

    public static List<WaveformSampleFrame> loadCsvFrames(
            Path csvPath,
            PipelineType pipelineType,
            String sessionId,
            String deviceId,
            int frameSize) throws IOException {
        double sampleRate = pipelineType == PipelineType.SEISMIC ? 100.0 : 16000.0;
        List<Double> values = new ArrayList<>();

        try (BufferedReader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (trimmed.startsWith("#")) {
                    if (trimmed.startsWith("# sample_rate_hz=")) {
                        sampleRate = Double.parseDouble(trimmed.substring("# sample_rate_hz=".length()).trim());
                    }
                    continue;
                }
                if (trimmed.startsWith("sample_index") || trimmed.startsWith("time")) {
                    continue;
                }
                String[] parts = trimmed.split(",");
                String valStr = parts.length >= 2 ? parts[1].trim() : parts[0].trim();
                values.add(Double.parseDouble(valStr));
            }
        }

        double[] samples = new double[values.size()];
        for (int i = 0; i < values.size(); i++) {
            samples[i] = values.get(i);
        }
        return sliceIntoFrames(
                samples,
                sampleRate,
                frameSize,
                pipelineType,
                DataOrigin.RECORDED_DATASET,
                sessionId,
                deviceId,
                csvPath.getFileName().toString()
        );
    }

    public static List<WaveformSampleFrame> sliceIntoFrames(
            double[] samples,
            double sampleRateHz,
            int frameSize,
            PipelineType pipelineType,
            DataOrigin dataOrigin,
            String sessionId,
            String deviceId,
            String sourceLabel) {
        List<WaveformSampleFrame> frames = new ArrayList<>();
        long baseTime = System.currentTimeMillis();
        long frameDurationMs = Math.max(1L, Math.round((frameSize * 1000.0) / sampleRateHz));
        long seq = 0;

        for (int start = 0; start + frameSize <= samples.length; start += frameSize) {
            double[] chunk = new double[frameSize];
            System.arraycopy(samples, start, chunk, 0, frameSize);
            seq++;
            frames.add(new WaveformSampleFrame(
                    UUID.randomUUID().toString(),
                    sessionId,
                    deviceId,
                    seq,
                    baseTime + seq * frameDurationMs,
                    sampleRateHz,
                    chunk,
                    pipelineType,
                    dataOrigin,
                    sourceLabel
            ));
        }
        return frames;
    }
}
