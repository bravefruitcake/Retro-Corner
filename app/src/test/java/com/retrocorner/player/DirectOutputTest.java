package com.retrocorner.player;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DirectOutputTest {

    @Test
    public void selectCandidateFormats_ordersByBitDepthAndApi() {
        assertArrayEquals(
                new int[]{
                        NativeFlacDecoder.FMT_PCM_16,
                        NativeFlacDecoder.FMT_PCM_24_PACKED,
                        NativeFlacDecoder.FMT_PCM_32,
                        NativeFlacDecoder.FMT_PCM_FLOAT
                },
                MusicService.selectCandidateFormats(16, 33));

        assertArrayEquals(
                new int[]{
                        NativeFlacDecoder.FMT_PCM_32,
                        NativeFlacDecoder.FMT_PCM_FLOAT,
                        NativeFlacDecoder.FMT_PCM_24_PACKED,
                        NativeFlacDecoder.FMT_PCM_16
                },
                MusicService.selectCandidateFormats(24, 31));

        assertArrayEquals(
                new int[]{
                        NativeFlacDecoder.FMT_PCM_FLOAT,
                        NativeFlacDecoder.FMT_PCM_16
                },
                MusicService.selectCandidateFormats(24, 29));

        assertArrayEquals(
                new int[]{
                        NativeFlacDecoder.FMT_PCM_32,
                        NativeFlacDecoder.FMT_PCM_FLOAT,
                        NativeFlacDecoder.FMT_PCM_24_PACKED,
                        NativeFlacDecoder.FMT_PCM_16
                },
                MusicService.selectCandidateFormats(32, 33));
    }

    @Test
    public void alignBufferBytes_alwaysAlignsToFrameSize() {
        int b6 = MusicService.alignBufferBytes(1000, 2000, 6);
        assertTrue(b6 >= 2000);
        assertEquals(0, b6 % 6);

        int b8 = MusicService.alignBufferBytes(4096, 12001, 8);
        assertTrue(b8 >= 12001);
        assertEquals(0, b8 % 8);
    }

    @Test
    public void isClockRatioHealthy_detectsMismatchedHalRates() {
        assertTrue(MusicService.isClockRatioHealthy(96000.0, 96000));
        assertTrue(MusicService.isClockRatioHealthy(44102.1, 44100));
        assertTrue(MusicService.isClockRatioHealthy(98003.2, 96000));

        assertFalse(MusicService.isClockRatioHealthy(48000.0, 96000));
        assertFalse(MusicService.isClockRatioHealthy(192000.0, 96000));
        assertFalse(MusicService.isClockRatioHealthy(0.0, 96000));
        assertFalse(MusicService.isClockRatioHealthy(-96000.0, 96000));
        assertFalse(MusicService.isClockRatioHealthy(Double.NaN, 96000));
        assertFalse(MusicService.isClockRatioHealthy(Double.POSITIVE_INFINITY, 96000));
        assertFalse(MusicService.isClockRatioHealthy(44100.0, 0));
    }

    @Test
    public void selectFallbackSampleRate_avoidsDoubleResamplingWhenPossible() {
        assertEquals(44100, MusicService.selectFallbackSampleRate(44100, 48000));
        assertEquals(48000, MusicService.selectFallbackSampleRate(96000, 48000));
        assertEquals(44100, MusicService.selectFallbackSampleRate(96000, 44100));
        assertEquals(44100, MusicService.selectFallbackSampleRate(192000, 96000));
    }

    @Test
    public void canReuseAudioTrack_requiresMatchingRateFormatAndMode() {
        assertTrue(MusicService.canReuseAudioTrack(
                44100, NativeFlacDecoder.FMT_PCM_16, true,
                44100, NativeFlacDecoder.FMT_PCM_16, true));
        assertFalse(MusicService.canReuseAudioTrack(
                44100, NativeFlacDecoder.FMT_PCM_16, true,
                96000, NativeFlacDecoder.FMT_PCM_16, true));
        assertFalse(MusicService.canReuseAudioTrack(
                96000, NativeFlacDecoder.FMT_PCM_32, true,
                96000, NativeFlacDecoder.FMT_PCM_16, true));
        assertFalse(MusicService.canReuseAudioTrack(
                44100, NativeFlacDecoder.FMT_PCM_16, true,
                44100, NativeFlacDecoder.FMT_PCM_16, false));
    }
}
