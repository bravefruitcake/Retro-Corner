package com.retrocorner.player;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class MusicLibraryTest {

    private static Track makeTrack(String path, String title, String artist, String album, int disc, int trackNum) {
        Track t = new Track();
        t.path = path;
        t.title = title;
        t.artist = artist;
        t.album = album;
        t.discNumber = disc;
        t.trackNumber = trackNum;
        return t;
    }

    @Test
    public void extractVolumeRootFromAppDir_extractsInternalAndSdCardRoots() {
        assertEquals(
                "/storage/emulated/0",
                MusicLibrary.extractVolumeRootFromAppDir("/storage/emulated/0/Android/data/com.retrocorner.player/files"));
        assertEquals(
                "/storage/EF9C-FACB",
                MusicLibrary.extractVolumeRootFromAppDir("/storage/EF9C-FACB/Android/data/com.retrocorner.player/files"));
    }

    @Test
    public void extractVolumeRootFromAppDir_returnsNullForInvalidPaths() {
        assertNull(MusicLibrary.extractVolumeRootFromAppDir(null));
        assertNull(MusicLibrary.extractVolumeRootFromAppDir(""));
        assertNull(MusicLibrary.extractVolumeRootFromAppDir("/storage/EF9C-FACB/Music"));
        assertNull(MusicLibrary.extractVolumeRootFromAppDir("/Android/data/com.retrocorner.player/files"));
    }

    @Test
    public void buildSnapshot_groupsArtistsCaseInsensitivelyAndPutsUnknownLast() {
        Track t1 = makeTrack("/music/a/2.flac", "Beta", "daft punk", "Discovery", 1, 2);
        t1.folderArtPath = "/music/a/cover.jpg";
        Track t2 = makeTrack("/music/a/1.flac", "Alpha", "Daft Punk", "Discovery", 1, 1);
        Track t3 = makeTrack("/music/b/1.flac", "Gamma", "Daft Punk", "Homework", 1, 1);
        Track t4 = makeTrack("/music/c/1.flac", "Mystery", "", "Singles", 1, 1);
        Track t5 = makeTrack("/music/d/1.flac", "Air", "Air", "Moon Safari", 1, 1);

        MusicLibrary.Snapshot snap = MusicLibrary.buildSnapshot(Arrays.asList(t1, t2, t3, t4, t5));
        List<Track.Artist> artists = snap.artists;
        assertEquals(3, artists.size());

        assertEquals("Air", artists.get(0).name);
        assertEquals(1, artists.get(0).albumCount);
        assertEquals(1, artists.get(0).tracks.size());

        assertEquals("Daft Punk", artists.get(1).name);
        assertEquals(2, artists.get(1).albumCount);
        assertEquals(3, artists.get(1).tracks.size());
        assertEquals("/music/a/cover.jpg", artists.get(1).folderArtPath);
        assertEquals("Alpha", artists.get(1).tracks.get(0).title);
        assertEquals("Beta", artists.get(1).tracks.get(1).title);
        assertEquals("Gamma", artists.get(1).tracks.get(2).title);

        assertEquals("Unknown Artist", artists.get(2).name);
        assertEquals(1, artists.get(2).tracks.size());
    }
}
