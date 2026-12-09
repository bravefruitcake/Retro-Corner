package com.retrocorner.player;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ThemePaletteTest {

    @Test
    public void allPalettesHaveUniqueIdsAndNames() {
        ThemePalette[] all = ThemePalette.all();
        assertEquals(7, all.length);

        Set<String> ids = new HashSet<String>();
        for (ThemePalette p : all) {
            assertNotNull(p.id);
            assertFalse(p.id.isEmpty());
            assertNotNull(p.name);
            assertFalse(p.name.isEmpty());
            assertTrue("Duplicate id: " + p.id, ids.add(p.id));
            assertSame(p, ThemePalette.byId(p.id));
        }
    }

    @Test
    public void byIdFallsBackToMono() {
        assertSame(ThemePalette.MONO, ThemePalette.byId(null));
        assertSame(ThemePalette.MONO, ThemePalette.byId(""));
        assertSame(ThemePalette.MONO, ThemePalette.byId("nonexistent"));
    }
}
