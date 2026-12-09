package com.retrocorner.player;

/**
 * Pure responsive layout calculator for RetroCorner's Now Playing screen.
 * Keeps square screens in the classic stacked layout when rotated, while switching
 * rectangular screens in landscape (aspect >= 1.30) to a side-by-side layout.
 */
public final class NowPlayingLayout {
    public static final float LANDSCAPE_ASPECT_THRESHOLD = 1.30f;
    public static final float IMMERSIVE_EXIT_ASPECT_THRESHOLD = 1.20f;
    public static final float TALL_PORTRAIT_HEIGHT_DP = 500f;

    public final boolean sideBySide;
    public final int artSizeDp;
    public final int topMarginDp;
    public final int bottomMarginDp;
    public final int horizPadDp;
    public final int infoGapDp;
    public final int titleMarginTopDp;
    public final int seekMarginTopDp;
    public final int textHorizPadDp;
    public final boolean compactVerticalControls;

    private NowPlayingLayout(
            boolean sideBySide,
            int artSizeDp,
            int topMarginDp,
            int bottomMarginDp,
            int horizPadDp,
            int infoGapDp,
            int titleMarginTopDp,
            int seekMarginTopDp,
            int textHorizPadDp,
            boolean compactVerticalControls) {
        this.sideBySide = sideBySide;
        this.artSizeDp = artSizeDp;
        this.topMarginDp = topMarginDp;
        this.bottomMarginDp = bottomMarginDp;
        this.horizPadDp = horizPadDp;
        this.infoGapDp = infoGapDp;
        this.titleMarginTopDp = titleMarginTopDp;
        this.seekMarginTopDp = seekMarginTopDp;
        this.textHorizPadDp = textHorizPadDp;
        this.compactVerticalControls = compactVerticalControls;
    }

    public static NowPlayingLayout compute(float widthDp, float heightDp) {
        float w = Math.max(1f, widthDp);
        float h = Math.max(1f, heightDp);
        boolean sideBySide = (w > h) && ((w / h) >= LANDSCAPE_ASPECT_THRESHOLD);

        if (sideBySide) {
            boolean compact = h < 330f;
            int topMargin = compact ? 42 : 46;
            int bottomMargin = compact ? 76 : 80;
            int maxContentWidth = (h >= 520f) ? 620 : 560;
            int minCornerPad = 64;
            int horizPad = Math.max(minCornerPad, Math.round((w - maxContentWidth) * 0.5f));
            if (w - horizPad * 2f < 200f) {
                horizPad = Math.max(16, Math.round((w - 200f) * 0.5f));
            }
            float availW = Math.max(160f, w - horizPad * 2f);
            float availH = Math.max(96f, h - topMargin - bottomMargin);
            int infoGap = (availW >= 460f) ? 24 : ((availW >= 360f) ? 18 : 14);
            float maxByH = availH - 12f;
            float maxByW = (availW - infoGap) * 0.44f;
            float ceiling = (h >= 520f) ? 240f : 210f;
            int artSize = Math.round(Math.max(88f, Math.min(ceiling, Math.min(maxByH, maxByW))));
            return new NowPlayingLayout(
                    true,
                    artSize,
                    topMargin,
                    bottomMargin,
                    horizPad,
                    infoGap,
                    0,
                    compact ? 8 : 12,
                    10,
                    compact);
        }

        boolean tall = h >= TALL_PORTRAIT_HEIGHT_DP;
        int topMargin = tall ? 50 : 48;
        int bottomMargin = tall ? 82 : 76;
        int horizPad = 28;
        int titleMarginTop = tall ? 14 : 6;
        int seekMarginTop = tall ? 8 : 4;
        int targetArt = tall ? 232 : 162;
        float availW = Math.max(96f, w - horizPad * 2f);
        float availH = Math.max(96f, h - topMargin - bottomMargin);
        float maxArtByH = Math.max(96f, availH - 110f);
        int artSize = Math.round(Math.min(targetArt, Math.min(availW, maxArtByH)));
        return new NowPlayingLayout(
                false,
                artSize,
                topMargin,
                bottomMargin,
                horizPad,
                0,
                titleMarginTop,
                seekMarginTop,
                0,
                false);
    }

    public static boolean shouldHideSystemBars(float widthDp, float heightDp, boolean currentlyHidden) {
        float w = Math.max(1f, widthDp);
        float h = Math.max(1f, heightDp);
        if (w <= h) return false;
        float aspect = w / h;
        return currentlyHidden
                ? (aspect >= IMMERSIVE_EXIT_ASPECT_THRESHOLD)
                : (aspect >= LANDSCAPE_ASPECT_THRESHOLD);
    }
}
