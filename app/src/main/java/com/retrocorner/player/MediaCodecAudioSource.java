package com.retrocorner.player;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Decodes compressed / container audio (MP3, M4A/ALAC, AAC, OGG, Opus) via MediaExtractor + MediaCodec
 * into raw PCM frames for the unified AudioTrack pipeline, respecting encoder delay/padding for gapless playback.
 */
public final class MediaCodecAudioSource implements AudioSource {
    private static final long TIMEOUT_US = 10_000L;

    private MediaExtractor mExtractor;
    private MediaCodec mCodec;
    private final MediaCodec.BufferInfo mBufInfo = new MediaCodec.BufferInfo();

    private int mSampleRate = 44100;
    private int mChannels = 2;
    private int mBitsPerSample = 16;
    private int mCodecPcmEncoding = AudioFormat.ENCODING_PCM_16BIT;
    private int mNativePcmFmt = NativeFlacDecoder.FMT_PCM_16;
    private int mInBytesPerSample = 2;
    private int mInBytesPerFrame = 4;

    private long mDurationUs = 0L;
    private long mTotalSamples = 0L;
    private long mCurrentSample = 0L;

    private int mEncoderDelay = 0;
    private int mEncoderPadding = 0;
    private int mDelayRemaining = 0;
    private long mSeekDiscardUntilUs = -1L;

    private boolean mInputEos = false;
    private boolean mOutputEos = false;

    private byte[] mStageBuf = new byte[32768];
    private int mStagePos = 0;
    private int mStageLen = 0;

    private byte[] mPadHoldBuf = new byte[0];
    private int mPadHoldLen = 0;
    private int mPadHoldCapBytes = 0;

    private byte[] mScratchChunk = new byte[8192];
    private int mFallbackRate = 44100;
    private NativeAudioDsp.NativeResampler mResampler;

    @Override
    public boolean open(String path) {
        close();
        if (path == null) return false;
        try {
            mExtractor = new MediaExtractor();
            mExtractor.setDataSource(path);

            int trackCount = mExtractor.getTrackCount();
            int audioIdx = -1;
            MediaFormat format = null;
            String mime = null;
            for (int i = 0; i < trackCount; i++) {
                MediaFormat f = mExtractor.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) {
                    audioIdx = i;
                    format = f;
                    mime = m;
                    break;
                }
            }
            if (audioIdx < 0 || format == null || mime == null) {
                close();
                return false;
            }

            mExtractor.selectTrack(audioIdx);
            mSampleRate = getIntOrDefault(format, MediaFormat.KEY_SAMPLE_RATE, 44100);
            mChannels = Math.max(1, getIntOrDefault(format, MediaFormat.KEY_CHANNEL_COUNT, 2));
            mDurationUs = format.containsKey(MediaFormat.KEY_DURATION)
                    ? Math.max(0L, format.getLong(MediaFormat.KEY_DURATION))
                    : 0L;
            mEncoderDelay = format.containsKey(MediaFormat.KEY_ENCODER_DELAY)
                    ? Math.max(0, format.getInteger(MediaFormat.KEY_ENCODER_DELAY))
                    : 0;
            mEncoderPadding = format.containsKey(MediaFormat.KEY_ENCODER_PADDING)
                    ? Math.max(0, format.getInteger(MediaFormat.KEY_ENCODER_PADDING))
                    : 0;
            int enc = format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                    ? format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    : AudioFormat.ENCODING_PCM_16BIT;
            updatePcmFormat(enc);

            mCodec = MediaCodec.createDecoderByType(mime);
            mCodec.configure(format, null, null, 0);
            mCodec.start();

            try {
                MediaFormat outFmt = mCodec.getOutputFormat();
                applyOutputFormat(outFmt);
            } catch (Throwable ignored) {}

            long rawSamples = mDurationUs > 0L ? ((mDurationUs * mSampleRate) / 1_000_000L) : 0L;
            long trimmed = rawSamples - mEncoderDelay - mEncoderPadding;
            mTotalSamples = trimmed > 0L ? trimmed : rawSamples;
            mCurrentSample = 0L;
            mDelayRemaining = mEncoderDelay;
            mPadHoldCapBytes = (mEncoderPadding > 0 && mEncoderPadding < 65536)
                    ? (mEncoderPadding * mInBytesPerFrame)
                    : 0;
            if (mPadHoldCapBytes > 0) {
                mPadHoldBuf = new byte[mPadHoldCapBytes];
            }
            mPadHoldLen = 0;
            mStagePos = 0;
            mStageLen = 0;
            mInputEos = false;
            mOutputEos = false;
            return true;
        } catch (Throwable t) {
            close();
            return false;
        }
    }

    private void updatePcmFormat(int androidEncoding) {
        mCodecPcmEncoding = androidEncoding;
        if (androidEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            mNativePcmFmt = NativeFlacDecoder.FMT_PCM_FLOAT;
            mBitsPerSample = 32;
            mInBytesPerSample = 4;
        } else if (Build.VERSION.SDK_INT >= 31 && androidEncoding == AudioFormat.ENCODING_PCM_24BIT_PACKED) {
            mNativePcmFmt = NativeFlacDecoder.FMT_PCM_24_PACKED;
            mBitsPerSample = 24;
            mInBytesPerSample = 3;
        } else if (Build.VERSION.SDK_INT >= 31 && androidEncoding == AudioFormat.ENCODING_PCM_32BIT) {
            mNativePcmFmt = NativeFlacDecoder.FMT_PCM_32;
            mBitsPerSample = 32;
            mInBytesPerSample = 4;
        } else {
            mCodecPcmEncoding = AudioFormat.ENCODING_PCM_16BIT;
            mNativePcmFmt = NativeFlacDecoder.FMT_PCM_16;
            mBitsPerSample = 16;
            mInBytesPerSample = 2;
        }
        mInBytesPerFrame = mChannels * mInBytesPerSample;
    }

    private void applyOutputFormat(MediaFormat fmt) {
        if (fmt == null) return;
        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            int sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            if (sr > 0) mSampleRate = sr;
        }
        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            int ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            if (ch > 0) mChannels = ch;
        }
        if (fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            updatePcmFormat(fmt.getInteger(MediaFormat.KEY_PCM_ENCODING));
        } else {
            mInBytesPerFrame = mChannels * mInBytesPerSample;
        }
        if (mEncoderPadding > 0 && mEncoderPadding < 65536) {
            int cap = mEncoderPadding * mInBytesPerFrame;
            if (cap != mPadHoldCapBytes) {
                mPadHoldCapBytes = cap;
                mPadHoldBuf = new byte[cap];
                mPadHoldLen = 0;
            }
        }
    }

    @Override
    public int getSampleRate() {
        return mSampleRate;
    }

    @Override
    public int getBitsPerSample() {
        return mBitsPerSample;
    }

    @Override
    public int getChannels() {
        return mChannels;
    }

    @Override
    public long getTotalSamples() {
        return mTotalSamples;
    }

    @Override
    public long getCurrentSample() {
        return mCurrentSample;
    }

    @Override
    public int getDurationMs() {
        if (mDurationUs > 0L) return (int) (mDurationUs / 1000L);
        if (mSampleRate > 0 && mTotalSamples > 0L) {
            return (int) ((mTotalSamples * 1000L) / mSampleRate);
        }
        return 0;
    }

    @Override
    public int getCurrentPositionMs() {
        if (mSampleRate <= 0) return 0;
        return (int) ((mCurrentSample * 1000L) / mSampleRate);
    }

    @Override
    public void setOutputConfig(boolean rawMode, int fallbackSampleRate) {
        int rate = fallbackSampleRate > 0 ? fallbackSampleRate : 44100;
        if (rate != mFallbackRate) {
            mFallbackRate = rate;
            if (mResampler != null) {
                mResampler.close();
                mResampler = null;
            }
        }
        if (!rawMode && mResampler == null && NativeFlacDecoder.isAvailable()) {
            mResampler = new NativeAudioDsp.NativeResampler(mFallbackRate);
        }
    }

    private boolean ensureStagedFrames() {
        if (mCodec == null || mExtractor == null) return false;
        int tryAgain = 0;
        while ((mStageLen - mStagePos) < mInBytesPerFrame && !mOutputEos) {
            boolean queuedInput = false;
            if (!mInputEos) {
                int inIdx = mCodec.dequeueInputBuffer(TIMEOUT_US);
                if (inIdx >= 0) {
                    queuedInput = true;
                    ByteBuffer inBuf = mCodec.getInputBuffer(inIdx);
                    if (inBuf != null) {
                        int read = mExtractor.readSampleData(inBuf, 0);
                        if (read < 0) {
                            mCodec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            mInputEos = true;
                        } else {
                            long pts = mExtractor.getSampleTime();
                            mCodec.queueInputBuffer(inIdx, 0, read, Math.max(0L, pts), 0);
                            mExtractor.advance();
                        }
                    }
                }
            }

            int outIdx = mCodec.dequeueOutputBuffer(mBufInfo, TIMEOUT_US);
            if (outIdx >= 0) {
                tryAgain = 0;
                if ((mBufInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    mOutputEos = true;
                }
                if (mBufInfo.size > 0) {
                    ByteBuffer outBuf = mCodec.getOutputBuffer(outIdx);
                    if (outBuf != null) {
                        outBuf.position(mBufInfo.offset);
                        outBuf.limit(mBufInfo.offset + mBufInfo.size);
                        consumeDecodedBuffer(outBuf, mBufInfo.size, mBufInfo.presentationTimeUs);
                    }
                }
                mCodec.releaseOutputBuffer(outIdx, false);
                if ((mStageLen - mStagePos) >= mInBytesPerFrame) {
                    return true;
                }
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                tryAgain = 0;
                applyOutputFormat(mCodec.getOutputFormat());
            } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!queuedInput) {
                    tryAgain++;
                    if (tryAgain > 200) {
                        mOutputEos = true;
                        break;
                    }
                } else {
                    tryAgain = 0;
                }
            }
        }
        return (mStageLen - mStagePos) >= mInBytesPerFrame;
    }

    private void consumeDecodedBuffer(ByteBuffer src, int byteLen, long ptsUs) {
        if (mScratchChunk.length < byteLen) {
            mScratchChunk = new byte[byteLen];
        }
        src.get(mScratchChunk, 0, byteLen);
        int off = 0;
        int len = byteLen - (byteLen % mInBytesPerFrame);
        if (len <= 0) return;

        /* Trim pre-target frames right after seek */
        if (mSeekDiscardUntilUs > 0L) {
            long bufFrames = len / mInBytesPerFrame;
            long bufDurUs = (bufFrames * 1_000_000L) / Math.max(1, mSampleRate);
            if (ptsUs + bufDurUs <= mSeekDiscardUntilUs) {
                return;
            }
            if (ptsUs < mSeekDiscardUntilUs) {
                int skipFrames = (int) (((mSeekDiscardUntilUs - ptsUs) * mSampleRate) / 1_000_000L);
                int skipBytes = Math.min(len, Math.max(0, skipFrames) * mInBytesPerFrame);
                off += skipBytes;
                len -= skipBytes;
            }
            mSeekDiscardUntilUs = -1L;
        }

        /* Trim initial encoder delay frames */
        if (mDelayRemaining > 0 && len > 0) {
            int availFrames = len / mInBytesPerFrame;
            int dropFrames = Math.min(availFrames, mDelayRemaining);
            int dropBytes = dropFrames * mInBytesPerFrame;
            off += dropBytes;
            len -= dropBytes;
            mDelayRemaining -= dropFrames;
        }
        if (len <= 0) return;

        /* Hold back trailing encoder padding bytes until more frames arrive (discarded on EOS) */
        if (mPadHoldCapBytes > 0) {
            if (mPadHoldLen + len <= mPadHoldCapBytes) {
                System.arraycopy(mScratchChunk, off, mPadHoldBuf, mPadHoldLen, len);
                mPadHoldLen += len;
                return;
            }
            int total = mPadHoldLen + len;
            int releaseLen = total - mPadHoldCapBytes;
            int fromHold = Math.min(mPadHoldLen, releaseLen);
            if (fromHold > 0) {
                appendToStage(mPadHoldBuf, 0, fromHold);
                int remHold = mPadHoldLen - fromHold;
                if (remHold > 0) {
                    System.arraycopy(mPadHoldBuf, fromHold, mPadHoldBuf, 0, remHold);
                }
                mPadHoldLen = remHold;
            }
            int fromNew = releaseLen - fromHold;
            if (fromNew > 0) {
                appendToStage(mScratchChunk, off, fromNew);
                off += fromNew;
                len -= fromNew;
            }
            if (len > 0) {
                System.arraycopy(mScratchChunk, off, mPadHoldBuf, mPadHoldLen, len);
                mPadHoldLen += len;
            }
        } else {
            appendToStage(mScratchChunk, off, len);
        }
    }

    private void appendToStage(byte[] data, int off, int len) {
        if (len <= 0) return;
        if (mStagePos > 0) {
            int rem = mStageLen - mStagePos;
            if (rem > 0) {
                System.arraycopy(mStageBuf, mStagePos, mStageBuf, 0, rem);
            }
            mStagePos = 0;
            mStageLen = rem;
        }
        if (mStageLen + len > mStageBuf.length) {
            byte[] nb = new byte[Math.max(mStageBuf.length * 2, mStageLen + len)];
            System.arraycopy(mStageBuf, 0, nb, 0, mStageLen);
            mStageBuf = nb;
        }
        System.arraycopy(data, off, mStageBuf, mStageLen, len);
        mStageLen += len;
    }

    @Override
    public int readNativePcm(byte[] outBytes, int maxStereoFrames, int outFormat) {
        if (outBytes == null || maxStereoFrames <= 0 || mCodec == null) return -1;
        if (!ensureStagedFrames()) return 0;

        int availFrames = (mStageLen - mStagePos) / mInBytesPerFrame;
        int take = Math.min(availFrames, maxStereoFrames);
        if (take <= 0) return 0;

        convertInputFramesToStereo(mStageBuf, mStagePos, take, outBytes, outFormat);
        mStagePos += take * mInBytesPerFrame;
        if (mStagePos >= mStageLen) {
            mStagePos = 0;
            mStageLen = 0;
        }
        mCurrentSample += take;
        return take;
    }

    @Override
    public int readPcm(short[] outInterleavedStereo, int maxStereoFrames) {
        if (outInterleavedStereo == null || maxStereoFrames <= 0 || mCodec == null) return -1;
        if (NativeFlacDecoder.isAvailable() && mResampler == null) {
            mResampler = new NativeAudioDsp.NativeResampler(mFallbackRate);
        }
        if (!NativeFlacDecoder.isAvailable() || mResampler == null) {
            byte[] tmp = new byte[maxStereoFrames * 4];
            int frames = readNativePcm(tmp, maxStereoFrames, NativeFlacDecoder.FMT_PCM_16);
            if (frames <= 0) return frames;
            for (int i = 0; i < frames * 2; i++) {
                int off = i * 2;
                outInterleavedStereo[i] = (short) ((tmp[off] & 0xFF) | ((tmp[off + 1] & 0xFF) << 8));
            }
            return frames;
        }

        for (;;) {
            int buffered = mResampler.process(
                    null, 0, mNativePcmFmt, mChannels, mSampleRate,
                    outInterleavedStereo, maxStereoFrames);
            if (buffered > 0) return buffered;

            if (ensureStagedFrames()) {
                int availFrames = (mStageLen - mStagePos) / mInBytesPerFrame;
                int chunk = Math.min(availFrames, 1024);
                byte[] slice;
                if (mStagePos == 0) {
                    slice = mStageBuf;
                } else {
                    int bytes = chunk * mInBytesPerFrame;
                    if (mScratchChunk.length < bytes) mScratchChunk = new byte[bytes];
                    System.arraycopy(mStageBuf, mStagePos, mScratchChunk, 0, bytes);
                    slice = mScratchChunk;
                }
                mStagePos += chunk * mInBytesPerFrame;
                if (mStagePos >= mStageLen) {
                    mStagePos = 0;
                    mStageLen = 0;
                }
                mCurrentSample += chunk;
                int outFrames = mResampler.process(
                        slice, chunk, mNativePcmFmt, mChannels, mSampleRate,
                        outInterleavedStereo, maxStereoFrames);
                if (outFrames < 0) return -1;
                if (outFrames > 0) return outFrames;
            } else {
                return 0;
            }
        }
    }

    private void convertInputFramesToStereo(
            byte[] src, int srcOff, int frames, byte[] dst, int outFormat) {
        int off = srcOff;
        int dstOff = 0;
        for (int i = 0; i < frames; i++) {
            float fl;
            float fr;
            int ql;
            int qr;
            if (mNativePcmFmt == NativeFlacDecoder.FMT_PCM_FLOAT) {
                fl = readFloatLe(src, off);
                fr = mChannels >= 2 ? readFloatLe(src, off + 4) : fl;
                if (mChannels > 2) {
                    if (mChannels >= 4) {
                        float fc = readFloatLe(src, off + 8);
                        fl = (fl + 0.5f * fc) * 0.5f;
                        fr = (fr + 0.5f * fc) * 0.5f;
                    } else {
                        fl *= 0.5f;
                        fr *= 0.5f;
                    }
                }
                ql = floatToQ31(fl);
                qr = floatToQ31(fr);
            } else {
                ql = readIntQ31(src, off, mNativePcmFmt);
                qr = mChannels >= 2 ? readIntQ31(src, off + mInBytesPerSample, mNativePcmFmt) : ql;
                if (mChannels > 2) {
                    long sl = ql;
                    long sr = qr;
                    if (mChannels >= 4) {
                        int qc = readIntQ31(src, off + 2 * mInBytesPerSample, mNativePcmFmt);
                        sl += (qc >> 1);
                        sr += (qc >> 1);
                    }
                    ql = (int) (sl >> 1);
                    qr = (int) (sr >> 1);
                }
                fl = (float) (ql / 2147483648.0);
                fr = (float) (qr / 2147483648.0);
            }

            if (outFormat == NativeFlacDecoder.FMT_PCM_16) {
                short s1 = (short) (ql >> 16);
                short s2 = (short) (qr >> 16);
                dst[dstOff] = (byte) (s1 & 0xFF);
                dst[dstOff + 1] = (byte) ((s1 >> 8) & 0xFF);
                dst[dstOff + 2] = (byte) (s2 & 0xFF);
                dst[dstOff + 3] = (byte) ((s2 >> 8) & 0xFF);
                dstOff += 4;
            } else if (outFormat == NativeFlacDecoder.FMT_PCM_24_PACKED) {
                int v1 = ql >> 8;
                int v2 = qr >> 8;
                dst[dstOff] = (byte) (v1 & 0xFF);
                dst[dstOff + 1] = (byte) ((v1 >> 8) & 0xFF);
                dst[dstOff + 2] = (byte) ((v1 >> 16) & 0xFF);
                dst[dstOff + 3] = (byte) (v2 & 0xFF);
                dst[dstOff + 4] = (byte) ((v2 >> 8) & 0xFF);
                dst[dstOff + 5] = (byte) ((v2 >> 16) & 0xFF);
                dstOff += 6;
            } else if (outFormat == NativeFlacDecoder.FMT_PCM_32) {
                dst[dstOff] = (byte) (ql & 0xFF);
                dst[dstOff + 1] = (byte) ((ql >> 8) & 0xFF);
                dst[dstOff + 2] = (byte) ((ql >> 16) & 0xFF);
                dst[dstOff + 3] = (byte) ((ql >> 24) & 0xFF);
                dst[dstOff + 4] = (byte) (qr & 0xFF);
                dst[dstOff + 5] = (byte) ((qr >> 8) & 0xFF);
                dst[dstOff + 6] = (byte) ((qr >> 16) & 0xFF);
                dst[dstOff + 7] = (byte) ((qr >> 24) & 0xFF);
                dstOff += 8;
            } else {
                int bitsL = Float.floatToRawIntBits(Math.max(-1f, Math.min(1f, fl)));
                int bitsR = Float.floatToRawIntBits(Math.max(-1f, Math.min(1f, fr)));
                dst[dstOff] = (byte) (bitsL & 0xFF);
                dst[dstOff + 1] = (byte) ((bitsL >> 8) & 0xFF);
                dst[dstOff + 2] = (byte) ((bitsL >> 16) & 0xFF);
                dst[dstOff + 3] = (byte) ((bitsL >> 24) & 0xFF);
                dst[dstOff + 4] = (byte) (bitsR & 0xFF);
                dst[dstOff + 5] = (byte) ((bitsR >> 8) & 0xFF);
                dst[dstOff + 6] = (byte) ((bitsR >> 16) & 0xFF);
                dst[dstOff + 7] = (byte) ((bitsR >> 24) & 0xFF);
                dstOff += 8;
            }
            off += mInBytesPerFrame;
        }
    }

    private static int readIntQ31(byte[] b, int o, int fmt) {
        if (fmt == NativeFlacDecoder.FMT_PCM_16) {
            short s = (short) ((b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8));
            return s << 16;
        }
        if (fmt == NativeFlacDecoder.FMT_PCM_24_PACKED) {
            int v = (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16);
            if ((v & 0x800000) != 0) v |= 0xFF000000;
            return v << 8;
        }
        return (b[o] & 0xFF)
                | ((b[o + 1] & 0xFF) << 8)
                | ((b[o + 2] & 0xFF) << 16)
                | ((b[o + 3] & 0xFF) << 24);
    }

    private static float readFloatLe(byte[] b, int o) {
        int bits = (b[o] & 0xFF)
                | ((b[o + 1] & 0xFF) << 8)
                | ((b[o + 2] & 0xFF) << 16)
                | ((b[o + 3] & 0xFF) << 24);
        float f = Float.intBitsToFloat(bits);
        return Float.isNaN(f) ? 0f : f;
    }

    private static int floatToQ31(float f) {
        float clamped = Math.max(-1.0f, Math.min(1.0f, f));
        long q = Math.round(clamped * 2147483647.0);
        if (q > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        if (q < Integer.MIN_VALUE) return Integer.MIN_VALUE;
        return (int) q;
    }

    @Override
    public boolean seekMs(long posMs) {
        if (mExtractor == null || mCodec == null) return false;
        try {
            long targetUs = Math.max(0L, posMs) * 1000L;
            if (mDurationUs > 0L && targetUs > mDurationUs) {
                targetUs = mDurationUs;
            }
            mExtractor.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            mCodec.flush();
            mStagePos = 0;
            mStageLen = 0;
            mPadHoldLen = 0;
            mDelayRemaining = (targetUs == 0L) ? mEncoderDelay : 0;
            mInputEos = false;
            mOutputEos = false;
            mSeekDiscardUntilUs = targetUs > 0L ? targetUs : -1L;
            mCurrentSample = (targetUs * mSampleRate) / 1_000_000L;
            if (mResampler != null) {
                mResampler.reset();
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void close() {
        if (mCodec != null) {
            try { mCodec.stop(); } catch (Throwable ignored) {}
            try { mCodec.release(); } catch (Throwable ignored) {}
            mCodec = null;
        }
        if (mExtractor != null) {
            try { mExtractor.release(); } catch (Throwable ignored) {}
            mExtractor = null;
        }
        if (mResampler != null) {
            mResampler.close();
            mResampler = null;
        }
    }

    private static int getIntOrDefault(MediaFormat f, String key, int defVal) {
        try {
            return f.containsKey(key) ? f.getInteger(key) : defVal;
        } catch (Throwable ignored) {
            return defVal;
        }
    }
}
