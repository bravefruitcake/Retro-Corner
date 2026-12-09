package com.retrocorner.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TrackTest {

    @Test
    public void formatTime_formatsMinutesAndHours() {
        assertEquals("00:00", Track.formatTime(0));
        assertEquals("00:00", Track.formatTime(-500));
        assertEquals("03:22", Track.formatTime(202_000));
        assertEquals("1:02:05", Track.formatTime(3_725_000));
    }

    @Test
    public void getFormatLabel_handlesFlacAndOtherFormats() {
        Track flac = new Track();
        flac.path = "/sdcard/Music/test.flac";
        flac.isFlac = true;
        flac.bitsPerSample = 24;
        flac.sampleRate = 192000;
        assertEquals("24-bit \u00B7 192 kHz FLAC", flac.getFormatLabel());

        Track cdFlac = new Track();
        cdFlac.path = "/sdcard/Music/cd.flac";
        cdFlac.isFlac = true;
        cdFlac.bitsPerSample = 16;
        cdFlac.sampleRate = 44100;
        assertEquals("16-bit \u00B7 44.1 kHz FLAC", cdFlac.getFormatLabel());

        Track opus = new Track();
        opus.path = "/sdcard/Music/song.opus";
        opus.isFlac = false;
        assertEquals("OPUS", opus.getFormatLabel());

        Track wav = new Track();
        wav.path = "/sdcard/Music/master.wav";
        wav.bitsPerSample = 24;
        wav.sampleRate = 96000;
        assertEquals("24-bit \u00B7 96 kHz WAV", wav.getFormatLabel());

        Track aiff = new Track();
        aiff.path = "/sdcard/Music/master.aiff";
        aiff.bitsPerSample = 16;
        aiff.sampleRate = 44100;
        assertEquals("16-bit \u00B7 44.1 kHz AIFF", aiff.getFormatLabel());

        Track alac = new Track();
        alac.path = "/sdcard/Music/lossless.m4a";
        alac.codecLabel = "ALAC";
        alac.bitsPerSample = 24;
        alac.sampleRate = 48000;
        assertEquals("24-bit \u00B7 48 kHz ALAC", alac.getFormatLabel());

        Track dsf = new Track();
        dsf.path = "/sdcard/Music/sacd.dsf";
        dsf.dsdRate = 64;
        dsf.sampleRate = 2822400;
        assertEquals("DSD64 \u00B7 2.8 MHz DSF", dsf.getFormatLabel());

        Track dff = new Track();
        dff.path = "/sdcard/Music/sacd.dff";
        dff.dsdRate = 128;
        dff.sampleRate = 5644800;
        assertEquals("DSD128 \u00B7 5.6 MHz DFF", dff.getFormatLabel());
    }

    @Test
    public void getSubtitle_formatsArtistAndAlbum() {
        Track both = new Track();
        both.artist = "Apashe";
        both.album = "Renaissance";
        assertEquals("Apashe - Renaissance", both.getSubtitle());

        Track albumOnly = new Track();
        albumOnly.artist = "Unknown Artist";
        albumOnly.album = "Singles";
        assertEquals("Singles", albumOnly.getSubtitle());

        Track empty = new Track();
        assertEquals("", empty.getSubtitle());
    }
}
