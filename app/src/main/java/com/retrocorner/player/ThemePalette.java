package com.retrocorner.player;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Cohesive color palettes for RetroCorner's UI, animated wave backdrop, and overlays.
 */
public final class ThemePalette {
    private static final String PREFS = "retrocorner_state";
    private static final String KEY_THEME_ID = "theme_id";
    private static final String KEY_WAVE_ANIM = "wave_anim_enabled";

    public final String id;
    public final String name;
    public final int swatchColor;

    // Wallpaper
    public final int bgTop;
    public final int bgMid;
    public final int bgLow;
    public final int bgBottom;
    public final int ambientGlowRgb;
    public final float ambientGlowAlpha;
    public final int sweepRgb;
    public final float sweepAlpha;
    public final int waveFill1;
    public final int waveFill2;
    public final int waveCrest1;
    public final int waveCrest2;

    // Corner buttons
    public final int cornerFillTop;
    public final int cornerFillBot;
    public final int cornerPressedTop;
    public final int cornerPressedBot;
    public final int cornerRim;
    public final int cornerRimPressed;
    public final int cornerGlow;
    public final int cornerGlowPressed;
    public final int cornerIcon;
    public final int cornerIconPressed;

    // Play/Pause button
    public final int playBodyTop;
    public final int playBodyBot;
    public final int playPressedTop;
    public final int playPressedBot;
    public final int playRing;
    public final int playIcon;
    public final int playIconPressed;

    // Shuffle pill
    public final int shuffleOffTop;
    public final int shuffleOffBot;
    public final int shuffleOffRim;
    public final int shuffleOffIcon;
    public final int shuffleOnTop;
    public final int shuffleOnBot;
    public final int shuffleOnRim;
    public final int shuffleOnGlow;
    public final int shuffleOnIcon;

    // Now Playing & SeekBar
    public final int artBorder;
    public final int artBg;
    public final int fallbackRingOuter;
    public final int fallbackRingInner;
    public final int fallbackNote;
    public final int subtitleText;
    public final int formatText;
    public final int timeText;
    public final int seekTrack;
    public final int seekProgressStart;
    public final int seekProgressEnd;
    public final int seekThumbFill;
    public final int seekThumbStroke;

    // Overlays & Lists
    public final int overlayBg;
    public final int overlayTranslucentBg;
    public final int headerBg;
    public final int headerDivider;
    public final int tabActiveBg;
    public final int tabInactiveText;
    public final int rescanIcon;
    public final int drillBg;
    public final int drillText;
    public final int listDivider;
    public final int thumbPlaceholder;
    public final int activeRowBg;
    public final int activeTrackText;
    public final int inactiveTrackText;
    public final int rowSubText;
    public final int statusBarColor;

    private ThemePalette(
            String id, String name, int swatchColor,
            int bgTop, int bgMid, int bgLow, int bgBottom,
            int ambientGlowRgb, float ambientGlowAlpha,
            int sweepRgb, float sweepAlpha,
            int waveFill1, int waveFill2, int waveCrest1, int waveCrest2,
            int cornerFillTop, int cornerFillBot, int cornerPressedTop, int cornerPressedBot,
            int cornerRim, int cornerRimPressed, int cornerGlow, int cornerGlowPressed,
            int cornerIcon, int cornerIconPressed,
            int playBodyTop, int playBodyBot, int playPressedTop, int playPressedBot,
            int playRing, int playIcon, int playIconPressed,
            int shuffleOffTop, int shuffleOffBot, int shuffleOffRim, int shuffleOffIcon,
            int shuffleOnTop, int shuffleOnBot, int shuffleOnRim, int shuffleOnGlow, int shuffleOnIcon,
            int artBorder, int artBg,
            int fallbackRingOuter, int fallbackRingInner, int fallbackNote,
            int subtitleText, int formatText, int timeText,
            int seekTrack, int seekProgressStart, int seekProgressEnd, int seekThumbFill, int seekThumbStroke,
            int overlayBg, int overlayTranslucentBg, int headerBg, int headerDivider,
            int tabActiveBg, int tabInactiveText, int rescanIcon,
            int drillBg, int drillText, int listDivider, int thumbPlaceholder,
            int activeRowBg, int activeTrackText, int inactiveTrackText, int rowSubText,
            int statusBarColor) {
        this.id = id;
        this.name = name;
        this.swatchColor = swatchColor;
        this.bgTop = bgTop;
        this.bgMid = bgMid;
        this.bgLow = bgLow;
        this.bgBottom = bgBottom;
        this.ambientGlowRgb = ambientGlowRgb;
        this.ambientGlowAlpha = ambientGlowAlpha;
        this.sweepRgb = sweepRgb;
        this.sweepAlpha = sweepAlpha;
        this.waveFill1 = waveFill1;
        this.waveFill2 = waveFill2;
        this.waveCrest1 = waveCrest1;
        this.waveCrest2 = waveCrest2;
        this.cornerFillTop = cornerFillTop;
        this.cornerFillBot = cornerFillBot;
        this.cornerPressedTop = cornerPressedTop;
        this.cornerPressedBot = cornerPressedBot;
        this.cornerRim = cornerRim;
        this.cornerRimPressed = cornerRimPressed;
        this.cornerGlow = cornerGlow;
        this.cornerGlowPressed = cornerGlowPressed;
        this.cornerIcon = cornerIcon;
        this.cornerIconPressed = cornerIconPressed;
        this.playBodyTop = playBodyTop;
        this.playBodyBot = playBodyBot;
        this.playPressedTop = playPressedTop;
        this.playPressedBot = playPressedBot;
        this.playRing = playRing;
        this.playIcon = playIcon;
        this.playIconPressed = playIconPressed;
        this.shuffleOffTop = shuffleOffTop;
        this.shuffleOffBot = shuffleOffBot;
        this.shuffleOffRim = shuffleOffRim;
        this.shuffleOffIcon = shuffleOffIcon;
        this.shuffleOnTop = shuffleOnTop;
        this.shuffleOnBot = shuffleOnBot;
        this.shuffleOnRim = shuffleOnRim;
        this.shuffleOnGlow = shuffleOnGlow;
        this.shuffleOnIcon = shuffleOnIcon;
        this.artBorder = artBorder;
        this.artBg = artBg;
        this.fallbackRingOuter = fallbackRingOuter;
        this.fallbackRingInner = fallbackRingInner;
        this.fallbackNote = fallbackNote;
        this.subtitleText = subtitleText;
        this.formatText = formatText;
        this.timeText = timeText;
        this.seekTrack = seekTrack;
        this.seekProgressStart = seekProgressStart;
        this.seekProgressEnd = seekProgressEnd;
        this.seekThumbFill = seekThumbFill;
        this.seekThumbStroke = seekThumbStroke;
        this.overlayBg = overlayBg;
        this.overlayTranslucentBg = overlayTranslucentBg;
        this.headerBg = headerBg;
        this.headerDivider = headerDivider;
        this.tabActiveBg = tabActiveBg;
        this.tabInactiveText = tabInactiveText;
        this.rescanIcon = rescanIcon;
        this.drillBg = drillBg;
        this.drillText = drillText;
        this.listDivider = listDivider;
        this.thumbPlaceholder = thumbPlaceholder;
        this.activeRowBg = activeRowBg;
        this.activeTrackText = activeTrackText;
        this.inactiveTrackText = inactiveTrackText;
        this.rowSubText = rowSubText;
        this.statusBarColor = statusBarColor;
    }

    public static final ThemePalette MONO = new ThemePalette(
            "mono", "Monochrome", 0xFFEAEAEA,
            0xFF0A0A0A, 0xFF161616, 0xFF0C0C0C, 0xFF020202,
            0xFFFFFF, 0.10f, 0xFFFFFF, 0.08f,
            0x26FFFFFF, 0x18FFFFFF, 0x48FFFFFF, 0x2EFFFFFF,
            0xD8202020, 0xCC0A0A0A, 0xEEFFFFFF, 0xDDCCCCCC,
            0xCCFFFFFF, 0xFFFFFFFF, 0x20FFFFFF, 0x55FFFFFF,
            0xFFFFFFFF, 0xFF000000,
            0xFF2C2C2C, 0xFF080808, 0xFFFFFFFF, 0xFFD0D0D0,
            0xFFFFFFFF, 0xFFFFFFFF, 0xFF000000,
            0xBB181818, 0xBB080808, 0x77888888, 0xFF9A9A9A,
            0xFFFFFFFF, 0xFFE0E0E0, 0xFFFFFFFF, 0x44FFFFFF, 0xFF000000,
            0xFF333333, 0xFF0B0B0B,
            0x55FFFFFF, 0x2EFFFFFF, 0xFFE6E6E6,
            0xFFB8B8B8, 0xFFDCDCDC, 0xFFA0A0A0,
            0xFF333333, 0xFFCCCCCC, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF1A1A1A,
            0xFF000000, 0xD2060606, 0xFF141414, 0xFF383838,
            0xFF2E2E2E, 0xFF8A8A8A, 0xFFFFFFFF,
            0xFF121212, 0xFFFFFFFF, 0xFF242424, 0xFF1A1A1A,
            0xFF1E1E1E, 0xFFFFFFFF, 0xFFD4D4D4, 0xFF8E8E8E,
            0xFF000000
    );

    public static final ThemePalette BLUE = new ThemePalette(
            "blue", "X10 Blue", 0xFF4BB4FF,
            0xFF071324, 0xFF112E57, 0xFF091B36, 0xFF030811,
            0x3B9DFF, 0.20f, 0x6EC8FF, 0.11f,
            0x2B48A8FF, 0x1B6EC8FF, 0x5874CAFF, 0x354BA6F5,
            0xD8163D6E, 0xCC09192E, 0xEE359CFF, 0xDD1252A3,
            0xCC68BEFF, 0xFFBBE7FF, 0x26429CE8, 0x664BB4FF,
            0xFFF2F8FF, 0xFFFFFFFF,
            0xFF2474CC, 0xFF0A2040, 0xFF4BB5FF, 0xFF0E458A,
            0xFF66B9F7, 0xFFFFFFFF, 0xFFFFFFFF,
            0xBB102C52, 0xBB08162B, 0x774A7DB0, 0xFF9ABAE0,
            0xFF2889EB, 0xFF114B96, 0xFF8CD6FF, 0x4445B2FF, 0xFFFFFFFF,
            0xFF1B4578, 0xFF081426,
            0x555DB2F5, 0x333E8BD0, 0xFF8CCBFF,
            0xFF9EC2E6, 0xFF6EC8FF, 0xFF8FB4D8,
            0xFF1E3E66, 0xFF2989D8, 0xFF7FD2FF, 0xFF8CE0FF, 0xFF165BA1,
            0xFF050F1E, 0xD2040B16, 0xFF0E2647, 0xFF2F69A8,
            0xFF1A4B85, 0xFF85ACD4, 0xFF8AC7FF,
            0xFF0A203B, 0xFF6EC8FF, 0xFF163254, 0xFF0E2442,
            0xFF13335C, 0xFF74CAFF, 0xFFD9E9FA, 0xFF84A9CF,
            0xFF040C18
    );

    public static final ThemePalette GREEN = new ThemePalette(
            "green", "Emerald", 0xFF3CE088,
            0xFF06160F, 0xFF0F3824, 0xFF082115, 0xFF020B07,
            0x2EE085, 0.18f, 0x66F5AA, 0.10f,
            0x2933D680, 0x1A62F0A6, 0x5564F0A8, 0x3237BF78,
            0xD8124D30, 0xCC072114, 0xEE2CD47E, 0xDD117843,
            0xCC5CE09A, 0xFFB8FFD8, 0x2632C978, 0x6645F096,
            0xFFF0FFF7, 0xFF04170D,
            0xFF1B8A51, 0xFF082B19, 0xFF47E693, 0xFF106338,
            0xFF5AE099, 0xFFFFFFFF, 0xFF04170D,
            0xBB0D3622, 0xBB061A10, 0x773E8A63, 0xFF8AC9A8,
            0xFF2AD67C, 0xFF137D46, 0xFF9EFFCC, 0x443CE088, 0xFF03140B,
            0xFF195738, 0xFF06170E,
            0x555CE09A, 0x33329E65, 0xFF8CF2BC,
            0xFF9AD9B8, 0xFF64F0A8, 0xFF83BFA0,
            0xFF1B4A32, 0xFF20AD64, 0xFF73F5B2, 0xFF8EFFC5, 0xFF126B3D,
            0xFF04120B, 0xD2030D08, 0xFF0C2E1D, 0xFF28754D,
            0xFF165937, 0xFF7CB898, 0xFF7DF0B4,
            0xFF0A2417, 0xFF64F0A8, 0xFF143D28, 0xFF0D2B1C,
            0xFF103D27, 0xFF6CF5AD, 0xFFD9F7E7, 0xFF7EB598,
            0xFF030D08
    );

    public static final ThemePalette PINK = new ThemePalette(
            "pink", "Sakura Pink", 0xFFFF6EB8,
            0xFF1C0915, 0xFF421531, 0xFF260C1C, 0xFF0C0309,
            0xFF5CA8, 0.19f, 0xFF9ED0, 0.11f,
            0x29FF59AD, 0x1AFF94CC, 0x56FF99CE, 0x32E04B96,
            0xD85C1C43, 0xCC260A1B, 0xEEFF66B5, 0xDDA31D62,
            0xCCFF82C3, 0xFFFFCCE7, 0x26F051A3, 0x66FF78BE,
            0xFFFFF2F9, 0xFFFFFFFF,
            0xFFB82E76, 0xFF380C23, 0xFFFF78BE, 0xFF8C1954,
            0xFFFF7EC1, 0xFFFFFFFF, 0xFFFFFFFF,
            0xBB3B112B, 0xBB1C0714, 0x77A64B7B, 0xFFD995B9,
            0xFFFF59AE, 0xFFAD1F68, 0xFFFFB5DB, 0x44FF6EB8, 0xFFFFFFFF,
            0xFF6B214A, 0xFF1A0712,
            0x55FF82C3, 0x33BD3E80, 0xFFFFADD7,
            0xFFE6A5C8, 0xFFFF91CA, 0xFFCC8CAF,
            0xFF571C3D, 0xFFD63689, 0xFFFF9CD0, 0xFFFFB0DA, 0xFF941B5A,
            0xFF14050E, 0xD20F040B, 0xFF331025, 0xFF8A2E60,
            0xFF661E46, 0xFFC282A4, 0xFFFF9ED0,
            0xFF290C1D, 0xFFFF91CA, 0xFF451732, 0xFF301023,
            0xFF451531, 0xFFFF94CC, 0xFFFCE3F1, 0xFFC486A7,
            0xFF0E030A
    );

    public static final ThemePalette RED = new ThemePalette(
            "red", "Crimson", 0xFFFF5252,
            0xFF1C0709, 0xFF471216, 0xFF290A0D, 0xFF0D0203,
            0xFF3B3B, 0.19f, 0xFF7A7A, 0.10f,
            0x29FF4040, 0x1AFF7A7A, 0x55FF8585, 0x32CC3333,
            0xD85E181D, 0xCC26080B, 0xEEFF4D4D, 0xDDA3151A,
            0xCCFF6B6B, 0xFFFFC2C2, 0x26E83C3C, 0x66FF5C5C,
            0xFFFFF2F2, 0xFFFFFFFF,
            0xFFB82529, 0xFF38090C, 0xFFFF5E5E, 0xFF8C1418,
            0xFFFF6666, 0xFFFFFFFF, 0xFFFFFFFF,
            0xBB3B0F13, 0xBB1C0608, 0x779E4448, 0xFFD99396,
            0xFFFF4545, 0xFFAB161A, 0xFFFFA8A8, 0x44FF5252, 0xFFFFFFFF,
            0xFF6B1C22, 0xFF1A0608,
            0x55FF6B6B, 0x33BA363B, 0xFFFF9999,
            0xFFE3A1A4, 0xFFFF7D7D, 0xFFC9878A,
            0xFF57171B, 0xFFD1282D, 0xFFFF8585, 0xFFFF9E9E, 0xFF941418,
            0xFF140406, 0xD20E0304, 0xFF330D11, 0xFF87272D,
            0xFF69181E, 0xFFBF7E82, 0xFFFF8C8C,
            0xFF29090C, 0xFFFF7D7D, 0xFF451317, 0xFF300D10,
            0xFF471216, 0xFFFF8080, 0xFFFCE3E4, 0xFFC28285,
            0xFF0E0304
    );

    public static final ThemePalette AMBER = new ThemePalette(
            "amber", "Amber Gold", 0xFFFFB74D,
            0xFF1A1206, 0xFF3D290C, 0xFF241807, 0xFF0B0702,
            0xFFA733, 0.18f, 0xFFD180, 0.10f,
            0x29FFA726, 0x1AFFCC70, 0x54FFCE75, 0x32CC8419,
            0xD8543810, 0xCC241705, 0xEEFFB03A, 0xDDA3660E,
            0xCCFFBE55, 0xFFFFE5B8, 0x26E89E2E, 0x66FFC15E,
            0xFFFFFBF2, 0xFF1A1002,
            0xFFB87918, 0xFF362205, 0xFFFFC15E, 0xFF8C5A0D,
            0xFFFFC059, 0xFFFFFFFF, 0xFF1A1002,
            0xBB362308, 0xBB1A1003, 0x779C7338, 0xFFD9BC8C,
            0xFFFFB33D, 0xFFAD6D0F, 0xFFFFDDA3, 0x44FFB74D, 0xFF1A1002,
            0xFF634212, 0xFF170F04,
            0x55FFBE55, 0x33B87D28, 0xFFFFD185,
            0xFFE0C394, 0xFFFFC76B, 0xFFC7AB7D,
            0xFF4F340D, 0xFFD1881D, 0xFFFFCE78, 0xFFFFDA99, 0xFF8F590B,
            0xFF120C03, 0xD20D0902, 0xFF2E1E08, 0xFF80571B,
            0xFF5E3F11, 0xFFBAA077, 0xFFFFCE78,
            0xFF241706, 0xFFFFC76B, 0xFF3D280C, 0xFF2B1C08,
            0xFF402A0C, 0xFFFFC970, 0xFFFAF0DF, 0xFFBFA47A,
            0xFF0C0802
    );

    public static final ThemePalette PURPLE = new ThemePalette(
            "purple", "Violet", 0xFFB388FF,
            0xFF120B21, 0xFF2D1952, 0xFF1A0F30, 0xFF080412,
            0x9566FF, 0.20f, 0xC19EFF, 0.11f,
            0x299C6BFF, 0x1AC29EFF, 0x56C7A6FF, 0x32814FE0,
            0xD83B216B, 0xCC180C2E, 0xEEAE82FF, 0xDD6230BA,
            0xCCB894FF, 0xFFE3D4FF, 0x268E5EF0, 0x66BA99FF,
            0xFFF8F5FF, 0xFFFFFFFF,
            0xFF6B3CC4, 0xFF211042, 0xFFB894FF, 0xFF4B2494,
            0xFFB894FF, 0xFFFFFFFF, 0xFFFFFFFF,
            0xBB251445, 0xBB110821, 0x777656B0, 0xFFB7A1E0,
            0xFFA578FF, 0xFF5E2FB5, 0xFFD8C2FF, 0x44B388FF, 0xFFFFFFFF,
            0xFF45277D, 0xFF100821,
            0x55B894FF, 0x337D52CC, 0xFFCEB5FF,
            0xFFC2AEDB, 0xFFC7A6FF, 0xFFA994CC,
            0xFF382066, 0xFF7B44E3, 0xFFC8A8FF, 0xFFD9C2FF, 0xFF50269E,
            0xFF0D071A, 0xD2090512, 0xFF221240, 0xFF5D38A3,
            0xFF42247A, 0xFFA38EC4, 0xFFC9ABFF,
            0xFF1B0E33, 0xFFC7A6FF, 0xFF2E1A54, 0xFF20113B,
            0xFF2E1A54, 0xFFC4A1FF, 0xFFEDE6FA, 0xFFA38EC4,
            0xFF090512
    );

    private static final ThemePalette[] ALL = {
            MONO, BLUE, GREEN, PINK, RED, AMBER, PURPLE
    };

    public static ThemePalette[] all() {
        return ALL.clone();
    }

    public static ThemePalette byId(String id) {
        if (id != null) {
            for (ThemePalette p : ALL) {
                if (p.id.equals(id)) return p;
            }
        }
        return MONO;
    }

    public static ThemePalette load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return byId(sp.getString(KEY_THEME_ID, MONO.id));
    }

    public static void save(Context ctx, String id) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_THEME_ID, byId(id).id)
                .apply();
    }

    public static boolean isWaveAnimEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_WAVE_ANIM, true);
    }

    public static void setWaveAnimEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_WAVE_ANIM, enabled)
                .apply();
    }
}
