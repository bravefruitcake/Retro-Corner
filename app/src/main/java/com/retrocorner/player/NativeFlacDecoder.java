package com.retrocorner.player;

/**
 * JNI bridge to libretroflac.so: RFC 9639 FLAC decoder (8/16/24/32-bit, up to 192 kHz)
 * supporting both bit-perfect native PCM output (16/24-packed/32/float) for Direct Output
 * and real-time resampling + TPDF dithering to a configurable target PCM rate.
 */
public final class NativeFlacDecoder implements AudioSource {
    public static final int FMT_PCM_16 = 1;
    public static final int FMT_PCM_24_PACKED = 2;
    public static final int FMT_PCM_32 = 3;
    public static final int FMT_PCM_FLOAT = 4;
    private static volatile boolean sLoaded = false;
    private static volatile String sLoadError = null;

    static {
        try {
            System.loadLibrary("retroflac");
            sLoaded = true;
        } catch (Throwable t) {
            sLoaded = false;
            sLoadError = t.getMessage();
        }
    }

    private long mHandle;

    public static boolean isAvailable() {
        return sLoaded;
    }

    public static String getLoadError() {
        return sLoadError;
    }

    @Override
    public boolean open(String path) {
        close();
        if (!sLoaded || path == null) return false;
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

    public boolean seekSample(long targetSample) {
        if (mHandle == 0L) return false;
        return nativeSeekSample(mHandle, targetSample);
    }

    @Override
    public boolean seekMs(long posMs) {
        int sr = getSampleRate();
        if (sr <= 0) return false;
        long target = (Math.max(0L, posMs) * sr) / 1000L;
        return seekSample(target);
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
