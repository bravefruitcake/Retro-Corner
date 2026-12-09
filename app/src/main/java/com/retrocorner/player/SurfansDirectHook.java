package com.retrocorner.player;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Device-gated explicit AUDIO_OUTPUT_FLAG_DIRECT helper for Surfans F20 Pro / MA-905 (Android 12)
 * where AudioPolicyManager sends third-party wired PCM tracks to the 48 kHz mixer unless DIRECT
 * is explicitly requested on AudioTrack::set().
 */
final class SurfansDirectHook {
    private static final String[] EXCLUDED_DAP_VENDORS = {
            "fiio", "hiby", "ibasso", "shanling", "cayin", "astell", "hidizs", "tempotec"
    };

    private static volatile Boolean sDeviceEligible;
    private static volatile boolean sInstalled;

    private SurfansDirectHook() {}

    static boolean shouldUseExplicitDirectHook(
            String manufacturer, String brand, String model, String product,
            int sdkInt, String bsDacProp, boolean hasWiredDirectFocusProp) {
        if (sdkInt < 29 || sdkInt >= 34) {
            return false;
        }
        String mf = safeLower(manufacturer);
        String br = safeLower(brand);
        String md = safeLower(model);
        String pr = safeLower(product);
        String mdNorm = md.replaceAll("[\\s_-]+", "");
        String prNorm = pr.replaceAll("[\\s_-]+", "");

        // Dedicated Direct-PCM DAPs (F35Pro, FiiO, HiBy, etc.) route natively without hooking.
        if (mdNorm.contains("f35pro") || prNorm.contains("f35pro")) {
            return false;
        }
        if (bsDacProp != null && !bsDacProp.trim().isEmpty()) {
            return false;
        }
        for (String vendor : EXCLUDED_DAP_VENDORS) {
            if (mf.contains(vendor) || br.contains(vendor) || md.contains(vendor)) {
                return false;
            }
        }

        if ("surfansf20pro".equals(md.trim()) || "surfansf20pro".equals(pr.trim())) {
            return true;
        }
        if (md.contains("ma-905") || md.contains("ma905") || pr.contains("ma-905") || pr.contains("ma905")) {
            return true;
        }
        return hasWiredDirectFocusProp;
    }

    static boolean isSupportedWiredDirectFormat(int sampleRate, int nativeFmt) {
        if (nativeFmt != NativeFlacDecoder.FMT_PCM_16 && nativeFmt != NativeFlacDecoder.FMT_PCM_32) {
            return false;
        }
        switch (sampleRate) {
            case 8000:
            case 11025:
            case 12000:
            case 16000:
            case 22050:
            case 24000:
            case 32000:
            case 44100:
            case 48000:
            case 64000:
            case 88200:
            case 96000:
            case 128000:
            case 176400:
            case 192000:
            case 256000:
            case 352800:
            case 384000:
                return true;
            default:
                return false;
        }
    }

    static boolean isDeviceEligible() {
        Boolean cached = sDeviceEligible;
        if (cached != null) return cached;
        String bsDac = readSystemProperty("ro.sys.bs.dac");
        boolean hasFocusUid = !readSystemProperty("sys.audio.wired_direct_focus_uid").isEmpty();
        boolean eligible = shouldUseExplicitDirectHook(
                Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.PRODUCT,
                Build.VERSION.SDK_INT, bsDac, hasFocusUid);
        sDeviceEligible = eligible;
        return eligible;
    }

    static boolean isWiredOutputConnected(AudioManager am) {
        if (am == null) return false;
        try {
            AudioDeviceInfo[] devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            if (devs == null) return false;
            for (AudioDeviceInfo d : devs) {
                int t = d.getType();
                if (t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || t == AudioDeviceInfo.TYPE_LINE_ANALOG) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    static synchronized boolean ensureInstalled() {
        if (sInstalled) return true;
        if (!NativeFlacDecoder.isAvailable()) return false;
        try {
            sInstalled = nativeInstallDirectHook();
            return sInstalled;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void setForceDirectForCurrentThread(boolean enable) {
        if (!NativeFlacDecoder.isAvailable()) return;
        try {
            nativeSetForceDirectForCurrentThread(enable);
        } catch (Throwable ignored) {}
    }

    static boolean consumeHookAppliedFlag() {
        if (!NativeFlacDecoder.isAvailable()) return false;
        try {
            return nativeConsumeHookAppliedFlag();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String safeLower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.US);
    }

    private static String readSystemProperty(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method m = sp.getMethod("get", String.class);
            Object val = m.invoke(null, key);
            if (val instanceof String) return ((String) val).trim();
        } catch (Throwable ignored) {}
        return "";
    }

    private static native boolean nativeInstallDirectHook();
    private static native void nativeSetForceDirectForCurrentThread(boolean enable);
    private static native boolean nativeConsumeHookAppliedFlag();
}
