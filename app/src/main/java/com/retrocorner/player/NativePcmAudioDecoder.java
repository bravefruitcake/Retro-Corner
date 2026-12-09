package com.retrocorner.player;

/**
 * JNI bridge to libretroflac.so for native WAV/RF64, AIFF/AIFC, and DSD (.dsf/.dff) decoding.
 */
public final class NativePcmAudioDecoder implements AudioSource {
    private long mHandle;

    @Override
    public boolean open(String path) {
        close();
        if (!NativeFlacDecoder.isAvailable() || path == null) return false;
        mHandle = nativeOpen(path);
        return mHandle != 0L;
    }

    @Override
    public int getSampleRate() {
        return mHandle == 0L ? 0 : nativeGetSampleRate(mHandle);
    }

    @Override
    public int getBitsPerSample() {
        return mHandle == 0L ? 0 : nativeGetBitsPerSample(mHandle);
    }

    @Override
    public int getChannels() {
        return mHandle == 0L ? 0 : nativeGetChannels(mHandle);
    }

    @Override
    public long getTotalSamples() {
        return mHandle == 0L ? 0L : nativeGetTotalSamples(mHandle);
    }

    @Override
    public long getCurrentSample() {
        return mHandle == 0L ? 0L : nativeGetCurrentSample(mHandle);
    }

    @Override
    public int getDurationMs() {
        int sr = getSampleRate();
        long total = getTotalSamples();
        if (sr <= 0 || total <= 0L) return 0;
        return (int) ((total * 1000L) / sr);
    }

    @Override
    public int getCurrentPositionMs() {
        int sr = getSampleRate();
        if (sr <= 0) return 0;
        return (int) ((getCurrentSample() * 1000L) / sr);
    }

    @Override
    public void setOutputConfig(boolean rawMode, int fallbackSampleRate) {
        if (mHandle != 0L) {
            nativeSetOutputConfig(mHandle, rawMode, fallbackSampleRate);
        }
    }

    @Override
    public int readPcm(short[] outInterleavedStereo, int maxStereoFrames) {
        if (mHandle == 0L) return -1;
        return nativeReadPcm(mHandle, outInterleavedStereo, maxStereoFrames);
    }

    @Override
    public int readNativePcm(byte[] outBytes, int maxStereoFrames, int outFormat) {
        if (mHandle == 0L) return -1;
        return nativeReadNativePcm(mHandle, outBytes, maxStereoFrames, outFormat);
    }

    @Override
    public boolean seekMs(long posMs) {
        if (mHandle == 0L) return false;
        int sr = getSampleRate();
        if (sr <= 0) return false;
        long target = (Math.max(0L, posMs) * sr) / 1000L;
        return nativeSeekSample(mHandle, target);
    }

    @Override
    public void close() {
        if (mHandle != 0L) {
            nativeClose(mHandle);
            mHandle = 0L;
        }
    }

    private static native long nativeOpen(String path);
    private static native void nativeSetOutputConfig(long handle, boolean rawMode, int outSampleRate);
    private static native int nativeGetSampleRate(long handle);
    private static native int nativeGetBitsPerSample(long handle);
    private static native int nativeGetChannels(long handle);
    private static native long nativeGetTotalSamples(long handle);
    private static native long nativeGetCurrentSample(long handle);
    private static native int nativeReadPcm(long handle, short[] outBuffer, int maxStereoFrames);
    private static native int nativeReadNativePcm(long handle, byte[] outBytes, int maxStereoFrames, int outFormat);
    private static native boolean nativeSeekSample(long handle, long targetSample);
    private static native void nativeClose(long handle);
}
