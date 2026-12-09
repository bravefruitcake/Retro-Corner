package com.retrocorner.player;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Binary persistence and in-memory helpers for user playlists.
 */
public final class PlaylistStore {
    private static final String STORE_FILE = "playlists_v1.bin";
    private static final int MAGIC = 0x5243504C; // "RCPL"
    private static final int VERSION = 1;
    private static final int MAX_PLAYLISTS = 10000;
    private static final int MAX_TRACKS_PER_PLAYLIST = 50000;

    private PlaylistStore() {}

    public static List<Playlist> load(Context ctx) {
        if (ctx == null) return new ArrayList<Playlist>();
        return loadFromFile(new File(ctx.getFilesDir(), STORE_FILE));
    }

    static List<Playlist> loadFromFile(File file) {
        List<Playlist> result = new ArrayList<Playlist>();
        if (file == null || !file.exists()) return result;
        DataInputStream in = null;
        try {
            in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 16384));
            if (in.readInt() != MAGIC) return result;
            int version = in.readInt();
            if (version != VERSION) return result;
            int count = in.readInt();
            if (count < 0 || count > MAX_PLAYLISTS) return result;
            for (int i = 0; i < count; i++) {
                Playlist pl = new Playlist();
                pl.id = in.readUTF();
                pl.name = in.readUTF();
                pl.createdAt = in.readLong();
                pl.updatedAt = in.readLong();
                int trackCount = in.readInt();
                if (trackCount < 0 || trackCount > MAX_TRACKS_PER_PLAYLIST) {
                    return new ArrayList<Playlist>();
                }
                List<String> paths = new ArrayList<String>(trackCount);
                for (int j = 0; j < trackCount; j++) {
                    String path = in.readUTF();
                    if (path.length() > 0) {
                        paths.add(path);
                    }
                }
                pl.trackPaths = paths;
                if (pl.id.length() > 0 && pl.name.length() > 0) {
                    result.add(pl);
                }
            }
            return result;
        } catch (IOException e) {
            return new ArrayList<Playlist>();
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
    }

    public static void save(Context ctx, List<Playlist> playlists) {
        if (ctx == null) return;
        saveToFile(new File(ctx.getFilesDir(), STORE_FILE), playlists);
    }

    static void saveToFile(File file, List<Playlist> playlists) {
        if (file == null) return;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        List<Playlist> safeList = playlists != null ? playlists : Collections.<Playlist>emptyList();
        File tmpFile = new File(file.getAbsolutePath() + ".tmp");
        boolean wroteTmp = writeBinary(tmpFile, safeList);
        if (wroteTmp) {
            if (tmpFile.renameTo(file)) {
                return;
            }
            file.delete();
            if (tmpFile.renameTo(file)) {
                return;
            }
            tmpFile.delete();
        }
        writeBinary(file, safeList);
    }

    private static boolean writeBinary(File target, List<Playlist> playlists) {
        DataOutputStream out = null;
        try {
            out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(target), 16384));
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            int count = Math.min(playlists.size(), MAX_PLAYLISTS);
            out.writeInt(count);
            for (int i = 0; i < count; i++) {
                Playlist pl = playlists.get(i);
                out.writeUTF(pl.id != null ? pl.id : "");
                out.writeUTF(pl.name != null ? pl.name : "");
                out.writeLong(pl.createdAt);
                out.writeLong(pl.updatedAt);
                List<String> paths = pl.trackPaths != null ? pl.trackPaths : Collections.<String>emptyList();
                int pCount = Math.min(paths.size(), MAX_TRACKS_PER_PLAYLIST);
                out.writeInt(pCount);
                for (int j = 0; j < pCount; j++) {
                    String path = paths.get(j);
                    out.writeUTF(path != null ? path : "");
                }
            }
            out.flush();
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            if (out != null) {
                try { out.close(); } catch (IOException ignored) {}
            }
        }
    }

    public static Playlist createPlaylist(List<Playlist> playlists, String name, List<String> initialTrackPaths) {
        if (name == null) return null;
        String trimmed = name.trim();
        if (trimmed.length() == 0) return null;
        long now = System.currentTimeMillis();
        List<String> paths = new ArrayList<String>();
        if (initialTrackPaths != null) {
            for (String p : initialTrackPaths) {
                if (p != null && p.length() > 0) {
                    paths.add(p);
                }
            }
        }
        Playlist pl = new Playlist(UUID.randomUUID().toString(), trimmed, paths, now, now);
        if (playlists != null) {
            playlists.add(pl);
        }
        return pl;
    }

    public static boolean addTrack(Playlist playlist, String trackPath) {
        if (playlist == null || trackPath == null || trackPath.length() == 0) return false;
        if (playlist.trackPaths == null) {
            playlist.trackPaths = new ArrayList<String>();
        }
        if (playlist.trackPaths.contains(trackPath)) {
            return false;
        }
        playlist.trackPaths.add(trackPath);
        playlist.updatedAt = System.currentTimeMillis();
        return true;
    }

    public static boolean removeTrackAt(Playlist playlist, int index) {
        if (playlist == null || playlist.trackPaths == null) return false;
        if (index < 0 || index >= playlist.trackPaths.size()) return false;
        playlist.trackPaths.remove(index);
        playlist.updatedAt = System.currentTimeMillis();
        return true;
    }

    public static boolean renamePlaylist(Playlist playlist, String newName) {
        if (playlist == null || newName == null) return false;
        String trimmed = newName.trim();
        if (trimmed.length() == 0) return false;
        playlist.name = trimmed;
        playlist.updatedAt = System.currentTimeMillis();
        return true;
    }

    public static boolean deletePlaylist(List<Playlist> playlists, String playlistId) {
        if (playlists == null || playlistId == null) return false;
        for (int i = 0; i < playlists.size(); i++) {
            Playlist pl = playlists.get(i);
            if (playlistId.equals(pl.id)) {
                playlists.remove(i);
                return true;
            }
        }
        return false;
    }

    public static Map<String, Track> indexTracksByPath(List<Track> libraryTracks) {
        Map<String, Track> map = new LinkedHashMap<String, Track>();
        if (libraryTracks == null) return map;
        for (Track t : libraryTracks) {
            if (t != null && t.path != null && t.path.length() > 0) {
                map.put(t.path, t);
            }
        }
        return map;
    }

    public static List<Track> resolveTracks(Playlist playlist, Map<String, Track> tracksByPath) {
        List<Track> resolved = new ArrayList<Track>();
        if (playlist == null || playlist.trackPaths == null || tracksByPath == null) return resolved;
        for (String path : playlist.trackPaths) {
            Track t = tracksByPath.get(path);
            if (t != null) {
                resolved.add(t);
            }
        }
        return resolved;
    }
}
