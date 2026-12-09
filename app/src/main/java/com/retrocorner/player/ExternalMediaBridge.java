package com.retrocorner.player;

import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Observes active external app MediaSessions via NotificationListenerService + MediaSessionManager
 * and bridges playback metadata and transport controls into RetroCorner's Now Playing UI.
 */
public final class ExternalMediaBridge {
    public interface Listener {
        void onExternalMediaChanged(ExternalMediaState state);
    }

    private static volatile ExternalMediaBridge sInstance;

    private final Context mAppContext;
    private final ComponentName mListenerComponent;
    private final MediaSessionManager mSessionManager;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> mListeners = new CopyOnWriteArrayList<Listener>();
    private final Map<String, String> mAppLabelCache = new HashMap<String, String>();

    private boolean mSessionsListenerRegistered = false;
    private MediaController mActiveController;
    private volatile ExternalMediaState mCurrentState;
    private String mCachedNotifArtKey;
    private Bitmap mCachedNotifArtBitmap;

    private final MediaSessionManager.OnActiveSessionsChangedListener mActiveSessionsListener =
            new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override
                public void onActiveSessionsChanged(List<MediaController> controllers) {
                    onControllersUpdated(controllers);
                }
            };

    private final MediaController.Callback mControllerCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            publishCurrentControllerState();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            publishCurrentControllerState();
        }

        @Override
        public void onSessionDestroyed() {
            refreshSessions();
        }
    };

    private ExternalMediaBridge(Context ctx) {
        mAppContext = ctx.getApplicationContext();
        mListenerComponent = new ComponentName(mAppContext, MediaNotificationListener.class);
        mSessionManager = (MediaSessionManager) mAppContext.getSystemService(Context.MEDIA_SESSION_SERVICE);
    }

    public static ExternalMediaBridge getInstance(Context ctx) {
        ExternalMediaBridge inst = sInstance;
        if (inst == null) {
            synchronized (ExternalMediaBridge.class) {
                inst = sInstance;
                if (inst == null) {
                    inst = new ExternalMediaBridge(ctx);
                    sInstance = inst;
                }
            }
        }
        return inst;
    }

    public static void onNotificationEvent(final Context ctx) {
        if (ctx == null) return;
        final ExternalMediaBridge bridge = getInstance(ctx);
        bridge.mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                bridge.refreshSessions();
            }
        });
    }

    public static void stopActiveIfAny(final Context ctx) {
        if (ctx == null) return;
        ExternalMediaBridge bridge = getInstance(ctx);
        bridge.stopExternalPlayback();
    }

    public static boolean shouldDisplayExternal(
            ExternalMediaState ext,
            boolean localPlaying,
            boolean currentlyShowingExternal,
            long nowUptimeMs,
            long suppressExternalUntilMs) {
        if (ext == null) return false;
        if (nowUptimeMs < suppressExternalUntilMs) return false;
        if (ext.isPlaying) return !localPlaying;
        if (localPlaying) return false;
        return currentlyShowingExternal;
    }

    public void addListener(Listener l) {
        if (l == null) return;
        mListeners.addIfAbsent(l);
        l.onExternalMediaChanged(mCurrentState);
    }

    public void removeListener(Listener l) {
        if (l != null) {
            mListeners.remove(l);
        }
    }

    public void startMonitoring() {
        refreshSessions();
    }

    public void stopMonitoring() {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                unregisterSessionsListener();
                setActiveController(null);
                mCurrentState = null;
            }
        });
    }

    public void refreshSessions() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mMainHandler.post(new Runnable() {
                @Override
                public void run() {
                    refreshSessions();
                }
            });
            return;
        }
        if (mSessionManager == null || !MediaNotificationListener.isAccessGranted(mAppContext)) {
            unregisterSessionsListener();
            setActiveController(null);
            dispatchState(null);
            return;
        }

        if (!mSessionsListenerRegistered) {
            try {
                mSessionManager.addOnActiveSessionsChangedListener(
                        mActiveSessionsListener, mListenerComponent, mMainHandler);
                mSessionsListenerRegistered = true;
            } catch (SecurityException ignored) {
                return;
            } catch (Throwable ignored) {
                return;
            }
        }

        try {
            List<MediaController> list = mSessionManager.getActiveSessions(mListenerComponent);
            onControllersUpdated(list);
        } catch (SecurityException ignored) {
            unregisterSessionsListener();
            setActiveController(null);
            dispatchState(null);
        } catch (Throwable ignored) {}
    }

    private void unregisterSessionsListener() {
        if (mSessionsListenerRegistered && mSessionManager != null) {
            try {
                mSessionManager.removeOnActiveSessionsChangedListener(mActiveSessionsListener);
            } catch (Throwable ignored) {}
            mSessionsListenerRegistered = false;
        }
    }

    boolean isTrackingPackage(String pkg) {
        ExternalMediaState st = mCurrentState;
        return st != null && st.packageName.equals(pkg);
    }

    public ExternalMediaState getCurrentState() {
        return mCurrentState;
    }

    private void onControllersUpdated(List<MediaController> controllers) {
        String selfPkg = mAppContext.getPackageName();
        MediaController bestPlaying = null;
        int bestPlayingRank = -1;
        MediaController pinnedMatch = null;
        MediaController bestTitled = null;
        int bestTitledRank = -1;

        MediaSession.Token prevToken = mActiveController != null ? mActiveController.getSessionToken() : null;

        if (controllers != null) {
            for (MediaController mc : controllers) {
                if (mc == null) continue;
                String pkg = mc.getPackageName();
                if (pkg == null || pkg.equals(selfPkg)) continue;

                PlaybackState pb = mc.getPlaybackState();
                MediaMetadata meta = mc.getMetadata();
                int st = pb != null ? pb.getState() : PlaybackState.STATE_NONE;
                int rank = ExternalMediaState.rankPlaybackState(st);
                String title = extractTitle(meta);
                boolean hasTitle = !title.isEmpty();

                boolean deadOrEmpty = (pb == null
                        || st == PlaybackState.STATE_NONE
                        || st == PlaybackState.STATE_STOPPED) && !hasTitle;
                if (deadOrEmpty) continue;

                if (ExternalMediaState.isActivePlayingState(st) && rank > bestPlayingRank) {
                    bestPlaying = mc;
                    bestPlayingRank = rank;
                }

                if (prevToken != null && prevToken.equals(mc.getSessionToken())
                        && (hasTitle || st == PlaybackState.STATE_PAUSED)) {
                    pinnedMatch = mc;
                }

                if (hasTitle && rank > bestTitledRank) {
                    bestTitled = mc;
                    bestTitledRank = rank;
                }
            }
        }

        MediaController chosen = bestPlaying != null
                ? bestPlaying
                : (pinnedMatch != null ? pinnedMatch : bestTitled);

        setActiveController(chosen);
        publishCurrentControllerState();
    }

    private void setActiveController(MediaController next) {
        MediaSession.Token curTok = mActiveController != null ? mActiveController.getSessionToken() : null;
        MediaSession.Token nextTok = next != null ? next.getSessionToken() : null;
        if (mActiveController == next || (curTok != null && Objects.equals(curTok, nextTok))) {
            return;
        }
        if (mActiveController != null) {
            try {
                mActiveController.unregisterCallback(mControllerCallback);
            } catch (Throwable ignored) {}
        }
        mActiveController = next;
        if (mActiveController != null) {
            try {
                mActiveController.registerCallback(mControllerCallback, mMainHandler);
            } catch (Throwable ignored) {}
        }
    }

    private void publishCurrentControllerState() {
        MediaController mc = mActiveController;
        if (mc == null) {
            dispatchState(null);
            return;
        }
        ExternalMediaState snapshot = buildState(mc);
        dispatchState(snapshot);
    }

    private ExternalMediaState buildState(MediaController mc) {
        String pkg = mc.getPackageName() != null ? mc.getPackageName() : "";
        String appLabel = resolveAppLabel(pkg);

        MediaMetadata meta = mc.getMetadata();
        PlaybackState pb = mc.getPlaybackState();

        String title = extractTitle(meta);
        String artist = extractString(meta, MediaMetadata.METADATA_KEY_ARTIST);
        if (artist.isEmpty()) {
            artist = extractString(meta, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        }
        if (artist.isEmpty()) {
            artist = extractString(meta, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        }
        String album = extractString(meta, MediaMetadata.METADATA_KEY_ALBUM);
        if (title.isEmpty()) {
            title = !appLabel.isEmpty() ? appLabel : pkg;
        }

        long durationMs = 0L;
        if (meta != null) {
            durationMs = Math.max(0L, meta.getLong(MediaMetadata.METADATA_KEY_DURATION));
        }

        int pbState = pb != null ? pb.getState() : PlaybackState.STATE_NONE;
        boolean playing = ExternalMediaState.isActivePlayingState(pbState);
        long basePos = pb != null ? Math.max(0L, pb.getPosition()) : 0L;
        long updateTime = pb != null ? pb.getLastPositionUpdateTime() : 0L;
        float speed = pb != null ? pb.getPlaybackSpeed() : (playing ? 1.0f : 0.0f);
        long actions = pb != null ? pb.getActions() : 0L;

        String artUri = extractFirstNonEmptyUri(meta);
        Bitmap artwork = extractBitmap(meta);
        if (artwork == null) {
            String notifKey = pkg + ":" + title + ":" + album;
            if (notifKey.equals(mCachedNotifArtKey)
                    && mCachedNotifArtBitmap != null
                    && !mCachedNotifArtBitmap.isRecycled()) {
                artwork = mCachedNotifArtBitmap;
            } else {
                artwork = MediaNotificationListener.findNotificationArt(mAppContext, pkg);
                if (artwork != null && !artwork.isRecycled()) {
                    mCachedNotifArtKey = notifKey;
                    mCachedNotifArtBitmap = artwork;
                }
            }
        }

        PendingIntent pi = null;
        try {
            pi = mc.getSessionActivity();
        } catch (Throwable ignored) {}
        if (pi == null) {
            pi = MediaNotificationListener.findNotificationContentIntent(pkg);
        }

        String artKey = "ext:" + pkg + ":" + title + ":" + album + ":" + artUri
                + ":" + (artwork != null ? 1 : 0);

        return new ExternalMediaState(
                pkg, appLabel, title, artist, album,
                playing, pbState, basePos, updateTime, speed, durationMs, actions,
                artwork, artUri, artKey, pi);
    }

    private static String extractTitle(MediaMetadata meta) {
        String t = extractString(meta, MediaMetadata.METADATA_KEY_TITLE);
        if (t.isEmpty()) {
            t = extractString(meta, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        }
        return t;
    }

    private static String extractString(MediaMetadata meta, String key) {
        if (meta == null) return "";
        try {
            CharSequence cs = meta.getText(key);
            if (cs != null) return cs.toString().trim();
        } catch (Throwable ignored) {}
        return "";
    }

    private static Bitmap extractBitmap(MediaMetadata meta) {
        if (meta == null) return null;
        String[] keys = new String[]{
                MediaMetadata.METADATA_KEY_ALBUM_ART,
                MediaMetadata.METADATA_KEY_ART,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON
        };
        for (String k : keys) {
            try {
                Bitmap b = meta.getBitmap(k);
                if (b != null && !b.isRecycled()) return b;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static String extractFirstNonEmptyUri(MediaMetadata meta) {
        if (meta == null) return "";
        String[] keys = new String[]{
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
        };
        for (String k : keys) {
            String u = extractString(meta, k);
            if (!u.isEmpty()) return u;
        }
        return "";
    }

    private String resolveAppLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        synchronized (mAppLabelCache) {
            String cached = mAppLabelCache.get(pkg);
            if (cached != null) return cached;
        }
        String label = pkg;
        try {
            PackageManager pm = mAppContext.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null && cs.length() > 0) {
                label = cs.toString();
            }
        } catch (Throwable ignored) {}
        synchronized (mAppLabelCache) {
            mAppLabelCache.put(pkg, label);
        }
        return label;
    }

    private void dispatchState(final ExternalMediaState state) {
        mCurrentState = state;
        for (Listener l : mListeners) {
            try {
                l.onExternalMediaChanged(state);
            } catch (Throwable ignored) {}
        }
    }

    public void togglePlayPause() {
        MediaController mc = mActiveController;
        if (mc == null) return;
        try {
            PlaybackState pb = mc.getPlaybackState();
            int st = pb != null ? pb.getState() : PlaybackState.STATE_NONE;
            MediaController.TransportControls tc = mc.getTransportControls();
            if (ExternalMediaState.isActivePlayingState(st)) {
                tc.pause();
            } else {
                tc.play();
            }
        } catch (Throwable ignored) {}
    }

    public void play() {
        MediaController mc = mActiveController;
        if (mc == null) return;
        try {
            mc.getTransportControls().play();
        } catch (Throwable ignored) {}
    }

    public void pause() {
        MediaController mc = mActiveController;
        if (mc == null) return;
        try {
            mc.getTransportControls().pause();
        } catch (Throwable ignored) {}
    }

    public void stopExternalPlayback() {
        MediaController mc = mActiveController;
        if (mc == null) return;
        try {
            PlaybackState pb = mc.getPlaybackState();
            int st = pb != null ? pb.getState() : PlaybackState.STATE_NONE;
            if (!ExternalMediaState.isActivePlayingState(st)) {
                return;
            }
            MediaController.TransportControls tc = mc.getTransportControls();
            long actions = pb != null ? pb.getActions() : 0L;
            if ((actions & PlaybackState.ACTION_PAUSE) != 0 || actions == 0L) {
                tc.pause();
            } else if ((actions & PlaybackState.ACTION_STOP) != 0) {
                tc.stop();
            } else {
                tc.pause();
            }
        } catch (Throwable ignored) {}
    }

    public void skipToNext() {
        MediaController mc = mActiveController;
        if (mc == null) return;
        try {
            mc.getTransportControls().skipToNext();
        } catch (Throwable ignored) {}
    }

    public void skipToPrevious() {
        MediaController mc = mActiveController;
        if (mc == null) return;
        try {
            mc.getTransportControls().skipToPrevious();
        } catch (Throwable ignored) {}
    }

    public void seekTo(long posMs) {
        MediaController mc = mActiveController;
        if (mc == null) return;
        try {
            mc.getTransportControls().seekTo(Math.max(0L, posMs));
        } catch (Throwable ignored) {}
    }

    public void openSourceApp(Context ctx) {
        if (ctx == null) return;
        ExternalMediaState st = mCurrentState;
        if (st == null) return;
        if (st.sessionActivity != null) {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    ActivityOptions opts = ActivityOptions.makeBasic()
                            .setPendingIntentBackgroundActivityStartMode(
                                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                    st.sessionActivity.send(ctx, 0, null, null, null, null, opts.toBundle());
                } else {
                    st.sessionActivity.send();
                }
                return;
            } catch (Throwable ignored) {}
        }
        if (!st.packageName.isEmpty()) {
            try {
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(st.packageName);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(launch);
                }
            } catch (Throwable ignored) {}
        }
    }
}
