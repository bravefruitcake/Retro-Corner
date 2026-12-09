package com.retrocorner.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.util.Log;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MusicService extends Service implements AudioManager.OnAudioFocusChangeListener {
    public static final String ACTION_TOGGLE = "com.retrocorner.player.ACTION_TOGGLE";
    public static final String ACTION_PLAY = "com.retrocorner.player.ACTION_PLAY";
    public static final String ACTION_PAUSE = "com.retrocorner.player.ACTION_PAUSE";
    public static final String ACTION_NEXT = "com.retrocorner.player.ACTION_NEXT";
    public static final String ACTION_PREV = "com.retrocorner.player.ACTION_PREV";
    public static final String EXTRA_FROM_FG_START = "from_fg_start";

    private static final String TAG = "RetroCorner";
    private static final int NOTIF_ID = 101;
    private static final String CHANNEL_ID = "retrocorner_playback";
    private static final String PREFS = "retrocorner_state";
    private static final String KEY_DIRECT_OUTPUT = "direct_output_enabled";
    private static final String KEY_NORM_ENABLED = "norm_enabled";
    private static final String KEY_TONE_BASS = "tone_bass_db";
    private static final String KEY_TONE_MID = "tone_mid_db";
    private static final String KEY_TONE_TREBLE = "tone_treble_db";

    private static final int ROUTE_DIRECT = 1;
    private static final int ROUTE_DEEP_NATIVE = 2;
    private static final int ROUTE_FALLBACK = 3;

    private static final Set<String> sBadClockConfigs =
            Collections.synchronizedSet(new HashSet<String>());

    public interface Listener {
        void onPlaybackStateChanged(Track track, boolean isPlaying, int posMs, int durMs);
        void onPlaybackError(String message);
    }

    public final class LocalBinder extends Binder {
        public MusicService getService() {
            return MusicService.this;
        }
    }

    private static final class PlaybackSession {
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Object pauseLock = new Object();
        volatile AudioTrack activeTrack;
        Thread thread;
    }

    private static final class TrackBoundary {
        final long startFrame;
        final Track track;
        final int queueIndex;
        final List<Track> reshuffledQueue;
        final int durMs;
        final String modeLabel;

        TrackBoundary(
                long startFrame, Track track, int queueIndex,
                List<Track> reshuffledQueue, int durMs, String modeLabel) {
            this.startFrame = startFrame;
            this.track = track;
            this.queueIndex = queueIndex;
            this.reshuffledQueue = reshuffledQueue;
            this.durMs = durMs;
            this.modeLabel = modeLabel;
        }
    }

    private static final class NextTrackEntry {
        final Track track;
        final int queueIndex;
        final List<Track> reshuffledQueue;

        NextTrackEntry(Track track, int queueIndex, List<Track> reshuffledQueue) {
            this.track = track;
            this.queueIndex = queueIndex;
            this.reshuffledQueue = reshuffledQueue;
        }
    }

    private final IBinder mBinder = new LocalBinder();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final Object mQueueLock = new Object();
    private Listener mListener;

    private AudioManager mAudioManager;
    private AudioFocusRequest mFocusRequest;
    private AudioDeviceCallback mAudioDeviceCallback;
    private MediaSession mMediaSession;
    private PowerManager.WakeLock mWakeLock;
    private boolean mNoisyRegistered = false;

    private List<Track> mOriginalQueue = new ArrayList<Track>();
    private List<Track> mQueue = new ArrayList<Track>();
    private int mIndex = -1;
    private boolean mShuffle = false;
    private volatile boolean mDirectOutputEnabled = true;
    private volatile boolean mNormEnabled = false;
    private volatile int mToneBassDb = 0;
    private volatile int mToneMidDb = 0;
    private volatile int mToneTrebleDb = 0;
    private volatile int mDeviceNativeRate = 44100;

    private volatile String mOutputModeLabel = "";
    private volatile boolean mPlaying = false;
    private volatile boolean mUserPaused = false;
    private volatile long mPendingSeekMs = -1;
    private volatile int mCurrentPosMs = 0;
    private volatile int mCurrentDurMs = 0;
    private int mInitialRestorePosMs = 0;

    private PlaybackSession mSession;

    private final BroadcastReceiver mNoisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                pause();
            }
        }
    };

    private final Runnable mProgressTick = new Runnable() {
        @Override
        public void run() {
            notifyListener();
            if (mPlaying) {
                mMainHandler.postDelayed(this, 400);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        mAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        mDeviceNativeRate = queryDeviceNativeSampleRate();
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        mShuffle = sp.getBoolean("shuffle_enabled", false);
        mDirectOutputEnabled = sp.getBoolean(KEY_DIRECT_OUTPUT, true);
        mNormEnabled = sp.getBoolean(KEY_NORM_ENABLED, false);
        mToneBassDb = clampToneDb(sp.getInt(KEY_TONE_BASS, 0));
        mToneMidDb = clampToneDb(sp.getInt(KEY_TONE_MID, 0));
        mToneTrebleDb = clampToneDb(sp.getInt(KEY_TONE_TREBLE, 0));

        createNotificationChannel();

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            mWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RetroCorner:Playback");
            mWakeLock.setReferenceCounted(false);
        }

        registerAudioDeviceCallback();
        registerNoisyReceiver();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean fromFgStart = intent != null && intent.getBooleanExtra(EXTRA_FROM_FG_START, false);
        if (intent != null && intent.getAction() != null) {
            String act = intent.getAction();
            if (ACTION_TOGGLE.equals(act)) togglePlayPause();
            else if (ACTION_PLAY.equals(act)) play();
            else if (ACTION_PAUSE.equals(act)) pause();
            else if (ACTION_NEXT.equals(act)) next();
            else if (ACTION_PREV.equals(act)) prev();
        }
        if (fromFgStart && !mPlaying) {
            startForegroundCompat(buildNotification(getCurrentTrack(), false));
            stopForeground(STOP_FOREGROUND_REMOVE);
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    @Override
    public void onDestroy() {
        saveState();
        stopCurrentEngine();
        abandonAudioFocus();
        unregisterAudioDeviceCallback();
        unregisterNoisyReceiver();
        unregisterMediaSession();
        releaseWakeLock();
        mMainHandler.removeCallbacks(mProgressTick);
        super.onDestroy();
    }

    public void setListener(Listener listener) {
        mListener = listener;
        notifyListener();
    }

    public void syncQueueIfEmpty(List<Track> allTracks) {
        if (allTracks == null || allTracks.isEmpty()) return;
        synchronized (mQueueLock) {
            if (!mQueue.isEmpty()) return;
            mOriginalQueue = new ArrayList<Track>(allTracks);
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            String lastPath = sp.getString("last_path", null);
            int lastPos = sp.getInt("last_pos", 0);
            int foundIdx = 0;
            if (lastPath != null) {
                for (int i = 0; i < mOriginalQueue.size(); i++) {
                    if (lastPath.equals(mOriginalQueue.get(i).path)) {
                        foundIdx = i;
                        break;
                    }
                }
            }
            applyQueueOrderLocked(foundIdx);
            Track t = getCurrentTrackLocked();
            mCurrentDurMs = t != null ? t.durationMs : 0;
            if (lastPath != null && t != null && lastPath.equals(t.path)
                    && lastPos > 0 && (mCurrentDurMs == 0 || lastPos < mCurrentDurMs)) {
                mCurrentPosMs = lastPos;
                mInitialRestorePosMs = lastPos;
            } else {
                mCurrentPosMs = 0;
                mInitialRestorePosMs = 0;
            }
        }
        notifyListener();
    }

    public void syncLibrarySnapshot(List<Track> allTracks) {
        if (allTracks == null) return;
        synchronized (mQueueLock) {
            if (mQueue.isEmpty()) {
                if (!allTracks.isEmpty()) {
                    syncQueueIfEmpty(allTracks);
                }
                return;
            }
            Map<String, Track> byPath = new HashMap<String, Track>(allTracks.size());
            for (Track t : allTracks) {
                if (t != null && t.path != null) byPath.put(t.path, t);
            }
            Track cur = getCurrentTrackLocked();
            List<Track> updatedOrig = new ArrayList<Track>();
            for (Track t : mOriginalQueue) {
                Track fresh = t.path != null ? byPath.get(t.path) : null;
                if (fresh != null) updatedOrig.add(fresh);
            }
            if (updatedOrig.isEmpty()) {
                updatedOrig = new ArrayList<Track>(allTracks);
            }
            mOriginalQueue = updatedOrig;

            List<Track> updatedQueue = new ArrayList<Track>();
            int newIndex = -1;
            for (int i = 0; i < mQueue.size(); i++) {
                Track old = mQueue.get(i);
                Track fresh = old.path != null ? byPath.get(old.path) : null;
                if (fresh != null) {
                    if (cur != null && old == cur) {
                        newIndex = updatedQueue.size();
                    }
                    updatedQueue.add(fresh);
                }
            }
            if (updatedQueue.isEmpty()) {
                applyQueueOrderLocked(0);
            } else {
                mQueue = updatedQueue;
                if (newIndex >= 0) {
                    mIndex = newIndex;
                } else {
                    mIndex = Math.min(Math.max(0, mIndex), mQueue.size() - 1);
                }
            }
        }
        notifyListener();
    }

    public void setQueueAndPlay(List<Track> tracks, int startIndex) {
        if (tracks == null || tracks.isEmpty()) return;
        synchronized (mQueueLock) {
            int idx = (startIndex < 0 || startIndex >= tracks.size()) ? 0 : startIndex;
            mOriginalQueue = new ArrayList<Track>(tracks);
            applyQueueOrderLocked(idx);
            mInitialRestorePosMs = 0;
        }
        startTrackAt(0);
    }

    public boolean isShuffleEnabled() {
        return mShuffle;
    }

    public boolean isDirectOutputEnabled() {
        return mDirectOutputEnabled;
    }

    public boolean isNormalizationEnabled() {
        return mNormEnabled;
    }

    public int getToneBassDb() {
        return mToneBassDb;
    }

    public int getToneMidDb() {
        return mToneMidDb;
    }

    public int getToneTrebleDb() {
        return mToneTrebleDb;
    }

    public String getOutputModeLabel() {
        return mOutputModeLabel;
    }

    public void setDirectOutputEnabled(boolean enabled) {
        if (mDirectOutputEnabled == enabled) return;
        mDirectOutputEnabled = enabled;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_DIRECT_OUTPUT, enabled)
                .apply();

        Track cur = getCurrentTrack();
        if (cur != null) {
            if (mPlaying) {
                startTrackAt(mCurrentPosMs);
                return;
            } else {
                int savedPos = mCurrentPosMs;
                stopCurrentEngine();
                mCurrentPosMs = savedPos;
                mInitialRestorePosMs = savedPos;
            }
        }
        notifyListener();
    }

    public void setNormalizationEnabled(boolean enabled) {
        if (mNormEnabled == enabled) return;
        mNormEnabled = enabled;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_NORM_ENABLED, enabled)
                .apply();
    }

    public void setToneBands(int bassDb, int midDb, int trebleDb) {
        mToneBassDb = clampToneDb(bassDb);
        mToneMidDb = clampToneDb(midDb);
        mToneTrebleDb = clampToneDb(trebleDb);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt(KEY_TONE_BASS, mToneBassDb)
                .putInt(KEY_TONE_MID, mToneMidDb)
                .putInt(KEY_TONE_TREBLE, mToneTrebleDb)
                .apply();
    }

    private static int clampToneDb(int db) {
        if (db < -6) return -6;
        if (db > 6) return 6;
        return db;
    }

    public void toggleShuffle() {
        synchronized (mQueueLock) {
            mShuffle = !mShuffle;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean("shuffle_enabled", mShuffle)
                    .apply();

            Track current = getCurrentTrackLocked();
            if (!mOriginalQueue.isEmpty()) {
                int pinIdx = 0;
                if (current != null) {
                    for (int i = 0; i < mOriginalQueue.size(); i++) {
                        if (current.path.equals(mOriginalQueue.get(i).path)) {
                            pinIdx = i;
                            break;
                        }
                    }
                }
                applyQueueOrderLocked(pinIdx);
            }
        }
        notifyListener();
    }

    private void applyQueueOrderLocked(int pinOriginalIndex) {
        if (mOriginalQueue.isEmpty()) {
            mQueue = new ArrayList<Track>();
            mIndex = -1;
            return;
        }
        if (pinOriginalIndex < 0 || pinOriginalIndex >= mOriginalQueue.size()) {
            pinOriginalIndex = 0;
        }
        if (!mShuffle) {
            mQueue = new ArrayList<Track>(mOriginalQueue);
            mIndex = pinOriginalIndex;
            return;
        }
        Track pinned = mOriginalQueue.get(pinOriginalIndex);
        List<Track> rest = new ArrayList<Track>(mOriginalQueue.size());
        for (int i = 0; i < mOriginalQueue.size(); i++) {
            if (i != pinOriginalIndex) {
                rest.add(mOriginalQueue.get(i));
            }
        }
        Collections.shuffle(rest);
        mQueue = new ArrayList<Track>(mOriginalQueue.size());
        mQueue.add(pinned);
        mQueue.addAll(rest);
        mIndex = 0;
    }

    private Track getCurrentTrackLocked() {
        if (mIndex >= 0 && mIndex < mQueue.size()) {
            return mQueue.get(mIndex);
        }
        return null;
    }

    public Track getCurrentTrack() {
        synchronized (mQueueLock) {
            return getCurrentTrackLocked();
        }
    }

    public boolean isPlaying() {
        return mPlaying;
    }

    public int getPositionMs() {
        return mCurrentPosMs;
    }

    public int getDurationMs() {
        return mCurrentDurMs;
    }

    public void togglePlayPause() {
        if (mPlaying) {
            pause();
        } else {
            play();
        }
    }

    public void play() {
        Track t = getCurrentTrack();
        if (t == null) return;
        mUserPaused = false;
        if (mPlaying) return;

        ExternalMediaBridge.stopActiveIfAny(this);
        if (!requestAudioFocus()) return;
        registerMediaSession();

        PlaybackSession sess = mSession;
        if (sess != null && !sess.cancelled.get() && sess.thread != null && sess.thread.isAlive()) {
            mPlaying = true;
            synchronized (sess.pauseLock) {
                sess.pauseLock.notifyAll();
            }
            acquireWakeLock();
            updateForegroundNotification(true);
            updateMediaSessionState(PlaybackState.STATE_PLAYING);
            mMainHandler.removeCallbacks(mProgressTick);
            mMainHandler.post(mProgressTick);
            notifyListener();
        } else {
            startTrackAt(mInitialRestorePosMs > 0 ? mInitialRestorePosMs : mCurrentPosMs);
        }
    }

    public void pause() {
        mUserPaused = true;
        mPlaying = false;
        PlaybackSession sess = mSession;
        if (sess != null) {
            synchronized (sess.pauseLock) {
                sess.pauseLock.notifyAll();
            }
        }
        saveState();
        releaseWakeLock();
        updateForegroundNotification(false);
        updateMediaSessionState(PlaybackState.STATE_PAUSED);
        mMainHandler.removeCallbacks(mProgressTick);
        notifyListener();
    }

    public void next() {
        synchronized (mQueueLock) {
            if (mQueue.isEmpty()) return;
            if (mShuffle && mIndex + 1 >= mQueue.size() && mOriginalQueue.size() > 1) {
                Track last = getCurrentTrackLocked();
                List<Track> fresh = new ArrayList<Track>(mOriginalQueue);
                Collections.shuffle(fresh);
                if (last != null && last.path.equals(fresh.get(0).path)) {
                    Collections.swap(fresh, 0, fresh.size() - 1);
                }
                mQueue = fresh;
                mIndex = 0;
            } else {
                mIndex = (mIndex + 1) % mQueue.size();
            }
            mInitialRestorePosMs = 0;
        }
        startTrackAt(0);
    }

    public void prev() {
        boolean doSeekZero = false;
        boolean doRestart = false;
        synchronized (mQueueLock) {
            if (mQueue.isEmpty()) return;
            if (mCurrentPosMs > 3000) {
                doSeekZero = true;
            } else {
                mIndex = (mIndex - 1 + mQueue.size()) % mQueue.size();
                mInitialRestorePosMs = 0;
                doRestart = true;
            }
        }
        if (doSeekZero) {
            seekTo(0);
        } else if (doRestart) {
            startTrackAt(0);
        }
    }

    public void seekTo(int posMs) {
        Track t = getCurrentTrack();
        if (t == null) return;
        if (posMs < 0) posMs = 0;
        if (mCurrentDurMs > 0 && posMs > mCurrentDurMs) posMs = mCurrentDurMs;
        mCurrentPosMs = posMs;
        mInitialRestorePosMs = posMs;

        PlaybackSession sess = mSession;
        if (sess != null && !sess.cancelled.get() && sess.thread != null && sess.thread.isAlive()) {
            mPendingSeekMs = posMs;
            synchronized (sess.pauseLock) {
                sess.pauseLock.notifyAll();
            }
        }
        updateMediaSessionState(mPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
        notifyListener();
    }

    private void startTrackAt(final int startPosMs) {
        final Track t = getCurrentTrack();
        if (t == null) return;
        ExternalMediaBridge.stopActiveIfAny(this);
        if (!requestAudioFocus()) return;

        stopCurrentEngine();
        mUserPaused = false;
        mPendingSeekMs = -1;
        mCurrentPosMs = Math.max(0, startPosMs);
        mCurrentDurMs = t.durationMs;
        mInitialRestorePosMs = 0;
        registerMediaSession();

        startUnifiedPlayback(t, Math.max(0, startPosMs));
    }

    private static AudioSource openAudioSource(Track track) {
        if (track == null || track.path == null) return null;
        String lower = track.path.toLowerCase(Locale.US);
        if (track.isFlac || lower.endsWith(".flac")) {
            if (NativeFlacDecoder.isAvailable()) {
                NativeFlacDecoder flac = new NativeFlacDecoder();
                if (flac.open(track.path)) return flac;
                flac.close();
            }
            MediaCodecAudioSource mc = new MediaCodecAudioSource();
            if (mc.open(track.path)) return mc;
            mc.close();
            return null;
        }
        if (lower.endsWith(".wav") || lower.endsWith(".aiff") || lower.endsWith(".aif")
                || lower.endsWith(".aifc") || lower.endsWith(".dsf") || lower.endsWith(".dff")) {
            if (NativeFlacDecoder.isAvailable()) {
                NativePcmAudioDecoder pcmDec = new NativePcmAudioDecoder();
                if (pcmDec.open(track.path)) return pcmDec;
                pcmDec.close();
            }
            if (!lower.endsWith(".dsf") && !lower.endsWith(".dff")) {
                MediaCodecAudioSource mc = new MediaCodecAudioSource();
                if (mc.open(track.path)) return mc;
                mc.close();
            }
            return null;
        }
        MediaCodecAudioSource mc = new MediaCodecAudioSource();
        if (mc.open(track.path)) return mc;
        mc.close();
        return null;
    }

    private NextTrackEntry peekNextEntry(int currentIdx, List<Track> baseQueue) {
        synchronized (mQueueLock) {
            if (mQueue.isEmpty()) return null;
            List<Track> q = baseQueue != null ? baseQueue : mQueue;
            int nextIdx = currentIdx + 1;
            if (mShuffle && nextIdx >= q.size() && mOriginalQueue.size() > 1) {
                Track last = (currentIdx >= 0 && currentIdx < q.size()) ? q.get(currentIdx) : null;
                List<Track> fresh = new ArrayList<Track>(mOriginalQueue);
                Collections.shuffle(fresh);
                if (last != null && last.path.equals(fresh.get(0).path)) {
                    Collections.swap(fresh, 0, fresh.size() - 1);
                }
                return new NextTrackEntry(fresh.get(0), 0, fresh);
            }
            nextIdx = nextIdx % q.size();
            return new NextTrackEntry(q.get(nextIdx), nextIdx, null);
        }
    }

    private void commitNextEntry(NextTrackEntry entry) {
        synchronized (mQueueLock) {
            if (entry.reshuffledQueue != null) {
                mQueue = entry.reshuffledQueue;
            }
            if (!mQueue.isEmpty()) {
                mIndex = Math.max(0, Math.min(entry.queueIndex, mQueue.size() - 1));
            }
        }
    }

    private void startUnifiedPlayback(final Track initialTrack, final int startPosMs) {
        final PlaybackSession session = new PlaybackSession();
        mSession = session;

        mPlaying = true;
        acquireWakeLock();
        updateForegroundNotification(true);
        updateMediaSessionMetadata(initialTrack);
        updateMediaSessionState(PlaybackState.STATE_PLAYING);
        mMainHandler.removeCallbacks(mProgressTick);
        mMainHandler.post(mProgressTick);
        notifyListener();

        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
                AudioSource curSource = null;
                AudioTrack audioTrack = null;
                NativeAudioDsp dsp = new NativeAudioDsp();
                String errorMessage = null;

                try {
                    curSource = openAudioSource(initialTrack);
                    if (curSource == null) {
                        errorMessage = "Cannot open " + (initialTrack.title != null ? initialTrack.title : "track");
                        return;
                    }

                    int srcRate = curSource.getSampleRate();
                    int srcBps = curSource.getBitsPerSample();
                    int srcDur = curSource.getDurationMs();
                    if (srcDur > 0) {
                        mCurrentDurMs = srcDur;
                    }

                    OutputConfig cfg = openAudioTrack(srcRate, srcBps, mDirectOutputEnabled, mDeviceNativeRate);
                    if (cfg == null) {
                        errorMessage = "Audio output unavailable";
                        return;
                    }
                    audioTrack = cfg.audioTrack;
                    session.activeTrack = audioTrack;
                    mOutputModeLabel = cfg.modeLabel;

                    curSource.setOutputConfig(cfg.useNativePassthrough, cfg.outSampleRate);
                    if (startPosMs > 0) {
                        curSource.seekMs(startPosMs);
                    }
                    notifyListener();
                    audioTrack.play();

                    final int chunkFrames = 1024;
                    byte[] pcmBytes = cfg.useNativePassthrough ? new byte[chunkFrames * cfg.bytesPerFrame] : null;
                    short[] pcmShorts = cfg.useNativePassthrough ? null : new short[chunkFrames * 2];

                    Track activeTrack = initialTrack;
                    Track feedingTrack = initialTrack;
                    int feedingQueueIdx;
                    synchronized (mQueueLock) {
                        feedingQueueIdx = mIndex;
                    }
                    List<Track> virtualQueue = null;

                    long totalFramesWritten = 0L;
                    long trackStartWrittenFrame = 0L;
                    int trackStartOffsetMs = startPosMs;
                    long lastHeadU = 0L;
                    long headWrapBase = 0L;
                    final ArrayDeque<TrackBoundary> boundaries = new ArrayDeque<TrackBoundary>();

                    AudioTimestamp ts = new AudioTimestamp();
                    boolean clockVerified = !cfg.useNativePassthrough;
                    long tsStartFrame = -1L;
                    long tsStartNano = -1L;
                    int chunksSinceStart = 0;
                    boolean dspWasActive = false;

                    while (!session.cancelled.get()) {
                        long pendingSeek = mPendingSeekMs;
                        if (pendingSeek >= 0) {
                            mPendingSeekMs = -1;
                            if (feedingTrack != activeTrack || !boundaries.isEmpty()) {
                                if (curSource != null) {
                                    curSource.close();
                                }
                                curSource = openAudioSource(activeTrack);
                                if (curSource == null) {
                                    errorMessage = "Cannot open " + (activeTrack.title != null ? activeTrack.title : "track");
                                    break;
                                }
                                curSource.setOutputConfig(cfg.useNativePassthrough, cfg.outSampleRate);
                                feedingTrack = activeTrack;
                                synchronized (mQueueLock) {
                                    feedingQueueIdx = mIndex;
                                }
                                virtualQueue = null;
                            }
                            if (curSource != null) {
                                audioTrack.pause();
                                audioTrack.flush();
                                dsp.reset();
                                dspWasActive = false;
                                boundaries.clear();
                                totalFramesWritten = 0L;
                                trackStartWrittenFrame = 0L;
                                trackStartOffsetMs = (int) pendingSeek;
                                lastHeadU = 0L;
                                headWrapBase = 0L;
                                curSource.seekMs(pendingSeek);
                                tsStartFrame = -1L;
                                tsStartNano = -1L;
                                chunksSinceStart = 0;
                                if (mPlaying) audioTrack.play();
                            }
                        }

                        if (!mPlaying) {
                            if (audioTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                                audioTrack.pause();
                            }
                            tsStartFrame = -1L;
                            tsStartNano = -1L;
                            chunksSinceStart = 0;
                            waitWhilePaused(session);
                            continue;
                        }

                        if (audioTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                            audioTrack.play();
                            tsStartFrame = -1L;
                            tsStartNano = -1L;
                            chunksSinceStart = 0;
                        }

                        /* Advance any gapless track boundary reached by the hardware playback head */
                        long headU = audioTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                        if (headU < lastHeadU && (lastHeadU - headU) > 0x80000000L) {
                            headWrapBase += 0x100000000L;
                        }
                        lastHeadU = headU;
                        long playedFrames = headWrapBase + headU;

                        while (!boundaries.isEmpty() && playedFrames >= boundaries.peekFirst().startFrame) {
                            TrackBoundary b = boundaries.pollFirst();
                            if (b != null) {
                                commitNextEntry(new NextTrackEntry(b.track, b.queueIndex, b.reshuffledQueue));
                                activeTrack = b.track;
                                mCurrentDurMs = b.durMs;
                                mOutputModeLabel = b.modeLabel;
                                trackStartWrittenFrame = b.startFrame;
                                trackStartOffsetMs = 0;
                                mCurrentPosMs = 0;
                                updateMediaSessionMetadata(activeTrack);
                                updateMediaSessionState(PlaybackState.STATE_PLAYING);
                                updateForegroundNotification(true);
                                notifyListener();
                            }
                        }

                        if (cfg.outSampleRate > 0) {
                            long elapsedOutFrames = Math.max(0L, playedFrames - trackStartWrittenFrame);
                            int pos = trackStartOffsetMs
                                    + (int) ((elapsedOutFrames * 1000L) / cfg.outSampleRate);
                            int dur = mCurrentDurMs;
                            if (dur > 0 && pos > dur) pos = dur;
                            mCurrentPosMs = pos;
                        }

                        int frames;
                        if (cfg.useNativePassthrough) {
                            frames = curSource.readNativePcm(pcmBytes, chunkFrames, cfg.nativeFmt);
                        } else {
                            frames = curSource.readPcm(pcmShorts, chunkFrames);
                        }

                        if (frames < 0) {
                            errorMessage = "Playback error on " + (feedingTrack.title != null ? feedingTrack.title : "track");
                            break;
                        }

                        if (frames == 0) {
                            /* End of current track: attempt gapless transition */
                            NextTrackEntry nextEntry = null;
                            AudioSource nextSource = null;
                            int skipErrors = 0;
                            int probeIdx = feedingQueueIdx;
                            List<Track> probeQueue = virtualQueue;

                            while (skipErrors < 3 && !session.cancelled.get()) {
                                nextEntry = peekNextEntry(probeIdx, probeQueue);
                                if (nextEntry == null) break;
                                nextSource = openAudioSource(nextEntry.track);
                                if (nextSource != null) break;
                                skipErrors++;
                                probeIdx = nextEntry.queueIndex;
                                if (nextEntry.reshuffledQueue != null) {
                                    probeQueue = nextEntry.reshuffledQueue;
                                }
                            }

                            if (nextSource == null || nextEntry == null) {
                                if (skipErrors >= 3) {
                                    errorMessage = "Unable to play next tracks";
                                }
                                break;
                            }

                            int nextRate = nextSource.getSampleRate();
                            int nextBps = nextSource.getBitsPerSample();
                            int nextDur = nextSource.getDurationMs();
                            if (nextDur <= 0) nextDur = nextEntry.track.durationMs;

                            OutputSpec nextSpec = resolveOutputSpec(
                                    nextRate, nextBps, mDirectOutputEnabled, mDeviceNativeRate);

                            if (canReuseAudioTrack(
                                    cfg.outSampleRate, cfg.nativeFmt, cfg.useNativePassthrough,
                                    nextSpec.outSampleRate, nextSpec.nativeFmt, nextSpec.useNativePassthrough)) {
                                /* Same AudioTrack parameters -> true gapless handoff */
                                curSource.close();
                                curSource = nextSource;
                                curSource.setOutputConfig(cfg.useNativePassthrough, cfg.outSampleRate);

                                feedingTrack = nextEntry.track;
                                feedingQueueIdx = nextEntry.queueIndex;
                                if (nextEntry.reshuffledQueue != null) {
                                    virtualQueue = nextEntry.reshuffledQueue;
                                }
                                boundaries.addLast(new TrackBoundary(
                                        totalFramesWritten,
                                        feedingTrack,
                                        feedingQueueIdx,
                                        nextEntry.reshuffledQueue,
                                        nextDur,
                                        nextSpec.modeLabel));
                                continue;
                            } else {
                                /* Different sample rate / bit format -> drain hardware tail, then switch cleanly */
                                long drainDeadlineMs = System.currentTimeMillis()
                                        + ((Math.max(0L, totalFramesWritten - playedFrames) * 1000L)
                                        / Math.max(1, cfg.outSampleRate))
                                        + 600L;
                                boolean seekInterruptedDrain = false;
                                while (!session.cancelled.get() && System.currentTimeMillis() < drainDeadlineMs) {
                                    if (mPendingSeekMs >= 0) {
                                        seekInterruptedDrain = true;
                                        break;
                                    }
                                    if (!mPlaying) {
                                        if (audioTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                                            audioTrack.pause();
                                        }
                                        long pauseStart = System.currentTimeMillis();
                                        waitWhilePaused(session);
                                        drainDeadlineMs += Math.max(0L, System.currentTimeMillis() - pauseStart);
                                        if (session.cancelled.get()) break;
                                        if (mPendingSeekMs >= 0) {
                                            seekInterruptedDrain = true;
                                            break;
                                        }
                                        if (mPlaying && audioTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                                            audioTrack.play();
                                        }
                                        continue;
                                    }
                                    long curH = audioTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                                    if (curH < lastHeadU && (lastHeadU - curH) > 0x80000000L) {
                                        headWrapBase += 0x100000000L;
                                    }
                                    lastHeadU = curH;
                                    long curPlayed = headWrapBase + curH;
                                    while (!boundaries.isEmpty() && curPlayed >= boundaries.peekFirst().startFrame) {
                                        TrackBoundary b = boundaries.pollFirst();
                                        if (b != null) {
                                            commitNextEntry(new NextTrackEntry(b.track, b.queueIndex, b.reshuffledQueue));
                                            activeTrack = b.track;
                                            mCurrentDurMs = b.durMs;
                                            trackStartWrittenFrame = b.startFrame;
                                            trackStartOffsetMs = 0;
                                            mCurrentPosMs = 0;
                                            updateMediaSessionMetadata(activeTrack);
                                            updateMediaSessionState(PlaybackState.STATE_PLAYING);
                                            updateForegroundNotification(true);
                                            notifyListener();
                                        }
                                    }
                                    if (curPlayed >= totalFramesWritten) break;
                                    try { Thread.sleep(15); } catch (InterruptedException ignored) {}
                                }

                                if (seekInterruptedDrain) {
                                    nextSource.close();
                                    continue;
                                }

                                if (session.cancelled.get()) {
                                    nextSource.close();
                                    break;
                                }

                                while (!boundaries.isEmpty()) {
                                    TrackBoundary b = boundaries.pollFirst();
                                    if (b != null) {
                                        commitNextEntry(new NextTrackEntry(b.track, b.queueIndex, b.reshuffledQueue));
                                    }
                                }

                                releaseAudioTrackQuietly(audioTrack);
                                session.activeTrack = null;
                                audioTrack = null;

                                curSource.close();
                                curSource = nextSource;

                                OutputConfig nextCfg = openAudioTrack(
                                        nextRate, nextBps, mDirectOutputEnabled, mDeviceNativeRate);
                                if (nextCfg == null) {
                                    errorMessage = "Audio output unavailable";
                                    break;
                                }
                                cfg = nextCfg;
                                audioTrack = cfg.audioTrack;
                                session.activeTrack = audioTrack;
                                curSource.setOutputConfig(cfg.useNativePassthrough, cfg.outSampleRate);

                                commitNextEntry(nextEntry);
                                activeTrack = nextEntry.track;
                                feedingTrack = nextEntry.track;
                                feedingQueueIdx = nextEntry.queueIndex;
                                virtualQueue = null;

                                if (cfg.useNativePassthrough) {
                                    int needBytes = chunkFrames * cfg.bytesPerFrame;
                                    if (pcmBytes == null || pcmBytes.length != needBytes) {
                                        pcmBytes = new byte[needBytes];
                                    }
                                } else {
                                    if (pcmShorts == null) pcmShorts = new short[chunkFrames * 2];
                                }

                                dsp.reset();
                                dspWasActive = false;
                                totalFramesWritten = 0L;
                                trackStartWrittenFrame = 0L;
                                trackStartOffsetMs = 0;
                                lastHeadU = 0L;
                                headWrapBase = 0L;
                                mCurrentPosMs = 0;
                                mCurrentDurMs = nextDur;
                                mOutputModeLabel = cfg.modeLabel;
                                clockVerified = !cfg.useNativePassthrough;
                                tsStartFrame = -1L;
                                tsStartNano = -1L;
                                chunksSinceStart = 0;

                                updateMediaSessionMetadata(activeTrack);
                                updateMediaSessionState(mPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
                                updateForegroundNotification(true);
                                notifyListener();
                                if (mPlaying) audioTrack.play();
                                continue;
                            }
                        }

                        /* Apply ReplayGain + 3-band Tone DSP when non-flat (true bit-perfect bypass otherwise) */
                        float rgGain = ReplayGainCalculator.computeLinearGain(feedingTrack, mNormEnabled, mShuffle);
                        int bass = mToneBassDb;
                        int mid = mToneMidDb;
                        int treble = mToneTrebleDb;
                        if (!ReplayGainCalculator.isDspBypassed(rgGain, bass, mid, treble) && dsp.isAvailable()) {
                            dspWasActive = true;
                            dsp.configure(cfg.outSampleRate, rgGain, bass, mid, treble);
                            if (cfg.useNativePassthrough) {
                                dsp.processBytes(pcmBytes, frames, cfg.nativeFmt);
                            } else {
                                dsp.processShorts(pcmShorts, frames);
                            }
                        } else if (dspWasActive) {
                            dsp.reset();
                            dspWasActive = false;
                        }

                        /* Write chunk cleanly, preserving remaining bytes across pause/resume */
                        if (cfg.useNativePassthrough) {
                            int totalBytes = frames * cfg.bytesPerFrame;
                            ByteBuffer bb = ByteBuffer.wrap(pcmBytes, 0, totalBytes);
                            while (bb.hasRemaining() && !session.cancelled.get()) {
                                if (!mPlaying) {
                                    if (audioTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                                        audioTrack.pause();
                                    }
                                    waitWhilePaused(session);
                                    if (session.cancelled.get() || mPendingSeekMs >= 0) break;
                                    if (mPlaying && audioTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                                        audioTrack.play();
                                    }
                                    continue;
                                }
                                int written = audioTrack.write(bb, bb.remaining(), AudioTrack.WRITE_BLOCKING);
                                if (written <= 0) break;
                            }
                        } else {
                            int totalShorts = frames * 2;
                            int off = 0;
                            while (off < totalShorts && !session.cancelled.get()) {
                                if (!mPlaying) {
                                    if (audioTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                                        audioTrack.pause();
                                    }
                                    waitWhilePaused(session);
                                    if (session.cancelled.get() || mPendingSeekMs >= 0) break;
                                    if (mPlaying && audioTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                                        audioTrack.play();
                                    }
                                    continue;
                                }
                                int written = audioTrack.write(pcmShorts, off, totalShorts - off);
                                if (written <= 0) break;
                                off += written;
                            }
                        }

                        if (mPendingSeekMs >= 0) {
                            continue;
                        }
                        totalFramesWritten += frames;

                        /* Clock-drift watchdog for broken HAL direct/native routes */
                        chunksSinceStart++;
                        if (!clockVerified && mPlaying && chunksSinceStart >= 4) {
                            if (audioTrack.getTimestamp(ts) && ts.framePosition > 0) {
                                if (tsStartFrame < 0) {
                                    tsStartFrame = ts.framePosition;
                                    tsStartNano = ts.nanoTime;
                                } else {
                                    long elapsedNs = ts.nanoTime - tsStartNano;
                                    int expectedRate = cfg.outSampleRate;
                                    if (elapsedNs >= 350_000_000L && ts.framePosition > tsStartFrame) {
                                        double measuredRate = (double) (ts.framePosition - tsStartFrame)
                                                * 1_000_000_000.0 / (double) elapsedNs;
                                        if (isClockRatioHealthy(measuredRate, expectedRate)) {
                                            clockVerified = true;
                                        } else {
                                            Log.w(TAG, "Clock mismatch on " + cfg.configKey
                                                    + ": expected=" + expectedRate + " measured=" + measuredRate);
                                            sBadClockConfigs.add(cfg.configKey);
                                            boundaries.clear();
                                            long resumeMs = mCurrentPosMs;
                                            if (feedingTrack != activeTrack) {
                                                curSource.close();
                                                curSource = openAudioSource(activeTrack);
                                                if (curSource == null) {
                                                    errorMessage = "Cannot open " + (activeTrack.title != null ? activeTrack.title : "track");
                                                    break;
                                                }
                                                feedingTrack = activeTrack;
                                                synchronized (mQueueLock) {
                                                    feedingQueueIdx = mIndex;
                                                }
                                                virtualQueue = null;
                                            }
                                            releaseAudioTrackQuietly(audioTrack);
                                            session.activeTrack = null;
                                            audioTrack = null;

                                            int fRate = curSource.getSampleRate();
                                            int fBps = curSource.getBitsPerSample();
                                            OutputConfig nextCfg = openAudioTrack(
                                                    fRate, fBps, mDirectOutputEnabled, mDeviceNativeRate);
                                            if (nextCfg == null) {
                                                errorMessage = "Audio output unavailable";
                                                break;
                                            }
                                            cfg = nextCfg;
                                            audioTrack = cfg.audioTrack;
                                            session.activeTrack = audioTrack;
                                            mOutputModeLabel = cfg.modeLabel;
                                            curSource.setOutputConfig(cfg.useNativePassthrough, cfg.outSampleRate);
                                            curSource.seekMs(resumeMs);

                                            if (cfg.useNativePassthrough) {
                                                int needBytes = chunkFrames * cfg.bytesPerFrame;
                                                if (pcmBytes == null || pcmBytes.length != needBytes) {
                                                    pcmBytes = new byte[needBytes];
                                                }
                                            } else if (pcmShorts == null) {
                                                pcmShorts = new short[chunkFrames * 2];
                                            }

                                            dsp.reset();
                                            dspWasActive = false;
                                            totalFramesWritten = 0L;
                                            trackStartWrittenFrame = 0L;
                                            trackStartOffsetMs = (int) resumeMs;
                                            lastHeadU = 0L;
                                            headWrapBase = 0L;
                                            notifyListener();
                                            audioTrack.play();
                                            clockVerified = !cfg.useNativePassthrough;
                                            tsStartFrame = -1L;
                                            tsStartNano = -1L;
                                            chunksSinceStart = 0;
                                        }
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    if (curSource != null) {
                        curSource.close();
                    }
                    dsp.close();
                    releaseAudioTrackQuietly(audioTrack);
                    session.activeTrack = null;

                    if (!session.cancelled.get()) {
                        final String err = errorMessage;
                        mMainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (session.cancelled.get()) return;
                                mPlaying = false;
                                mOutputModeLabel = "";
                                releaseWakeLock();
                                updateForegroundNotification(false);
                                updateMediaSessionState(PlaybackState.STATE_PAUSED);
                                mMainHandler.removeCallbacks(mProgressTick);
                                notifyListener();
                                if (err != null && mListener != null) {
                                    mListener.onPlaybackError(err);
                                }
                            }
                        });
                    }
                }
            }
        }, "RetroAudioPlayback");
        session.thread = t;
        t.start();
    }

    private void waitWhilePaused(PlaybackSession session) {
        synchronized (session.pauseLock) {
            if (!mPlaying && !session.cancelled.get() && mPendingSeekMs < 0) {
                try {
                    session.pauseLock.wait(250);
                } catch (InterruptedException ignored) {}
            }
        }
    }

    private static void releaseAudioTrackQuietly(AudioTrack track) {
        if (track == null) return;
        try {
            track.pause();
            track.flush();
            track.stop();
        } catch (Throwable ignored) {}
        try {
            track.release();
        } catch (Throwable ignored) {}
    }

    private static final class OutputSpec {
        final boolean useNativePassthrough;
        final int outSampleRate;
        final int nativeFmt;
        final int bytesPerFrame;
        final String modeLabel;
        final int routeKind;
        final String configKey;
        final int performanceMode;

        OutputSpec(
                boolean useNativePassthrough, int outSampleRate, int nativeFmt,
                int bytesPerFrame, String modeLabel, int routeKind,
                String configKey, int performanceMode) {
            this.useNativePassthrough = useNativePassthrough;
            this.outSampleRate = outSampleRate;
            this.nativeFmt = nativeFmt;
            this.bytesPerFrame = bytesPerFrame;
            this.modeLabel = modeLabel;
            this.routeKind = routeKind;
            this.configKey = configKey;
            this.performanceMode = performanceMode;
        }
    }

    private static final class OutputConfig {
        final AudioTrack audioTrack;
        final boolean useNativePassthrough;
        final int outSampleRate;
        final int nativeFmt;
        final int bytesPerFrame;
        final String modeLabel;
        final int routeKind;
        final String configKey;

        OutputConfig(AudioTrack audioTrack, OutputSpec spec) {
            this.audioTrack = audioTrack;
            this.useNativePassthrough = spec.useNativePassthrough;
            this.outSampleRate = spec.outSampleRate;
            this.nativeFmt = spec.nativeFmt;
            this.bytesPerFrame = spec.bytesPerFrame;
            this.modeLabel = spec.modeLabel;
            this.routeKind = spec.routeKind;
            this.configKey = spec.configKey;
        }
    }

    static boolean canReuseAudioTrack(
            int curRate, int curFmt, boolean curPassthrough,
            int nextRate, int nextFmt, boolean nextPassthrough) {
        return curRate > 0
                && curRate == nextRate
                && curFmt == nextFmt
                && curPassthrough == nextPassthrough;
    }

    static int selectFallbackSampleRate(int srcRate, int deviceNativeRate) {
        if (srcRate == 44100) return 44100;
        if (deviceNativeRate == 48000 || deviceNativeRate == 44100) {
            return deviceNativeRate;
        }
        return 44100;
    }

    static boolean isClockRatioHealthy(double measuredRate, int expectedRate) {
        if (expectedRate <= 0 || measuredRate <= 0
                || Double.isNaN(measuredRate) || Double.isInfinite(measuredRate)) {
            return false;
        }
        double ratio = measuredRate / (double) expectedRate;
        return ratio >= 0.88 && ratio <= 1.12;
    }

    static int[] selectCandidateFormats(int srcBps, int sdkInt) {
        if (srcBps <= 16) {
            if (sdkInt >= 31) {
                return new int[]{
                        NativeFlacDecoder.FMT_PCM_16,
                        NativeFlacDecoder.FMT_PCM_24_PACKED,
                        NativeFlacDecoder.FMT_PCM_32,
                        NativeFlacDecoder.FMT_PCM_FLOAT
                };
            }
            return new int[]{NativeFlacDecoder.FMT_PCM_16, NativeFlacDecoder.FMT_PCM_FLOAT};
        } else if (srcBps <= 24) {
            if (sdkInt >= 31) {
                return new int[]{
                        NativeFlacDecoder.FMT_PCM_32,
                        NativeFlacDecoder.FMT_PCM_FLOAT,
                        NativeFlacDecoder.FMT_PCM_24_PACKED,
                        NativeFlacDecoder.FMT_PCM_16
                };
            }
            return new int[]{NativeFlacDecoder.FMT_PCM_FLOAT, NativeFlacDecoder.FMT_PCM_16};
        } else {
            if (sdkInt >= 31) {
                return new int[]{
                        NativeFlacDecoder.FMT_PCM_32,
                        NativeFlacDecoder.FMT_PCM_FLOAT,
                        NativeFlacDecoder.FMT_PCM_24_PACKED,
                        NativeFlacDecoder.FMT_PCM_16
                };
            }
            return new int[]{NativeFlacDecoder.FMT_PCM_FLOAT, NativeFlacDecoder.FMT_PCM_16};
        }
    }

    static int alignBufferBytes(int minBytes, int desiredBytes, int bytesPerFrame) {
        int bpf = Math.max(1, bytesPerFrame);
        int base = Math.max(Math.max(minBytes, desiredBytes), bpf);
        int rem = base % bpf;
        return rem == 0 ? base : (base + (bpf - rem));
    }

    private static int toAndroidEncoding(int nativeFmt) {
        if (nativeFmt == NativeFlacDecoder.FMT_PCM_16) return AudioFormat.ENCODING_PCM_16BIT;
        if (nativeFmt == NativeFlacDecoder.FMT_PCM_FLOAT) return AudioFormat.ENCODING_PCM_FLOAT;
        if (Build.VERSION.SDK_INT >= 31) {
            if (nativeFmt == NativeFlacDecoder.FMT_PCM_24_PACKED) return AudioFormat.ENCODING_PCM_24BIT_PACKED;
            if (nativeFmt == NativeFlacDecoder.FMT_PCM_32) return AudioFormat.ENCODING_PCM_32BIT;
        }
        return AudioFormat.ENCODING_INVALID;
    }

    private static int bytesPerStereoFrame(int nativeFmt) {
        if (nativeFmt == NativeFlacDecoder.FMT_PCM_16) return 4;
        if (nativeFmt == NativeFlacDecoder.FMT_PCM_24_PACKED) return 6;
        return 8;
    }

    private static boolean isDirectSupported(AudioFormat fmt, AudioAttributes attrs) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return AudioManager.getDirectPlaybackSupport(fmt, attrs)
                        != AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED;
            }
            if (Build.VERSION.SDK_INT >= 29) {
                return AudioTrack.isDirectPlaybackSupported(fmt, attrs);
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static AudioTrack tryBuildAudioTrack(
            AudioAttributes attrs, AudioFormat fmt, int sampleRate, int bytesPerFrame, int performanceMode) {
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_OUT_STEREO, fmt.getEncoding());
            if (minBuf <= 0) return null;
            int desired = Math.max(4096, sampleRate / 8) * bytesPerFrame;
            int bufBytes = alignBufferBytes(minBuf * 2, desired, bytesPerFrame);
            AudioTrack.Builder b = new AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM);
            if (Build.VERSION.SDK_INT >= 26) {
                b.setPerformanceMode(performanceMode);
            }
            AudioTrack track = b.build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                try { track.release(); } catch (Throwable ignored) {}
                return null;
            }
            return track;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private OutputSpec resolveOutputSpec(int srcRate, int srcBps, boolean directRequested, int deviceNativeRate) {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();

        if (directRequested && srcRate >= 8000) {
            int[] candidates = selectCandidateFormats(srcBps, Build.VERSION.SDK_INT);
            for (int nf : candidates) {
                String key = ROUTE_DIRECT + ":" + srcRate + ":" + nf;
                if (sBadClockConfigs.contains(key)) continue;
                int enc = toAndroidEncoding(nf);
                if (enc == AudioFormat.ENCODING_INVALID) continue;
                try {
                    AudioFormat fmt = new AudioFormat.Builder()
                            .setSampleRate(srcRate)
                            .setEncoding(enc)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build();
                    if (isDirectSupported(fmt, attrs)) {
                        return new OutputSpec(
                                true, srcRate, nf, bytesPerStereoFrame(nf),
                                "DIRECT", ROUTE_DIRECT, key, AudioTrack.PERFORMANCE_MODE_NONE);
                    }
                } catch (Throwable ignored) {}
            }

            int[] deepCandidates = new int[]{
                    NativeFlacDecoder.FMT_PCM_FLOAT,
                    NativeFlacDecoder.FMT_PCM_32,
                    NativeFlacDecoder.FMT_PCM_16
            };
            for (int nf : deepCandidates) {
                String key = ROUTE_DEEP_NATIVE + ":" + srcRate + ":" + nf;
                if (sBadClockConfigs.contains(key)) continue;
                int enc = toAndroidEncoding(nf);
                if (enc == AudioFormat.ENCODING_INVALID) continue;
                int minBuf = AudioTrack.getMinBufferSize(srcRate, AudioFormat.CHANNEL_OUT_STEREO, enc);
                if (minBuf > 0) {
                    return new OutputSpec(
                            true, srcRate, nf, bytesPerStereoFrame(nf),
                            "NATIVE", ROUTE_DEEP_NATIVE, key, AudioTrack.PERFORMANCE_MODE_POWER_SAVING);
                }
            }
        }

        int fbRate = selectFallbackSampleRate(srcRate, deviceNativeRate);
        String lbl = (srcRate != fbRate || srcBps > 16)
                ? (fbRate == 48000 ? "48k" : "44.1k")
                : "";
        String key = ROUTE_FALLBACK + ":" + fbRate + ":" + NativeFlacDecoder.FMT_PCM_16;
        return new OutputSpec(
                false, fbRate, NativeFlacDecoder.FMT_PCM_16, 4,
                lbl, ROUTE_FALLBACK, key, AudioTrack.PERFORMANCE_MODE_NONE);
    }

    private OutputConfig openAudioTrack(int srcRate, int srcBps, boolean directRequested, int deviceNativeRate) {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();

        if (directRequested && srcRate >= 8000) {
            int[] candidates = selectCandidateFormats(srcBps, Build.VERSION.SDK_INT);
            for (int nf : candidates) {
                OutputConfig cfg = tryOpenNativeTrack(
                        attrs, srcRate, srcBps, nf, true,
                        AudioTrack.PERFORMANCE_MODE_NONE, ROUTE_DIRECT, "DIRECT");
                if (cfg != null) return cfg;
            }

            int[] deepCandidates = new int[]{
                    NativeFlacDecoder.FMT_PCM_FLOAT,
                    NativeFlacDecoder.FMT_PCM_32,
                    NativeFlacDecoder.FMT_PCM_16
            };
            for (int nf : deepCandidates) {
                OutputConfig cfg = tryOpenNativeTrack(
                        attrs, srcRate, srcBps, nf, false,
                        AudioTrack.PERFORMANCE_MODE_POWER_SAVING, ROUTE_DEEP_NATIVE, "NATIVE");
                if (cfg != null) return cfg;
            }
        }

        int fbRate = selectFallbackSampleRate(srcRate, deviceNativeRate);
        AudioFormat fallbackFmt = new AudioFormat.Builder()
                .setSampleRate(fbRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build();
        AudioTrack track = tryBuildAudioTrack(
                attrs, fallbackFmt, fbRate, 4, AudioTrack.PERFORMANCE_MODE_NONE);
        if (track == null && fbRate != 44100) {
            fbRate = 44100;
            fallbackFmt = new AudioFormat.Builder()
                    .setSampleRate(44100)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build();
            track = tryBuildAudioTrack(
                    attrs, fallbackFmt, 44100, 4, AudioTrack.PERFORMANCE_MODE_NONE);
        }
        if (track == null) return null;
        String lbl = (srcRate != fbRate || srcBps > 16)
                ? (fbRate == 48000 ? "48k" : "44.1k")
                : "";
        String key = ROUTE_FALLBACK + ":" + fbRate + ":" + NativeFlacDecoder.FMT_PCM_16;
        Log.i(TAG, "Opened fallback output: srcRate=" + srcRate + " fbRate=" + fbRate + " label=" + lbl);
        OutputSpec spec = new OutputSpec(
                false, fbRate, NativeFlacDecoder.FMT_PCM_16, 4,
                lbl, ROUTE_FALLBACK, key, AudioTrack.PERFORMANCE_MODE_NONE);
        return new OutputConfig(track, spec);
    }

    private OutputConfig tryOpenNativeTrack(
            AudioAttributes attrs, int srcRate, int srcBps, int nf,
            boolean requireDirectSupport, int performanceMode, int routeKind, String label) {
        String key = routeKind + ":" + srcRate + ":" + nf;
        if (sBadClockConfigs.contains(key)) return null;
        int enc = toAndroidEncoding(nf);
        if (enc == AudioFormat.ENCODING_INVALID) return null;
        int bpf = bytesPerStereoFrame(nf);
        try {
            AudioFormat fmt = new AudioFormat.Builder()
                    .setSampleRate(srcRate)
                    .setEncoding(enc)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build();
            if (requireDirectSupport && !isDirectSupported(fmt, attrs)) return null;
            AudioTrack track = null;
            boolean hookApplied = false;
            boolean useHook = requireDirectSupport
                    && SurfansDirectHook.isDeviceEligible()
                    && SurfansDirectHook.isWiredOutputConnected(mAudioManager)
                    && SurfansDirectHook.isSupportedWiredDirectFormat(srcRate, nf)
                    && SurfansDirectHook.ensureInstalled();
            if (useHook) {
                SurfansDirectHook.setForceDirectForCurrentThread(true);
                try {
                    track = tryBuildAudioTrack(attrs, fmt, srcRate, bpf, performanceMode);
                } finally {
                    SurfansDirectHook.setForceDirectForCurrentThread(false);
                }
                hookApplied = SurfansDirectHook.consumeHookAppliedFlag();
            }
            if (track == null) {
                hookApplied = false;
                track = tryBuildAudioTrack(attrs, fmt, srcRate, bpf, performanceMode);
            }
            if (track != null) {
                if (track.getSampleRate() == srcRate) {
                    Log.i(TAG, "Opened output: sr=" + srcRate + " bps=" + srcBps
                            + " route=" + routeKind + " fmt=" + nf + " label=" + label
                            + " hookDirect=" + hookApplied);
                    OutputSpec spec = new OutputSpec(
                            true, srcRate, nf, bpf, label, routeKind, key, performanceMode);
                    return new OutputConfig(track, spec);
                }
                try { track.release(); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void stopCurrentEngine() {
        mPlaying = false;
        mOutputModeLabel = "";
        PlaybackSession old = mSession;
        mSession = null;
        if (old != null) {
            old.cancelled.set(true);
            synchronized (old.pauseLock) {
                old.pauseLock.notifyAll();
            }
            AudioTrack at = old.activeTrack;
            if (at != null) {
                releaseAudioTrackQuietly(at);
            }
            if (old.thread != null && old.thread != Thread.currentThread()) {
                try {
                    old.thread.join(250);
                } catch (InterruptedException ignored) {}
            }
        }
        mMainHandler.removeCallbacks(mProgressTick);
        releaseWakeLock();
    }

    private int queryDeviceNativeSampleRate() {
        if (mAudioManager != null) {
            try {
                String srStr = mAudioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE);
                if (srStr != null) {
                    int sr = Integer.parseInt(srStr);
                    if (sr == 44100 || sr == 48000) return sr;
                }
            } catch (Throwable ignored) {}
        }
        return 44100;
    }

    private void registerAudioDeviceCallback() {
        if (mAudioManager == null || mAudioDeviceCallback != null) return;
        mAudioDeviceCallback = new AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                sBadClockConfigs.clear();
                mDeviceNativeRate = queryDeviceNativeSampleRate();
            }

            @Override
            public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                sBadClockConfigs.clear();
                mDeviceNativeRate = queryDeviceNativeSampleRate();
            }
        };
        try {
            mAudioManager.registerAudioDeviceCallback(mAudioDeviceCallback, mMainHandler);
        } catch (Throwable ignored) {}
    }

    private void unregisterAudioDeviceCallback() {
        if (mAudioManager != null && mAudioDeviceCallback != null) {
            try {
                mAudioManager.unregisterAudioDeviceCallback(mAudioDeviceCallback);
            } catch (Throwable ignored) {}
            mAudioDeviceCallback = null;
        }
    }

    private boolean requestAudioFocus() {
        if (mAudioManager == null) return true;
        if (mFocusRequest == null) {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            mFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(this)
                    .build();
        }
        int res = mAudioManager.requestAudioFocus(mFocusRequest);
        return res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonAudioFocus() {
        if (mAudioManager != null && mFocusRequest != null) {
            try { mAudioManager.abandonAudioFocusRequest(mFocusRequest); } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onAudioFocusChange(int focusChange) {
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (mPlaying) {
                pause();
                mUserPaused = (focusChange == AudioManager.AUDIOFOCUS_LOSS);
            }
            if (focusChange == AudioManager.AUDIOFOCUS_LOSS && mMediaSession != null) {
                try { mMediaSession.setActive(false); } catch (Throwable ignored) {}
            }
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            if (!mUserPaused && !mPlaying && getCurrentTrack() != null) {
                play();
            }
        }
    }

    private void registerNoisyReceiver() {
        if (!mNoisyRegistered) {
            IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(mNoisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(mNoisyReceiver, filter);
            }
            mNoisyRegistered = true;
        }
    }

    private void unregisterNoisyReceiver() {
        if (mNoisyRegistered) {
            try { unregisterReceiver(mNoisyReceiver); } catch (Throwable ignored) {}
            mNoisyRegistered = false;
        }
    }

    private void registerMediaSession() {
        if (mMediaSession != null) {
            if (!mMediaSession.isActive()) mMediaSession.setActive(true);
            return;
        }
        mMediaSession = new MediaSession(this, "RetroCornerSession");
        mMediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);

        Intent mediaIntent = new Intent(Intent.ACTION_MEDIA_BUTTON);
        mediaIntent.setComponent(new ComponentName(this, MediaButtonReceiver.class));
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, mediaIntent, flags);
        mMediaSession.setMediaButtonReceiver(pi);

        mMediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() { play(); }

            @Override
            public void onPause() { pause(); }

            @Override
            public void onSkipToNext() { next(); }

            @Override
            public void onSkipToPrevious() { prev(); }

            @Override
            public void onSeekTo(long pos) { seekTo((int) pos); }

            @Override
            public void onStop() { pause(); }
        });
        mMediaSession.setActive(true);
    }

    private void unregisterMediaSession() {
        if (mMediaSession != null) {
            try { mMediaSession.setActive(false); } catch (Throwable ignored) {}
            try { mMediaSession.release(); } catch (Throwable ignored) {}
            mMediaSession = null;
        }
    }

    private void updateMediaSessionState(int state) {
        if (mMediaSession == null) return;
        long actions = PlaybackState.ACTION_PLAY
                | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_STOP;
        PlaybackState ps = new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, mCurrentPosMs, mPlaying ? 1.0f : 0.0f)
                .build();
        mMediaSession.setPlaybackState(ps);
    }

    private void updateMediaSessionMetadata(Track t) {
        if (mMediaSession == null || t == null) return;
        MediaMetadata meta = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, mCurrentDurMs)
                .build();
        mMediaSession.setMetadata(meta);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW);
                ch.setSound(null, null);
                ch.enableVibration(false);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private PendingIntent serviceActionIntent(String action, int reqCode) {
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        return PendingIntent.getService(
                this, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification(Track t, boolean playing) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = (t != null && t.title != null) ? t.title : "RetroCorner";
        String text = t != null ? t.getSubtitle() : "";

        Notification.Builder nb = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(playing)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "Previous",
                        serviceActionIntent(ACTION_PREV, 1)).build())
                .addAction(new Notification.Action.Builder(
                        playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "Pause" : "Play",
                        serviceActionIntent(ACTION_TOGGLE, 2)).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "Next",
                        serviceActionIntent(ACTION_NEXT, 3)).build());

        if (mMediaSession != null) {
            nb.setStyle(new Notification.MediaStyle()
                    .setMediaSession(mMediaSession.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2));
        }
        return nb.build();
    }

    private void updateForegroundNotification(boolean active) {
        Track t = getCurrentTrack();
        if (!active || t == null) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            return;
        }
        startForegroundCompat(buildNotification(t, true));
    }

    private void startForegroundCompat(Notification notif) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Foreground start blocked: " + t.getMessage());
        }
    }

    private void acquireWakeLock() {
        if (mWakeLock != null && !mWakeLock.isHeld()) {
            mWakeLock.acquire();
        }
    }

    private void releaseWakeLock() {
        if (mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
        }
    }

    private void saveState() {
        Track t = getCurrentTrack();
        if (t == null) return;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString("last_path", t.path)
                .putInt("last_pos", mCurrentPosMs)
                .apply();
    }

    private void notifyListener() {
        final Listener l = mListener;
        if (l == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mMainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (mListener != null) {
                        mListener.onPlaybackStateChanged(getCurrentTrack(), mPlaying, mCurrentPosMs, mCurrentDurMs);
                    }
                }
            });
            return;
        }
        l.onPlaybackStateChanged(getCurrentTrack(), mPlaying, mCurrentPosMs, mCurrentDurMs);
    }
}
