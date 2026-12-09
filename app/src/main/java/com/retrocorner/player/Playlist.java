package com.retrocorner.player;

import java.util.ArrayList;
import java.util.List;

/**
 * User-created or imported playlist referencing library track file paths in playback order.
 */
public final class Playlist {
    public String id;
    public String name;
    public List<String> trackPaths;
    public long createdAt;
    public long updatedAt;

    public Playlist() {
        this.trackPaths = new ArrayList<String>();
    }

    public Playlist(String id, String name, List<String> trackPaths, long createdAt, long updatedAt) {
        this.id = id;
        this.name = name;
        this.trackPaths = trackPaths != null ? new ArrayList<String>(trackPaths) : new ArrayList<String>();
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
}
