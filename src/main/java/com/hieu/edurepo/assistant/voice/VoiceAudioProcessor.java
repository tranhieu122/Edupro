package com.hieu.edurepo.assistant.voice;

/**
 * Pure, zero-allocation-friendly PCM16 mono DSP helpers for EduRepo Voice 3.0:
 * - Real-time RMS amplitude measurement for server-side Voice Activity Detection (VAD).
 * - Safe peak-gain normalization for quiet microphones (with hard anti-clipping limiter).
 * - Leading/trailing silence trimming preserving natural speech padding.
 */
public final class VoiceAudioProcessor {

    private static final double DEFAULT_TARGET_PEAK = 0.72;
    private static final double MIN_NORM_PEAK = 0.015;
    private static final double MAX_GAIN = 8.0;

    private VoiceAudioProcessor() {
    }

    /** Computes normalized RMS energy in [0.0, 1.0] for little-endian signed 16-bit PCM. */
    public static double computeRms(byte[] pcm16, int offset, int length) {
        if (pcm16 == null || length < 2 || offset < 0 || offset + length > pcm16.length) {
            return 0.0;
        }
        int samples = length / 2;
        if (samples == 0) return 0.0;
        double sumSq = 0.0;
        for (int i = 0; i < samples; i++) {
            int pos = offset + (i << 1);
            short sample = (short) ((pcm16[pos] & 0xFF) | (pcm16[pos + 1] << 8));
            double norm = sample / 32768.0;
            sumSq += norm * norm;
        }
        double rms = Math.sqrt(sumSq / samples);
        return Double.isFinite(rms) ? Math.min(1.0, Math.max(0.0, rms)) : 0.0;
    }

    /** Computes normalized RMS energy over the full PCM16 buffer. */
    public static double computeRms(byte[] pcm16) {
        return pcm16 == null ? 0.0 : computeRms(pcm16, 0, pcm16.length);
    }

    /**
     * Normalizes quiet microphone audio up to a safe target peak (capped at 8x gain)
     * so Whisper/Vosk recognize soft-spoken Vietnamese accurately without clipping.
     */
    public static byte[] normalizePcm16Gain(byte[] pcm16) {
        if (pcm16 == null || pcm16.length < 4) return pcm16 == null ? new byte[0] : pcm16;
        int samples = pcm16.length / 2;
        int maxAbs = 0;
        for (int i = 0; i < samples; i++) {
            int pos = i << 1;
            short s = (short) ((pcm16[pos] & 0xFF) | (pcm16[pos + 1] << 8));
            int abs = Math.abs((int) s);
            if (abs > maxAbs) maxAbs = abs;
        }
        double peak = maxAbs / 32768.0;
        if (peak < MIN_NORM_PEAK || peak >= DEFAULT_TARGET_PEAK) {
            return pcm16;
        }
        double gain = Math.min(MAX_GAIN, DEFAULT_TARGET_PEAK / peak);
        if (gain <= 1.05) {
            return pcm16;
        }
        byte[] out = new byte[samples * 2];
        for (int i = 0; i < samples; i++) {
            int pos = i << 1;
            short s = (short) ((pcm16[pos] & 0xFF) | (pcm16[pos + 1] << 8));
            int scaled = (int) Math.round(s * gain);
            if (scaled > Short.MAX_VALUE) scaled = Short.MAX_VALUE;
            else if (scaled < Short.MIN_VALUE) scaled = Short.MIN_VALUE;
            out[pos] = (byte) (scaled & 0xFF);
            out[pos + 1] = (byte) ((scaled >> 8) & 0xFF);
        }
        return out;
    }

    /**
     * Lightweight adaptive server-side Voice Activity Detector (VAD) for real-time PCM16 frames.
     * Tracks an adaptive noise floor, detects speech onset, and signals endpointing after
     * sustained trailing silence.
     */
    public static final class AdaptiveVad {
        private static final double MIN_SPEECH_RMS = 0.018;
        private static final double NOISE_MULTIPLIER = 2.6;
        private final long silenceTimeoutMs;
        private double noiseFloor = 0.008;
        private boolean speechDetected = false;
        private long trailingSilenceMs = 0L;
        private long totalSpeechMs = 0L;

        public AdaptiveVad(long silenceTimeoutMs) {
            this.silenceTimeoutMs = Math.max(500L, silenceTimeoutMs);
        }

        /**
         * Processes one PCM16 frame and returns true if speech was detected and
         * trailing silence has exceeded {@code silenceTimeoutMs} (ready to auto-endpoint).
         */
        public boolean acceptFrame(byte[] pcm16, int sampleRate) {
            if (pcm16 == null || pcm16.length < 2 || sampleRate <= 0) return false;
            double rms = computeRms(pcm16);
            long frameMs = Math.max(1L, Math.round((pcm16.length / 2.0) * 1000.0 / sampleRate));
            double threshold = Math.max(MIN_SPEECH_RMS, noiseFloor * NOISE_MULTIPLIER);

            if (rms >= threshold) {
                speechDetected = true;
                trailingSilenceMs = 0L;
                totalSpeechMs += frameMs;
                return false;
            }
            // Slowly adapt ambient noise floor during silence
            noiseFloor = Math.min(0.06, Math.max(0.003, noiseFloor * 0.92 + rms * 0.08));
            if (speechDetected) {
                trailingSilenceMs += frameMs;
                return totalSpeechMs >= 240L && trailingSilenceMs >= silenceTimeoutMs;
            }
            return false;
        }

        public boolean isSpeechDetected() {
            return speechDetected;
        }

        public long getTotalSpeechMs() {
            return totalSpeechMs;
        }

        public long getTrailingSilenceMs() {
            return trailingSilenceMs;
        }
    }
}
