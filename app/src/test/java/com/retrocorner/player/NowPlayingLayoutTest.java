package com.retrocorner.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NowPlayingLayoutTest {

    @Test
    public void squareF20Pro_staysStackedEvenWhenInsetsMakeWidthExceedHeight() {
        NowPlayingLayout lay = NowPlayingLayout.compute(441.4f, 406.9f);
        assertFalse(lay.sideBySide);
        assertEquals(162, lay.artSizeDp);
        assertEquals(28, lay.horizPadDp);
        assertEquals(6, lay.titleMarginTopDp);
        assertEquals(4, lay.seekMarginTopDp);
        assertFalse(lay.compactVerticalControls);
    }

    @Test
    public void squareScreenWithTallSystemBars_staysStackedUnderThreshold() {
        // 360 / 288 = 1.25 < 1.30
        NowPlayingLayout lay = NowPlayingLayout.compute(360f, 288f);
        assertFalse(lay.sideBySide);
    }

    @Test
    public void tallPortraitPhone_usesLargeStackedArt() {
        NowPlayingLayout lay = NowPlayingLayout.compute(360f, 780f);
        assertFalse(lay.sideBySide);
        assertEquals(232, lay.artSizeDp);
        assertEquals(14, lay.titleMarginTopDp);
        assertEquals(8, lay.seekMarginTopDp);
        assertEquals(50, lay.topMarginDp);
        assertEquals(82, lay.bottomMarginDp);
    }

    @Test
    public void phoneLandscape20By9_usesSideBySideWithCornerClearance() {
        NowPlayingLayout lay = NowPlayingLayout.compute(800f, 336f);
        assertTrue(lay.sideBySide);
        assertTrue(lay.horizPadDp >= 64);
        assertTrue(lay.artSizeDp <= 336 - lay.topMarginDp - lay.bottomMarginDp);
        assertTrue(lay.artSizeDp >= 88);
        assertTrue(lay.infoGapDp > 0);
        assertEquals(10, lay.textHorizPadDp);
        assertFalse(lay.compactVerticalControls);
    }

    @Test
    public void compact16By9Landscape_usesSideBySideAndCompactControls() {
        NowPlayingLayout lay = NowPlayingLayout.compute(568f, 296f);
        assertTrue(lay.sideBySide);
        assertTrue(lay.compactVerticalControls);
        assertTrue(lay.horizPadDp >= 64);
        int availH = 296 - lay.topMarginDp - lay.bottomMarginDp;
        assertTrue(lay.artSizeDp <= availH);
        assertTrue(lay.artSizeDp >= 88);
        int remainingInfoW = (568 - lay.horizPadDp * 2) - lay.artSizeDp - lay.infoGapDp;
        assertTrue(remainingInfoW >= 180);
    }

    @Test
    public void fourByThreeLandscape_usesSideBySideWithoutOverlap() {
        // 480 / 340 = 1.41 >= 1.30
        NowPlayingLayout lay = NowPlayingLayout.compute(480f, 340f);
        assertTrue(lay.sideBySide);
        assertTrue(lay.horizPadDp >= 64);
        int availH = 340 - lay.topMarginDp - lay.bottomMarginDp;
        assertTrue(lay.artSizeDp <= availH);
        int remainingInfoW = (480 - lay.horizPadDp * 2) - lay.artSizeDp - lay.infoGapDp;
        assertTrue(remainingInfoW >= 150);
    }

    @Test
    public void tabletLandscape_usesSideBySideWithBoundedArtSize() {
        NowPlayingLayout lay = NowPlayingLayout.compute(1024f, 740f);
        assertTrue(lay.sideBySide);
        assertTrue(lay.artSizeDp <= 240);
        assertTrue(lay.artSizeDp >= 200);
        assertTrue(lay.horizPadDp >= 64);
        assertFalse(lay.compactVerticalControls);
    }

    @Test
    public void shouldHideSystemBars_immersiveOnlyOnCandyBarLandscapeWithHysteresis() {
        // Square screen never hides bars
        assertFalse(NowPlayingLayout.shouldHideSystemBars(441.4f, 406.9f, false));
        assertFalse(NowPlayingLayout.shouldHideSystemBars(441.4f, 406.9f, true));

        // Candy bar portrait exits immersive immediately even if previously hidden
        assertFalse(NowPlayingLayout.shouldHideSystemBars(360f, 780f, false));
        assertFalse(NowPlayingLayout.shouldHideSystemBars(360f, 780f, true));

        // Candy bar landscape enters & stays immersive
        assertTrue(NowPlayingLayout.shouldHideSystemBars(800f, 336f, false));
        assertTrue(NowPlayingLayout.shouldHideSystemBars(800f, 336f, true));
        assertTrue(NowPlayingLayout.shouldHideSystemBars(753f, 424f, false));
        assertTrue(NowPlayingLayout.shouldHideSystemBars(753f, 424f, true));

        // Hysteresis zone (ratio 1.25): stays false if not hidden, stays true if already hidden
        assertFalse(NowPlayingLayout.shouldHideSystemBars(1280f, 1024f, false));
        assertTrue(NowPlayingLayout.shouldHideSystemBars(1280f, 1024f, true));
    }
}
