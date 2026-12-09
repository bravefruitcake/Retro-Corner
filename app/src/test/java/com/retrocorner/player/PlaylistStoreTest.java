package com.retrocorner.player;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PlaylistStoreTest {

    private static Track makeTrack(String path, String title) {
        Track t = new Track();
        t.path = path;
        t.title = title;
        return t;
    }

    @Test
    public void crudAndBinaryRoundTripWorkCorrectly() throws Exception {
        List<Playlist> list = new ArrayList<Playlist>();
        assertNull(PlaylistStore.createPlaylist(list, "   ", null));

        Playlist p1 = PlaylistStore.createPlaylist(list, "  Night Drive ", Arrays.asList("/music/a.flac"));
        assertNotNull(p1);
        assertEquals("Night Drive", p1.name);
        assertEquals(1, list.size());

        assertFalse(PlaylistStore.addTrack(p1, "/music/a.flac"));
        assertTrue(PlaylistStore.addTrack(p1, "/music/b.flac"));
        assertEquals(2, p1.trackPaths.size());

        Playlist p2 = PlaylistStore.createPlaylist(list, "Chill", Collections.<String>emptyList());
        assertTrue(PlaylistStore.renamePlaylist(p2, "Late Night"));
        assertEquals("Late Night", p2.name);

        File tmp = File.createTempFile("playlists_test", ".bin");
        tmp.deleteOnExit();
        PlaylistStore.saveToFile(tmp, list);

        List<Playlist> loaded = PlaylistStore.loadFromFile(tmp);
        assertEquals(2, loaded.size());
        assertEquals("Night Drive", loaded.get(0).name);
        assertEquals(Arrays.asList("/music/a.flac", "/music/b.flac"), loaded.get(0).trackPaths);
        assertEquals("Late Night", loaded.get(1).name);

        assertTrue(PlaylistStore.removeTrackAt(loaded.get(0), 0));
        assertEquals(Collections.singletonList("/music/b.flac"), loaded.get(0).trackPaths);
        assertTrue(PlaylistStore.deletePlaylist(loaded, loaded.get(1).id));
        assertEquals(1, loaded.size());
    }

    @Test
    public void resolveTracksFiltersMissingLibraryPaths() {
        Playlist pl = new Playlist("1", "Mix", Arrays.asList("/a.flac", "/missing.flac", "/b.mp3"), 1L, 1L);
        Map<String, Track> index = PlaylistStore.indexTracksByPath(Arrays.asList(
                makeTrack("/a.flac", "A"),
                makeTrack("/b.mp3", "B")
        ));
        List<Track> resolved = PlaylistStore.resolveTracks(pl, index);
        assertEquals(2, resolved.size());
        assertEquals("A", resolved.get(0).title);
        assertEquals("B", resolved.get(1).title);
    }

    @Test
    public void repeatedAtomicSavesLeaveNoStrayTmpFilesAndPreserveLatestData() throws Exception {
        File dir = File.createTempFile("pl_atomic_dir", "");
        assertTrue(dir.delete());
        assertTrue(dir.mkdirs());
        File target = new File(dir, "playlists_v1.bin");
        File tmp = new File(target.getAbsolutePath() + ".tmp");

        List<Playlist> list = new ArrayList<Playlist>();
        Playlist p1 = PlaylistStore.createPlaylist(list, "First", Arrays.asList("/a.flac"));
        PlaylistStore.saveToFile(target, list);
        assertTrue(target.exists());
        assertFalse(tmp.exists());

        PlaylistStore.renamePlaylist(p1, "Updated");
        PlaylistStore.addTrack(p1, "/b.flac");
        PlaylistStore.saveToFile(target, list);
        assertTrue(target.exists());
        assertFalse(tmp.exists());

        List<Playlist> loaded = PlaylistStore.loadFromFile(target);
        assertEquals(1, loaded.size());
        assertEquals("Updated", loaded.get(0).name);
        assertEquals(Arrays.asList("/a.flac", "/b.flac"), loaded.get(0).trackPaths);

        target.delete();
        dir.delete();
    }
}
