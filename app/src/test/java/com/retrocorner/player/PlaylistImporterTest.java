package com.retrocorner.player;

import org.junit.Test;

import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlaylistImporterTest {

    private static Track makeTrack(String path, String title, String artist, String album) {
        Track t = new Track();
        t.path = path;
        t.title = title;
        t.artist = artist;
        t.album = album;
        return t;
    }

    private static List<Track> sampleLibrary() {
        return Arrays.asList(
                makeTrack("/storage/emulated/0/Music/Daft Punk/Discovery/01 One More Time.flac",
                        "One More Time", "Daft Punk", "Discovery"),
                makeTrack("/storage/emulated/0/Music/Daft Punk/Homework/01 Intro.flac",
                        "Daftendirekt", "Daft Punk", "Homework"),
                makeTrack("/storage/emulated/0/Music/Air/Moon Safari/01 Intro.flac",
                        "La Femme d'Argent", "Air", "Moon Safari"),
                makeTrack("/storage/emulated/0/Music/Boards of Canada/Geogaddi/02 Ready Lets Go+1.flac",
                        "Ready Lets Go", "Boards of Canada", "Geogaddi")
        );
    }

    @Test
    public void m3u8_matchesHardcodedWindowsUnixUriAndRelativePaths() {
        String m3u = "\uFEFF#EXTM3U\n"
                + "#PLAYLIST:Road Trip\n"
                + "#EXTINF:320,Daft Punk - One More Time\n"
                + "C:\\Users\\Mitch\\Music\\Daft Punk\\Discovery\\01 One More Time.flac\n"
                + "file:///Users/mitch/Music/Boards%20of%20Canada/Geogaddi/02%20Ready%20Lets%20Go+1.mp3\n"
                + "..\\Air\\Moon Safari\\01 Intro.flac\n"
                + "https://example.com/stream.mp3\n"
                + "D:\\Missing\\09 Ghost Track.flac\n";

        PlaylistImporter.ImportResult res = PlaylistImporter.importPlaylist(m3u, "ignored.m3u8", sampleLibrary());
        assertEquals("Road Trip", res.playlistName);
        assertEquals(5, res.totalEntries);
        assertEquals(3, res.matchedTracks.size());
        assertEquals(2, res.notFoundCount);
        assertEquals("One More Time", res.matchedTracks.get(0).title);
        assertEquals("Ready Lets Go", res.matchedTracks.get(1).title);
        assertEquals("La Femme d'Argent", res.matchedTracks.get(2).title);
        assertEquals("2 tracks not found", PlaylistImporter.formatNotFoundMessage(res.notFoundCount));
    }

    @Test
    public void pls_parsesOutOfOrderEntriesAndIgnoresMissing() {
        String pls = "[playlist]\n"
                + "PlaylistName=Synth Classics\n"
                + "File2=/Volumes/SD/Music/Daft Punk/Homework/01 Intro.flac\n"
                + "Title2=Daftendirekt\n"
                + "File1=C:\\Music\\Nope.mp3\n"
                + "Title1=Nope\n"
                + "NumberOfEntries=2\n";

        PlaylistImporter.ImportResult res = PlaylistImporter.importPlaylist(pls, "mix.pls", sampleLibrary());
        assertEquals("Synth Classics", res.playlistName);
        assertEquals(2, res.totalEntries);
        assertEquals(1, res.matchedTracks.size());
        assertEquals(1, res.notFoundCount);
        assertEquals("Daftendirekt", res.matchedTracks.get(0).title);
        assertEquals("1 track not found", PlaylistImporter.formatNotFoundMessage(res.notFoundCount));
    }

    @Test
    public void xspf_wpl_asx_jspf_formatsAreSupported() {
        String xspf = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<playlist version=\"1\" xmlns=\"http://xspf.org/ns/0/\">\n"
                + "  <title>XSPF Mix</title>\n"
                + "  <trackList>\n"
                + "    <track><location>file:///C:/Music/Air/Moon%20Safari/01%20Intro.flac</location></track>\n"
                + "    <track><title>One More Time</title><creator>Daft Punk</creator></track>\n"
                + "    <track><location>/none/missing.mp3</location></track>\n"
                + "  </trackList>\n"
                + "</playlist>";
        PlaylistImporter.ImportResult xRes = PlaylistImporter.importPlaylist(xspf, "a.xspf", sampleLibrary());
        assertEquals("XSPF Mix", xRes.playlistName);
        assertEquals(2, xRes.matchedTracks.size());
        assertEquals("La Femme d'Argent", xRes.matchedTracks.get(0).title);
        assertEquals("One More Time", xRes.matchedTracks.get(1).title);
        assertEquals(1, xRes.notFoundCount);

        String wpl = "<smil><head><title>WinList</title></head><body><seq>"
                + "<media src=\"D:\\Audio\\Boards of Canada\\Geogaddi\\02 Ready Lets Go+1.flac\"/>"
                + "<media src=\"D:\\Audio\\Missing &amp; Gone.mp3\"/>"
                + "</seq></body></smil>";
        PlaylistImporter.ImportResult wRes = PlaylistImporter.importPlaylist(wpl, "win.wpl", sampleLibrary());
        assertEquals("WinList", wRes.playlistName);
        assertEquals(1, wRes.matchedTracks.size());
        assertEquals(1, wRes.notFoundCount);

        String asx = "<asx version=\"3.0\"><title>ASX Mix</title>"
                + "<entry><ref href=\"C:\\Music\\Daft Punk\\Homework\\01 Intro.flac\"/></entry>"
                + "</asx>";
        PlaylistImporter.ImportResult aRes = PlaylistImporter.importPlaylist(asx, "list.asx", sampleLibrary());
        assertEquals("ASX Mix", aRes.playlistName);
        assertEquals(1, aRes.matchedTracks.size());
        assertEquals("Daftendirekt", aRes.matchedTracks.get(0).title);

        String jspf = "{ \"playlist\": { \"title\": \"JSON Mix\", \"track\": ["
                + "{ \"location\": [\"/other/01 One More Time.flac\"] },"
                + "{ \"title\": \"Missing Song\", \"creator\": \"Nobody\" }"
                + "] } }";
        PlaylistImporter.ImportResult jRes = PlaylistImporter.importPlaylist(jspf, "mix.jspf", sampleLibrary());
        assertEquals("JSON Mix", jRes.playlistName);
        assertEquals(1, jRes.matchedTracks.size());
        assertEquals(1, jRes.notFoundCount);
    }

    @Test
    public void txtAndUtf16ItunesTsvImportCorrectly() {
        String txt = "# My plain text list\n"
                + "C:\\Rips\\01 One More Time.flac\n"
                + "Air - La Femme d'Argent\n"
                + "Unknown Band - Does Not Exist\n";
        PlaylistImporter.ImportResult tRes = PlaylistImporter.importPlaylist(txt, "Favorites.txt", sampleLibrary());
        assertEquals("Favorites", tRes.playlistName);
        assertEquals(3, tRes.totalEntries);
        assertEquals(2, tRes.matchedTracks.size());
        assertEquals(1, tRes.notFoundCount);

        String tsv = "Name\tArtist\tAlbum\tLocation\n"
                + "La Femme d'Argent\tAir\tMoon Safari\t\n"
                + "Nonexistent\tNoOne\tNone\t/bad/path.mp3\n";
        byte[] tsvBytes = tsv.getBytes(Charset.forName("UTF-16LE"));
        byte[] full = new byte[2 + tsvBytes.length];
        full[0] = (byte) 0xFF;
        full[1] = (byte) 0xFE;
        System.arraycopy(tsvBytes, 0, full, 2, tsvBytes.length);

        String decoded = PlaylistImporter.decodeBytes(full, "iTunes.txt");
        PlaylistImporter.ImportResult tsvRes = PlaylistImporter.importPlaylist(decoded, "iTunes.txt", sampleLibrary());
        assertEquals(2, tsvRes.totalEntries);
        assertEquals(1, tsvRes.matchedTracks.size());
        assertEquals(1, tsvRes.notFoundCount);
        assertEquals("La Femme d'Argent", tsvRes.matchedTracks.get(0).title);
    }

    @Test
    public void isPlaylistFileName_detectsSupportedExtensions() {
        assertTrue(PlaylistImporter.isPlaylistFileName("chill.m3u"));
        assertTrue(PlaylistImporter.isPlaylistFileName("chill.M3U8"));
        assertTrue(PlaylistImporter.isPlaylistFileName("mix.pls"));
        assertTrue(PlaylistImporter.isPlaylistFileName("mix.xspf"));
        assertTrue(PlaylistImporter.isPlaylistFileName("mix.wpl"));
        assertTrue(PlaylistImporter.isPlaylistFileName("mix.zpl"));
        assertTrue(PlaylistImporter.isPlaylistFileName("mix.asx"));
        assertTrue(PlaylistImporter.isPlaylistFileName("mix.jspf"));
        assertTrue(PlaylistImporter.isPlaylistFileName("mix.txt"));
        assertFalse(PlaylistImporter.isPlaylistFileName("song.flac"));
    }
}
