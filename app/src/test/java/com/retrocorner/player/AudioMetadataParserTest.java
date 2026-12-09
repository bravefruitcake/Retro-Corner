package com.retrocorner.player;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AudioMetadataParserTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void parseWav_readsSpecsInfoAndEmbeddedId3ReplayGain() throws Exception {
        ByteArrayOutputStream id3 = buildId3v2(false,
                id3TextFrame("TALB", "Wave Album"),
                id3TxxxFrame("REPLAYGAIN_TRACK_GAIN", "-6.00 dB"));

        ByteArrayOutputStream info = new ByteArrayOutputStream();
        writeAscii(info, "INFO");
        writeRiffChunk(info, "INAM", "Wave Title\0".getBytes(StandardCharsets.UTF_8));
        writeRiffChunk(info, "IART", "Wave Artist\0".getBytes(StandardCharsets.UTF_8));

        ByteArrayOutputStream fmt = new ByteArrayOutputStream();
        writeLe16(fmt, 1); // PCM
        writeLe16(fmt, 2); // stereo
        writeLe32(fmt, 96000);
        writeLe32(fmt, 96000 * 6);
        writeLe16(fmt, 6); // 24-bit stereo
        writeLe16(fmt, 24);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeAscii(body, "WAVE");
        writeRiffChunk(body, "fmt ", fmt.toByteArray());
        writeRiffChunk(body, "LIST", info.toByteArray());
        writeRiffChunk(body, "id3 ", id3.toByteArray());
        writeRiffChunk(body, "data", new byte[9600 * 6]); // 100 ms

        ByteArrayOutputStream full = new ByteArrayOutputStream();
        writeAscii(full, "RIFF");
        writeLe32(full, body.size());
        full.write(body.toByteArray());

        File f = writeTemp("sample.wav", full.toByteArray());
        Track t = FlacMetadataParser.parse(f, null);

        assertEquals(96000, t.sampleRate);
        assertEquals(24, t.bitsPerSample);
        assertEquals(2, t.channels);
        assertEquals(100, t.durationMs);
        assertEquals("Wave Title", t.title);
        assertEquals("Wave Artist", t.artist);
        assertEquals("Wave Album", t.album);
        assertEquals(-6.0f, t.rgTrackGainDb, 0.01f);
    }

    @Test
    public void parseAiff_reads80BitSampleRateAndId3Tags() throws Exception {
        ByteArrayOutputStream id3 = buildId3v2(false,
                id3TextFrame("TIT2", "Aiff Track"),
                id3TextFrame("TPE1", "Aiff Artist"));

        ByteArrayOutputStream comm = new ByteArrayOutputStream();
        writeBe16(comm, 2);
        writeBe32(comm, 44100); // 1 second
        writeBe16(comm, 16);
        // 80-bit IEEE 754 extended for 44100.0 Hz: 0x400E AC44 0000 0000 0000
        comm.write(new byte[]{0x40, 0x0E, (byte) 0xAC, 0x44, 0, 0, 0, 0, 0, 0});

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeAscii(body, "AIFF");
        writeIffChunk(body, "COMM", comm.toByteArray());
        writeIffChunk(body, "ID3 ", id3.toByteArray());
        writeIffChunk(body, "SSND", new byte[16]);

        ByteArrayOutputStream full = new ByteArrayOutputStream();
        writeAscii(full, "FORM");
        writeBe32(full, body.size());
        full.write(body.toByteArray());

        File f = writeTemp("sample.aiff", full.toByteArray());
        Track t = FlacMetadataParser.parse(f, null);

        assertEquals(44100, t.sampleRate);
        assertEquals(16, t.bitsPerSample);
        assertEquals(2, t.channels);
        assertEquals(1000, t.durationMs);
        assertEquals("Aiff Track", t.title);
        assertEquals("Aiff Artist", t.artist);
    }

    @Test
    public void parseDsf_readsDsd64SpecsTrailingId3AndApic() throws Exception {
        ByteArrayOutputStream id3 = buildId3v2(true,
                id3TextFrame("TIT2", "SACD Track"),
                id3TextFrame("TPE1", "DSD Artist"),
                id3TextFrame("TALB", "DSD Album"),
                id3TxxxFrame("REPLAYGAIN_ALBUM_GAIN", "-3.25 dB"),
                id3ApicFrame(3, new byte[]{1, 2, 3, 4, 5}));

        long dsdSize = 28;
        long fmtSize = 52;
        long dataSize = 12 + 16;
        long metaOff = dsdSize + fmtSize + dataSize;
        long totalSize = metaOff + id3.size();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // DSD chunk (28 bytes)
        writeAscii(out, "DSD ");
        writeLe64(out, dsdSize);
        writeLe64(out, totalSize);
        writeLe64(out, metaOff);
        // fmt chunk (52 bytes)
        writeAscii(out, "fmt ");
        writeLe64(out, fmtSize);
        writeLe32(out, 1); // version
        writeLe32(out, 0); // DSD raw
        writeLe32(out, 2); // stereo
        writeLe32(out, 2); // channels
        writeLe32(out, 2822400); // DSD64
        writeLe32(out, 1); // LSB
        writeLe64(out, 2822400L); // 1 second
        writeLe32(out, 4096);
        writeLe32(out, 0);
        // data chunk (12 + 16 bytes)
        writeAscii(out, "data");
        writeLe64(out, dataSize);
        out.write(new byte[16]);
        // trailing ID3v2
        out.write(id3.toByteArray());

        File f = writeTemp("track.dsf", out.toByteArray());
        Track t = FlacMetadataParser.parse(f, null);

        assertEquals(64, t.dsdRate);
        assertEquals(2822400, t.sampleRate);
        assertEquals(1000, t.durationMs);
        assertEquals("SACD Track", t.title);
        assertEquals("DSD Artist", t.artist);
        assertEquals("DSD Album", t.album);
        assertEquals(-3.25f, t.rgAlbumGainDb, 0.01f);
        assertEquals(5, t.artLength);
        assertTrue(t.artOffset > metaOff);
    }

    @Test
    public void parseDff_readsDsd128Specs() throws Exception {
        ByteArrayOutputStream fs = new ByteArrayOutputStream();
        writeBe32(fs, 5644800);
        ByteArrayOutputStream chnl = new ByteArrayOutputStream();
        writeBe16(chnl, 2);
        ByteArrayOutputStream cmpr = new ByteArrayOutputStream();
        writeAscii(cmpr, "DSD ");

        ByteArrayOutputStream prop = new ByteArrayOutputStream();
        writeAscii(prop, "SND ");
        writeDffChunk(prop, "FS  ", fs.toByteArray());
        writeDffChunk(prop, "CHNL", chnl.toByteArray());
        writeDffChunk(prop, "CMPR", cmpr.toByteArray());

        ByteArrayOutputStream frmBody = new ByteArrayOutputStream();
        writeAscii(frmBody, "DSD ");
        writeDffChunk(frmBody, "PROP", prop.toByteArray());
        // 1 second of stereo DSD128 = 5644800 * 2 / 8 = 1411200 bytes (write header + minimal dummy? parser uses declared DSD size or file)
        // Make actual bytes match 100ms = 141120 bytes
        writeDffChunk(frmBody, "DSD ", new byte[141120]);

        ByteArrayOutputStream full = new ByteArrayOutputStream();
        writeAscii(full, "FRM8");
        writeBe64(full, frmBody.size());
        full.write(frmBody.toByteArray());

        File f = writeTemp("track.dff", full.toByteArray());
        Track t = FlacMetadataParser.parse(f, null);

        assertEquals(128, t.dsdRate);
        assertEquals(5644800, t.sampleRate);
        assertEquals(2, t.channels);
        assertEquals(100, t.durationMs);
    }

    @Test
    public void parseFlac_prefersFrontCoverAndRespectsArtistOverAlbumArtistAndReplayGain() throws Exception {
        byte[] si = new byte[34];
        // sampleRate=48000 (0x0BB80) << 4 -> si[10]=0x0B, si[11]=0xB8, si[12]=0x00 | ((ch-1)<<1) | ((bps-1)>>4)
        // ch=2 -> (1<<1)=0x02, bps=24 -> 23 (0x17) -> top bit 1 in si[12], low 4 bits 7 in si[13]
        si[10] = 0x0B;
        si[11] = (byte) 0xB8;
        si[12] = 0x03;
        si[13] = 0x70;
        // totalSamples = 48000 (0x0000BB80) -> si[16]=0xBB, si[17]=0x80
        si[16] = (byte) 0xBB;
        si[17] = (byte) 0x80;

        byte[] vc = buildVorbisComment(
                "ALBUMARTIST=Album Guy",
                "ARTIST=Track Guy",
                "TITLE=Flac Song",
                "REPLAYGAIN_TRACK_GAIN=-4.50 dB",
                "REPLAYGAIN_TRACK_PEAK=0.95");

        byte[] picOther = buildFlacPicBlock(0, new byte[]{10, 20, 30});
        byte[] picFront = buildFlacPicBlock(3, new byte[]{1, 2, 3, 4, 5, 6, 7});

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeAscii(out, "fLaC");
        writeFlacMetaHeader(out, false, 0, si.length);
        out.write(si);
        writeFlacMetaHeader(out, false, 4, vc.length);
        out.write(vc);
        writeFlacMetaHeader(out, false, 6, picOther.length);
        out.write(picOther);
        writeFlacMetaHeader(out, true, 6, picFront.length);
        out.write(picFront);

        File f = writeTemp("song.flac", out.toByteArray());
        Track t = FlacMetadataParser.parse(f, null);

        assertEquals(48000, t.sampleRate);
        assertEquals(24, t.bitsPerSample);
        assertEquals(2, t.channels);
        assertEquals(1000, t.durationMs);
        assertEquals("Flac Song", t.title);
        assertEquals("Track Guy", t.artist);
        assertEquals(-4.5f, t.rgTrackGainDb, 0.01f);
        assertEquals(0.95f, t.rgTrackPeak, 0.001f);
        assertEquals(7, t.artLength);
    }

    @Test
    public void parseMp3_readsId3v2TagsDiscNumberReplayGainAndCover() throws Exception {
        ByteArrayOutputStream id3 = buildId3v2(false,
                id3TextFrame("TIT2", "Mp3 Title"),
                id3TextFrame("TPE1", "Mp3 Artist"),
                id3TextFrame("TPOS", "2/2"),
                id3TxxxFrame("REPLAYGAIN_TRACK_GAIN", "-7.5 dB"),
                id3ApicFrame(3, new byte[]{9, 8, 7, 6}));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(id3.toByteArray());
        out.write(new byte[128]);

        File f = writeTemp("song.mp3", out.toByteArray());
        Track t = FlacMetadataParser.parse(f, null);

        assertEquals("Mp3 Title", t.title);
        assertEquals("Mp3 Artist", t.artist);
        assertEquals(2, t.discNumber);
        assertEquals(-7.5f, t.rgTrackGainDb, 0.01f);
        assertEquals(4, t.artLength);
    }

    private File writeTemp(String name, byte[] data) throws IOException {
        File f = tempFolder.newFile(name);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        }
        return f;
    }

    private static byte[] buildVorbisComment(String... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeLe32(out, 4);
        writeAscii(out, "test");
        writeLe32(out, entries.length);
        for (String e : entries) {
            byte[] b = e.getBytes(StandardCharsets.UTF_8);
            writeLe32(out, b.length);
            out.write(b);
        }
        return out.toByteArray();
    }

    private static byte[] buildFlacPicBlock(int picType, byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeBe32(out, picType);
        byte[] mime = "image/png".getBytes(StandardCharsets.UTF_8);
        writeBe32(out, mime.length);
        out.write(mime);
        writeBe32(out, 0); // desc len
        writeBe32(out, 1);
        writeBe32(out, 1);
        writeBe32(out, 24);
        writeBe32(out, 0);
        writeBe32(out, data.length);
        out.write(data);
        return out.toByteArray();
    }

    private static void writeFlacMetaHeader(ByteArrayOutputStream out, boolean last, int type, int len) {
        out.write((last ? 0x80 : 0) | (type & 0x7F));
        out.write((len >> 16) & 0xFF);
        out.write((len >> 8) & 0xFF);
        out.write(len & 0xFF);
    }

    private static ByteArrayOutputStream buildId3v2(boolean v24, byte[]... frames) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] fr : frames) {
            body.write(fr);
        }
        // rewrite frame sizes for v24 synchsafe if requested (buildId3v2 helper uses v23 BE by default; synchsafe matches for < 128!)
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeAscii(out, "ID3");
        out.write(v24 ? 4 : 3);
        out.write(0);
        out.write(0);
        writeSynchsafe32(out, body.size());
        out.write(body.toByteArray());
        return out;
    }

    private static byte[] id3TextFrame(String id, String text) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(3); // UTF-8
        payload.write(text.getBytes(StandardCharsets.UTF_8));
        return wrapId3Frame(id, payload.toByteArray());
    }

    private static byte[] id3TxxxFrame(String desc, String val) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(3); // UTF-8
        payload.write(desc.getBytes(StandardCharsets.UTF_8));
        payload.write(0);
        payload.write(val.getBytes(StandardCharsets.UTF_8));
        return wrapId3Frame( "TXXX", payload.toByteArray());
    }

    private static byte[] id3ApicFrame(int picType, byte[] imgBytes) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(0); // ISO-8859-1
        payload.write("image/jpeg".getBytes(StandardCharsets.ISO_8859_1));
        payload.write(0);
        payload.write(picType);
        payload.write(0); // empty desc
        payload.write(imgBytes);
        return wrapId3Frame("APIC", payload.toByteArray());
    }

    private static byte[] wrapId3Frame(String id, byte[] payload) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeAscii(out, id);
        writeBe32(out, payload.length); // valid for both v2.3 and v2.4 when length < 128
        out.write(0);
        out.write(0);
        out.write(payload);
        return out.toByteArray();
    }

    private static void writeRiffChunk(ByteArrayOutputStream out, String id, byte[] data) throws IOException {
        writeAscii(out, id);
        writeLe32(out, data.length);
        out.write(data);
        if ((data.length & 1) != 0) out.write(0);
    }

    private static void writeIffChunk(ByteArrayOutputStream out, String id, byte[] data) throws IOException {
        writeAscii(out, id);
        writeBe32(out, data.length);
        out.write(data);
        if ((data.length & 1) != 0) out.write(0);
    }

    private static void writeDffChunk(ByteArrayOutputStream out, String id, byte[] data) throws IOException {
        writeAscii(out, id);
        writeBe64(out, data.length);
        out.write(data);
        if ((data.length & 1) != 0) out.write(0);
    }

    private static void writeAscii(ByteArrayOutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static void writeLe16(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    private static void writeLe32(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }

    private static void writeLe64(ByteArrayOutputStream out, long v) {
        writeLe32(out, (int) v);
        writeLe32(out, (int) (v >>> 32));
    }

    private static void writeBe16(ByteArrayOutputStream out, int v) {
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeBe32(ByteArrayOutputStream out, int v) {
        out.write((v >> 24) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeBe64(ByteArrayOutputStream out, long v) {
        writeBe32(out, (int) (v >>> 32));
        writeBe32(out, (int) v);
    }

    private static void writeSynchsafe32(ByteArrayOutputStream out, int v) {
        out.write((v >> 21) & 0x7F);
        out.write((v >> 14) & 0x7F);
        out.write((v >> 7) & 0x7F);
        out.write(v & 0x7F);
    }
}
