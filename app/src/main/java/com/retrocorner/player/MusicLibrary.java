package com.retrocorner.player;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class MusicLibrary {
    private static final String CACHE_FILE = "library_cache_v3.bin";
    private static final int CACHE_MAGIC = 0x52434F53;

    private static final String[] COVER_NAMES = {
            "cover.jpg", "cover.jpeg", "cover.png",
            "folder.jpg", "folder.jpeg", "folder.png",
            "front.jpg", "front.png", "album.jpg"
    };

    private static final String[] SKIP_DIRS = {
            "android", ".android_secure", "lost.dir", "x10_backup", "system volume information"
    };

    public static final class Snapshot {
        public final List<Track> tracks;
        public final List<Track.Album> albums;
        public final List<Track.Artist> artists;

        public Snapshot(List<Track> tracks, List<Track.Album> albums, List<Track.Artist> artists) {
            this.tracks = tracks;
            this.albums = albums;
            this.artists = artists;
        }
    }

    public static Snapshot loadCached(Context ctx) {
        File cache = new File(ctx.getFilesDir(), CACHE_FILE);
        if (!cache.exists()) return null;
        DataInputStream in = null;
        try {
            in = new DataInputStream(new BufferedInputStream(new FileInputStream(cache), 16384));
            if (in.readInt() != CACHE_MAGIC) return null;
            int count = in.readInt();
            if (count < 0 || count > 50000) return null;
            List<Track> list = new ArrayList<Track>(count);
            for (int i = 0; i < count; i++) {
                Track t = new Track();
                t.path = in.readUTF();
                t.title = in.readUTF();
                t.artist = in.readUTF();
                t.album = in.readUTF();
                t.trackNumber = in.readInt();
                t.discNumber = in.readInt();
                t.durationMs = in.readInt();
                t.sampleRate = in.readInt();
                t.bitsPerSample = in.readInt();
                t.channels = in.readInt();
                t.isFlac = in.readBoolean();
                t.fileSize = in.readLong();
                t.lastModified = in.readLong();
                t.artOffset = in.readLong();
                t.artLength = in.readInt();
                t.folderArtPath = in.readUTF();
                if (t.folderArtPath.length() == 0) t.folderArtPath = null;
                t.rgTrackGainDb = in.readFloat();
                t.rgAlbumGainDb = in.readFloat();
                t.rgTrackPeak = in.readFloat();
                t.rgAlbumPeak = in.readFloat();
                t.dsdRate = in.readInt();
                String cl = in.readUTF();
                t.codecLabel = cl.length() == 0 ? null : cl;
                if (new File(t.path).exists()) {
                    list.add(t);
                }
            }
            return buildSnapshot(list);
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
    }

    public static Snapshot scan(Context ctx) {
        return scan(ctx, null);
    }

    public static Snapshot scan(Context ctx, Snapshot preloadedCache) {
        Map<String, Track> oldMap = new HashMap<String, Track>();
        Snapshot cached = preloadedCache != null ? preloadedCache : loadCached(ctx);
        if (cached != null) {
            for (Track t : cached.tracks) {
                oldMap.put(t.path, t);
            }
        }

        List<Track> found = new ArrayList<Track>();
        Set<String> seenPaths = new LinkedHashSet<String>();
        for (File root : resolveMusicRoots(ctx)) {
            scanDir(root, oldMap, seenPaths, found, 0);
        }
        mergeFromMediaStore(ctx, oldMap, seenPaths, found);

        Snapshot snap = buildSnapshot(found);
        saveCache(ctx, snap.tracks);
        return snap;
    }

    static String extractVolumeRootFromAppDir(String path) {
        if (path == null || path.length() == 0) return null;
        int idx = path.indexOf("/Android/data/");
        if (idx <= 0) return null;
        return path.substring(0, idx);
    }

    static List<File> resolveMusicRoots(Context ctx) {
        List<File> roots = new ArrayList<File>();
        Set<String> seenCanonical = new LinkedHashSet<String>();

        if (Build.VERSION.SDK_INT >= 30 && ctx != null) {
            try {
                StorageManager sm = (StorageManager) ctx.getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    for (StorageVolume vol : sm.getStorageVolumes()) {
                        String state = vol.getState();
                        if (!Environment.MEDIA_MOUNTED.equals(state)
                                && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) {
                            continue;
                        }
                        File dir = vol.getDirectory();
                        if (dir != null && dir.exists()) {
                            addUniqueRoot(dir, roots, seenCanonical);
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        if (ctx != null) {
            try {
                File[] appDirs = ctx.getExternalFilesDirs(null);
                if (appDirs != null) {
                    for (File appDir : appDirs) {
                        if (appDir == null) continue;
                        String rootPath = extractVolumeRootFromAppDir(appDir.getAbsolutePath());
                        if (rootPath != null) {
                            File root = new File(rootPath);
                            if (root.exists()) {
                                addUniqueRoot(root, roots, seenCanonical);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        File ext = Environment.getExternalStorageDirectory();
        if (ext != null && ext.exists()) {
            addUniqueRoot(ext, roots, seenCanonical);
        } else {
            File sd = new File("/sdcard");
            if (sd.exists()) addUniqueRoot(sd, roots, seenCanonical);
        }

        File storageDir = new File("/storage");
        File[] volumes = storageDir.listFiles();
        if (volumes != null) {
            for (File v : volumes) {
                if (!v.isDirectory()) continue;
                String name = v.getName();
                if ("emulated".equals(name) || "self".equals(name) || "sdcard0".equals(name)) {
                    continue;
                }
                addUniqueRoot(v, roots, seenCanonical);
            }
        }
        return roots;
    }

    private static void mergeFromMediaStore(
            Context ctx, Map<String, Track> oldMap, Set<String> seenPaths, List<Track> out) {
        if (ctx == null) return;
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Audio.Media.DATA},
                    null, null, null);
            if (c == null) return;
            while (c.moveToNext()) {
                String rawPath = c.getString(0);
                if (rawPath == null || rawPath.length() == 0) continue;
                File f = new File(rawPath);
                if (!f.isFile() || !f.canRead() || !isSupportedAudio(f.getName())) continue;
                if (!seenPaths.add(canonicalOrAbsolute(f))) continue;

                String folderArt = null;
                File parent = f.getParentFile();
                if (parent != null) {
                    File[] siblings = parent.listFiles();
                    if (siblings != null) {
                        folderArt = findFolderArt(siblings);
                    }
                }
                String path = f.getAbsolutePath();
                Track existing = oldMap.get(path);
                if (existing != null && existing.fileSize == f.length() && existing.lastModified == f.lastModified()) {
                    existing.folderArtPath = folderArt;
                    out.add(existing);
                } else {
                    out.add(FlacMetadataParser.parse(f, folderArt));
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try { c.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String canonicalOrAbsolute(File f) {
        try {
            return f.getCanonicalPath();
        } catch (IOException e) {
            return f.getAbsolutePath();
        }
    }

    private static void addUniqueRoot(File dir, List<File> out, Set<String> seenCanonical) {
        if (seenCanonical.add(canonicalOrAbsolute(dir))) {
            out.add(dir);
        }
    }

    private static void scanDir(File dir, Map<String, Track> oldMap, Set<String> seenPaths, List<Track> out, int depth) {
        if (depth > 8) return;
        File[] children = dir.listFiles();
        if (children == null) return;

        String folderArt = findFolderArt(children);
        for (File f : children) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (!shouldSkipDir(name)) {
                    scanDir(f, oldMap, seenPaths, out, depth + 1);
                }
            } else if (isSupportedAudio(name)) {
                if (!seenPaths.add(canonicalOrAbsolute(f))) continue;
                String path = f.getAbsolutePath();
                Track existing = oldMap.get(path);
                if (existing != null && existing.fileSize == f.length() && existing.lastModified == f.lastModified()) {
                    existing.folderArtPath = folderArt;
                    out.add(existing);
                } else {
                    out.add(FlacMetadataParser.parse(f, folderArt));
                }
            }
        }
    }

    private static boolean shouldSkipDir(String name) {
        String lower = name.toLowerCase(Locale.US);
        for (String skip : SKIP_DIRS) {
            if (skip.equals(lower)) return true;
        }
        return false;
    }

    private static String findFolderArt(File[] files) {
        for (String target : COVER_NAMES) {
            for (File f : files) {
                if (!f.isDirectory() && f.getName().equalsIgnoreCase(target)) {
                    return f.getAbsolutePath();
                }
            }
        }
        return null;
    }

    public static boolean isSupportedAudio(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".flac")
                || lower.endsWith(".wav")
                || lower.endsWith(".aiff")
                || lower.endsWith(".aif")
                || lower.endsWith(".aifc")
                || lower.endsWith(".dsf")
                || lower.endsWith(".dff")
                || lower.endsWith(".mp3")
                || lower.endsWith(".ogg")
                || lower.endsWith(".opus")
                || lower.endsWith(".m4a")
                || lower.endsWith(".aac");
    }

    static Snapshot buildSnapshot(List<Track> rawTracks) {
        List<Track> tracks = new ArrayList<Track>(rawTracks);
        Collections.sort(tracks, new Comparator<Track>() {
            @Override
            public int compare(Track a, Track b) {
                String ta = a.title != null ? a.title : "";
                String tb = b.title != null ? b.title : "";
                int cmp = ta.compareToIgnoreCase(tb);
                if (cmp != 0) return cmp;
                return a.path.compareToIgnoreCase(b.path);
            }
        });

        Map<String, String> albumDisplayNames = new LinkedHashMap<String, String>();
        Map<String, List<Track>> byAlbum = new LinkedHashMap<String, List<Track>>();
        for (Track t : tracks) {
            String trimmed = t.album != null ? t.album.trim() : "";
            String display = trimmed.length() > 0 ? trimmed : "Singles";
            String key = display.toLowerCase(Locale.US);
            if (!albumDisplayNames.containsKey(key)) {
                albumDisplayNames.put(key, display);
            }
            List<Track> list = byAlbum.get(key);
            if (list == null) {
                list = new ArrayList<Track>();
                byAlbum.put(key, list);
            }
            list.add(t);
        }

        List<Track.Album> albums = new ArrayList<Track.Album>(byAlbum.size());
        for (Map.Entry<String, List<Track>> e : byAlbum.entrySet()) {
            List<Track> atracks = e.getValue();
            Collections.sort(atracks, new Comparator<Track>() {
                @Override
                public int compare(Track a, Track b) {
                    int da = a.discNumber > 0 ? a.discNumber : 1;
                    int db = b.discNumber > 0 ? b.discNumber : 1;
                    if (da != db) return da - db;
                    if (a.trackNumber != b.trackNumber) {
                        if (a.trackNumber == 0) return 1;
                        if (b.trackNumber == 0) return -1;
                        return a.trackNumber - b.trackNumber;
                    }
                    String ta = a.title != null ? a.title : "";
                    String tb = b.title != null ? b.title : "";
                    return ta.compareToIgnoreCase(tb);
                }
            });

            Track.Album album = new Track.Album();
            album.name = albumDisplayNames.get(e.getKey());
            album.tracks = atracks;
            for (Track t : atracks) {
                if (album.artist == null && t.artist != null && t.artist.length() > 0) {
                    album.artist = t.artist;
                }
                if (album.artLength == 0 && t.artLength > 0) {
                    album.coverTrackPath = t.path;
                    album.artOffset = t.artOffset;
                    album.artLength = t.artLength;
                }
                if (album.folderArtPath == null && t.folderArtPath != null) {
                    album.folderArtPath = t.folderArtPath;
                }
            }
            if (album.artist == null) album.artist = "";
            albums.add(album);
        }

        Collections.sort(albums, new Comparator<Track.Album>() {
            @Override
            public int compare(Track.Album a, Track.Album b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });

        Map<String, String> artistDisplayNames = new LinkedHashMap<String, String>();
        Map<String, List<Track>> byArtist = new LinkedHashMap<String, List<Track>>();
        for (Track t : tracks) {
            String trimmed = t.artist != null ? t.artist.trim() : "";
            boolean isUnknown = trimmed.length() == 0 || "Unknown Artist".equalsIgnoreCase(trimmed);
            String key = isUnknown ? "" : trimmed.toLowerCase(Locale.US);
            if (!artistDisplayNames.containsKey(key)) {
                artistDisplayNames.put(key, isUnknown ? "Unknown Artist" : trimmed);
            }
            List<Track> list = byArtist.get(key);
            if (list == null) {
                list = new ArrayList<Track>();
                byArtist.put(key, list);
            }
            list.add(t);
        }

        List<Track.Artist> artists = new ArrayList<Track.Artist>(byArtist.size());
        for (Map.Entry<String, List<Track>> e : byArtist.entrySet()) {
            List<Track> arTracks = e.getValue();
            Collections.sort(arTracks, new Comparator<Track>() {
                @Override
                public int compare(Track a, Track b) {
                    String aa = a.album != null ? a.album : "";
                    String ab = b.album != null ? b.album : "";
                    int albumCmp = aa.compareToIgnoreCase(ab);
                    if (albumCmp != 0) return albumCmp;
                    int da = a.discNumber > 0 ? a.discNumber : 1;
                    int db = b.discNumber > 0 ? b.discNumber : 1;
                    if (da != db) return da - db;
                    if (a.trackNumber != b.trackNumber) {
                        if (a.trackNumber == 0) return 1;
                        if (b.trackNumber == 0) return -1;
                        return a.trackNumber - b.trackNumber;
                    }
                    String ta = a.title != null ? a.title : "";
                    String tb = b.title != null ? b.title : "";
                    return ta.compareToIgnoreCase(tb);
                }
            });

            Track.Artist artist = new Track.Artist();
            artist.name = artistDisplayNames.get(e.getKey());
            artist.tracks = arTracks;
            Set<String> albumKeys = new LinkedHashSet<String>();
            for (Track t : arTracks) {
                String alb = (t.album != null && t.album.trim().length() > 0)
                        ? t.album.trim().toLowerCase(Locale.US)
                        : "singles";
                albumKeys.add(alb);
                if (artist.artLength == 0 && t.artLength > 0) {
                    artist.coverTrackPath = t.path;
                    artist.artOffset = t.artOffset;
                    artist.artLength = t.artLength;
                }
                if (artist.folderArtPath == null && t.folderArtPath != null) {
                    artist.folderArtPath = t.folderArtPath;
                }
            }
            artist.albumCount = albumKeys.size();
            artists.add(artist);
        }

        Collections.sort(artists, new Comparator<Track.Artist>() {
            @Override
            public int compare(Track.Artist a, Track.Artist b) {
                boolean ua = "Unknown Artist".equals(a.name);
                boolean ub = "Unknown Artist".equals(b.name);
                if (ua != ub) return ua ? 1 : -1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });

        return new Snapshot(tracks, albums, artists);
    }

    private static void saveCache(Context ctx, List<Track> tracks) {
        File cache = new File(ctx.getFilesDir(), CACHE_FILE);
        File tmp = new File(cache.getAbsolutePath() + ".tmp");
        boolean wroteTmp = writeCacheBinary(tmp, tracks);
        if (wroteTmp) {
            if (tmp.renameTo(cache)) {
                return;
            }
            cache.delete();
            if (tmp.renameTo(cache)) {
                return;
            }
            tmp.delete();
        }
        writeCacheBinary(cache, tracks);
    }

    private static boolean writeCacheBinary(File target, List<Track> tracks) {
        DataOutputStream out = null;
        try {
            out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(target), 16384));
            out.writeInt(CACHE_MAGIC);
            out.writeInt(tracks.size());
            for (Track t : tracks) {
                out.writeUTF(t.path != null ? t.path : "");
                out.writeUTF(t.title != null ? t.title : "");
                out.writeUTF(t.artist != null ? t.artist : "");
                out.writeUTF(t.album != null ? t.album : "");
                out.writeInt(t.trackNumber);
                out.writeInt(t.discNumber);
                out.writeInt(t.durationMs);
                out.writeInt(t.sampleRate);
                out.writeInt(t.bitsPerSample);
                out.writeInt(t.channels);
                out.writeBoolean(t.isFlac);
                out.writeLong(t.fileSize);
                out.writeLong(t.lastModified);
                out.writeLong(t.artOffset);
                out.writeInt(t.artLength);
                out.writeUTF(t.folderArtPath != null ? t.folderArtPath : "");
                out.writeFloat(t.rgTrackGainDb);
                out.writeFloat(t.rgAlbumGainDb);
                out.writeFloat(t.rgTrackPeak);
                out.writeFloat(t.rgAlbumPeak);
                out.writeInt(t.dsdRate);
                out.writeUTF(t.codecLabel != null ? t.codecLabel : "");
            }
            out.flush();
            return true;
        } catch (IOException ignored) {
            return false;
        } finally {
            if (out != null) {
                try { out.close(); } catch (IOException ignored) {}
            }
        }
    }

    /** Loads downsampled album art safely. */
    public static Bitmap loadArtBitmap(String trackPath, long artOffset, int artLength, String folderArtPath, int targetPx) {
        byte[] embedded = null;
        if (trackPath != null && artLength > 0 && artLength <= 8 * 1024 * 1024) {
            RandomAccessFile raf = null;
            try {
                raf = new RandomAccessFile(trackPath, "r");
                raf.seek(artOffset);
                embedded = new byte[artLength];
                raf.readFully(embedded);
            } catch (Throwable ignored) {
                embedded = null;
            } finally {
                if (raf != null) {
                    try { raf.close(); } catch (IOException ignored) {}
                }
            }
        }

        if (embedded != null) {
            Bitmap bmp = decodeSampledBytes(embedded, targetPx);
            if (bmp != null) return bmp;
        }

        if (folderArtPath != null) {
            Bitmap bmp = decodeSampledFile(folderArtPath, targetPx);
            if (bmp != null) return bmp;
        }

        if (trackPath != null) {
            String lower = trackPath.toLowerCase(Locale.US);
            if (!lower.endsWith(".flac") && !lower.endsWith(".dsf") && !lower.endsWith(".dff")) {
                MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                try {
                    mmr.setDataSource(trackPath);
                    byte[] pic = mmr.getEmbeddedPicture();
                    if (pic != null) return decodeSampledBytes(pic, targetPx);
                } catch (Throwable ignored) {
                } finally {
                    try { mmr.release(); } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static Bitmap decodeSampledBytes(byte[] data, int targetPx) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        opts.inSampleSize = calcSampleSize(opts.outWidth, opts.outHeight, targetPx);
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    private static Bitmap decodeSampledFile(String path, int targetPx) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        opts.inSampleSize = calcSampleSize(opts.outWidth, opts.outHeight, targetPx);
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(path, opts);
    }

    private static int calcSampleSize(int w, int h, int target) {
        int inSample = 1;
        if (w > target || h > target) {
            int halfW = w / 2;
            int halfH = h / 2;
            while ((halfW / inSample) >= target && (halfH / inSample) >= target) {
                inSample *= 2;
            }
        }
        return inSample;
    }
}
