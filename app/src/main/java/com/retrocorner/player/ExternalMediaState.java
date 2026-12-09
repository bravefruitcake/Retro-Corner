package com.retrocorner.player;

import android.app.PendingIntent;
import android.graphics.Bitmap;
import android.media.session.PlaybackState;

/**
 * Immutable snapshot of an external app's active media session.
 */
public final class ExternalMediaState {
    public final String packageName;
    public final String appLabel;
    public final String title;
    public final String artist;
    public final String album;
    public final boolean isPlaying;
    public final int playbackState;
    public final long basePositionMs;
    public final long updateTimeMs;
    public final float playbackSpeed;
    public final long durationMs;
    public final long actions;
    public final Bitmap artwork;
    public final String artUri;
    public final String artCacheKey;
    public final PendingIntent sessionActivity;

    public ExternalMediaState(
            String packageName,
            String appLabel,
            String title,
            String artist,
            String album,
            boolean isPlaying,
            int playbackState,
            long basePositionMs,
            long updateTimeMs,
            float playbackSpeed,
            long durationMs,
            long actions,
            Bitmap artwork,
            String artUri,
            String artCacheKey,
            PendingIntent sessionActivity) {
        this.packageName = packageName != null ? packageName : "";
        this.appLabel = appLabel != null ? appLabel : "";
        this.title = title != null ? title : "";
        this.artist = artist != null ? artist : "";
        this.album = album != null ? album : "";
        this.isPlaying = isPlaying;
        this.playbackState = playbackState;
        this.basePositionMs = basePositionMs;
        this.updateTimeMs = updateTimeMs;
        this.playbackSpeed = playbackSpeed;
        this.durationMs = durationMs;
        this.actions = actions;
        this.artwork = artwork;
        this.artUri = artUri != null ? artUri : "";
        this.artCacheKey = artCacheKey != null ? artCacheKey : "";
        this.sessionActivity = sessionActivity;
    }

    public static int computeInterpolatedPositionMs(
            long basePosMs,
            long lastUpdateRealtimeMs,
            float speed,
            boolean isPlaying,
            long nowRealtimeMs,
            long durationMs) {
        long pos = Math.max(0L, basePosMs);
        if (isPlaying && lastUpdateRealtimeMs > 0L && nowRealtimeMs > lastUpdateRealtimeMs) {
            float effectiveSpeed = speed > 0f ? speed : 1.0f;
            long deltaMs = nowRealtimeMs - lastUpdateRealtimeMs;
            pos += Math.round(deltaMs * (double) effectiveSpeed);
        }
        if (pos < 0L) pos = 0L;
        if (durationMs > 0L && pos > durationMs) {
            pos = durationMs;
        }
        if (pos > Integer.MAX_VALUE) {
            pos = Integer.MAX_VALUE;
        }
        return (int) pos;
    }

    public static String formatSubtitle(String artist, String album) {
        String a = artist != null ? artist.trim() : "";
        String al = album != null ? album.trim() : "";
        if (!a.isEmpty() && !al.isEmpty()) return a + " - " + al;
        return !a.isEmpty() ? a : al;
    }

    public static String formatSourceBadge(String appLabel, String packageName) {
        String lbl = appLabel != null ? appLabel.trim() : "";
        if (lbl.isEmpty()) {
            lbl = packageName != null ? packageName.trim() : "";
        }
        if (lbl.isEmpty()) {
            lbl = "External";
        }
        return lbl + " \u00B7 EXTERNAL";
    }

    public static boolean isActivePlayingState(int state) {
        return state == PlaybackState.STATE_PLAYING
                || state == PlaybackState.STATE_BUFFERING;
    }

    public static int rankPlaybackState(int state) {
        switch (state) {
            case PlaybackState.STATE_PLAYING:
                return 4;
            case PlaybackState.STATE_BUFFERING:
                return 3;
            case PlaybackState.STATE_FAST_FORWARDING:
            case PlaybackState.STATE_REWINDING:
                return 2;
            case PlaybackState.STATE_PAUSED:
                return 1;
            default:
                return 0;
        }
    }
}
