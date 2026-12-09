package com.retrocorner.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ReplayGainCalculatorTest {

    @Test
    public void computeLinearGain_disabledOrUntaggedReturnsUnity() {
        Track t = new Track();
        t.rgTrackGainDb = -6.0f;
        t.rgAlbumGainDb = -4.0f;

        assertEquals(1.0f, ReplayGainCalculator.computeLinearGain(t, false, false), 1e-6f);
        assertEquals(1.0f, ReplayGainCalculator.computeLinearGain(null, true, false), 1e-6f);

        Track untagged = new Track();
        assertEquals(1.0f, ReplayGainCalculator.computeLinearGain(untagged, true, false), 1e-6f);
    }

    @Test
    public void computeLinearGain_prefersAlbumWhenSequentialAndTrackWhenShuffled() {
        Track t = new Track();
        t.rgAlbumGainDb = -6.0206f; // ~0.5x
        t.rgTrackGainDb = -12.0412f; // ~0.25x

        assertEquals(0.5f, ReplayGainCalculator.computeLinearGain(t, true, false), 0.002f);
        assertEquals(0.25f, ReplayGainCalculator.computeLinearGain(t, true, true), 0.002f);

        Track trackOnly = new Track();
        trackOnly.rgTrackGainDb = -6.0206f;
        assertEquals(0.5f, ReplayGainCalculator.computeLinearGain(trackOnly, true, false), 0.002f);
    }

    @Test
    public void computeLinearGain_appliesPeakProtectionAndClamping() {
        Track peaky = new Track();
        peaky.rgTrackGainDb = 6.0f; // ~1.995x
        peaky.rgTrackPeak = 0.80f;  // 1.995 * 0.80 = 1.596 -> clamped to 0.99 / 0.80 = 1.2375
        assertEquals(0.99f / 0.80f, ReplayGainCalculator.computeLinearGain(peaky, true, true), 1e-4f);

        Track extreme = new Track();
        extreme.rgTrackGainDb = 40.0f; // clamped to +12 dB (~3.981x)
        assertEquals((float) Math.pow(10.0, 12.0 / 20.0),
                ReplayGainCalculator.computeLinearGain(extreme, true, true), 1e-4f);

        Track veryQuiet = new Track();
        veryQuiet.rgTrackGainDb = -50.0f; // clamped to -24 dB
        assertEquals((float) Math.pow(10.0, -24.0 / 20.0),
                ReplayGainCalculator.computeLinearGain(veryQuiet, true, true), 1e-4f);
    }

    @Test
    public void isDspBypassed_onlyTrueWhenFlatAndUnityGain() {
        assertTrue(ReplayGainCalculator.isDspBypassed(1.0f, 0, 0, 0));
        assertFalse(ReplayGainCalculator.isDspBypassed(0.75f, 0, 0, 0));
        assertFalse(ReplayGainCalculator.isDspBypassed(1.0f, 1, 0, 0));
        assertFalse(ReplayGainCalculator.isDspBypassed(1.0f, 0, -2, 0));
        assertFalse(ReplayGainCalculator.isDspBypassed(1.0f, 0, 0, 3));
    }
}
