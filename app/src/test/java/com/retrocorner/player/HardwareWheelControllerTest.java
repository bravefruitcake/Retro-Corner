package com.retrocorner.player;

import android.view.KeyEvent;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HardwareWheelControllerTest {

    @Test
    public void keyCodeClassification_matchesF20ProPlusRotaryAndCamera() {
        assertTrue(HardwareWheelController.isScrollDownKey(KeyEvent.KEYCODE_VOLUME_UP));
        assertFalse(HardwareWheelController.isScrollDownKey(KeyEvent.KEYCODE_VOLUME_DOWN));

        assertTrue(HardwareWheelController.isScrollUpKey(KeyEvent.KEYCODE_VOLUME_DOWN));
        assertFalse(HardwareWheelController.isScrollUpKey(KeyEvent.KEYCODE_VOLUME_UP));

        assertTrue(HardwareWheelController.isSelectKey(KeyEvent.KEYCODE_CAMERA));
        assertTrue(HardwareWheelController.isSelectKey(KeyEvent.KEYCODE_DPAD_CENTER));
        assertTrue(HardwareWheelController.isSelectKey(KeyEvent.KEYCODE_ENTER));
        assertFalse(HardwareWheelController.isSelectKey(KeyEvent.KEYCODE_VOLUME_UP));
    }

    @Test
    public void computeScrollStep_acceleratesOnFastSpinAndResetsOnPauseOrReverse() {
        HardwareWheelController wheel = new HardwareWheelController();
        long t = 1000L;

        // Slow ticks (400ms > 280ms reset gap) stay at 1
        assertEquals(1, wheel.computeScrollStep(1, t, true, 1000));
        t += 400L;
        assertEquals(1, wheel.computeScrollStep(1, t, true, 1000));
        t += 400L;
        assertEquals(1, wheel.computeScrollStep(1, t, true, 1000));

        // Fast spin (115ms ticks) ramps momentum cleanly: 1->3->5->7->9->11->13->15...
        int[] expected = {1, 1, 2, 3, 3, 5, 8, 8, 14, 14, 14, 22, 22, 22, 35};
        for (int i = 0; i < expected.length; i++) {
            t += 115L;
            int step = wheel.computeScrollStep(1, t, true, 1000);
            assertEquals("Fast spin step mismatch at tick " + i, expected[i], step);
        }

        // Direction reversal drops straight back to 1
        t += 115L;
        assertEquals(1, wheel.computeScrollStep(-1, t, true, 1000));

        // Fast again to ramp up, then pause (> 280ms) resets to 1
        for (int i = 0; i < 6; i++) {
            t += 115L;
            wheel.computeScrollStep(-1, t, true, 1000);
        }
        assertTrue(wheel.computeScrollStep(-1, t + 115L, true, 1000) > 1);
        assertEquals(1, wheel.computeScrollStep(-1, t + 500L, true, 1000));
    }

    @Test
    public void computeScrollStep_staysSingleStepOnSmallListsAndWhenDisabled() {
        HardwareWheelController wheel = new HardwareWheelController();
        long t = 1000L;
        for (int i = 0; i < 12; i++) {
            assertEquals(1, wheel.computeScrollStep(1, t, true, 20));
            t += 100L;
        }
        for (int i = 0; i < 12; i++) {
            assertEquals(1, wheel.computeScrollStep(1, t, false, 1000));
            t += 100L;
        }
    }

    @Test
    public void selectDebounce_suppressesMechanicalWobbleDuringAndAfterClick() {
        HardwareWheelController wheel = new HardwareWheelController();
        assertFalse(wheel.shouldIgnoreScroll(1000L));

        wheel.onSelectDown(1000L);
        assertTrue(wheel.shouldIgnoreScroll(1020L));

        wheel.onSelectUp(1120L);
        assertTrue(wheel.shouldIgnoreScroll(1135L)); // +15ms wobble
        assertTrue(wheel.shouldIgnoreScroll(1175L)); // +55ms wobble
        assertFalse(wheel.shouldIgnoreScroll(1210L)); // +90ms settled
    }

    @Test
    public void stepIndex_clampsFastUpwardJumpAtListStartAndAllowsSingleStepIntoHeader() {
        // Fast upward jump from item 6 (global 10) stops at listStart (4)
        assertEquals(4, HardwareWheelController.stepIndex(10, -1, 8, 4, 50));
        // Single-step upward from item 0 (global 4) enters header controls cleanly
        assertEquals(3, HardwareWheelController.stepIndex(4, -1, 1, 4, 50));
        assertEquals(2, HardwareWheelController.stepIndex(3, -1, 1, 4, 50));
        assertEquals(1, HardwareWheelController.stepIndex(2, -1, 1, 4, 50));
        assertEquals(0, HardwareWheelController.stepIndex(1, -1, 1, 4, 50));
        assertEquals(0, HardwareWheelController.stepIndex(0, -1, 1, 4, 50));

        // Header always single-steps downward even if large step passed
        assertEquals(1, HardwareWheelController.stepIndex(0, 1, 5, 4, 50));
        // Clamps at end
        assertEquals(49, HardwareWheelController.stepIndex(46, 1, 14, 4, 50));
    }

    @Test
    public void extractFastScrollLetter_handlesLettersNumbersAndEmpty() {
        assertEquals("A", HardwareWheelController.extractFastScrollLetter("Another Dream"));
        assertEquals("Z", HardwareWheelController.extractFastScrollLetter("  zelda"));
        assertEquals("#", HardwareWheelController.extractFastScrollLetter("01 - Opening"));
        assertEquals("#", HardwareWheelController.extractFastScrollLetter("   "));
        assertEquals("#", HardwareWheelController.extractFastScrollLetter(null));
    }

    @Test
    public void selectLongPress_handlesShortClickLongPressAndCancel() {
        HardwareWheelController wheel = new HardwareWheelController();

        // Short press on long-press target triggers click on release and enables wobble debounce
        wheel.onSelectDown(1000L, true);
        assertTrue(wheel.shouldIgnoreScroll(1050L));
        assertTrue(wheel.onSelectUpShouldClick(1120L, false));
        assertTrue(wheel.shouldIgnoreScroll(1140L));
        assertFalse(wheel.shouldIgnoreScroll(1215L));

        // Long press timeout fires once and suppresses click on release
        wheel.onSelectDown(2000L, true);
        assertTrue(wheel.onSelectLongPressTimeout());
        assertFalse(wheel.onSelectLongPressTimeout());
        assertFalse(wheel.onSelectUpShouldClick(2650L, false));

        // Canceled press suppresses click
        wheel.onSelectDown(3000L, true);
        assertFalse(wheel.onSelectUpShouldClick(3100L, true));

        // Non-long-press target does not fire timeout or delayed release click
        wheel.onSelectDown(4000L, false);
        assertFalse(wheel.onSelectLongPressTimeout());
        assertFalse(wheel.onSelectUpShouldClick(4100L, false));
    }
}
