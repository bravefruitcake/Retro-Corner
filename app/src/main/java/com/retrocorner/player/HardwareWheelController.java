package com.retrocorner.player;

import android.view.KeyEvent;

/**
 * Pure state machine for hardware clickwheel navigation and iPod-style scroll acceleration.
 */
public final class HardwareWheelController {
    public static final long POST_SELECT_DEBOUNCE_MS = 90L;
    public static final long SELECT_LONG_PRESS_MS = 400L;
    public static final long ACCEL_RESET_GAP_MS = 280L;
    public static final long FAST_TICK_THRESHOLD_MS = 145L;
    public static final int MIN_ACCEL_LIST_SIZE = 21;

    private boolean mSelectHeld = false;
    private boolean mSelectLongPressPending = false;
    private boolean mSelectLongPressTriggered = false;
    private long mIgnoreScrollUntilMs = 0L;
    private int mLastDir = 0;
    private long mLastScrollMs = 0L;
    private int mMomentum = 0;

    public static boolean isScrollDownKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_VOLUME_UP;
    }

    public static boolean isScrollUpKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_VOLUME_DOWN;
    }

    public static boolean isSelectKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_CAMERA
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER;
    }

    public void onSelectDown(long nowMs) {
        onSelectDown(nowMs, false);
    }

    public void onSelectDown(long nowMs, boolean trackLongPress) {
        mSelectHeld = true;
        mSelectLongPressPending = trackLongPress;
        mSelectLongPressTriggered = false;
        resetScrollMomentum();
    }

    public boolean onSelectLongPressTimeout() {
        if (!mSelectHeld || !mSelectLongPressPending || mSelectLongPressTriggered) {
            return false;
        }
        mSelectLongPressPending = false;
        mSelectLongPressTriggered = true;
        return true;
    }

    public boolean onSelectUpShouldClick(long nowMs, boolean canceled) {
        boolean shouldClick = !canceled && mSelectLongPressPending && !mSelectLongPressTriggered;
        mSelectLongPressPending = false;
        mSelectLongPressTriggered = false;
        onSelectUp(nowMs);
        return shouldClick;
    }

    public void cancelSelectPress() {
        mSelectHeld = false;
        mSelectLongPressPending = false;
        mSelectLongPressTriggered = false;
    }

    public void onSelectUp(long nowMs) {
        mSelectHeld = false;
        mSelectLongPressPending = false;
        mSelectLongPressTriggered = false;
        mIgnoreScrollUntilMs = nowMs + POST_SELECT_DEBOUNCE_MS;
    }

    public boolean shouldIgnoreScroll(long nowMs) {
        return mSelectHeld || nowMs < mIgnoreScrollUntilMs;
    }

    public void resetScrollMomentum() {
        mLastDir = 0;
        mLastScrollMs = 0L;
        mMomentum = 0;
    }

    public int computeScrollStep(int dir, long nowMs, boolean allowAcceleration, int listSize) {
        if (dir == 0) return 0;
        if (!allowAcceleration || listSize < MIN_ACCEL_LIST_SIZE) {
            resetScrollMomentum();
            return 1;
        }
        long dt = (mLastScrollMs > 0L) ? (nowMs - mLastScrollMs) : Long.MAX_VALUE;
        if (dir != mLastDir || dt < 0L || dt > ACCEL_RESET_GAP_MS) {
            mLastDir = dir;
            mLastScrollMs = nowMs;
            mMomentum = 1;
            return 1;
        }
        int gain = (dt <= FAST_TICK_THRESHOLD_MS) ? 2 : 1;
        mMomentum = Math.min(40, mMomentum + gain);
        mLastScrollMs = nowMs;

        int rawStep;
        if (mMomentum <= 5) rawStep = 1;
        else if (mMomentum <= 8) rawStep = 2;
        else if (mMomentum <= 11) rawStep = 3;
        else if (mMomentum <= 14) rawStep = 5;
        else if (mMomentum <= 18) rawStep = 8;
        else if (mMomentum <= 23) rawStep = 14;
        else if (mMomentum <= 29) rawStep = 22;
        else rawStep = 35;

        int maxStep = Math.max(4, Math.min(40, listSize / 15));
        return Math.min(rawStep, maxStep);
    }

    public static int stepIndex(int currentIndex, int dir, int step, int listStart, int totalCount) {
        if (totalCount <= 0) return 0;
        if (currentIndex < 0) currentIndex = 0;
        if (currentIndex >= totalCount) currentIndex = totalCount - 1;
        int s = Math.max(1, step);
        if (dir > 0) {
            if (currentIndex < listStart) {
                return Math.min(totalCount - 1, currentIndex + 1);
            }
            return Math.min(totalCount - 1, currentIndex + s);
        }
        if (dir < 0) {
            if (currentIndex <= listStart) {
                return Math.max(0, currentIndex - 1);
            }
            int next = currentIndex - s;
            if (s > 1 && next < listStart) {
                return listStart;
            }
            return Math.max(0, next);
        }
        return currentIndex;
    }

    public static String extractFastScrollLetter(String label) {
        if (label == null) return "#";
        String trimmed = label.trim();
        if (trimmed.isEmpty()) return "#";
        char c = Character.toUpperCase(trimmed.charAt(0));
        return Character.isLetter(c) ? String.valueOf(c) : "#";
    }
}
