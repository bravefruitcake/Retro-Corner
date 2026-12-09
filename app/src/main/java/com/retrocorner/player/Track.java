package com.retrocorner.player;

import java.util.List;
import java.util.Locale;

public final class Track {
    public String path;
    public String title;
    public String artist;
    public String album;
    public int trackNumber;
    public int discNumber;
    public int durationMs;
    public int sampleRate;
    public int bitsPerSample;
    public int channels;
    public boolean isFlac;
    public long fileSize;
    public long lastModified;

    /** Embedded picture offset/length, or 0 when none. */
    public long artOffset;
    public int artLength;
    /** Folder cover path fallback (e.g. cover.jpg). */
    public String folderArtPath;

    /** Optional ReplayGain tags (Float.NaN when absent). */
    public float rgTrackGainDb = Float.NaN;
    public float rgAlbumGainDb = Float.NaN;
    public float rgTrackPeak = Float.NaN;
    public float rgAlbumPeak = Float.NaN;

    /** DSD multiplier (64, 128, 256, 512) or 0 for PCM/encoded tracks. */
    public int dsdRate = 0;
    /** Optional codec override (e.g. "ALAC" for ALAC inside .m4a). */
    public String codecLabel = null;

    public String getSubtitle() {
        boolean hasArtist = artist != null && artist.length() > 0 && !"Unknown Artist".equals(artist);
        boolean hasAlbum = album != null && album.length() > 0 && !"Unknown Album".equals(album);
        if (hasArtist && hasAlbum) return artist + " - " + album;
        if (hasAlbum) return album;
        if (hasArtist) return artist;
        return "";
    }

    public String getFormatLabel() {
        String ext = isFlac ? "FLAC"
                : (codecLabel != null && codecLabel.length() > 0 ? codecLabel : getExtUpper());
        if (dsdRate > 0) {
            if (sampleRate > 0) {
                String mhzStr = String.format(Locale.US, "%.1f MHz", sampleRate / 1_000_000.0f);
                return "DSD" + dsdRate + " \u00B7 " + mhzStr + " " + getExtUpper();
            }
            return "DSD" + dsdRate + " " + getExtUpper();
        }
        if (sampleRate > 0) {
            String rateStr;
            if (sampleRate % 1000 == 0) {
                rateStr = (sampleRate / 1000) + " kHz";
            } else {
                rateStr = String.format(Locale.US, "%.1f kHz", sampleRate / 1000.0f);
            }
            if (bitsPerSample > 0) {
                return bitsPerSample + "-bit \u00B7 " + rateStr + " " + ext;
            }
            return rateStr + " " + ext;
        }
        return ext;
    }

    private String getExtUpper() {
        if (path == null) return "AUDIO";
        int dot = path.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < path.length()) {
            return path.substring(dot + 1).toUpperCase(Locale.US);
        }
        return "AUDIO";
    }

    public static String formatTime(int ms) {
        if (ms < 0) ms = 0;
        int totalSec = ms / 1000;
        int min = totalSec / 60;
        int sec = totalSec % 60;
        if (min >= 60) {
            int hr = min / 60;
            min = min % 60;
            return String.format(Locale.US, "%d:%02d:%02d", hr, min, sec);
        }
        return String.format(Locale.US, "%02d:%02d", min, sec);
    }

    public static final class Album {
        public String name;
        public String artist;
        public String coverTrackPath;
        public long artOffset;
        public int artLength;
        public String folderArtPath;
        public List<Track> tracks;
    }

    public static final class Artist {
        public String name;
        public String coverTrackPath;
        public long artOffset;
        public int artLength;
        public String folderArtPath;
        public int albumCount;
        public List<Track> tracks;
    }
}
