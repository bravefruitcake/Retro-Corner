package com.retrocorner.player;

import android.media.MediaMetadataRetriever;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.Locale;

/**
 * Reads audio metadata, ReplayGain tags, technical specs, and embedded cover art offsets
 * directly across FLAC, WAV, AIFF, DSF, DFF, MP3, OGG, Opus, M4A/ALAC, and AAC.
 */
public final class FlacMetadataParser {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset ISO8859_1 = Charset.forName("ISO-8859-1");
    private static final Charset UTF16_LE = Charset.forName("UTF-16LE");
    private static final Charset UTF16_BE = Charset.forName("UTF-16BE");

    public static Track parse(File file, String folderArtPath) {
        Track t = new Track();
        t.path = file.getAbsolutePath();
        t.fileSize = file.length();
        t.lastModified = file.lastModified();
        t.folderArtPath = folderArtPath;
        t.artOffset = 0;
        t.artLength = 0;

        String name = file.getName();
        String lower = name.toLowerCase(Locale.US);
        t.isFlac = lower.endsWith(".flac");

        if (t.isFlac) {
            parseFlacBlocks(file, t);
        } else if (lower.endsWith(".wav")) {
            parseWavFile(file, t);
        } else if (lower.endsWith(".aiff") || lower.endsWith(".aif") || lower.endsWith(".aifc")) {
            parseAiffFile(file, t);
        } else if (lower.endsWith(".dsf")) {
            parseDsfFile(file, t);
        } else if (lower.endsWith(".dff")) {
            parseDffFile(file, t);
        } else if (lower.endsWith(".mp3")) {
            parseMp3File(file, t);
        } else if (lower.endsWith(".ogg") || lower.endsWith(".opus")) {
            parseViaRetriever(file, t);
            parseOggTags(file, t);
        } else if (lower.endsWith(".m4a") || lower.endsWith(".aac")) {
            parseViaRetriever(file, t);
            if (lower.endsWith(".m4a")) {
                parseMp4Atoms(file, t);
            }
        } else {
            parseViaRetriever(file, t);
        }

        if (t.title == null || t.title.trim().length() == 0) {
            t.title = deriveTitleFromFilename(name);
        }
        if (t.album == null || t.album.trim().length() == 0) {
            File parent = file.getParentFile();
            t.album = (parent != null && parent.getName().length() > 0 && !"music".equalsIgnoreCase(parent.getName()))
                    ? parent.getName()
                    : "Singles";
        }
        if (t.artist == null) {
            t.artist = "";
        }
        return t;
    }

    /* ---------------- FLAC ---------------- */

    private static void parseFlacBlocks(File file, Track t) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long fileLen = raf.length();
            if (fileLen < 42) return;

            byte[] magic = new byte[4];
            raf.readFully(magic);

            if (magic[0] == 'I' && magic[1] == 'D' && magic[2] == '3') {
                byte[] rest = new byte[6];
                raf.readFully(rest);
                long id3Size = readSynchsafe32(rest, 2);
                if ((rest[1] & 0x10) != 0) id3Size += 10;
                raf.seek(10L + id3Size);
                raf.readFully(magic);
            }

            if (magic[0] != 'f' || magic[1] != 'L' || magic[2] != 'a' || magic[3] != 'C') {
                return;
            }

            boolean foundFrontCover = false;
            byte[] bh = new byte[4];
            while (raf.getFilePointer() + 4 <= fileLen) {
                raf.readFully(bh);
                boolean isLast = (bh[0] & 0x80) != 0;
                int btype = bh[0] & 0x7F;
                int blen = ((bh[1] & 0xFF) << 16) | ((bh[2] & 0xFF) << 8) | (bh[3] & 0xFF);
                long blockStart = raf.getFilePointer();
                if (blen < 0 || blockStart + blen > fileLen) break;

                if (btype == 0 && blen >= 34) {
                    byte[] si = new byte[34];
                    raf.readFully(si);
                    t.sampleRate = ((si[10] & 0xFF) << 12) | ((si[11] & 0xFF) << 4) | ((si[12] & 0xFF) >> 4);
                    t.channels = ((si[12] >> 1) & 0x07) + 1;
                    t.bitsPerSample = (((si[12] & 0x01) << 4) | ((si[13] & 0xFF) >> 4)) + 1;
                    long totalSamples = ((long) (si[13] & 0x0F) << 32)
                            | ((long) (si[14] & 0xFF) << 24)
                            | ((long) (si[15] & 0xFF) << 16)
                            | ((long) (si[16] & 0xFF) << 8)
                            | ((long) (si[17] & 0xFF));
                    if (t.sampleRate > 0 && totalSamples > 0) {
                        t.durationMs = (int) ((totalSamples * 1000L) / t.sampleRate);
                    }
                } else if (btype == 4 && blen >= 8 && blen <= 1024 * 1024) {
                    byte[] vc = new byte[blen];
                    raf.readFully(vc);
                    parseVorbisComment(vc, t);
                } else if (btype == 6 && blen >= 32 && !foundFrontCover) {
                    int picType = parsePictureBlockMeta(raf, blockStart, blen, t, t.artLength == 0);
                    if (picType == 3) {
                        foundFrontCover = true;
                    }
                }

                raf.seek(blockStart + blen);
                if (isLast) break;
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(raf);
        }
    }

    private static void parseVorbisComment(byte[] data, Track t) {
        int pos = 0;
        if (pos + 4 > data.length) return;
        int vendorLen = readLe32(data, pos);
        pos += 4;
        if (vendorLen < 0 || pos + vendorLen + 4 > data.length) return;
        pos += vendorLen;

        int count = readLe32(data, pos);
        pos += 4;
        if (count < 0 || count > 2048) return;

        String albumArtist = null;
        for (int i = 0; i < count; i++) {
            if (pos + 4 > data.length) break;
            int len = readLe32(data, pos);
            pos += 4;
            if (len < 0 || pos + len > data.length) break;
            String entry = new String(data, pos, len, UTF8);
            pos += len;

            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String key = entry.substring(0, eq).toUpperCase(Locale.US);
            String val = entry.substring(eq + 1).trim();
            if (val.length() == 0) continue;

            if ("TITLE".equals(key) && t.title == null) {
                t.title = val;
            } else if ("ALBUM".equals(key) && t.album == null) {
                t.album = val;
            } else if ("ARTIST".equals(key) && t.artist == null) {
                t.artist = val;
            } else if ("ALBUMARTIST".equals(key) && albumArtist == null) {
                albumArtist = val;
            } else if ("TRACKNUMBER".equals(key) && t.trackNumber == 0) {
                t.trackNumber = parseLeadingInt(val);
            } else if ("DISCNUMBER".equals(key) && t.discNumber == 0) {
                t.discNumber = parseLeadingInt(val);
            } else {
                applyReplayGainTag(key, val, t);
            }
        }
        if ((t.artist == null || t.artist.length() == 0) && albumArtist != null) {
            t.artist = albumArtist;
        }
    }

    private static int parsePictureBlockMeta(
            RandomAccessFile raf, long blockStart, int blen, Track t, boolean allowFallback) throws IOException {
        if (blen < 32) return -1;
        raf.seek(blockStart);
        int picType = raf.readInt();
        int mimeLen = raf.readInt();
        if (mimeLen < 0 || mimeLen > 256 || 8L + mimeLen + 4L > blen) return -1;
        byte[] mimeBytes = new byte[mimeLen];
        raf.readFully(mimeBytes);
        String mime = new String(mimeBytes, UTF8).toLowerCase(Locale.US);
        if ("-->".equals(mime)) return -1;

        int descLen = raf.readInt();
        if (descLen < 0 || 12L + mimeLen + descLen + 20L > blen) return -1;
        raf.seek(blockStart + 12L + mimeLen + descLen + 16L);
        int dataLen = raf.readInt();
        long imgOffset = raf.getFilePointer();
        if (dataLen > 0 && imgOffset + dataLen <= blockStart + blen) {
            if (picType == 3 || allowFallback) {
                t.artOffset = imgOffset;
                t.artLength = dataLen;
            }
            return picType;
        }
        return -1;
    }

    /* ---------------- WAV / RF64 ---------------- */

    private static void parseWavFile(File file, Track t) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long fileLen = raf.length();
            if (fileLen < 44) return;
            byte[] hdr = new byte[12];
            raf.readFully(hdr);
            boolean isRf64 = hdr[0] == 'R' && hdr[1] == 'F' && hdr[2] == '6' && hdr[3] == '4';
            boolean isRiff = hdr[0] == 'R' && hdr[1] == 'I' && hdr[2] == 'F' && hdr[3] == 'F';
            if ((!isRf64 && !isRiff) || hdr[8] != 'W' || hdr[9] != 'A' || hdr[10] != 'V' || hdr[11] != 'E') {
                return;
            }

            long ds64DataSize = 0L;
            long dataBytes = 0L;
            int blockAlign = 0;
            long pos = 12L;
            byte[] ch = new byte[8];

            while (pos + 8L <= fileLen) {
                raf.seek(pos);
                raf.readFully(ch);
                String id = new String(ch, 0, 4, ISO8859_1);
                long csz = readLe32u(ch, 4);
                long body = pos + 8L;
                if (body + csz > fileLen && !"data".equals(id)) break;

                if ("ds64".equals(id) && csz >= 24 && body + 24 <= fileLen) {
                    byte[] ds = new byte[24];
                    raf.readFully(ds);
                    ds64DataSize = readLe64(ds, 8);
                } else if ("fmt ".equals(id) && csz >= 16 && body + 16 <= fileLen) {
                    byte[] fmt = new byte[(int) Math.min(csz, 40)];
                    raf.readFully(fmt);
                    int tag = readLe16u(fmt, 0);
                    t.channels = readLe16u(fmt, 2);
                    t.sampleRate = (int) readLe32u(fmt, 4);
                    blockAlign = readLe16u(fmt, 12);
                    int containerBps = readLe16u(fmt, 14);
                    t.bitsPerSample = containerBps;
                    if (tag == 0xFFFE && fmt.length >= 20) {
                        int validBps = readLe16u(fmt, 18);
                        if (validBps > 0 && validBps <= containerBps) {
                            t.bitsPerSample = validBps;
                        }
                    }
                    if (blockAlign == 0 && t.channels > 0 && containerBps > 0) {
                        blockAlign = t.channels * (containerBps / 8);
                    }
                } else if ("data".equals(id)) {
                    dataBytes = (isRf64 || csz == 0xFFFFFFFFL) && ds64DataSize > 0L ? ds64DataSize : csz;
                    long maxAvail = Math.max(0L, fileLen - body);
                    if (dataBytes > maxAvail) dataBytes = maxAvail;
                } else if ("LIST".equals(id) && csz >= 4 && body + 4 <= fileLen) {
                    byte[] listType = new byte[4];
                    raf.readFully(listType);
                    if ("INFO".equals(new String(listType, ISO8859_1)) && csz <= 256 * 1024) {
                        parseRiffInfo(raf, body + 4, body + csz, t);
                    }
                } else if ("id3 ".equalsIgnoreCase(id) && csz >= 10) {
                    parseId3v2At(raf, body, csz, t);
                }

                long step = csz + (csz & 1L);
                if (step < 0 || body + step <= pos) break;
                pos = body + step;
            }

            if (t.sampleRate > 0 && blockAlign > 0 && dataBytes > 0) {
                long totalFrames = dataBytes / blockAlign;
                t.durationMs = (int) ((totalFrames * 1000L) / t.sampleRate);
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(raf);
        }
    }

    private static void parseRiffInfo(RandomAccessFile raf, long start, long end, Track t) throws IOException {
        long p = start;
        byte[] sub = new byte[8];
        while (p + 8 <= end) {
            raf.seek(p);
            raf.readFully(sub);
            String key = new String(sub, 0, 4, ISO8859_1);
            long len = readLe32u(sub, 4);
            long body = p + 8;
            if (len > 0 && len <= 4096 && body + len <= end) {
                byte[] buf = new byte[(int) len];
                raf.readFully(buf);
                String val = trimNullAndSpace(new String(buf, UTF8));
                if (val.length() > 0) {
                    if ("INAM".equals(key) && t.title == null) t.title = val;
                    else if ("IART".equals(key) && t.artist == null) t.artist = val;
                    else if ("IPRD".equals(key) && t.album == null) t.album = val;
                    else if ("ITRK".equals(key) && t.trackNumber == 0) t.trackNumber = parseLeadingInt(val);
                }
            }
            long step = len + (len & 1L);
            if (step <= 0 || body + step <= p) break;
            p = body + step;
        }
    }

    /* ---------------- AIFF / AIFC ---------------- */

    private static void parseAiffFile(File file, Track t) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long fileLen = raf.length();
            if (fileLen < 26) return;
            byte[] hdr = new byte[12];
            raf.readFully(hdr);
            if (hdr[0] != 'F' || hdr[1] != 'O' || hdr[2] != 'R' || hdr[3] != 'M') return;
            String form = new String(hdr, 8, 4, ISO8859_1);
            if (!"AIFF".equals(form) && !"AIFC".equals(form)) return;

            long pos = 12L;
            byte[] ch = new byte[8];
            while (pos + 8L <= fileLen) {
                raf.seek(pos);
                raf.readFully(ch);
                String id = new String(ch, 0, 4, ISO8859_1);
                long csz = readBe32u(ch, 4);
                long body = pos + 8L;
                if (body + csz > fileLen && !"SSND".equals(id)) break;

                if ("COMM".equals(id) && csz >= 18 && body + 18 <= fileLen) {
                    byte[] comm = new byte[18];
                    raf.readFully(comm);
                    t.channels = readBe16u(comm, 0);
                    long numFrames = readBe32u(comm, 2);
                    t.bitsPerSample = readBe16u(comm, 6);
                    t.sampleRate = parseIeeeExt80Rate(comm, 8);
                    if (t.sampleRate > 0 && numFrames > 0) {
                        t.durationMs = (int) ((numFrames * 1000L) / t.sampleRate);
                    }
                } else if ("NAME".equals(id) && csz > 0 && csz <= 4096) {
                    byte[] buf = new byte[(int) csz];
                    raf.readFully(buf);
                    String val = trimNullAndSpace(new String(buf, UTF8));
                    if (val.length() > 0 && t.title == null) t.title = val;
                } else if ("AUTH".equals(id) && csz > 0 && csz <= 4096) {
                    byte[] buf = new byte[(int) csz];
                    raf.readFully(buf);
                    String val = trimNullAndSpace(new String(buf, UTF8));
                    if (val.length() > 0 && t.artist == null) t.artist = val;
                } else if ("ID3 ".equalsIgnoreCase(id) && csz >= 10) {
                    parseId3v2At(raf, body, csz, t);
                }

                long step = csz + (csz & 1L);
                if (step < 0 || body + step <= pos) break;
                pos = body + step;
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(raf);
        }
    }

    /* ---------------- DSF ---------------- */

    private static void parseDsfFile(File file, Track t) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long fileLen = raf.length();
            if (fileLen < 80) return;

            byte[] dsd = new byte[28];
            raf.readFully(dsd);
            if (dsd[0] != 'D' || dsd[1] != 'S' || dsd[2] != 'D' || dsd[3] != ' ') return;
            long dsdSz = readLe64(dsd, 4);
            long metaOffset = readLe64(dsd, 20);
            if (dsdSz < 28 || dsdSz + 52 > fileLen) return;

            raf.seek(dsdSz);
            byte[] fmt = new byte[52];
            raf.readFully(fmt);
            if (fmt[0] != 'f' || fmt[1] != 'm' || fmt[2] != 't' || fmt[3] != ' ') return;

            t.channels = (int) readLe32u(fmt, 24);
            int dsdFreq = (int) readLe32u(fmt, 28);
            long sampleCount = readLe64(fmt, 36);
            t.sampleRate = dsdFreq;
            t.bitsPerSample = 1;
            if (dsdFreq > 0) {
                t.dsdRate = Math.max(64, Math.round(dsdFreq / 44100.0f));
                if (sampleCount > 0) {
                    t.durationMs = (int) ((sampleCount * 1000L) / dsdFreq);
                }
            }

            if (metaOffset > 0 && metaOffset + 10 <= fileLen) {
                parseId3v2At(raf, metaOffset, fileLen - metaOffset, t);
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(raf);
        }
    }

    /* ---------------- DFF ---------------- */

    private static void parseDffFile(File file, Track t) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long fileLen = raf.length();
            if (fileLen < 32) return;
            byte[] hdr = new byte[16];
            raf.readFully(hdr);
            if (hdr[0] != 'F' || hdr[1] != 'R' || hdr[2] != 'M' || hdr[3] != '8') return;
            if (hdr[12] != 'D' || hdr[13] != 'S' || hdr[14] != 'D' || hdr[15] != ' ') return;

            long dataSize = 0L;
            long pos = 16L;
            byte[] ch = new byte[12];
            while (pos + 12L <= fileLen) {
                raf.seek(pos);
                raf.readFully(ch);
                String id = new String(ch, 0, 4, ISO8859_1);
                long csz = readBe64(ch, 4);
                long body = pos + 12L;
                if (csz < 0 || body > fileLen) break;

                if ("PROP".equals(id) && csz >= 4 && body + 4 <= fileLen) {
                    byte[] ptype = new byte[4];
                    raf.readFully(ptype);
                    if ("SND ".equals(new String(ptype, ISO8859_1))) {
                        long subEnd = Math.min(fileLen, body + csz);
                        long sp = body + 4L;
                        byte[] sch = new byte[12];
                        while (sp + 12L <= subEnd) {
                            raf.seek(sp);
                            raf.readFully(sch);
                            String sid = new String(sch, 0, 4, ISO8859_1);
                            long scsz = readBe64(sch, 4);
                            long sbody = sp + 12L;
                            if ("FS  ".equals(sid) && scsz >= 4 && sbody + 4 <= subEnd) {
                                byte[] fb = new byte[4];
                                raf.readFully(fb);
                                t.sampleRate = (int) readBe32u(fb, 0);
                                t.bitsPerSample = 1;
                                if (t.sampleRate > 0) {
                                    t.dsdRate = Math.max(64, Math.round(t.sampleRate / 44100.0f));
                                }
                            } else if ("CHNL".equals(sid) && scsz >= 2 && sbody + 2 <= subEnd) {
                                byte[] cb = new byte[2];
                                raf.readFully(cb);
                                t.channels = readBe16u(cb, 0);
                            }
                            long sstep = scsz + (scsz & 1L);
                            if (sstep < 0 || sbody + sstep <= sp) break;
                            sp = sbody + sstep;
                        }
                    }
                } else if ("DSD ".equals(id)) {
                    dataSize = Math.min(csz, Math.max(0L, fileLen - body));
                } else if ("DIIN".equals(id) && csz >= 12) {
                    long subEnd = Math.min(fileLen, body + csz);
                    long sp = body;
                    byte[] sch = new byte[12];
                    while (sp + 12L <= subEnd) {
                        raf.seek(sp);
                        raf.readFully(sch);
                        String sid = new String(sch, 0, 4, ISO8859_1);
                        long scsz = readBe64(sch, 4);
                        long sbody = sp + 12L;
                        if (("DIAR".equals(sid) || "DITI".equals(sid)) && scsz >= 4 && sbody + 4 <= subEnd) {
                            byte[] lb = new byte[4];
                            raf.readFully(lb);
                            long tlen = readBe32u(lb, 0);
                            if (tlen > 0 && tlen <= 4096 && sbody + 4 + tlen <= subEnd) {
                                byte[] tb = new byte[(int) tlen];
                                raf.readFully(tb);
                                String val = trimNullAndSpace(new String(tb, UTF8));
                                if (val.length() > 0) {
                                    if ("DIAR".equals(sid) && t.artist == null) t.artist = val;
                                    else if ("DITI".equals(sid) && t.title == null) t.title = val;
                                }
                            }
                        }
                        long sstep = scsz + (scsz & 1L);
                        if (sstep < 0 || sbody + sstep <= sp) break;
                        sp = sbody + sstep;
                    }
                } else if ("ID3 ".equalsIgnoreCase(id) && csz >= 10) {
                    parseId3v2At(raf, body, Math.min(csz, fileLen - body), t);
                }

                long step = csz + (csz & 1L);
                if (step < 0 || body + step <= pos) break;
                pos = body + step;
            }

            if (t.sampleRate > 0 && t.channels > 0 && dataSize > 0) {
                long totalBitsPerCh = (dataSize / t.channels) * 8L;
                t.durationMs = (int) ((totalBitsPerCh * 1000L) / t.sampleRate);
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(raf);
        }
    }

    /* ---------------- MP3 / ID3v2 ---------------- */

    private static void parseMp3File(File file, Track t) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long fileLen = raf.length();
            if (fileLen >= 10) {
                parseId3v2At(raf, 0L, fileLen, t);
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(raf);
        }
        parseViaRetriever(file, t);
    }

    static void parseId3v2At(RandomAccessFile raf, long startOffset, long maxLen, Track t) throws IOException {
        if (maxLen < 10) return;
        raf.seek(startOffset);
        byte[] hdr = new byte[10];
        raf.readFully(hdr);
        if (hdr[0] != 'I' || hdr[1] != 'D' || hdr[2] != '3') return;

        int verMajor = hdr[3] & 0xFF;
        if (verMajor < 3 || verMajor > 4) return;
        int flags = hdr[5] & 0xFF;
        long tagSize = readSynchsafe32(hdr, 6);
        long tagEnd = Math.min(startOffset + 10L + tagSize, startOffset + maxLen);
        long pos = startOffset + 10L;

        if ((flags & 0x40) != 0 && pos + 4 <= tagEnd) {
            raf.seek(pos);
            byte[] ext = new byte[4];
            raf.readFully(ext);
            long extLen = (verMajor == 4) ? readSynchsafe32(ext, 0) : (readBe32u(ext, 0) + 4L);
            if (extLen > 0) pos += extLen;
        }

        String albumArtist = null;
        boolean foundFrontCover = false;
        byte[] fh = new byte[10];

        while (pos + 10 <= tagEnd) {
            raf.seek(pos);
            raf.readFully(fh);
            if (fh[0] == 0) break;

            String id = new String(fh, 0, 4, ISO8859_1);
            long fsz = (verMajor == 4) ? readSynchsafe32(fh, 4) : readBe32u(fh, 4);
            long body = pos + 10L;
            if (fsz <= 0 || body + fsz > tagEnd) break;

            if ("APIC".equals(id)) {
                if (!foundFrontCover && fsz >= 4) {
                    int readCap = (int) Math.min(fsz, 512);
                    byte[] head = new byte[readCap];
                    raf.readFully(head);
                    int mimeEnd = 1;
                    while (mimeEnd < readCap && head[mimeEnd] != 0) mimeEnd++;
                    if (mimeEnd + 1 < readCap) {
                        int picType = head[mimeEnd + 1] & 0xFF;
                        int enc = head[0] & 0xFF;
                        int descStart = mimeEnd + 2;
                        int imgRel = findNullTerminatorAfter(head, descStart, enc);
                        if (imgRel > 0 && imgRel < fsz) {
                            long imgOff = body + imgRel;
                            int imgLen = (int) (fsz - imgRel);
                            if (picType == 3 || t.artLength == 0) {
                                t.artOffset = imgOff;
                                t.artLength = imgLen;
                            }
                            if (picType == 3) foundFrontCover = true;
                        }
                    }
                }
            } else if (fsz <= 512 * 1024) {
                byte[] payload = new byte[(int) fsz];
                raf.readFully(payload);

                if ("TIT2".equals(id)) {
                    String v = decodeId3Text(payload);
                    if (v.length() > 0 && t.title == null) t.title = v;
                } else if ("TPE1".equals(id)) {
                    String v = decodeId3Text(payload);
                    if (v.length() > 0 && t.artist == null) t.artist = v;
                } else if ("TPE2".equals(id)) {
                    String v = decodeId3Text(payload);
                    if (v.length() > 0 && albumArtist == null) albumArtist = v;
                } else if ("TALB".equals(id)) {
                    String v = decodeId3Text(payload);
                    if (v.length() > 0 && t.album == null) t.album = v;
                } else if ("TRCK".equals(id) && t.trackNumber == 0) {
                    t.trackNumber = parseLeadingInt(decodeId3Text(payload));
                } else if ("TPOS".equals(id) && t.discNumber == 0) {
                    t.discNumber = parseLeadingInt(decodeId3Text(payload));
                } else if ("TXXX".equals(id)) {
                    parseId3Txxx(payload, t);
                } else if ("RVA2".equals(id)) {
                    parseId3Rva2(payload, t);
                }
            }

            pos = body + fsz;
        }

        if ((t.artist == null || t.artist.length() == 0) && albumArtist != null) {
            t.artist = albumArtist;
        }
    }

    private static int findNullTerminatorAfter(byte[] buf, int start, int enc) {
        boolean utf16 = (enc == 1 || enc == 2);
        if (!utf16) {
            for (int i = start; i < buf.length; i++) {
                if (buf[i] == 0) return i + 1;
            }
            return -1;
        }
        for (int i = start; i + 1 < buf.length; i += 2) {
            if (buf[i] == 0 && buf[i + 1] == 0) return i + 2;
        }
        return -1;
    }

    private static String decodeId3Text(byte[] data) {
        if (data == null || data.length <= 1) return "";
        return decodeEncodedString(data, 1, data.length - 1, data[0] & 0xFF).trim();
    }

    private static void parseId3Txxx(byte[] data, Track t) {
        if (data == null || data.length <= 2) return;
        int enc = data[0] & 0xFF;
        int term = findNullTerminatorAfter(data, 1, enc);
        if (term <= 1 || term > data.length) return;
        int descBytes = term - 1 - ((enc == 1 || enc == 2) ? 2 : 1);
        if (descBytes <= 0) return;
        String desc = decodeEncodedString(data, 1, descBytes, enc).trim().toUpperCase(Locale.US);
        String val = decodeEncodedString(data, term, data.length - term, enc).trim();
        if (desc.length() > 0 && val.length() > 0) {
            applyReplayGainTag(desc, val, t);
        }
    }

    private static void parseId3Rva2(byte[] data, Track t) {
        int i = 0;
        while (i < data.length && data[i] != 0) i++;
        if (i + 5 > data.length) return;
        String ident = new String(data, 0, i, ISO8859_1).toLowerCase(Locale.US);
        i++;
        while (i + 4 <= data.length) {
            int ch = data[i] & 0xFF;
            int rawAdj = (short) (((data[i + 1] & 0xFF) << 8) | (data[i + 2] & 0xFF));
            int peakBits = data[i + 3] & 0xFF;
            int peakBytes = (peakBits + 7) / 8;
            i += 4 + peakBytes;
            if (ch == 1) {
                float db = rawAdj / 512.0f;
                if (ident.contains("album") && Float.isNaN(t.rgAlbumGainDb)) {
                    t.rgAlbumGainDb = db;
                } else if (Float.isNaN(t.rgTrackGainDb)) {
                    t.rgTrackGainDb = db;
                }
                break;
            }
        }
    }

    private static String decodeEncodedString(byte[] data, int off, int len, int enc) {
        if (len <= 0 || off < 0 || off + len > data.length) return "";
        if (enc == 0) {
            return trimNulls(new String(data, off, len, ISO8859_1));
        } else if (enc == 1) {
            if (len >= 2) {
                int b0 = data[off] & 0xFF;
                int b1 = data[off + 1] & 0xFF;
                if (b0 == 0xFF && b1 == 0xFE) {
                    return trimNulls(new String(data, off + 2, len - 2, UTF16_LE));
                }
                if (b0 == 0xFE && b1 == 0xFF) {
                    return trimNulls(new String(data, off + 2, len - 2, UTF16_BE));
                }
            }
            return trimNulls(new String(data, off, len, UTF16_LE));
        } else if (enc == 2) {
            return trimNulls(new String(data, off, len, UTF16_BE));
        }
        return trimNulls(new String(data, off, len, UTF8));
    }

    /* ---------------- OGG / Opus & MP4 / ALAC ---------------- */

    private static void parseOggTags(File file, Track t) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            int cap = (int) Math.min(file.length(), 65536L);
            if (cap < 32) return;
            byte[] buf = new byte[cap];
            raf.readFully(buf);

            int opusIdx = indexOfAscii(buf, "OpusTags", 0);
            if (opusIdx >= 0 && opusIdx + 12 <= buf.length) {
                if (t.sampleRate == 0) t.sampleRate = 48000;
                int len = buf.length - (opusIdx + 8);
                byte[] vc = new byte[len];
                System.arraycopy(buf, opusIdx + 8, vc, 0, len);
                parseOggVorbisCommentsWithR128(vc, t);
                return;
            }

            int vorbisIdx = indexOfAscii(buf, "\u0003vorbis", 0);
            if (vorbisIdx >= 0 && vorbisIdx + 11 <= buf.length) {
                int len = buf.length - (vorbisIdx + 7);
                byte[] vc = new byte[len];
                System.arraycopy(buf, vorbisIdx + 7, vc, 0, len);
                parseVorbisComment(vc, t);
            }
        } catch (IOException ignored) {
        } finally {
            closeQuietly(raf);
        }
    }

    private static void parseOggVorbisCommentsWithR128(byte[] data, Track t) {
        int pos = 0;
        if (pos + 4 > data.length) return;
        int vendorLen = readLe32(data, pos);
        pos += 4;
        if (vendorLen < 0 || pos + vendorLen + 4 > data.length) return;
        pos += vendorLen;

        int count = readLe32(data, pos);
        pos += 4;
        if (count < 0 || count > 2048) return;

        for (int i = 0; i < count; i++) {
            if (pos + 4 > data.length) break;
            int len = readLe32(data, pos);
            pos += 4;
            if (len < 0 || pos + len > data.length) break;
            String entry = new String(data, pos, len, UTF8);
            pos += len;

            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String key = entry.substring(0, eq).toUpperCase(Locale.US);
            String val = entry.substring(eq + 1).trim();
            if (val.length() == 0) continue;

            if ("R128_TRACK_GAIN".equals(key) && Float.isNaN(t.rgTrackGainDb)) {
                try {
                    t.rgTrackGainDb = (Integer.parseInt(val) / 256.0f) + 5.0f;
                } catch (NumberFormatException ignored) {}
            } else if ("R128_ALBUM_GAIN".equals(key) && Float.isNaN(t.rgAlbumGainDb)) {
                try {
                    t.rgAlbumGainDb = (Integer.parseInt(val) / 256.0f) + 5.0f;
                } catch (NumberFormatException ignored) {}
            } else {
                applyReplayGainTag(key, val, t);
            }
        }
    }

    private static void parseMp4Atoms(File file, Track t) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long fileLen = raf.length();
            if (fileLen < 16) return;
            scanMp4BoxRange(raf, 0L, fileLen, t, 0);
        } catch (IOException ignored) {
        } finally {
            closeQuietly(raf);
        }
    }

    private static void scanMp4BoxRange(RandomAccessFile raf, long start, long end, Track t, int depth)
            throws IOException {
        if (depth > 8) return;
        long pos = start;
        byte[] hdr = new byte[8];
        while (pos + 8 <= end) {
            raf.seek(pos);
            raf.readFully(hdr);
            long sz = readBe32u(hdr, 0);
            String type = new String(hdr, 4, 4, ISO8859_1);
            long body = pos + 8L;
            if (sz == 1 && pos + 16 <= end) {
                byte[] ext = new byte[8];
                raf.readFully(ext);
                sz = readBe64(ext, 0);
                body = pos + 16L;
            } else if (sz == 0) {
                sz = end - pos;
            }
            if (sz < 8 || pos + sz > end) break;
            long boxEnd = pos + sz;

            if ("moov".equals(type) || "trak".equals(type) || "mdia".equals(type)
                    || "minf".equals(type) || "stbl".equals(type) || "udta".equals(type)
                    || "ilst".equals(type)) {
                scanMp4BoxRange(raf, body, boxEnd, t, depth + 1);
            } else if ("meta".equals(type) && body + 4 <= boxEnd) {
                scanMp4BoxRange(raf, body + 4L, boxEnd, t, depth + 1);
            } else if ("stsd".equals(type) && body + 8 <= boxEnd) {
                scanMp4BoxRange(raf, body + 8L, boxEnd, t, depth + 1);
            } else if ("alac".equals(type)) {
                t.codecLabel = "ALAC";
                if (boxEnd - body >= 28 && depth >= 4) {
                    // MP4 AudioSampleEntry header is 28 bytes before nested alac magic cookie atom
                    long inner = body + 28L;
                    if (inner + 36 <= boxEnd) {
                        raf.seek(inner);
                        byte[] cookie = new byte[36];
                        raf.readFully(cookie);
                        if (cookie[4] == 'a' && cookie[5] == 'l' && cookie[6] == 'a' && cookie[7] == 'c') {
                            int bps = cookie[17] & 0xFF;
                            int ch = cookie[21] & 0xFF;
                            int sr = (int) readBe32u(cookie, 32);
                            if (bps > 0) t.bitsPerSample = bps;
                            if (ch > 0) t.channels = ch;
                            if (sr > 0) t.sampleRate = sr;
                        }
                    }
                }
            } else if ("----".equals(type) && (boxEnd - body) <= 8192) {
                parseMp4FreeformAtom(raf, body, boxEnd, t);
            }

            pos = boxEnd;
        }
    }

    private static void parseMp4FreeformAtom(RandomAccessFile raf, long start, long end, Track t) throws IOException {
        String name = null;
        String dataVal = null;
        long pos = start;
        byte[] hdr = new byte[8];
        while (pos + 8 <= end) {
            raf.seek(pos);
            raf.readFully(hdr);
            long sz = readBe32u(hdr, 0);
            String type = new String(hdr, 4, 4, ISO8859_1);
            if (sz < 8 || pos + sz > end) break;
            long body = pos + 8L;
            if ("name".equals(type) && sz > 12) {
                byte[] b = new byte[(int) (sz - 12)];
                raf.seek(body + 4L);
                raf.readFully(b);
                name = new String(b, UTF8).trim().toUpperCase(Locale.US);
            } else if ("data".equals(type) && sz > 16) {
                byte[] b = new byte[(int) (sz - 16)];
                raf.seek(body + 8L);
                raf.readFully(b);
                dataVal = new String(b, UTF8).trim();
            }
            pos += sz;
        }
        if (name != null && dataVal != null) {
            applyReplayGainTag(name, dataVal, t);
        }
    }

    /* ---------------- MediaMetadataRetriever Fallback ---------------- */

    private static void parseViaRetriever(File file, Track t) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(file.getAbsolutePath());
            if (t.title == null) t.title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            if (t.album == null) t.album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            if (t.artist == null) {
                t.artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                if (t.artist == null || t.artist.trim().length() == 0) {
                    t.artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
                }
            }
            if (t.durationMs == 0) {
                String dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (dur != null) t.durationMs = parseLeadingInt(dur);
            }
            if (t.trackNumber == 0) {
                String trk = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER);
                if (trk != null) t.trackNumber = parseLeadingInt(trk);
            }
            if (t.discNumber == 0) {
                String dsc = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER);
                if (dsc != null) t.discNumber = parseLeadingInt(dsc);
            }
            if (Build.VERSION.SDK_INT >= 31) {
                if (t.sampleRate == 0) {
                    String sr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE);
                    if (sr != null) t.sampleRate = parseLeadingInt(sr);
                }
                if (t.bitsPerSample == 0) {
                    String bps = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE);
                    if (bps != null) t.bitsPerSample = parseLeadingInt(bps);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { mmr.release(); } catch (Throwable ignored) {}
        }
    }

    /* ---------------- Shared Helpers ---------------- */

    private static void applyReplayGainTag(String keyUpper, String val, Track t) {
        if ("REPLAYGAIN_TRACK_GAIN".equals(keyUpper) && Float.isNaN(t.rgTrackGainDb)) {
            t.rgTrackGainDb = parseGainDb(val);
        } else if ("REPLAYGAIN_ALBUM_GAIN".equals(keyUpper) && Float.isNaN(t.rgAlbumGainDb)) {
            t.rgAlbumGainDb = parseGainDb(val);
        } else if ("REPLAYGAIN_TRACK_PEAK".equals(keyUpper) && Float.isNaN(t.rgTrackPeak)) {
            t.rgTrackPeak = parsePeak(val);
        } else if ("REPLAYGAIN_ALBUM_PEAK".equals(keyUpper) && Float.isNaN(t.rgAlbumPeak)) {
            t.rgAlbumPeak = parsePeak(val);
        }
    }

    static float parseGainDb(String raw) {
        if (raw == null) return Float.NaN;
        String s = raw.trim().toLowerCase(Locale.US);
        int dbIdx = s.indexOf("db");
        if (dbIdx >= 0) s = s.substring(0, dbIdx).trim();
        try {
            float v = Float.parseFloat(s);
            return Float.isNaN(v) || Float.isInfinite(v) ? Float.NaN : v;
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    static float parsePeak(String raw) {
        if (raw == null) return Float.NaN;
        try {
            float v = Float.parseFloat(raw.trim());
            return (!Float.isNaN(v) && !Float.isInfinite(v) && v > 0f) ? v : Float.NaN;
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    private static int parseIeeeExt80Rate(byte[] b, int off) {
        int sign = (b[off] & 0x80);
        int exp = ((b[off] & 0x7F) << 8) | (b[off + 1] & 0xFF);
        long mant = 0L;
        for (int i = 2; i < 10; i++) {
            mant = (mant << 8) | (b[off + i] & 0xFF);
        }
        if (sign != 0 || (exp == 0 && mant == 0L) || exp == 0x7FFF) return 0;
        double unsignedMant = (mant >= 0L) ? (double) mant : (double) (mant & 0x7FFFFFFFFFFFFFFFL) + 9223372036854775808.0;
        double val = Math.scalb(unsignedMant, exp - 16383 - 63);
        if (val <= 0.0 || val > 10_000_000.0) return 0;
        return (int) Math.round(val);
    }

    private static int indexOfAscii(byte[] hay, String needle, int from) {
        int nlen = needle.length();
        int limit = hay.length - nlen;
        for (int i = Math.max(0, from); i <= limit; i++) {
            boolean match = true;
            for (int j = 0; j < nlen; j++) {
                if ((hay[i + j] & 0xFF) != (needle.charAt(j) & 0xFF)) {
                    match = false;
                    break;
                }
            }
            if (match) return i;
        }
        return -1;
    }

    private static long readSynchsafe32(byte[] b, int off) {
        return ((long) (b[off] & 0x7F) << 21)
                | ((long) (b[off + 1] & 0x7F) << 14)
                | ((long) (b[off + 2] & 0x7F) << 7)
                | ((long) (b[off + 3] & 0x7F));
    }

    private static int readLe16u(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int readLe32(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static long readLe32u(byte[] b, int off) {
        return readLe32(b, off) & 0xFFFFFFFFL;
    }

    private static long readLe64(byte[] b, int off) {
        return readLe32u(b, off) | (readLe32u(b, off + 4) << 32);
    }

    private static int readBe16u(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    private static long readBe32u(byte[] b, int off) {
        return ((long) (b[off] & 0xFF) << 24)
                | ((long) (b[off + 1] & 0xFF) << 16)
                | ((long) (b[off + 2] & 0xFF) << 8)
                | ((long) (b[off + 3] & 0xFF));
    }

    private static long readBe64(byte[] b, int off) {
        return (readBe32u(b, off) << 32) | readBe32u(b, off + 4);
    }

    private static String trimNulls(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '\0') end--;
        return s.substring(0, end);
    }

    private static String trimNullAndSpace(String s) {
        return trimNulls(s).trim();
    }

    private static int parseLeadingInt(String s) {
        int val = 0;
        boolean found = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                val = val * 10 + (c - '0');
                found = true;
            } else if (found) {
                break;
            }
        }
        return val;
    }

    private static String deriveTitleFromFilename(String name) {
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name;
    }

    private static void closeQuietly(RandomAccessFile raf) {
        if (raf != null) {
            try { raf.close(); } catch (IOException ignored) {}
        }
    }
}
