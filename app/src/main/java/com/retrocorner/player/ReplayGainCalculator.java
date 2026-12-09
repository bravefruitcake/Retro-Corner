package com.retrocorner.player;

/**
 * Pure ReplayGain linear-gain calculator with Album/Track selection and peak-clip protection.
 */
public final class ReplayGainCalculator {
    private static final float MIN_GAIN_DB = -24.0f;
    private static final float MAX_GAIN_DB = 12.0f;
    private static final float MAX_PEAK_CEILING = 0.99f;

    private ReplayGainCalculator() {}

    public static float computeLinearGain(Track track, boolean enabled, boolean shuffleEnabled) {
        if (!enabled || track == null) {
            return 1.0f;
        }
        float db;
        float peak;
        if (!shuffleEnabled && !Float.isNaN(track.rgAlbumGainDb)) {
            db = track.rgAlbumGainDb;
            peak = !Float.isNaN(track.rgAlbumPeak) ? track.rgAlbumPeak : track.rgTrackPeak;
        } else if (!Float.isNaN(track.rgTrackGainDb)) {
            db = track.rgTrackGainDb;
            peak = track.rgTrackPeak;
        } else {
            return 1.0f;
        }

        if (Float.isNaN(db) || Float.isInfinite(db)) {
            return 1.0f;
        }
        if (db < MIN_GAIN_DB) db = MIN_GAIN_DB;
        if (db > MAX_GAIN_DB) db = MAX_GAIN_DB;

        float linear = (float) Math.pow(10.0, db / 20.0);
        if (!Float.isNaN(peak) && !Float.isInfinite(peak) && peak > 0.0f) {
            if (linear * peak > MAX_PEAK_CEILING) {
                linear = MAX_PEAK_CEILING / peak;
            }
        }
        return linear;
    }

    public static boolean isDspBypassed(float rgGain, int bassDb, int midDb, int trebleDb) {
        return bassDb == 0 && midDb == 0 && trebleDb == 0
                && Math.abs(rgGain - 1.0f) < 0.0005f;
    }
}
