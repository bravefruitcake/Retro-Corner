package com.retrocorner.player;

import android.media.session.PlaybackState;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExternalMediaTest {

    private static ExternalMediaState makeState(String title, boolean playing, int pbState) {
        return new ExternalMediaState(
                "com.example.music",
                "Example Music",
                title,
                "Artist",
                "Album",
                playing,
                pbState,
                10000L,
                50000L,
                1.0f,
                180000L,
                PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO,
                null,
                "",
                "ext:key",
                null
        );
    }

    @Test
    public void computeInterpolatedPositionMs_handlesPlayingPausedSpeedAndClamp() {
        assertEquals(15000, ExternalMediaState.computeInterpolatedPositionMs(
                10000L, 50000L, 1.0f, true, 55000L, 180000L));

        assertEquals(20000, ExternalMediaState.computeInterpolatedPositionMs(
                10000L, 50000L, 2.0f, true, 55000L, 180000L));

        assertEquals(10000, ExternalMediaState.computeInterpolatedPositionMs(
                10000L, 50000L, 1.0f, false, 70000L, 180000L));

        assertEquals(180000, ExternalMediaState.computeInterpolatedPositionMs(
                175000L, 50000L, 1.0f, true, 70000L, 180000L));

        assertEquals(25000, ExternalMediaState.computeInterpolatedPositionMs(
                20000L, 50000L, 0.0f, true, 55000L, 0L));
    }

    @Test
    public void formattingHelpers_formatSubtitleAndBadge() {
        assertEquals("Artist - Album", ExternalMediaState.formatSubtitle("Artist", "Album"));
        assertEquals("Artist", ExternalMediaState.formatSubtitle("Artist", ""));
        assertEquals("Album", ExternalMediaState.formatSubtitle(null, "Album"));
        assertEquals("", ExternalMediaState.formatSubtitle("", null));

        assertEquals("YouTube Music \u00B7 EXTERNAL",
                ExternalMediaState.formatSourceBadge("YouTube Music", "com.google.android.apps.youtube.music"));
        assertEquals("com.spotify.music \u00B7 EXTERNAL",
                ExternalMediaState.formatSourceBadge("", "com.spotify.music"));
        assertEquals("External \u00B7 EXTERNAL",
                ExternalMediaState.formatSourceBadge(null, null));
    }

    @Test
    public void rankPlaybackState_prioritizesPlayingAndBufferingOverPaused() {
        assertTrue(ExternalMediaState.rankPlaybackState(PlaybackState.STATE_PLAYING)
                > ExternalMediaState.rankPlaybackState(PlaybackState.STATE_BUFFERING));
        assertTrue(ExternalMediaState.rankPlaybackState(PlaybackState.STATE_BUFFERING)
                > ExternalMediaState.rankPlaybackState(PlaybackState.STATE_PAUSED));
        assertTrue(ExternalMediaState.rankPlaybackState(PlaybackState.STATE_PAUSED)
                > ExternalMediaState.rankPlaybackState(PlaybackState.STATE_STOPPED));
        assertTrue(ExternalMediaState.isActivePlayingState(PlaybackState.STATE_PLAYING));
        assertTrue(ExternalMediaState.isActivePlayingState(PlaybackState.STATE_BUFFERING));
        assertFalse(ExternalMediaState.isActivePlayingState(PlaybackState.STATE_PAUSED));
    }

    @Test
    public void shouldDisplayExternal_arbitratesLocalVsExternalCorrectly() {
        ExternalMediaState playing = makeState("Song A", true, PlaybackState.STATE_PLAYING);
        ExternalMediaState paused = makeState("Song A", false, PlaybackState.STATE_PAUSED);

        assertFalse(ExternalMediaBridge.shouldDisplayExternal(null, false, true, 10000L, 0L));
        assertTrue(ExternalMediaBridge.shouldDisplayExternal(playing, false, false, 10000L, 0L));
        assertFalse(ExternalMediaBridge.shouldDisplayExternal(playing, true, true, 10000L, 0L));
        assertFalse(ExternalMediaBridge.shouldDisplayExternal(playing, false, false, 10000L, 12000L));
        assertTrue(ExternalMediaBridge.shouldDisplayExternal(paused, false, true, 10000L, 0L));
        assertFalse(ExternalMediaBridge.shouldDisplayExternal(paused, false, false, 10000L, 0L));
    }
}
