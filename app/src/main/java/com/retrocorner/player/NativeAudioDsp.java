package com.retrocorner.player;

/**
 * JNI bridge to retro_dsp.c for 64-bit RBJ 3-band Tone Control, ReplayGain scaling,
 * and shared multi-stage resampling.
 */
public final class NativeAudioDsp {
    private long mHandle;

    public NativeAudioDsp() {
        if (NativeFlacDecoder.isAvailable()) {
            mHandle = nativeCreate();
        }
    }

    public boolean isAvailable() {
        return mHandle != 0L;
    }

    public void reset() {
        if (mHandle != 0L) {
            nativeReset(mHandle);
        }
    }

    public void configure(int sampleRate, float rgGain, int bassDb, int midDb, int trebleDb) {
        if (mHandle != 0L) {
            nativeConfigure(mHandle, sampleRate, rgGain, bassDb, midDb, trebleDb);
        }
    }

    public void processBytes(byte[] buf, int stereoFrames, int pcmFormat) {
        if (mHandle != 0L && buf != null && stereoFrames > 0) {
            nativeProcessBytes(mHandle, buf, stereoFrames, pcmFormat);
        }
    }

    public void processShorts(short[] buf, int stereoFrames) {
        if (mHandle != 0L && buf != null && stereoFrames > 0) {
            nativeProcessShorts(mHandle, buf, stereoFrames);
        }
    }

    public void close() {
        if (mHandle != 0L) {
            nativeDestroy(mHandle);
            mHandle = 0L;
        }
    }

    public static final class NativeResampler {
        private long mResHandle;

        public NativeResampler(int outRate) {
            if (NativeFlacDecoder.isAvailable()) {
                mResHandle = nativeResamplerCreate(outRate);
            }
        }

        public void reset() {
            if (mResHandle != 0L) {
                nativeResamplerReset(mResHandle);
            }
        }

        public int process(
                byte[] inBytes, int inFrames, int inFmt, int inChannels, int inRate,
                short[] outShorts, int maxOutFrames) {
            if (mResHandle == 0L) return -1;
            return nativeResamplerProcess(
                    mResHandle, inBytes, inFrames, inFmt, inChannels, inRate, outShorts, maxOutFrames);
        }

        public void close() {
            if (mResHandle != 0L) {
                nativeResamplerDestroy(mResHandle);
                mResHandle = 0L;
            }
        }
    }

    private static native long nativeCreate();
    private static native void nativeDestroy(long handle);
    private static native void nativeReset(long handle);
    private static native void nativeConfigure(
            long handle, int sampleRate, float rgGain, int bassDb, int midDb, int trebleDb);
    private static native void nativeProcessBytes(long handle, byte[] buf, int stereoFrames, int pcmFormat);
    private static native void nativeProcessShorts(long handle, short[] buf, int stereoFrames);

    private static native long nativeResamplerCreate(int outRate);
    private static native void nativeResamplerDestroy(long handle);
    private static native void nativeResamplerReset(long handle);
    private static native int nativeResamplerProcess(
            long handle, byte[] inBytes, int inFrames, int inFmt, int inChannels, int inRate,
            short[] outShorts, int maxOutFrames);
}
