package com.retrocorner.player;

/**
 * Unified decoded PCM stream contract for native decoders (FLAC, WAV, AIFF, DSD)
 * and Android MediaExtractor/MediaCodec decoders (MP3, M4A/ALAC, AAC, OGG, Opus).
 */
public interface AudioSource {
    boolean open(String path);

    int getSampleRate();

    int getBitsPerSample();

    int getChannels();

    long getTotalSamples();

    long getCurrentSample();

    int getDurationMs();

    int getCurrentPositionMs();

    void setOutputConfig(boolean rawMode, int fallbackSampleRate);

    int readNativePcm(byte[] outBytes, int maxStereoFrames, int outFormat);

    int readPcm(short[] outInterleavedStereo, int maxStereoFrames);

    boolean seekMs(long posMs);

    void close();
}
