package com.retrocorner.player;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RelativeLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity implements MusicService.Listener, ExternalMediaBridge.Listener {
    private static final int MODE_TRACKS = 0;
    private static final int MODE_ALBUMS = 1;
    private static final int MODE_ALBUM_TRACKS = 2;
    private static final int MODE_ARTISTS = 3;
    private static final int MODE_ARTIST_TRACKS = 4;
    private static final int MODE_PLAYLISTS = 5;
    private static final int MODE_PLAYLIST_TRACKS = 6;
    private static final int REQ_READ_STORAGE = 1001;
    private static final int REQ_IMPORT_PLAYLIST = 1002;

    private View mRootContainer;
    private WaveBackgroundView mWaveBg;
    private CornerButtonView mBtnLibrary;
    private CornerButtonView mBtnApps;
    private CornerButtonView mBtnPrev;
    private CornerButtonView mBtnNext;
    private PlayPauseButtonView mBtnPlayPause;
    private ShuffleButtonView mBtnShuffle;

    private View mNowPlayingRoot;
    private LinearLayout mNowPlayingContent;
    private LinearLayout mNowPlayingInfo;
    private View mArtFrame;
    private ImageView mImgArt;
    private ArtFallbackView mArtFallback;
    private TextView mTxtTitle;
    private TextView mTxtSubtitle;
    private TextView mTxtFormat;
    private SeekBar mSeekBar;
    private TextView mTxtElapsed;
    private TextView mTxtTotal;

    private View mLibraryOverlay;
    private View mLibHeader;
    private View mLibHeaderDivider;
    private View mLibTabBar;
    private View mLibDivider;
    private View mBtnLibBack;
    private TextView mTabTracks;
    private TextView mTabAlbums;
    private TextView mTabArtists;
    private TextView mTabPlaylists;
    private TextView mBtnLibRescan;
    private View mAlbumDrillBar;
    private TextView mTxtAlbumDrillTitle;
    private View mPlaylistActionBar;
    private TextView mBtnPlaylistNew;
    private TextView mBtnPlaylistImport;
    private ListView mListLibrary;
    private TextView mTxtLibEmpty;
    private TextView mTxtFastScrollLetter;

    private View mTrackMenuOverlay;
    private View mTrackMenuCard;
    private View mTrackMenuTopDivider;
    private View mTrackMenuDivider;
    private TextView mTxtTrackMenuTitle;
    private TextView mBtnTrackMenuAddPlaylist;
    private TextView mBtnTrackMenuRemovePlaylist;
    private TextView mBtnTrackMenuCancel;

    private View mPlaylistPickerOverlay;
    private View mPlaylistPickerCard;
    private View mPlaylistPickerTopDivider;
    private View mPlaylistPickerDivider;
    private TextView mTxtPlaylistPickerTitle;
    private ListView mListPlaylistPicker;
    private TextView mTxtPlaylistPickerEmpty;
    private TextView mBtnPlaylistPickerNew;
    private TextView mBtnPlaylistPickerCancel;

    private View mPlaylistNameOverlay;
    private View mPlaylistNameCard;
    private View mPlaylistNameDivider;
    private TextView mTxtPlaylistNameTitle;
    private EditText mEditPlaylistName;
    private TextView mBtnPlaylistNameConfirm;
    private TextView mBtnPlaylistNameCancel;

    private View mPlaylistMenuOverlay;
    private View mPlaylistMenuCard;
    private View mPlaylistMenuTopDivider;
    private View mPlaylistMenuDivider;
    private TextView mTxtPlaylistMenuTitle;
    private TextView mBtnPlaylistMenuRename;
    private TextView mBtnPlaylistMenuDelete;
    private TextView mBtnPlaylistMenuCancel;

    private TextView mTxtBottomNotice;

    private View mAppsOverlay;
    private View mAppsHeader;
    private View mAppsDivider;
    private View mBtnAppsBack;
    private View mBtnAppsTheme;
    private View mViewThemeDot;
    private ListView mListApps;

    private View mThemeOverlay;
    private View mThemeHeader;
    private View mThemeDivider;
    private View mBtnThemeBack;
    private ListView mListSettings;

    private View mToneOverlay;
    private View mToneCard;
    private View mToneTopDivider;
    private View mToneDivider;
    private View mRowToneBass;
    private View mRowToneMid;
    private View mRowToneTreble;
    private TextView mBtnToneBassDec;
    private TextView mTxtToneBassVal;
    private TextView mBtnToneBassInc;
    private TextView mBtnToneMidDec;
    private TextView mTxtToneMidVal;
    private TextView mBtnToneMidInc;
    private TextView mBtnToneTrebleDec;
    private TextView mTxtToneTrebleVal;
    private TextView mBtnToneTrebleInc;
    private TextView mBtnToneReset;
    private TextView mBtnToneDone;

    private View mHwMenuOverlay;
    private View mHwMenuCard;
    private View mHwMenuDivider;
    private TextView mBtnHwMenuLibrary;
    private TextView mBtnHwMenuApps;
    private TextView mBtnHwMenuCancel;

    private final Handler mUiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mScanPool = Executors.newSingleThreadExecutor();
    private final ExecutorService mFastIoPool = Executors.newFixedThreadPool(2);
    private final ExecutorService mPlaylistPool = Executors.newSingleThreadExecutor();
    private final AtomicBoolean mScanInFlight = new AtomicBoolean(false);
    private final LruCache<String, Bitmap> mThumbCache = createThumbCache();

    private static LruCache<String, Bitmap> createThumbCache() {
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheKb = Math.max(4096, Math.min(8192, maxKb / 16));
        return new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
    }

    private MusicService mService;
    private ExternalMediaBridge mExternalBridge;
    private ExternalMediaState mExternalState;
    private boolean mShowingExternal = false;
    private long mSuppressExternalUntilMs = 0L;
    private Track mLastLocalTrack = null;
    private boolean mLastLocalPlaying = false;
    private int mLastLocalPosMs = 0;
    private int mLastLocalDurMs = 0;

    private boolean mBound = false;
    private boolean mUserSeeking = false;
    private String mLoadedArtKey = null;
    private boolean mImmersiveBarsHidden = false;
    private int mInsetLeft = 0;
    private int mInsetTop = 0;
    private int mInsetRight = 0;
    private int mInsetBottom = 0;
    private boolean mInsetsAppliedOnce = false;
    private int mLastLayoutW = -1;
    private int mLastLayoutH = -1;
    private int mCurrentArtSizePx = 0;

    private final Runnable mApplyLayoutRunnable = new Runnable() {
        @Override
        public void run() {
            int w = mNowPlayingRoot != null ? mNowPlayingRoot.getWidth() : 0;
            int h = mNowPlayingRoot != null ? mNowPlayingRoot.getHeight() : 0;
            if (w <= 0 || h <= 0) {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                w = dm.widthPixels;
                h = dm.heightPixels;
            }
            applyResponsiveNowPlayingLayout(w, h);
        }
    };

    private final Runnable mExternalProgressTick = new Runnable() {
        @Override
        public void run() {
            if (!mShowingExternal || mExternalState == null) return;
            if (!mUserSeeking && mExternalState.durationMs > 0) {
                int pos = ExternalMediaState.computeInterpolatedPositionMs(
                        mExternalState.basePositionMs,
                        mExternalState.updateTimeMs,
                        mExternalState.playbackSpeed,
                        mExternalState.isPlaying,
                        SystemClock.elapsedRealtime(),
                        mExternalState.durationMs);
                int dur = (int) Math.min(Integer.MAX_VALUE, mExternalState.durationMs);
                mSeekBar.setMax(dur);
                mSeekBar.setProgress(Math.min(pos, dur));
                mTxtElapsed.setText(Track.formatTime(pos));
            }
            if (mExternalState.isPlaying) {
                mUiHandler.postDelayed(this, 400);
            }
        }
    };

    private ThemePalette mTheme = ThemePalette.MONO;
    private boolean mWaveAnimEnabled = true;
    private boolean mDirectOutputEnabled = true;
    private boolean mNormEnabled = false;
    private int mToneBassDb = 0;
    private int mToneMidDb = 0;
    private int mToneTrebleDb = 0;
    private boolean mHardwareControlsEnabled = false;
    private boolean mStoragePermissionDenied = false;
    private boolean mPlaylistDeleteArmed = false;
    private String mActiveOutputLabel = "";

    private final HardwareWheelController mWheelController = new HardwareWheelController();
    private int mHwMenuFocusIndex = 0;
    private int mTrackMenuFocusIndex = 0;
    private int mPlaylistPickerFocusIndex = 0;
    private int mPlaylistMenuFocusIndex = 0;
    private int mToneFocusIndex = 0;
    private boolean mToneAdjustingBand = false;
    private int mLibFocusIndex = 4;
    private int mAppsFocusIndex = 2;
    private int mThemeFocusIndex = 2;
    private boolean mAppsFocusTouched = false;
    private int mLastSelectedAlbumIndex = 0;
    private int mLastSelectedArtistIndex = 0;
    private int mLastSelectedPlaylistIndex = 0;
    private Object mOnBackInvokedCallback = null;

    private final Runnable mSelectLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (mWheelController.onSelectLongPressTimeout()) {
                handleHardwareLongPress();
            }
        }
    };

    private final Runnable mHideFastScrollHud = new Runnable() {
        @Override
        public void run() {
            if (mTxtFastScrollLetter != null) {
                mTxtFastScrollLetter.setVisibility(View.GONE);
            }
        }
    };

    private final Runnable mHideBottomNotice = new Runnable() {
        @Override
        public void run() {
            if (mTxtBottomNotice != null) {
                mTxtBottomNotice.setVisibility(View.GONE);
            }
        }
    };

    private List<Track> mAllTracks = Collections.emptyList();
    private List<Track.Album> mAllAlbums = Collections.emptyList();
    private List<Track.Artist> mAllArtists = Collections.emptyList();
    private Map<String, Track> mTracksByPath = Collections.emptyMap();
    private List<Playlist> mPlaylists = new ArrayList<Playlist>();
    private Track.Album mSelectedAlbum = null;
    private Track.Artist mSelectedArtist = null;
    private Playlist mSelectedPlaylist = null;
    private List<Track> mSelectedPlaylistTracks = Collections.emptyList();
    private int mLibraryMode = MODE_TRACKS;
    private String mActiveTrackPath = null;

    private Track mPendingMenuTrack = null;
    private int mPendingMenuTrackIndex = -1;
    private Playlist mPendingMenuPlaylist = null;
    private Playlist mRenamingPlaylist = null;
    private boolean mPickerShowingImportFiles = false;
    private List<File> mFallbackImportFiles = Collections.emptyList();

    private final LibraryAdapter mLibraryAdapter = new LibraryAdapter();
    private final PlaylistPickerAdapter mPlaylistPickerAdapter = new PlaylistPickerAdapter();
    private final AppsAdapter mAppsAdapter = new AppsAdapter();
    private final SettingsAdapter mSettingsAdapter = new SettingsAdapter();
    private final List<AppEntry> mAppEntries = new ArrayList<AppEntry>();
    private final ThemePalette[] mPalettes = ThemePalette.all();
    private final List<SettingsRow> mSettingsRows = new ArrayList<SettingsRow>();
    private Map<String, PlaylistSummary> mPlaylistSummaries = Collections.emptyMap();

    private static final class PlaylistSummary {
        final int count;
        final Track coverTrack;

        PlaylistSummary(int count, Track coverTrack) {
            this.count = count;
            this.coverTrack = coverTrack;
        }
    }

    private static final class SettingsRow {
        static final int TYPE_HEADER = 0;
        static final int TYPE_TOGGLE = 1;
        static final int TYPE_TONE = 2;
        static final int TYPE_THEME = 3;

        static final int ID_DIRECT_OUTPUT = 1;
        static final int ID_NORMALIZATION = 2;
        static final int ID_WAVE_ANIM = 3;
        static final int ID_EXTERNAL_SOURCES = 4;
        static final int ID_HARDWARE_CONTROLS = 5;

        final int type;
        final int id;
        final String label;
        final ThemePalette palette;

        SettingsRow(int type, int id, String label, ThemePalette palette) {
            this.type = type;
            this.id = id;
            this.label = label;
            this.palette = palette;
        }
    }

    private final ServiceConnection mConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            MusicService.LocalBinder lb = (MusicService.LocalBinder) binder;
            mService = lb.getService();
            mBound = true;
            mBtnShuffle.setShuffleEnabled(mService.isShuffleEnabled());
            mDirectOutputEnabled = mService.isDirectOutputEnabled();
            mNormEnabled = mService.isNormalizationEnabled();
            mToneBassDb = mService.getToneBassDb();
            mToneMidDb = mService.getToneMidDb();
            mToneTrebleDb = mService.getToneTrebleDb();
            mSettingsAdapter.notifyDataSetChanged();
            updateToneViews();
            mService.setListener(MainActivity.this);
            if (!mAllTracks.isEmpty()) {
                mService.syncQueueIfEmpty(mAllTracks);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mBound = false;
            mService = null;
        }
    };

    private static final class AppEntry {
        String label;
        String packageName;
        String activityName;
        Drawable icon;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window win = getWindow();
        win.setFormat(PixelFormat.RGBA_8888);
        win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        win.setStatusBarColor(0x00000000);
        win.setNavigationBarColor(0x00000000);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setContentView(R.layout.activity_main);

        mTheme = ThemePalette.load(this);
        mWaveAnimEnabled = ThemePalette.isWaveAnimEnabled(this);
        android.content.SharedPreferences prefs = getSharedPreferences("retrocorner_state", MODE_PRIVATE);
        mDirectOutputEnabled = prefs.getBoolean("direct_output_enabled", true);
        mNormEnabled = prefs.getBoolean("norm_enabled", false);
        mToneBassDb = clampToneDb(prefs.getInt("tone_bass_db", 0));
        mToneMidDb = clampToneDb(prefs.getInt("tone_mid_db", 0));
        mToneTrebleDb = clampToneDb(prefs.getInt("tone_treble_db", 0));
        mHardwareControlsEnabled = prefs.getBoolean("hardware_controls_enabled", false);

        mPlaylists = PlaylistStore.load(this);
        rebuildPlaylistSummaries();
        rebuildSettingsRows();

        bindViews();
        setupListeners();
        registerBackInvokedCallbackIfSupported();
        applyTheme(mTheme);
        applyImmersiveSystemBars(false, true);
        if (mRootContainer != null) {
            mRootContainer.requestApplyInsets();
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        applyResponsiveNowPlayingLayout(dm.widthPixels, dm.heightPixels);
        updateWaveAnimationVisibility();

        if (!hasAudioPermission()) {
            requestAudioPermission();
        } else {
            loadLibraryAsync(false);
        }

        Intent svc = new Intent(this, MusicService.class);
        startService(svc);
        bindService(svc, mConn, Context.BIND_AUTO_CREATE);

        mExternalBridge = ExternalMediaBridge.getInstance(this);
        mExternalBridge.addListener(this);
        mExternalBridge.startMonitoring();
    }

    private boolean hasAudioPermission() {
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
            return true;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAudioPermission() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        requestPermissions(new String[]{perm}, REQ_READ_STORAGE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_READ_STORAGE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                mStoragePermissionDenied = false;
                loadLibraryAsync(true);
            } else {
                mStoragePermissionDenied = !hasAudioPermission();
                refreshLibraryViews(false);
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT_PLAYLIST && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                importPlaylistFromUri(uri);
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        showNowPlaying();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        mLastLayoutW = -1;
        mLastLayoutH = -1;
        if (mNowPlayingRoot != null) {
            mNowPlayingRoot.removeCallbacks(mApplyLayoutRunnable);
            mNowPlayingRoot.requestLayout();
            mNowPlayingRoot.post(mApplyLayoutRunnable);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveSystemBars(mImmersiveBarsHidden, true);
        if (hasAudioPermission()) {
            if (mStoragePermissionDenied) {
                mStoragePermissionDenied = false;
                refreshLibraryViews(false);
            }
            if (mAllTracks.isEmpty() && !mScanInFlight.get()) {
                loadLibraryAsync(false);
            }
        }
        if (mExternalBridge != null) {
            mExternalBridge.refreshSessions();
        }
        mSettingsAdapter.notifyDataSetChanged();
        if (mShowingExternal && mExternalState != null && mExternalState.isPlaying) {
            mUiHandler.removeCallbacks(mExternalProgressTick);
            mUiHandler.post(mExternalProgressTick);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveSystemBars(mImmersiveBarsHidden, true);
        }
    }

    @Override
    protected void onPause() {
        mUiHandler.removeCallbacks(mExternalProgressTick);
        mUiHandler.removeCallbacks(mSelectLongPressRunnable);
        mWheelController.cancelSelectPress();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        unregisterBackInvokedCallbackIfSupported();
        mUiHandler.removeCallbacksAndMessages(null);
        mWheelController.cancelSelectPress();
        if (mNowPlayingRoot != null) {
            mNowPlayingRoot.removeCallbacks(mApplyLayoutRunnable);
        }
        if (mExternalBridge != null) {
            mExternalBridge.removeListener(this);
        }
        if (mBound) {
            if (mService != null) mService.setListener(null);
            unbindService(mConn);
            mBound = false;
        }
        mScanPool.shutdownNow();
        mFastIoPool.shutdownNow();
        mPlaylistPool.shutdownNow();
        super.onDestroy();
    }

    private void bindViews() {
        mRootContainer = findViewById(R.id.root_container);
        mWaveBg = (WaveBackgroundView) findViewById(R.id.wave_bg);
        mBtnLibrary = (CornerButtonView) findViewById(R.id.btn_corner_library);
        mBtnApps = (CornerButtonView) findViewById(R.id.btn_corner_apps);
        mBtnPrev = (CornerButtonView) findViewById(R.id.btn_corner_prev);
        mBtnNext = (CornerButtonView) findViewById(R.id.btn_corner_next);
        mBtnPlayPause = (PlayPauseButtonView) findViewById(R.id.btn_play_pause);
        mBtnShuffle = (ShuffleButtonView) findViewById(R.id.btn_shuffle);

        mBtnLibrary.configure(CornerButtonView.CORNER_TOP_LEFT, CornerButtonView.ICON_LIBRARY);
        mBtnApps.configure(CornerButtonView.CORNER_TOP_RIGHT, CornerButtonView.ICON_APPS);
        mBtnPrev.configure(CornerButtonView.CORNER_BOTTOM_LEFT, CornerButtonView.ICON_PREV);
        mBtnNext.configure(CornerButtonView.CORNER_BOTTOM_RIGHT, CornerButtonView.ICON_NEXT);

        mNowPlayingRoot = findViewById(R.id.now_playing_root);
        mNowPlayingContent = (LinearLayout) findViewById(R.id.now_playing_content);
        mNowPlayingInfo = (LinearLayout) findViewById(R.id.now_playing_info);
        mArtFrame = findViewById(R.id.art_frame);
        mImgArt = (ImageView) findViewById(R.id.img_album_art);
        mArtFallback = (ArtFallbackView) findViewById(R.id.txt_art_fallback);
        mTxtTitle = (TextView) findViewById(R.id.txt_title);
        mTxtSubtitle = (TextView) findViewById(R.id.txt_subtitle);
        mTxtFormat = (TextView) findViewById(R.id.txt_format);
        mSeekBar = (SeekBar) findViewById(R.id.seek_bar);
        mTxtElapsed = (TextView) findViewById(R.id.txt_time_elapsed);
        mTxtTotal = (TextView) findViewById(R.id.txt_time_total);
        mTxtTitle.setSelected(true);

        mLibraryOverlay = findViewById(R.id.library_overlay);
        mLibHeader = findViewById(R.id.lib_header);
        mLibHeaderDivider = findViewById(R.id.lib_header_divider);
        mLibTabBar = findViewById(R.id.lib_tab_bar);
        mLibDivider = findViewById(R.id.lib_divider);
        mBtnLibBack = findViewById(R.id.btn_lib_back);
        mTabTracks = (TextView) findViewById(R.id.tab_tracks);
        mTabAlbums = (TextView) findViewById(R.id.tab_albums);
        mTabArtists = (TextView) findViewById(R.id.tab_artists);
        mTabPlaylists = (TextView) findViewById(R.id.tab_playlists);
        mBtnLibRescan = (TextView) findViewById(R.id.btn_lib_rescan);
        mAlbumDrillBar = findViewById(R.id.album_drill_bar);
        mTxtAlbumDrillTitle = (TextView) findViewById(R.id.txt_album_drill_title);
        mPlaylistActionBar = findViewById(R.id.playlist_action_bar);
        mBtnPlaylistNew = (TextView) findViewById(R.id.btn_playlist_new);
        mBtnPlaylistImport = (TextView) findViewById(R.id.btn_playlist_import);
        mListLibrary = (ListView) findViewById(R.id.list_library);
        mTxtLibEmpty = (TextView) findViewById(R.id.txt_lib_empty);
        mTxtFastScrollLetter = (TextView) findViewById(R.id.txt_fast_scroll_letter);

        mAppsOverlay = findViewById(R.id.apps_overlay);
        mAppsHeader = findViewById(R.id.apps_header);
        mAppsDivider = findViewById(R.id.apps_divider);
        mBtnAppsBack = findViewById(R.id.btn_apps_back);
        mBtnAppsTheme = findViewById(R.id.btn_apps_theme);
        mViewThemeDot = findViewById(R.id.view_theme_dot);
        mListApps = (ListView) findViewById(R.id.list_apps);

        mThemeOverlay = findViewById(R.id.theme_overlay);
        mThemeHeader = findViewById(R.id.theme_header);
        mThemeDivider = findViewById(R.id.theme_divider);
        mBtnThemeBack = findViewById(R.id.btn_theme_back);
        mListSettings = (ListView) findViewById(R.id.list_settings);

        mToneOverlay = findViewById(R.id.tone_overlay);
        mToneCard = findViewById(R.id.tone_card);
        mToneTopDivider = findViewById(R.id.tone_top_divider);
        mToneDivider = findViewById(R.id.tone_divider);
        mRowToneBass = findViewById(R.id.row_tone_bass);
        mRowToneMid = findViewById(R.id.row_tone_mid);
        mRowToneTreble = findViewById(R.id.row_tone_treble);
        mBtnToneBassDec = (TextView) findViewById(R.id.btn_tone_bass_dec);
        mTxtToneBassVal = (TextView) findViewById(R.id.txt_tone_bass_val);
        mBtnToneBassInc = (TextView) findViewById(R.id.btn_tone_bass_inc);
        mBtnToneMidDec = (TextView) findViewById(R.id.btn_tone_mid_dec);
        mTxtToneMidVal = (TextView) findViewById(R.id.txt_tone_mid_val);
        mBtnToneMidInc = (TextView) findViewById(R.id.btn_tone_mid_inc);
        mBtnToneTrebleDec = (TextView) findViewById(R.id.btn_tone_treble_dec);
        mTxtToneTrebleVal = (TextView) findViewById(R.id.txt_tone_treble_val);
        mBtnToneTrebleInc = (TextView) findViewById(R.id.btn_tone_treble_inc);
        mBtnToneReset = (TextView) findViewById(R.id.btn_tone_reset);
        mBtnToneDone = (TextView) findViewById(R.id.btn_tone_done);

        mHwMenuOverlay = findViewById(R.id.hw_menu_overlay);
        mHwMenuCard = findViewById(R.id.hw_menu_card);
        mHwMenuDivider = findViewById(R.id.hw_menu_divider);
        mBtnHwMenuLibrary = (TextView) findViewById(R.id.btn_hw_menu_library);
        mBtnHwMenuApps = (TextView) findViewById(R.id.btn_hw_menu_apps);
        mBtnHwMenuCancel = (TextView) findViewById(R.id.btn_hw_menu_cancel);

        mTrackMenuOverlay = findViewById(R.id.track_menu_overlay);
        mTrackMenuCard = findViewById(R.id.track_menu_card);
        mTrackMenuTopDivider = findViewById(R.id.track_menu_top_divider);
        mTrackMenuDivider = findViewById(R.id.track_menu_divider);
        mTxtTrackMenuTitle = (TextView) findViewById(R.id.txt_track_menu_title);
        mBtnTrackMenuAddPlaylist = (TextView) findViewById(R.id.btn_track_menu_add_playlist);
        mBtnTrackMenuRemovePlaylist = (TextView) findViewById(R.id.btn_track_menu_remove_playlist);
        mBtnTrackMenuCancel = (TextView) findViewById(R.id.btn_track_menu_cancel);

        mPlaylistPickerOverlay = findViewById(R.id.playlist_picker_overlay);
        mPlaylistPickerCard = findViewById(R.id.playlist_picker_card);
        mPlaylistPickerTopDivider = findViewById(R.id.playlist_picker_top_divider);
        mPlaylistPickerDivider = findViewById(R.id.playlist_picker_divider);
        mTxtPlaylistPickerTitle = (TextView) findViewById(R.id.txt_playlist_picker_title);
        mListPlaylistPicker = (ListView) findViewById(R.id.list_playlist_picker);
        mTxtPlaylistPickerEmpty = (TextView) findViewById(R.id.txt_playlist_picker_empty);
        mBtnPlaylistPickerNew = (TextView) findViewById(R.id.btn_playlist_picker_new);
        mBtnPlaylistPickerCancel = (TextView) findViewById(R.id.btn_playlist_picker_cancel);

        mPlaylistNameOverlay = findViewById(R.id.playlist_name_overlay);
        mPlaylistNameCard = findViewById(R.id.playlist_name_card);
        mPlaylistNameDivider = findViewById(R.id.playlist_name_divider);
        mTxtPlaylistNameTitle = (TextView) findViewById(R.id.txt_playlist_name_title);
        mEditPlaylistName = (EditText) findViewById(R.id.edit_playlist_name);
        mBtnPlaylistNameConfirm = (TextView) findViewById(R.id.btn_playlist_name_confirm);
        mBtnPlaylistNameCancel = (TextView) findViewById(R.id.btn_playlist_name_cancel);

        mPlaylistMenuOverlay = findViewById(R.id.playlist_menu_overlay);
        mPlaylistMenuCard = findViewById(R.id.playlist_menu_card);
        mPlaylistMenuTopDivider = findViewById(R.id.playlist_menu_top_divider);
        mPlaylistMenuDivider = findViewById(R.id.playlist_menu_divider);
        mTxtPlaylistMenuTitle = (TextView) findViewById(R.id.txt_playlist_menu_title);
        mBtnPlaylistMenuRename = (TextView) findViewById(R.id.btn_playlist_menu_rename);
        mBtnPlaylistMenuDelete = (TextView) findViewById(R.id.btn_playlist_menu_delete);
        mBtnPlaylistMenuCancel = (TextView) findViewById(R.id.btn_playlist_menu_cancel);

        mTxtBottomNotice = (TextView) findViewById(R.id.txt_bottom_notice);

        mListLibrary.setAdapter(mLibraryAdapter);
        mListPlaylistPicker.setAdapter(mPlaylistPickerAdapter);
        mListApps.setAdapter(mAppsAdapter);
        mListSettings.setAdapter(mSettingsAdapter);
    }

    private void setupListeners() {
        if (mRootContainer != null) {
            mRootContainer.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                @SuppressWarnings("deprecation")
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    if (mImmersiveBarsHidden) {
                        applySystemBarInsets(0, 0, 0, 0);
                    } else if (Build.VERSION.SDK_INT >= 30) {
                        android.graphics.Insets sys = insets.getInsets(
                                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                        applySystemBarInsets(sys.left, sys.top, sys.right, sys.bottom);
                    } else {
                        int left = insets.getSystemWindowInsetLeft();
                        int top = insets.getSystemWindowInsetTop();
                        int right = insets.getSystemWindowInsetRight();
                        int bottom = insets.getSystemWindowInsetBottom();
                        if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                            left = Math.max(left, insets.getDisplayCutout().getSafeInsetLeft());
                            top = Math.max(top, insets.getDisplayCutout().getSafeInsetTop());
                            right = Math.max(right, insets.getDisplayCutout().getSafeInsetRight());
                            bottom = Math.max(bottom, insets.getDisplayCutout().getSafeInsetBottom());
                        }
                        applySystemBarInsets(left, top, right, bottom);
                    }
                    return insets;
                }
            });
        }

        mNowPlayingRoot.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(
                    View v, int left, int top, int right, int bottom,
                    int oldLeft, int oldTop, int oldRight, int oldBottom) {
                int w = right - left;
                int h = bottom - top;
                if (w > 0 && h > 0 && (w != mLastLayoutW || h != mLastLayoutH)) {
                    mLastLayoutW = w;
                    mLastLayoutH = h;
                    mNowPlayingRoot.removeCallbacks(mApplyLayoutRunnable);
                    mNowPlayingRoot.post(mApplyLayoutRunnable);
                }
            }
        });

        mWaveBg.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                openThemePicker();
                return true;
            }
        });

        mBtnLibrary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openLibrary();
            }
        });

        mBtnApps.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openApps();
            }
        });

        mArtFrame.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mShowingExternal && mExternalBridge != null) {
                    mExternalBridge.openSourceApp(MainActivity.this);
                }
            }
        });

        mBtnPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mShowingExternal && mExternalBridge != null) {
                    mExternalBridge.togglePlayPause();
                    return;
                }
                if (mService != null) {
                    if (mService.getCurrentTrack() == null && !mAllTracks.isEmpty()) {
                        mService.setQueueAndPlay(mAllTracks, 0);
                    } else {
                        mService.togglePlayPause();
                    }
                }
            }
        });

        mBtnPrev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mShowingExternal && mExternalBridge != null) {
                    mExternalBridge.skipToPrevious();
                    return;
                }
                if (mService != null) mService.prev();
            }
        });

        mBtnNext.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mShowingExternal && mExternalBridge != null) {
                    mExternalBridge.skipToNext();
                    return;
                }
                if (mService != null) mService.next();
            }
        });

        mBtnShuffle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mShowingExternal) return;
                if (mService != null) mService.toggleShuffle();
            }
        });

        mSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    mTxtElapsed.setText(Track.formatTime(progress));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                mUserSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                mUserSeeking = false;
                if (mShowingExternal && mExternalBridge != null) {
                    mExternalBridge.seekTo(seekBar.getProgress());
                    return;
                }
                if (mService != null) {
                    mService.seekTo(seekBar.getProgress());
                }
            }
        });

        mBtnLibBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showNowPlaying();
            }
        });

        mBtnAppsBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showNowPlaying();
            }
        });

        mBtnAppsTheme.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openThemePicker();
            }
        });

        mBtnThemeBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showNowPlaying();
            }
        });

        mListSettings.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < mSettingsRows.size()) {
                    activateSettingsRow(position);
                }
            }
        });

        mToneOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeToneDialog();
            }
        });
        mBtnToneBassDec.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { adjustToneBand(0, -1); }
        });
        mBtnToneBassInc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { adjustToneBand(0, 1); }
        });
        mBtnToneMidDec.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { adjustToneBand(1, -1); }
        });
        mBtnToneMidInc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { adjustToneBand(1, 1); }
        });
        mBtnToneTrebleDec.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { adjustToneBand(2, -1); }
        });
        mBtnToneTrebleInc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { adjustToneBand(2, 1); }
        });
        mBtnToneReset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mToneBassDb = 0;
                mToneMidDb = 0;
                mToneTrebleDb = 0;
                applyToneBands();
            }
        });
        mBtnToneDone.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeToneDialog();
            }
        });

        mHwMenuOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeHwMenu();
            }
        });

        mBtnHwMenuLibrary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeHwMenu();
                openLibrary();
            }
        });

        mBtnHwMenuApps.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeHwMenu();
                openApps();
            }
        });

        mBtnHwMenuCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeHwMenu();
            }
        });

        mTabTracks.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setLibraryMode(MODE_TRACKS);
            }
        });

        mTabAlbums.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setLibraryMode(MODE_ALBUMS);
            }
        });

        mTabArtists.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setLibraryMode(MODE_ARTISTS);
            }
        });

        mTabPlaylists.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setLibraryMode(MODE_PLAYLISTS);
            }
        });

        mAlbumDrillBar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mLibraryMode == MODE_ALBUM_TRACKS) {
                    setLibraryMode(MODE_ALBUMS);
                } else if (mLibraryMode == MODE_ARTIST_TRACKS) {
                    setLibraryMode(MODE_ARTISTS);
                } else if (mLibraryMode == MODE_PLAYLIST_TRACKS) {
                    setLibraryMode(MODE_PLAYLISTS);
                }
            }
        });

        mBtnPlaylistNew.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mPendingMenuTrack = null;
                mPendingMenuTrackIndex = -1;
                openPlaylistNameDialog(null);
            }
        });

        mBtnPlaylistImport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchPlaylistImportPicker();
            }
        });

        mBtnLibRescan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!hasAudioPermission()) {
                    requestOrOpenPermissionSettings();
                    return;
                }
                mTxtLibEmpty.setText("Rescanning...");
                mTxtLibEmpty.setVisibility(View.VISIBLE);
                mListLibrary.setVisibility(View.GONE);
                loadLibraryAsync(true);
            }
        });

        mTxtLibEmpty.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!hasAudioPermission()) {
                    requestOrOpenPermissionSettings();
                }
            }
        });

        mListLibrary.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                activateLibraryRow(position);
            }
        });

        mListLibrary.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                return handleLibraryLongPress(position);
            }
        });

        mTrackMenuOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeTrackMenu(true);
            }
        });
        mBtnTrackMenuAddPlaylist.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeTrackMenu(false);
                openPlaylistPickerForTrack();
            }
        });
        mBtnTrackMenuRemovePlaylist.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                removePendingTrackFromSelectedPlaylist();
            }
        });
        mBtnTrackMenuCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeTrackMenu(true);
            }
        });

        mPlaylistPickerOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePlaylistPicker(true);
            }
        });
        mListPlaylistPicker.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                handlePlaylistPickerItemClick(position);
            }
        });
        mBtnPlaylistPickerNew.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mPlaylistPickerOverlay.setVisibility(View.GONE);
                openPlaylistNameDialog(null);
            }
        });
        mBtnPlaylistPickerCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePlaylistPicker(true);
            }
        });

        mPlaylistNameOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePlaylistNameDialog(true);
            }
        });
        mBtnPlaylistNameConfirm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmPlaylistNameDialog();
            }
        });
        mBtnPlaylistNameCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePlaylistNameDialog(true);
            }
        });
        mEditPlaylistName.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    confirmPlaylistNameDialog();
                    return true;
                }
                return false;
            }
        });

        mPlaylistMenuOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePlaylistMenu(true);
            }
        });
        mBtnPlaylistMenuRename.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Playlist target = mPendingMenuPlaylist;
                closePlaylistMenu(true);
                if (target != null) {
                    openPlaylistNameDialog(target);
                }
            }
        });
        mBtnPlaylistMenuDelete.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                deletePendingPlaylist();
            }
        });
        mBtnPlaylistMenuCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePlaylistMenu(true);
            }
        });

        mListApps.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < mAppEntries.size()) {
                    launchAppEntry(mAppEntries.get(position));
                }
            }
        });
    }

    private void applyResponsiveNowPlayingLayout(int widthPx, int heightPx) {
        if (widthPx <= 0 || heightPx <= 0 || mNowPlayingContent == null) return;
        float density = getResources().getDisplayMetrics().density;
        if (density <= 0f) density = 1f;

        float fullWidthDp = widthPx / density;
        float fullHeightDp = heightPx / density;
        boolean hideBars = NowPlayingLayout.shouldHideSystemBars(fullWidthDp, fullHeightDp, mImmersiveBarsHidden);
        applyImmersiveSystemBars(hideBars, false);

        int insetL = mImmersiveBarsHidden ? 0 : mInsetLeft;
        int insetT = mImmersiveBarsHidden ? 0 : mInsetTop;
        int insetR = mImmersiveBarsHidden ? 0 : mInsetRight;
        int insetB = mImmersiveBarsHidden ? 0 : mInsetBottom;
        float usableWidthDp = Math.max(1f, (widthPx - insetL - insetR) / density);
        float usableHeightDp = Math.max(1f, (heightPx - insetT - insetB) / density);
        NowPlayingLayout lay = NowPlayingLayout.compute(usableWidthDp, usableHeightDp);

        mNowPlayingContent.setOrientation(lay.sideBySide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        mNowPlayingContent.setGravity(Gravity.CENTER);
        RelativeLayout.LayoutParams contentLp =
                (RelativeLayout.LayoutParams) mNowPlayingContent.getLayoutParams();
        contentLp.topMargin = dp(lay.topMarginDp);
        contentLp.bottomMargin = dp(lay.bottomMarginDp);
        mNowPlayingContent.setLayoutParams(contentLp);
        mNowPlayingContent.setPadding(dp(lay.horizPadDp), 0, dp(lay.horizPadDp), 0);

        int artPx = dp(lay.artSizeDp);
        mCurrentArtSizePx = artPx;
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(artPx, artPx);
        artLp.gravity = Gravity.CENTER;
        mArtFrame.setLayoutParams(artLp);

        LinearLayout.LayoutParams infoLp;
        if (lay.sideBySide) {
            infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoLp.leftMargin = dp(lay.infoGapDp);
            infoLp.gravity = Gravity.CENTER_VERTICAL;
        } else {
            infoLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f);
            infoLp.leftMargin = 0;
            infoLp.gravity = Gravity.CENTER_HORIZONTAL;
        }
        mNowPlayingInfo.setLayoutParams(infoLp);

        int textGravity = lay.sideBySide ? (Gravity.LEFT | Gravity.CENTER_VERTICAL) : Gravity.CENTER;
        int textPadPx = dp(lay.textHorizPadDp);
        mTxtTitle.setGravity(textGravity);
        mTxtSubtitle.setGravity(textGravity);
        mTxtFormat.setGravity(textGravity);
        mTxtTitle.setPadding(textPadPx, 0, textPadPx, 0);
        mTxtSubtitle.setPadding(textPadPx, 0, textPadPx, 0);
        mTxtFormat.setPadding(textPadPx, 0, textPadPx, 0);

        LinearLayout.LayoutParams titleLp = (LinearLayout.LayoutParams) mTxtTitle.getLayoutParams();
        titleLp.topMargin = dp(lay.titleMarginTopDp);
        mTxtTitle.setLayoutParams(titleLp);
        mTxtTitle.setSelected(true);

        LinearLayout.LayoutParams seekLp = (LinearLayout.LayoutParams) mSeekBar.getLayoutParams();
        seekLp.topMargin = dp(lay.seekMarginTopDp);
        mSeekBar.setLayoutParams(seekLp);

        RelativeLayout.LayoutParams shuffleLp =
                (RelativeLayout.LayoutParams) mBtnShuffle.getLayoutParams();
        shuffleLp.topMargin = dp(lay.compactVerticalControls ? 8 : 12);
        mBtnShuffle.setLayoutParams(shuffleLp);

        RelativeLayout.LayoutParams playLp =
                (RelativeLayout.LayoutParams) mBtnPlayPause.getLayoutParams();
        playLp.bottomMargin = dp(lay.compactVerticalControls ? 6 : 10);
        mBtnPlayPause.setLayoutParams(playLp);
    }

    private void applySystemBarInsets(int left, int top, int right, int bottom) {
        left = Math.max(0, left);
        top = Math.max(0, top);
        right = Math.max(0, right);
        bottom = Math.max(0, bottom);
        if (mInsetsAppliedOnce
                && left == mInsetLeft
                && top == mInsetTop
                && right == mInsetRight
                && bottom == mInsetBottom) {
            return;
        }
        mInsetLeft = left;
        mInsetTop = top;
        mInsetRight = right;
        mInsetBottom = bottom;
        mInsetsAppliedOnce = true;

        if (mNowPlayingRoot != null) {
            mNowPlayingRoot.setPadding(left, top, right, bottom);
        }
        applyHeaderInsets(mLibHeader, left, top, right);
        if (mLibTabBar != null) {
            mLibTabBar.setPadding(left, 0, right, 0);
        }
        if (mAlbumDrillBar != null) {
            mAlbumDrillBar.setPadding(dp(12) + left, 0, dp(12) + right, 0);
        }
        if (mPlaylistActionBar != null) {
            mPlaylistActionBar.setPadding(dp(10) + left, 0, dp(10) + right, 0);
        }
        if (mListLibrary != null) {
            mListLibrary.setClipToPadding(false);
            mListLibrary.setPadding(left, 0, right, bottom);
        }
        if (mTxtLibEmpty != null) {
            int p20 = dp(20);
            mTxtLibEmpty.setPadding(p20 + left, p20, p20 + right, p20 + bottom);
        }

        applyHeaderInsets(mAppsHeader, left, top, right);
        if (mListApps != null) {
            mListApps.setClipToPadding(false);
            mListApps.setPadding(left, 0, right, bottom);
        }

        applyHeaderInsets(mThemeHeader, left, top, right);
        if (mListSettings != null) {
            mListSettings.setClipToPadding(false);
            mListSettings.setPadding(left, 0, right, bottom);
        }
        if (mToneOverlay != null) {
            mToneOverlay.setPadding(left, top, right, bottom);
        }
        if (mHwMenuOverlay != null) {
            mHwMenuOverlay.setPadding(left, top, right, bottom);
        }
        if (mTrackMenuOverlay != null) {
            mTrackMenuOverlay.setPadding(left, top, right, bottom);
        }
        if (mPlaylistPickerOverlay != null) {
            mPlaylistPickerOverlay.setPadding(left, top, right, bottom);
        }
        if (mPlaylistNameOverlay != null) {
            mPlaylistNameOverlay.setPadding(left, top, right, bottom);
        }
        if (mPlaylistMenuOverlay != null) {
            mPlaylistMenuOverlay.setPadding(left, top, right, bottom);
        }
        if (mTxtBottomNotice != null) {
            FrameLayout.LayoutParams nlp = (FrameLayout.LayoutParams) mTxtBottomNotice.getLayoutParams();
            nlp.bottomMargin = dp(18) + bottom;
            nlp.leftMargin = dp(16) + left;
            nlp.rightMargin = dp(16) + right;
            mTxtBottomNotice.setLayoutParams(nlp);
        }

        if (mNowPlayingRoot != null) {
            mNowPlayingRoot.removeCallbacks(mApplyLayoutRunnable);
            mNowPlayingRoot.post(mApplyLayoutRunnable);
        }
    }

    private void applyHeaderInsets(View header, int left, int top, int right) {
        if (header == null) return;
        ViewGroup.LayoutParams lp = header.getLayoutParams();
        int targetHeight = dp(48) + top;
        if (lp != null && lp.height != targetHeight) {
            lp.height = targetHeight;
            header.setLayoutParams(lp);
        }
        header.setPadding(left, top, right, 0);
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveSystemBars(boolean hide, boolean force) {
        if (!force && hide == mImmersiveBarsHidden) return;
        mImmersiveBarsHidden = hide;

        Window win = getWindow();
        if (win == null) return;

        win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        win.setStatusBarColor(0x00000000);
        win.setNavigationBarColor(0x00000000);
        if (Build.VERSION.SDK_INT >= 29) {
            win.setStatusBarContrastEnforced(false);
            win.setNavigationBarContrastEnforced(false);
        }

        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = win.getAttributes();
            int targetCutout = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            if (lp.layoutInDisplayCutoutMode != targetCutout) {
                lp.layoutInDisplayCutoutMode = targetCutout;
                win.setAttributes(lp);
            }
        }

        if (Build.VERSION.SDK_INT >= 30) {
            win.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = win.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(
                        0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                if (hide) {
                    controller.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                } else {
                    controller.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
            }
            if (hide) {
                applySystemBarInsets(0, 0, 0, 0);
            }
            win.getDecorView().requestApplyInsets();
        } else {
            View decor = win.getDecorView();
            if (hide) {
                decor.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_FULLSCREEN);
                applySystemBarInsets(0, 0, 0, 0);
            } else {
                decor.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            }
            decor.requestApplyInsets();
        }
    }

    private void applyTheme(ThemePalette p) {
        mTheme = p;

        Window win = getWindow();
        if (win != null) {
            win.setStatusBarColor(0x00000000);
            win.setNavigationBarColor(0x00000000);
        }

        mWaveBg.setTheme(p);
        mBtnLibrary.setTheme(p);
        mBtnApps.setTheme(p);
        mBtnPrev.setTheme(p);
        mBtnNext.setTheme(p);
        mBtnPlayPause.setTheme(p);
        mBtnShuffle.setTheme(p);
        mArtFallback.setTheme(p);

        mArtFrame.setBackgroundColor(p.artBorder);
        mImgArt.setBackgroundColor(p.artBg);
        mTxtSubtitle.setTextColor(p.subtitleText);
        mTxtFormat.setTextColor(p.formatText);
        mTxtElapsed.setTextColor(p.timeText);
        mTxtTotal.setTextColor(p.timeText);

        applySeekBarTheme(p);

        mLibraryOverlay.setBackgroundColor(p.overlayBg);
        mLibHeader.setBackgroundColor(p.headerBg);
        mLibHeaderDivider.setBackgroundColor(p.listDivider);
        mLibTabBar.setBackgroundColor(p.headerBg);
        mLibDivider.setBackgroundColor(p.headerDivider);
        mBtnLibRescan.setTextColor(p.rescanIcon);
        mAlbumDrillBar.setBackgroundColor(p.drillBg);
        mTxtAlbumDrillTitle.setTextColor(p.drillText);
        mPlaylistActionBar.setBackgroundColor(p.drillBg);
        mBtnPlaylistNew.setBackground(makeActionPillDrawable(p));
        mBtnPlaylistImport.setBackground(makeActionPillDrawable(p));
        mListLibrary.setDivider(new ColorDrawable(p.listDivider));
        mListLibrary.setDividerHeight(Math.max(1, dp(1)));
        mTxtLibEmpty.setTextColor(p.rowSubText);

        mAppsOverlay.setBackgroundColor(p.overlayBg);
        mAppsHeader.setBackgroundColor(p.headerBg);
        mAppsDivider.setBackgroundColor(p.headerDivider);
        mListApps.setDivider(new ColorDrawable(p.listDivider));
        mListApps.setDividerHeight(Math.max(1, dp(1)));
        mViewThemeDot.setBackground(makeCircleDrawable(p.swatchColor, 0xCCFFFFFF, dp(1)));

        mThemeOverlay.setBackgroundColor(p.overlayTranslucentBg);
        mThemeHeader.setBackgroundColor(p.headerBg);
        mThemeDivider.setBackgroundColor(p.headerDivider);
        mListSettings.setDivider(new ColorDrawable(p.listDivider));
        mListSettings.setDividerHeight(Math.max(1, dp(1)));

        mToneCard.setBackground(makePopupCardDrawable(p));
        mToneTopDivider.setBackgroundColor(p.headerDivider);
        mToneDivider.setBackgroundColor(p.headerDivider);
        styleToneStepperButton(mBtnToneBassDec, p);
        styleToneStepperButton(mBtnToneBassInc, p);
        styleToneStepperButton(mBtnToneMidDec, p);
        styleToneStepperButton(mBtnToneMidInc, p);
        styleToneStepperButton(mBtnToneTrebleDec, p);
        styleToneStepperButton(mBtnToneTrebleInc, p);
        updateToneViews();

        mHwMenuCard.setBackground(makePopupCardDrawable(p));
        mHwMenuDivider.setBackgroundColor(p.headerDivider);

        mTrackMenuCard.setBackground(makePopupCardDrawable(p));
        mTrackMenuTopDivider.setBackgroundColor(p.headerDivider);
        mTrackMenuDivider.setBackgroundColor(p.headerDivider);

        mPlaylistPickerCard.setBackground(makePopupCardDrawable(p));
        mPlaylistPickerTopDivider.setBackgroundColor(p.headerDivider);
        mPlaylistPickerDivider.setBackgroundColor(p.headerDivider);
        mListPlaylistPicker.setDivider(new ColorDrawable(p.listDivider));
        mListPlaylistPicker.setDividerHeight(Math.max(1, dp(1)));
        mTxtPlaylistPickerEmpty.setTextColor(p.rowSubText);

        mPlaylistNameCard.setBackground(makePopupCardDrawable(p));
        mPlaylistNameDivider.setBackgroundColor(p.headerDivider);
        GradientDrawable editBg = new GradientDrawable();
        editBg.setShape(GradientDrawable.RECTANGLE);
        editBg.setCornerRadius(dp(6));
        editBg.setColor(p.overlayBg);
        editBg.setStroke(Math.max(1, dp(1)), p.headerDivider);
        mEditPlaylistName.setBackground(editBg);
        mEditPlaylistName.setHintTextColor(p.rowSubText);

        mPlaylistMenuCard.setBackground(makePopupCardDrawable(p));
        mPlaylistMenuTopDivider.setBackgroundColor(p.headerDivider);
        mPlaylistMenuDivider.setBackgroundColor(p.headerDivider);

        GradientDrawable noticeBg = new GradientDrawable();
        noticeBg.setShape(GradientDrawable.RECTANGLE);
        noticeBg.setCornerRadius(dp(18));
        noticeBg.setColor(0xEE141414);
        noticeBg.setStroke(Math.max(1, dp(1)), "mono".equals(p.id) ? 0xCCFFFFFF : p.swatchColor);
        mTxtBottomNotice.setBackground(noticeBg);

        GradientDrawable hudBg = new GradientDrawable();
        hudBg.setShape(GradientDrawable.RECTANGLE);
        hudBg.setCornerRadius(dp(14));
        hudBg.setColor(0xD8141414);
        hudBg.setStroke(Math.max(1, dp(2)), "mono".equals(p.id) ? 0xCCFFFFFF : p.swatchColor);
        mTxtFastScrollLetter.setBackground(hudBg);

        refreshLibraryViews(false);
        mPlaylistPickerAdapter.notifyDataSetChanged();
        mSettingsAdapter.notifyDataSetChanged();
        updateHwMenuFocus();
        updateTrackMenuFocus();
        updatePlaylistPickerFocus(false);
        updatePlaylistMenuFocus();
        updateToneFocus();
        updateLibraryHardwareFocus(false);
        updateAppsHardwareFocus(false);
        updateThemeHardwareFocus(false);
    }

    private void applySeekBarTheme(ThemePalette p) {
        int curProg = mSeekBar.getProgress();
        int curMax = mSeekBar.getMax();

        Drawable oldProg = mSeekBar.getProgressDrawable();
        Rect oldBounds = oldProg != null ? new Rect(oldProg.getBounds()) : null;

        GradientDrawable track = new GradientDrawable();
        track.setShape(GradientDrawable.RECTANGLE);
        track.setSize(-1, dp(4));
        track.setCornerRadius(dp(2));
        track.setColor(p.seekTrack);

        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{p.seekProgressStart, p.seekProgressEnd});
        fill.setShape(GradientDrawable.RECTANGLE);
        fill.setSize(-1, dp(4));
        fill.setCornerRadius(dp(2));
        ClipDrawable clip = new ClipDrawable(fill, Gravity.LEFT, ClipDrawable.HORIZONTAL);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{track, clip});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        if (oldBounds != null && !oldBounds.isEmpty()) {
            layers.setBounds(oldBounds);
        }
        mSeekBar.setProgressDrawable(layers);

        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setSize(dp(14), dp(14));
        thumb.setColor(p.seekThumbFill);
        thumb.setStroke(dp(2), p.seekThumbStroke);
        mSeekBar.setThumb(thumb);
        mSeekBar.setThumbOffset(dp(7));

        mSeekBar.setMax(curMax);
        mSeekBar.setProgress(curProg);
    }

    private static GradientDrawable makeCircleDrawable(int fillColor, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fillColor);
        d.setStroke(strokePx, strokeColor);
        return d;
    }

    private void updateWaveAnimationVisibility() {
        boolean opaqueOverlayOpen = mLibraryOverlay.getVisibility() == View.VISIBLE
                || mAppsOverlay.getVisibility() == View.VISIBLE;
        mWaveBg.setAnimationEnabled(mWaveAnimEnabled && !opaqueOverlayOpen);
    }

    private void loadLibraryAsync(final boolean forceRescan) {
        if (mScanPool.isShutdown()) return;
        if (!mScanInFlight.compareAndSet(false, true)) return;
        mScanPool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    MusicLibrary.Snapshot cached = forceRescan ? null : MusicLibrary.loadCached(MainActivity.this);
                    final boolean hadCache = (cached != null && !cached.tracks.isEmpty());
                    if (hadCache) {
                        postSnapshot(cached);
                    }
                    MusicLibrary.Snapshot fresh = MusicLibrary.scan(MainActivity.this, cached);
                    if (forceRescan || !hadCache || !sameLibrarySnapshot(cached.tracks, fresh.tracks)) {
                        postSnapshot(fresh);
                    }
                } finally {
                    mScanInFlight.set(false);
                }
            }
        });
    }

    private static boolean sameLibrarySnapshot(List<Track> a, List<Track> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Track ta = a.get(i);
            Track tb = b.get(i);
            if (!eqStr(ta.path, tb.path)
                    || ta.lastModified != tb.lastModified
                    || ta.fileSize != tb.fileSize
                    || ta.artLength != tb.artLength
                    || ta.dsdRate != tb.dsdRate
                    || Float.compare(ta.rgTrackGainDb, tb.rgTrackGainDb) != 0
                    || !eqStr(ta.title, tb.title)
                    || !eqStr(ta.artist, tb.artist)
                    || !eqStr(ta.album, tb.album)
                    || !eqStr(ta.folderArtPath, tb.folderArtPath)) {
                return false;
            }
        }
        return true;
    }

    private static boolean eqStr(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private GradientDrawable makePopupCardDrawable(ThemePalette p) {
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setCornerRadius(dp(12));
        cardBg.setColor(p.headerBg);
        cardBg.setStroke(Math.max(1, dp(2)), p.headerDivider);
        return cardBg;
    }

    private GradientDrawable makeActionPillDrawable(ThemePalette p) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(6));
        d.setColor(p.tabActiveBg);
        d.setStroke(Math.max(1, dp(1)), p.headerDivider);
        return d;
    }

    private void postSnapshot(final MusicLibrary.Snapshot snap) {
        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                mAllTracks = snap.tracks;
                mAllAlbums = snap.albums;
                mAllArtists = snap.artists;
                mTracksByPath = PlaylistStore.indexTracksByPath(mAllTracks);
                rebuildPlaylistSummaries();
                if (mSelectedAlbum != null) {
                    Track.Album matched = null;
                    if (mSelectedAlbum.name != null) {
                        for (Track.Album alb : mAllAlbums) {
                            if (mSelectedAlbum.name.equals(alb.name)) {
                                matched = alb;
                                break;
                            }
                        }
                    }
                    mSelectedAlbum = matched;
                    if (matched == null && mLibraryMode == MODE_ALBUM_TRACKS) {
                        mLibraryMode = MODE_ALBUMS;
                    }
                }
                if (mSelectedArtist != null) {
                    Track.Artist matched = null;
                    if (mSelectedArtist.name != null) {
                        for (Track.Artist art : mAllArtists) {
                            if (mSelectedArtist.name.equals(art.name)) {
                                matched = art;
                                break;
                            }
                        }
                    }
                    mSelectedArtist = matched;
                    if (matched == null && mLibraryMode == MODE_ARTIST_TRACKS) {
                        mLibraryMode = MODE_ARTISTS;
                    }
                }
                refreshLibraryViews(true);
                clampLibraryFocusIndex();
                updateLibraryHardwareFocus(false);
                if (mService != null) {
                    mService.syncLibrarySnapshot(mAllTracks);
                }
            }
        });
    }

    private void rebuildPlaylistSummaries() {
        Map<String, PlaylistSummary> map = new HashMap<String, PlaylistSummary>(mPlaylists.size());
        for (Playlist pl : mPlaylists) {
            if (pl == null || pl.id == null) continue;
            List<Track> resolved = PlaylistStore.resolveTracks(pl, mTracksByPath);
            Track cover = null;
            for (Track rt : resolved) {
                if (rt.artLength > 0 || rt.folderArtPath != null) {
                    cover = rt;
                    break;
                }
            }
            map.put(pl.id, new PlaylistSummary(resolved.size(), cover));
        }
        mPlaylistSummaries = map;
    }

    private void savePlaylistsAsync() {
        rebuildPlaylistSummaries();
        if (mPlaylistPool.isShutdown()) return;
        final List<Playlist> copy = new ArrayList<Playlist>(mPlaylists.size());
        for (Playlist pl : mPlaylists) {
            copy.add(new Playlist(pl.id, pl.name, pl.trackPaths, pl.createdAt, pl.updatedAt));
        }
        mPlaylistPool.execute(new Runnable() {
            @Override
            public void run() {
                PlaylistStore.save(MainActivity.this, copy);
            }
        });
    }

    private void openLibrary() {
        closeHwMenu();
        mWheelController.resetScrollMomentum();
        hideFastScrollHud();
        mAppsOverlay.setVisibility(View.GONE);
        mThemeOverlay.setVisibility(View.GONE);
        mLibraryOverlay.setVisibility(View.VISIBLE);
        updateWaveAnimationVisibility();
        refreshLibraryViews(true);
        mLibFocusIndex = (mLibraryAdapter.getCount() > 0) ? getLibraryListStart() : 0;
        updateLibraryHardwareFocus(true);
    }

    private void openApps() {
        closeHwMenu();
        mWheelController.resetScrollMomentum();
        hideFastScrollHud();
        mLibraryOverlay.setVisibility(View.GONE);
        mThemeOverlay.setVisibility(View.GONE);
        mAppsOverlay.setVisibility(View.VISIBLE);
        mAppsFocusTouched = false;
        mAppsFocusIndex = mAppEntries.isEmpty() ? 0 : 2;
        updateAppsHardwareFocus(true);
        updateWaveAnimationVisibility();
        loadAppsAsync();
    }

    private void openThemePicker() {
        closeHwMenu();
        closeToneDialog();
        mWheelController.resetScrollMomentum();
        hideFastScrollHud();
        mLibraryOverlay.setVisibility(View.GONE);
        mAppsOverlay.setVisibility(View.GONE);
        mThemeOverlay.setVisibility(View.VISIBLE);
        mThemeFocusIndex = 1 + findFirstInteractiveSettingsRow();
        mSettingsAdapter.notifyDataSetChanged();
        updateThemeHardwareFocus(true);
        updateWaveAnimationVisibility();
    }

    private void showNowPlaying() {
        closeHwMenu();
        closeToneDialog();
        closeAllLibraryPopups();
        mWheelController.resetScrollMomentum();
        hideFastScrollHud();
        mLibraryOverlay.setVisibility(View.GONE);
        mAppsOverlay.setVisibility(View.GONE);
        mThemeOverlay.setVisibility(View.GONE);
        updateWaveAnimationVisibility();
    }

    private boolean isLibraryDrillMode() {
        return mLibraryMode == MODE_ALBUM_TRACKS
                || mLibraryMode == MODE_ARTIST_TRACKS
                || mLibraryMode == MODE_PLAYLIST_TRACKS;
    }

    private void setLibraryMode(int mode) {
        int prevMode = mLibraryMode;
        mLibraryMode = mode;
        mWheelController.resetScrollMomentum();
        hideFastScrollHud();
        refreshLibraryViews(true);
        if (isLibraryDrillMode()) {
            mLibFocusIndex = (mLibraryAdapter.getCount() > 0) ? getLibraryListStart() : 6;
        } else if (mode == MODE_ALBUMS && prevMode == MODE_ALBUM_TRACKS) {
            mLibFocusIndex = mAllAlbums.isEmpty()
                    ? 3
                    : (getLibraryListStart() + Math.min(Math.max(0, mLastSelectedAlbumIndex), mAllAlbums.size() - 1));
        } else if (mode == MODE_ARTISTS && prevMode == MODE_ARTIST_TRACKS) {
            mLibFocusIndex = mAllArtists.isEmpty()
                    ? 4
                    : (getLibraryListStart() + Math.min(Math.max(0, mLastSelectedArtistIndex), mAllArtists.size() - 1));
        } else if (mode == MODE_PLAYLISTS && prevMode == MODE_PLAYLIST_TRACKS) {
            mLibFocusIndex = mPlaylists.isEmpty()
                    ? 5
                    : (getLibraryListStart() + Math.min(Math.max(0, mLastSelectedPlaylistIndex), mPlaylists.size() - 1));
        } else {
            mLibFocusIndex = (mLibraryAdapter.getCount() > 0)
                    ? getLibraryListStart()
                    : getTabFocusIndexForMode(mode);
        }
        updateLibraryHardwareFocus(true);
    }

    private static int getTabFocusIndexForMode(int mode) {
        if (mode == MODE_ALBUMS || mode == MODE_ALBUM_TRACKS) return 3;
        if (mode == MODE_ARTISTS || mode == MODE_ARTIST_TRACKS) return 4;
        if (mode == MODE_PLAYLISTS || mode == MODE_PLAYLIST_TRACKS) return 5;
        return 2;
    }

    private void refreshLibraryViews(boolean resetScroll) {
        if (mSelectedPlaylist != null) {
            mSelectedPlaylistTracks = PlaylistStore.resolveTracks(mSelectedPlaylist, mTracksByPath);
        } else {
            mSelectedPlaylistTracks = Collections.emptyList();
        }

        boolean tracksSelected = (mLibraryMode == MODE_TRACKS);
        boolean albumsSelected = (mLibraryMode == MODE_ALBUMS || mLibraryMode == MODE_ALBUM_TRACKS);
        boolean artistsSelected = (mLibraryMode == MODE_ARTISTS || mLibraryMode == MODE_ARTIST_TRACKS);
        boolean playlistsSelected = (mLibraryMode == MODE_PLAYLISTS || mLibraryMode == MODE_PLAYLIST_TRACKS);

        styleTabView(mTabTracks, tracksSelected);
        styleTabView(mTabAlbums, albumsSelected);
        styleTabView(mTabArtists, artistsSelected);
        styleTabView(mTabPlaylists, playlistsSelected);

        if (mLibraryMode == MODE_ALBUM_TRACKS && mSelectedAlbum != null) {
            mAlbumDrillBar.setVisibility(View.VISIBLE);
            mTxtAlbumDrillTitle.setText("\u2039 Albums  \u00B7  " + mSelectedAlbum.name);
        } else if (mLibraryMode == MODE_ARTIST_TRACKS && mSelectedArtist != null) {
            mAlbumDrillBar.setVisibility(View.VISIBLE);
            mTxtAlbumDrillTitle.setText("\u2039 Artists  \u00B7  " + mSelectedArtist.name);
        } else if (mLibraryMode == MODE_PLAYLIST_TRACKS && mSelectedPlaylist != null) {
            mAlbumDrillBar.setVisibility(View.VISIBLE);
            mTxtAlbumDrillTitle.setText("\u2039 Playlists  \u00B7  " + mSelectedPlaylist.name);
        } else {
            mAlbumDrillBar.setVisibility(View.GONE);
        }

        mPlaylistActionBar.setVisibility(mLibraryMode == MODE_PLAYLISTS ? View.VISIBLE : View.GONE);

        mLibraryAdapter.notifyDataSetChanged();
        if (resetScroll) {
            mListLibrary.setSelectionAfterHeaderView();
        }

        boolean empty = mLibraryAdapter.getCount() == 0;
        if (mLibraryMode == MODE_PLAYLISTS) {
            mTxtLibEmpty.setText("No playlists yet.\nTap + New Playlist or Import above.");
        } else if (mLibraryMode == MODE_PLAYLIST_TRACKS) {
            mTxtLibEmpty.setText("This playlist is empty.\nLong-press any track to add it here.");
        } else if (!hasAudioPermission() && mStoragePermissionDenied) {
            mTxtLibEmpty.setText("Storage access needed.\nTap here to grant permission");
        } else {
            mTxtLibEmpty.setText("No audio files found on storage");
        }
        mTxtLibEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        mListLibrary.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void requestOrOpenPermissionSettings() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (shouldShowRequestPermissionRationale(perm)) {
            requestAudioPermission();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (Throwable ignored) {
            requestAudioPermission();
        }
    }

    private void styleTabView(TextView tab, boolean selected) {
        tab.setTextColor(selected ? 0xFFFFFFFF : mTheme.tabInactiveText);
        tab.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        tab.setBackgroundColor(selected ? mTheme.tabActiveBg : 0x00000000);
    }

    private void loadAppsAsync() {
        if (mFastIoPool.isShutdown()) return;
        mFastIoPool.execute(new Runnable() {
            @Override
            public void run() {
                PackageManager pm = getPackageManager();
                Intent query = new Intent(Intent.ACTION_MAIN);
                query.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> list = pm.queryIntentActivities(query, 0);
                final List<AppEntry> result = new ArrayList<AppEntry>();
                String myPkg = getPackageName();
                for (ResolveInfo ri : list) {
                    if (ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (myPkg.equals(pkg)) continue;
                    AppEntry e = new AppEntry();
                    e.packageName = pkg;
                    e.activityName = ri.activityInfo.name;
                    CharSequence lbl = ri.loadLabel(pm);
                    e.label = lbl != null ? lbl.toString() : pkg;
                    e.icon = ri.loadIcon(pm);
                    result.add(e);
                }
                Collections.sort(result, new Comparator<AppEntry>() {
                    @Override
                    public int compare(AppEntry a, AppEntry b) {
                        return a.label.compareToIgnoreCase(b.label);
                    }
                });
                mUiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        mAppEntries.clear();
                        mAppEntries.addAll(result);
                        if (!mAppsFocusTouched) {
                            mAppsFocusIndex = mAppEntries.isEmpty() ? 0 : 2;
                        } else {
                            int maxFocus = 1 + mAppEntries.size();
                            if (mAppsFocusIndex > maxFocus) {
                                mAppsFocusIndex = Math.max(0, maxFocus);
                            }
                        }
                        mAppsAdapter.notifyDataSetChanged();
                        updateAppsHardwareFocus(true);
                    }
                });
            }
        });
    }

    private void activateLibraryRow(int position) {
        if (mLibraryMode == MODE_TRACKS) {
            if (mService != null && position >= 0 && position < mAllTracks.size()) {
                switchToLocalFromLibrary(mAllTracks, position);
            }
        } else if (mLibraryMode == MODE_ALBUMS) {
            if (position >= 0 && position < mAllAlbums.size()) {
                mLastSelectedAlbumIndex = position;
                mSelectedAlbum = mAllAlbums.get(position);
                setLibraryMode(MODE_ALBUM_TRACKS);
            }
        } else if (mLibraryMode == MODE_ALBUM_TRACKS && mSelectedAlbum != null) {
            if (mService != null && position >= 0 && position < mSelectedAlbum.tracks.size()) {
                switchToLocalFromLibrary(mSelectedAlbum.tracks, position);
            }
        } else if (mLibraryMode == MODE_ARTISTS) {
            if (position >= 0 && position < mAllArtists.size()) {
                mLastSelectedArtistIndex = position;
                mSelectedArtist = mAllArtists.get(position);
                setLibraryMode(MODE_ARTIST_TRACKS);
            }
        } else if (mLibraryMode == MODE_ARTIST_TRACKS && mSelectedArtist != null) {
            if (mService != null && position >= 0 && position < mSelectedArtist.tracks.size()) {
                switchToLocalFromLibrary(mSelectedArtist.tracks, position);
            }
        } else if (mLibraryMode == MODE_PLAYLISTS) {
            if (position >= 0 && position < mPlaylists.size()) {
                mLastSelectedPlaylistIndex = position;
                mSelectedPlaylist = mPlaylists.get(position);
                setLibraryMode(MODE_PLAYLIST_TRACKS);
            }
        } else if (mLibraryMode == MODE_PLAYLIST_TRACKS) {
            if (mService != null && position >= 0 && position < mSelectedPlaylistTracks.size()) {
                switchToLocalFromLibrary(mSelectedPlaylistTracks, position);
            }
        }
    }

    private Track getTrackAtLibraryPosition(int position) {
        if (mLibraryMode == MODE_TRACKS && position >= 0 && position < mAllTracks.size()) {
            return mAllTracks.get(position);
        }
        if (mLibraryMode == MODE_ALBUM_TRACKS && mSelectedAlbum != null
                && position >= 0 && position < mSelectedAlbum.tracks.size()) {
            return mSelectedAlbum.tracks.get(position);
        }
        if (mLibraryMode == MODE_ARTIST_TRACKS && mSelectedArtist != null
                && position >= 0 && position < mSelectedArtist.tracks.size()) {
            return mSelectedArtist.tracks.get(position);
        }
        if (mLibraryMode == MODE_PLAYLIST_TRACKS && position >= 0 && position < mSelectedPlaylistTracks.size()) {
            return mSelectedPlaylistTracks.get(position);
        }
        return null;
    }

    private boolean handleLibraryLongPress(int position) {
        if (mLibraryMode == MODE_PLAYLISTS) {
            if (position >= 0 && position < mPlaylists.size()) {
                openPlaylistMenu(mPlaylists.get(position));
                return true;
            }
            return false;
        }
        Track track = getTrackAtLibraryPosition(position);
        if (track != null) {
            openTrackMenu(track, position);
            return true;
        }
        return false;
    }

    private boolean isTrackMenuOpen() {
        return mTrackMenuOverlay != null && mTrackMenuOverlay.getVisibility() == View.VISIBLE;
    }

    private boolean isPlaylistPickerOpen() {
        return mPlaylistPickerOverlay != null && mPlaylistPickerOverlay.getVisibility() == View.VISIBLE;
    }

    private boolean isPlaylistNameOpen() {
        return mPlaylistNameOverlay != null && mPlaylistNameOverlay.getVisibility() == View.VISIBLE;
    }

    private boolean isPlaylistMenuOpen() {
        return mPlaylistMenuOverlay != null && mPlaylistMenuOverlay.getVisibility() == View.VISIBLE;
    }

    private boolean isHardwareNavigablePopupOpen() {
        return isTrackMenuOpen() || isPlaylistPickerOpen() || isPlaylistMenuOpen();
    }

    private boolean isAnyLibraryPopupOpen() {
        return isTrackMenuOpen()
                || isPlaylistPickerOpen()
                || isPlaylistNameOpen()
                || isPlaylistMenuOpen();
    }

    private void closeAllLibraryPopups() {
        closeTrackMenu(true);
        closePlaylistPicker(true);
        closePlaylistNameDialog(true);
        closePlaylistMenu(true);
    }

    private void openTrackMenu(Track track, int position) {
        mPendingMenuTrack = track;
        mPendingMenuTrackIndex = position;
        mTxtTrackMenuTitle.setText(track.title != null ? track.title : "");
        boolean inPlaylistTracks = (mLibraryMode == MODE_PLAYLIST_TRACKS && mSelectedPlaylist != null);
        mBtnTrackMenuRemovePlaylist.setVisibility(inPlaylistTracks ? View.VISIBLE : View.GONE);
        mTrackMenuFocusIndex = 0;
        mTrackMenuOverlay.setVisibility(View.VISIBLE);
        updateTrackMenuFocus();
    }

    private void closeTrackMenu(boolean clearPending) {
        if (mTrackMenuOverlay != null && mTrackMenuOverlay.getVisibility() == View.VISIBLE) {
            mTrackMenuOverlay.setVisibility(View.GONE);
        }
        if (clearPending) {
            mPendingMenuTrack = null;
            mPendingMenuTrackIndex = -1;
        }
    }

    private void removePendingTrackFromSelectedPlaylist() {
        Playlist pl = mSelectedPlaylist;
        Track track = mPendingMenuTrack;
        int resolvedPos = mPendingMenuTrackIndex;
        closeTrackMenu(true);
        if (pl == null || track == null || pl.trackPaths == null) return;

        int rawIdx = -1;
        int seenResolved = 0;
        for (int i = 0; i < pl.trackPaths.size(); i++) {
            String path = pl.trackPaths.get(i);
            if (mTracksByPath.get(path) != null) {
                if (seenResolved == resolvedPos && path.equals(track.path)) {
                    rawIdx = i;
                    break;
                }
                seenResolved++;
            }
        }
        if (rawIdx < 0) {
            rawIdx = pl.trackPaths.indexOf(track.path);
        }
        if (rawIdx >= 0 && PlaylistStore.removeTrackAt(pl, rawIdx)) {
            savePlaylistsAsync();
            refreshLibraryViews(false);
            clampLibraryFocusIndex();
            updateLibraryHardwareFocus(false);
            showBottomNotice("Removed from " + pl.name);
        }
    }

    private void openPlaylistPickerForTrack() {
        mPickerShowingImportFiles = false;
        mFallbackImportFiles = Collections.emptyList();
        mTxtPlaylistPickerTitle.setText("Add to Playlist");
        mBtnPlaylistPickerNew.setVisibility(View.VISIBLE);
        configurePlaylistPickerList(mPlaylists.size(), "No playlists yet");
        mPlaylistPickerFocusIndex = 0;
        mPlaylistPickerOverlay.setVisibility(View.VISIBLE);
        updatePlaylistPickerFocus(true);
    }

    private void openPlaylistFilePickerFallback(List<File> files) {
        mPickerShowingImportFiles = true;
        mFallbackImportFiles = files;
        mTxtPlaylistPickerTitle.setText("Import Playlist");
        mBtnPlaylistPickerNew.setVisibility(View.GONE);
        configurePlaylistPickerList(files.size(), "No playlist files found on storage");
        mPlaylistPickerFocusIndex = 0;
        mPlaylistPickerOverlay.setVisibility(View.VISIBLE);
        updatePlaylistPickerFocus(true);
    }

    private void configurePlaylistPickerList(int itemCount, String emptyMsg) {
        mPlaylistPickerAdapter.notifyDataSetChanged();
        if (itemCount == 0) {
            mListPlaylistPicker.setVisibility(View.GONE);
            mTxtPlaylistPickerEmpty.setText(emptyMsg);
            mTxtPlaylistPickerEmpty.setVisibility(View.VISIBLE);
        } else {
            mTxtPlaylistPickerEmpty.setVisibility(View.GONE);
            mListPlaylistPicker.setVisibility(View.VISIBLE);
            ViewGroup.LayoutParams lp = mListPlaylistPicker.getLayoutParams();
            int targetH = Math.min(dp(192), itemCount * dp(48));
            if (lp != null && lp.height != targetH) {
                lp.height = targetH;
                mListPlaylistPicker.setLayoutParams(lp);
            }
        }
    }

    private void closePlaylistPicker(boolean clearPending) {
        if (mPlaylistPickerOverlay != null && mPlaylistPickerOverlay.getVisibility() == View.VISIBLE) {
            mPlaylistPickerOverlay.setVisibility(View.GONE);
        }
        mPickerShowingImportFiles = false;
        mFallbackImportFiles = Collections.emptyList();
        if (clearPending) {
            mPendingMenuTrack = null;
            mPendingMenuTrackIndex = -1;
        }
    }

    private void handlePlaylistPickerItemClick(int position) {
        if (mPickerShowingImportFiles) {
            if (position >= 0 && position < mFallbackImportFiles.size()) {
                File chosen = mFallbackImportFiles.get(position);
                closePlaylistPicker(true);
                importPlaylistFromFile(chosen);
            }
            return;
        }

        Track pendingTrack = mPendingMenuTrack;
        if (pendingTrack == null || position < 0 || position >= mPlaylists.size()) {
            closePlaylistPicker(true);
            return;
        }
        Playlist target = mPlaylists.get(position);
        boolean added = PlaylistStore.addTrack(target, pendingTrack.path);
        closePlaylistPicker(true);
        if (added) {
            savePlaylistsAsync();
            refreshLibraryViews(false);
            showBottomNotice("Added to " + target.name);
        } else {
            showBottomNotice("Already in " + target.name);
        }
    }

    private void openPlaylistNameDialog(Playlist toRename) {
        mRenamingPlaylist = toRename;
        if (toRename != null) {
            mTxtPlaylistNameTitle.setText("Rename Playlist");
            mBtnPlaylistNameConfirm.setText("Save");
            mEditPlaylistName.setText(toRename.name);
            mEditPlaylistName.setSelection(toRename.name.length());
        } else {
            mTxtPlaylistNameTitle.setText("New Playlist");
            mBtnPlaylistNameConfirm.setText("Create");
            mEditPlaylistName.setText("");
        }
        mPlaylistNameOverlay.setVisibility(View.VISIBLE);
        mEditPlaylistName.requestFocus();
        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && mEditPlaylistName != null) {
                    imm.showSoftInput(mEditPlaylistName, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    private void closePlaylistNameDialog(boolean clearPending) {
        if (mPlaylistNameOverlay != null && mPlaylistNameOverlay.getVisibility() == View.VISIBLE) {
            mPlaylistNameOverlay.setVisibility(View.GONE);
        }
        if (mEditPlaylistName != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(mEditPlaylistName.getWindowToken(), 0);
            }
        }
        mRenamingPlaylist = null;
        if (clearPending) {
            mPendingMenuTrack = null;
            mPendingMenuTrackIndex = -1;
        }
    }

    private void confirmPlaylistNameDialog() {
        String name = mEditPlaylistName.getText() != null ? mEditPlaylistName.getText().toString().trim() : "";
        if (name.length() == 0) {
            showBottomNotice("Enter a playlist name");
            return;
        }
        Playlist renaming = mRenamingPlaylist;
        Track pendingTrack = mPendingMenuTrack;
        closePlaylistNameDialog(true);

        if (renaming != null) {
            if (PlaylistStore.renamePlaylist(renaming, name)) {
                savePlaylistsAsync();
                refreshLibraryViews(false);
                showBottomNotice("Renamed to " + name);
            }
            return;
        }

        List<String> initialPaths = pendingTrack != null
                ? Collections.singletonList(pendingTrack.path)
                : Collections.<String>emptyList();
        Playlist created = PlaylistStore.createPlaylist(mPlaylists, name, initialPaths);
        if (created != null) {
            savePlaylistsAsync();
            refreshLibraryViews(false);
            if (pendingTrack != null) {
                showBottomNotice("Added to " + created.name);
            } else {
                showBottomNotice("Created " + created.name);
            }
        }
    }

    private void openPlaylistMenu(Playlist playlist) {
        mPendingMenuPlaylist = playlist;
        mPlaylistDeleteArmed = false;
        mBtnPlaylistMenuDelete.setText("Delete Playlist");
        mBtnPlaylistMenuDelete.setTextColor(0xFFFFFFFF);
        mTxtPlaylistMenuTitle.setText(playlist.name);
        mPlaylistMenuFocusIndex = 0;
        mPlaylistMenuOverlay.setVisibility(View.VISIBLE);
        updatePlaylistMenuFocus();
    }

    private void closePlaylistMenu(boolean clearPending) {
        if (mPlaylistMenuOverlay != null && mPlaylistMenuOverlay.getVisibility() == View.VISIBLE) {
            mPlaylistMenuOverlay.setVisibility(View.GONE);
        }
        mPlaylistDeleteArmed = false;
        if (mBtnPlaylistMenuDelete != null) {
            mBtnPlaylistMenuDelete.setText("Delete Playlist");
            mBtnPlaylistMenuDelete.setTextColor(0xFFFFFFFF);
        }
        if (clearPending) {
            mPendingMenuPlaylist = null;
        }
    }

    private void deletePendingPlaylist() {
        Playlist pl = mPendingMenuPlaylist;
        if (pl == null) {
            closePlaylistMenu(true);
            return;
        }
        if (!mPlaylistDeleteArmed) {
            mPlaylistDeleteArmed = true;
            mBtnPlaylistMenuDelete.setText("Confirm Delete?");
            mBtnPlaylistMenuDelete.setTextColor(0xFFFF6B6B);
            return;
        }
        closePlaylistMenu(true);
        if (PlaylistStore.deletePlaylist(mPlaylists, pl.id)) {
            if (mSelectedPlaylist != null && pl.id.equals(mSelectedPlaylist.id)) {
                mSelectedPlaylist = null;
                if (mLibraryMode == MODE_PLAYLIST_TRACKS) {
                    mLibraryMode = MODE_PLAYLISTS;
                }
            }
            savePlaylistsAsync();
            refreshLibraryViews(false);
            clampLibraryFocusIndex();
            updateLibraryHardwareFocus(false);
            showBottomNotice("Deleted " + pl.name);
        }
    }

    private void clampLibraryFocusIndex() {
        int listStart = getLibraryListStart();
        int count = mLibraryAdapter.getCount();
        int total = listStart + count;
        if (count == 0) {
            if (mLibFocusIndex >= listStart) {
                mLibFocusIndex = getTabFocusIndexForMode(mLibraryMode);
            }
        } else if (mLibFocusIndex >= total) {
            mLibFocusIndex = total - 1;
        }
    }

    private void launchPlaylistImportPicker() {
        Intent openDoc = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        openDoc.addCategory(Intent.CATEGORY_OPENABLE);
        openDoc.setType("*/*");
        try {
            startActivityForResult(openDoc, REQ_IMPORT_PLAYLIST);
            return;
        } catch (ActivityNotFoundException ignored) {}

        Intent getContent = new Intent(Intent.ACTION_GET_CONTENT);
        getContent.addCategory(Intent.CATEGORY_OPENABLE);
        getContent.setType("*/*");
        try {
            startActivityForResult(getContent, REQ_IMPORT_PLAYLIST);
            return;
        } catch (ActivityNotFoundException ignored) {}

        scanStorageForPlaylistFilesAsync();
    }

    private void scanStorageForPlaylistFilesAsync() {
        if (mScanPool.isShutdown()) return;
        showBottomNotice("Searching storage for playlists...");
        mScanPool.execute(new Runnable() {
            @Override
            public void run() {
                final List<File> found = new ArrayList<File>();
                for (File root : MusicLibrary.resolveMusicRoots(MainActivity.this)) {
                    collectPlaylistFiles(root, found, 0);
                }
                Collections.sort(found, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
                mUiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (found.isEmpty()) {
                            showBottomNotice("No playlist files found on storage");
                        } else {
                            openPlaylistFilePickerFallback(found);
                        }
                    }
                });
            }
        });
    }

    private static void collectPlaylistFiles(File dir, List<File> out, int depth) {
        if (depth > 6 || dir == null || out.size() >= 200) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File f : children) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                String lower = name.toLowerCase(Locale.US);
                if (!"android".equals(lower) && !"lost.dir".equals(lower)) {
                    collectPlaylistFiles(f, out, depth + 1);
                }
            } else if (PlaylistImporter.isPlaylistFileName(name)) {
                out.add(f);
            }
        }
    }

    private void importPlaylistFromUri(final Uri uri) {
        if (mFastIoPool.isShutdown()) return;
        final List<Track> librarySnapshot = new ArrayList<Track>(mAllTracks);
        mFastIoPool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String fileName = queryDisplayName(uri);
                    byte[] bytes;
                    try (InputStream is = getContentResolver().openInputStream(uri)) {
                        if (is == null) {
                            postBottomNotice("Could not open playlist file");
                            return;
                        }
                        bytes = readBoundedBytes(is, 16 * 1024 * 1024);
                    }
                    String content = PlaylistImporter.decodeBytes(bytes, fileName);
                    final PlaylistImporter.ImportResult res =
                            PlaylistImporter.importPlaylist(content, fileName, librarySnapshot);
                    postImportResult(res);
                } catch (Throwable t) {
                    postBottomNotice("Could not import playlist");
                }
            }
        });
    }

    private void importPlaylistFromFile(final File file) {
        if (mFastIoPool.isShutdown()) return;
        final List<Track> librarySnapshot = new ArrayList<Track>(mAllTracks);
        mFastIoPool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] bytes;
                    try (InputStream is = new FileInputStream(file)) {
                        bytes = readBoundedBytes(is, 16 * 1024 * 1024);
                    }
                    String content = PlaylistImporter.decodeBytes(bytes, file.getName());
                    final PlaylistImporter.ImportResult res =
                            PlaylistImporter.importPlaylist(content, file.getName(), librarySnapshot);
                    postImportResult(res);
                } catch (Throwable t) {
                    postBottomNotice("Could not import playlist");
                }
            }
        });
    }

    private void postImportResult(final PlaylistImporter.ImportResult res) {
        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                if (res.totalEntries == 0) {
                    showBottomNotice("Playlist file is empty");
                    return;
                }
                if (res.matchedTracks.isEmpty()) {
                    showBottomNotice(PlaylistImporter.formatNotFoundMessage(res.notFoundCount));
                    return;
                }
                List<String> paths = new ArrayList<String>(res.matchedTracks.size());
                for (Track t : res.matchedTracks) {
                    paths.add(t.path);
                }
                Playlist created = PlaylistStore.createPlaylist(mPlaylists, res.playlistName, paths);
                if (created != null) {
                    savePlaylistsAsync();
                    refreshLibraryViews(false);
                }
                if (res.notFoundCount > 0) {
                    showBottomNotice(PlaylistImporter.formatNotFoundMessage(res.notFoundCount));
                } else {
                    int cnt = res.matchedTracks.size();
                    showBottomNotice("Imported " + res.playlistName + " (" + cnt + (cnt == 1 ? " track)" : " tracks)"));
                }
            }
        });
    }

    private String queryDisplayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null && name.trim().length() > 0) return name;
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try { c.close(); } catch (Throwable ignored) {}
            }
        }
        String seg = uri.getLastPathSegment();
        return seg != null ? seg : "playlist.m3u";
    }

    private static byte[] readBoundedBytes(InputStream is, int maxBytes) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = is.read(buf)) >= 0) {
            if (n == 0) continue;
            if (total + n > maxBytes) {
                out.write(buf, 0, maxBytes - total);
                break;
            }
            out.write(buf, 0, n);
            total += n;
        }
        return out.toByteArray();
    }

    private void postBottomNotice(final String text) {
        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                showBottomNotice(text);
            }
        });
    }

    private void showBottomNotice(String text) {
        if (mTxtBottomNotice == null || text == null || text.length() == 0) return;
        mTxtBottomNotice.setText(text);
        mTxtBottomNotice.setVisibility(View.VISIBLE);
        mUiHandler.removeCallbacks(mHideBottomNotice);
        mUiHandler.postDelayed(mHideBottomNotice, 3500L);
    }

    private void launchAppEntry(AppEntry entry) {
        if (entry == null) return;
        Intent launch = new Intent(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LAUNCHER);
        launch.setComponent(new ComponentName(entry.packageName, entry.activityName));
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch);
        } catch (Throwable ignored) {}
    }

    private boolean isHwMenuOpen() {
        return mHwMenuOverlay != null && mHwMenuOverlay.getVisibility() == View.VISIBLE;
    }

    private void openHwMenu() {
        if (mHwMenuOverlay == null) return;
        mWheelController.resetScrollMomentum();
        mHwMenuFocusIndex = 0;
        mHwMenuOverlay.setVisibility(View.VISIBLE);
        updateHwMenuFocus();
    }

    private void closeHwMenu() {
        if (mHwMenuOverlay != null && mHwMenuOverlay.getVisibility() == View.VISIBLE) {
            mHwMenuOverlay.setVisibility(View.GONE);
        }
    }

    private int getLibraryListStart() {
        if (isLibraryDrillMode()) return 7;
        if (mLibraryMode == MODE_PLAYLISTS) return 8;
        return 6;
    }

    private int findCurrentThemeIndex() {
        for (int i = 0; i < mPalettes.length; i++) {
            if (mPalettes[i].id.equals(mTheme.id)) return i;
        }
        return 0;
    }

    private GradientDrawable makeFocusHighlightDrawable(ThemePalette p, int cornerRadiusDp, int customFillColor) {
        int rgb = p.swatchColor & 0x00FFFFFF;
        boolean mono = "mono".equals(p.id);
        int stroke = mono ? 0xE6FFFFFF : (0xFF000000 | rgb);
        int fill = (customFillColor != 0)
                ? customFillColor
                : (mono ? 0x33FFFFFF : (0x3B000000 | rgb));
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(cornerRadiusDp));
        d.setColor(fill);
        d.setStroke(Math.max(1, dp(2)), stroke);
        return d;
    }

    private void updateHwMenuFocus() {
        if (mBtnHwMenuLibrary == null) return;
        mBtnHwMenuLibrary.setBackground(mHwMenuFocusIndex == 0 ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
        mBtnHwMenuApps.setBackground(mHwMenuFocusIndex == 1 ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
        mBtnHwMenuCancel.setBackground(mHwMenuFocusIndex == 2 ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
    }

    private void updateLibraryHardwareFocus(boolean allowScroll) {
        if (mLibraryOverlay == null) return;
        boolean active = mHardwareControlsEnabled && mLibraryOverlay.getVisibility() == View.VISIBLE;
        boolean tracksSelected = (mLibraryMode == MODE_TRACKS);
        boolean albumsSelected = (mLibraryMode == MODE_ALBUMS || mLibraryMode == MODE_ALBUM_TRACKS);
        boolean artistsSelected = (mLibraryMode == MODE_ARTISTS || mLibraryMode == MODE_ARTIST_TRACKS);
        boolean playlistsSelected = (mLibraryMode == MODE_PLAYLISTS || mLibraryMode == MODE_PLAYLIST_TRACKS);
        int listStart = getLibraryListStart();

        mBtnLibBack.setBackground((active && mLibFocusIndex == 0)
                ? makeFocusHighlightDrawable(mTheme, 6, 0) : null);
        mBtnLibRescan.setBackground((active && mLibFocusIndex == 1)
                ? makeFocusHighlightDrawable(mTheme, 6, 0) : null);

        applyTabFocusBackground(mTabTracks, active && mLibFocusIndex == 2, tracksSelected);
        applyTabFocusBackground(mTabAlbums, active && mLibFocusIndex == 3, albumsSelected);
        applyTabFocusBackground(mTabArtists, active && mLibFocusIndex == 4, artistsSelected);
        applyTabFocusBackground(mTabPlaylists, active && mLibFocusIndex == 5, playlistsSelected);

        if (isLibraryDrillMode() && mAlbumDrillBar.getVisibility() == View.VISIBLE) {
            if (active && mLibFocusIndex == 6) {
                mAlbumDrillBar.setBackground(makeFocusHighlightDrawable(mTheme, 4, mTheme.drillBg));
            } else {
                mAlbumDrillBar.setBackgroundColor(mTheme.drillBg);
            }
        }

        if (mLibraryMode == MODE_PLAYLISTS) {
            mBtnPlaylistNew.setBackground((active && mLibFocusIndex == 6)
                    ? makeFocusHighlightDrawable(mTheme, 6, mTheme.tabActiveBg)
                    : makeActionPillDrawable(mTheme));
            mBtnPlaylistImport.setBackground((active && mLibFocusIndex == 7)
                    ? makeFocusHighlightDrawable(mTheme, 6, mTheme.tabActiveBg)
                    : makeActionPillDrawable(mTheme));
        }

        mLibraryAdapter.notifyDataSetChanged();
        if (active && allowScroll && mLibFocusIndex >= listStart) {
            int row = mLibFocusIndex - listStart;
            if (row < mLibraryAdapter.getCount()) {
                scrollListToFocusedRow(mListLibrary, row, false);
            }
        }
    }

    private void applyTabFocusBackground(TextView tab, boolean focused, boolean selected) {
        if (focused) {
            tab.setBackground(makeFocusHighlightDrawable(
                    mTheme, 4, selected ? mTheme.tabActiveBg : 0));
        } else {
            tab.setBackgroundColor(selected ? mTheme.tabActiveBg : 0x00000000);
        }
    }

    private void updateAppsHardwareFocus(boolean allowScroll) {
        if (mAppsOverlay == null) return;
        boolean active = mHardwareControlsEnabled && mAppsOverlay.getVisibility() == View.VISIBLE;
        mBtnAppsBack.setBackground((active && mAppsFocusIndex == 0)
                ? makeFocusHighlightDrawable(mTheme, 6, 0) : null);
        mBtnAppsTheme.setBackground((active && mAppsFocusIndex == 1)
                ? makeFocusHighlightDrawable(mTheme, 6, 0) : null);
        mAppsAdapter.notifyDataSetChanged();
        if (active && allowScroll && mAppsFocusIndex >= 2) {
            int row = mAppsFocusIndex - 2;
            if (row < mAppsAdapter.getCount()) {
                scrollListToFocusedRow(mListApps, row, false);
            }
        }
    }

    private void updateThemeHardwareFocus(boolean allowScroll) {
        if (mThemeOverlay == null) return;
        boolean active = mHardwareControlsEnabled && mThemeOverlay.getVisibility() == View.VISIBLE;

        mBtnThemeBack.setBackground((active && mThemeFocusIndex == 0)
                ? makeFocusHighlightDrawable(mTheme, 6, 0) : null);

        mSettingsAdapter.notifyDataSetChanged();
        if (active && allowScroll && mThemeFocusIndex >= 1 && mThemeFocusIndex <= mSettingsRows.size()) {
            scrollListToFocusedRow(mListSettings, mThemeFocusIndex - 1, false);
        }
    }

    private void rebuildSettingsRows() {
        mSettingsRows.clear();
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_HEADER, 0, "AUDIO", null));
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_TOGGLE, SettingsRow.ID_DIRECT_OUTPUT, "Direct Output", null));
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_TOGGLE, SettingsRow.ID_NORMALIZATION, "Volume Normalization", null));
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_TONE, 0, "Tone Control", null));
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_HEADER, 0, "INTERFACE", null));
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_TOGGLE, SettingsRow.ID_WAVE_ANIM, "Wave Animation", null));
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_TOGGLE, SettingsRow.ID_EXTERNAL_SOURCES, "External Sources", null));
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_TOGGLE, SettingsRow.ID_HARDWARE_CONTROLS, "Hardware Controls", null));
        mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_HEADER, 0, "THEME", null));
        for (ThemePalette p : mPalettes) {
            mSettingsRows.add(new SettingsRow(SettingsRow.TYPE_THEME, 0, p.name, p));
        }
    }

    private int findFirstInteractiveSettingsRow() {
        for (int i = 0; i < mSettingsRows.size(); i++) {
            if (mSettingsRows.get(i).type != SettingsRow.TYPE_HEADER) return i;
        }
        return 0;
    }

    private int stepSettingsFocus(int curFocus, int dir) {
        int total = 1 + mSettingsRows.size();
        int next = curFocus + dir;
        while (next >= 1 && next < total && mSettingsRows.get(next - 1).type == SettingsRow.TYPE_HEADER) {
            next += dir;
        }
        if (next < 0) return 0;
        if (next >= total) return curFocus;
        return next;
    }

    private void activateSettingsRow(int position) {
        if (position < 0 || position >= mSettingsRows.size()) return;
        SettingsRow row = mSettingsRows.get(position);
        if (row.type == SettingsRow.TYPE_HEADER) return;

        if (row.type == SettingsRow.TYPE_THEME && row.palette != null) {
            ThemePalette.save(this, row.palette.id);
            applyTheme(row.palette);
            return;
        }
        if (row.type == SettingsRow.TYPE_TONE) {
            openToneDialog();
            return;
        }
        if (row.type == SettingsRow.TYPE_TOGGLE) {
            if (row.id == SettingsRow.ID_DIRECT_OUTPUT) {
                mDirectOutputEnabled = !mDirectOutputEnabled;
                if (mService != null) {
                    mService.setDirectOutputEnabled(mDirectOutputEnabled);
                } else {
                    getSharedPreferences("retrocorner_state", MODE_PRIVATE).edit()
                            .putBoolean("direct_output_enabled", mDirectOutputEnabled)
                            .apply();
                }
            } else if (row.id == SettingsRow.ID_NORMALIZATION) {
                mNormEnabled = !mNormEnabled;
                if (mService != null) {
                    mService.setNormalizationEnabled(mNormEnabled);
                } else {
                    getSharedPreferences("retrocorner_state", MODE_PRIVATE).edit()
                            .putBoolean("norm_enabled", mNormEnabled)
                            .apply();
                }
            } else if (row.id == SettingsRow.ID_WAVE_ANIM) {
                mWaveAnimEnabled = !mWaveAnimEnabled;
                ThemePalette.setWaveAnimEnabled(this, mWaveAnimEnabled);
                updateWaveAnimationVisibility();
            } else if (row.id == SettingsRow.ID_EXTERNAL_SOURCES) {
                try {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                } catch (Throwable ignored) {}
            } else if (row.id == SettingsRow.ID_HARDWARE_CONTROLS) {
                mHardwareControlsEnabled = !mHardwareControlsEnabled;
                getSharedPreferences("retrocorner_state", MODE_PRIVATE).edit()
                        .putBoolean("hardware_controls_enabled", mHardwareControlsEnabled)
                        .apply();
                mWheelController.resetScrollMomentum();
                if (!mHardwareControlsEnabled) {
                    mUiHandler.removeCallbacks(mSelectLongPressRunnable);
                    mWheelController.cancelSelectPress();
                    closeHwMenu();
                }
                updateThemeHardwareFocus(false);
                updateLibraryHardwareFocus(false);
                updateAppsHardwareFocus(false);
                updateTrackMenuFocus();
                updatePlaylistPickerFocus(false);
                updatePlaylistMenuFocus();
                updateToneFocus();
            }
            mSettingsAdapter.notifyDataSetChanged();
        }
    }

    private boolean isToneOpen() {
        return mToneOverlay != null && mToneOverlay.getVisibility() == View.VISIBLE;
    }

    private void openToneDialog() {
        if (mToneOverlay == null) return;
        mToneFocusIndex = 0;
        mToneAdjustingBand = false;
        updateToneViews();
        mToneOverlay.setVisibility(View.VISIBLE);
        updateToneFocus();
    }

    private void closeToneDialog() {
        mToneAdjustingBand = false;
        if (mToneOverlay != null && mToneOverlay.getVisibility() == View.VISIBLE) {
            mToneOverlay.setVisibility(View.GONE);
        }
        mSettingsAdapter.notifyDataSetChanged();
    }

    private void adjustToneBand(int band, int delta) {
        if (band == 0) mToneBassDb = clampToneDb(mToneBassDb + delta);
        else if (band == 1) mToneMidDb = clampToneDb(mToneMidDb + delta);
        else if (band == 2) mToneTrebleDb = clampToneDb(mToneTrebleDb + delta);
        applyToneBands();
    }

    private void applyToneBands() {
        if (mService != null) {
            mService.setToneBands(mToneBassDb, mToneMidDb, mToneTrebleDb);
        } else {
            getSharedPreferences("retrocorner_state", MODE_PRIVATE).edit()
                    .putInt("tone_bass_db", mToneBassDb)
                    .putInt("tone_mid_db", mToneMidDb)
                    .putInt("tone_treble_db", mToneTrebleDb)
                    .apply();
        }
        updateToneViews();
        mSettingsAdapter.notifyDataSetChanged();
    }

    private void updateToneViews() {
        if (mTxtToneBassVal == null) return;
        mTxtToneBassVal.setText(formatDb(mToneBassDb));
        mTxtToneMidVal.setText(formatDb(mToneMidDb));
        mTxtToneTrebleVal.setText(formatDb(mToneTrebleDb));
    }

    private void updateToneFocus() {
        if (mToneOverlay == null) return;
        boolean active = mHardwareControlsEnabled && isToneOpen();
        int bandFill = mToneAdjustingBand ? mTheme.activeRowBg : 0;
        mRowToneBass.setBackground(
                (active && mToneFocusIndex == 0) ? makeFocusHighlightDrawable(mTheme, 6, bandFill) : null);
        mRowToneMid.setBackground(
                (active && mToneFocusIndex == 1) ? makeFocusHighlightDrawable(mTheme, 6, bandFill) : null);
        mRowToneTreble.setBackground(
                (active && mToneFocusIndex == 2) ? makeFocusHighlightDrawable(mTheme, 6, bandFill) : null);
        mBtnToneReset.setBackground(
                (active && mToneFocusIndex == 3) ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
        mBtnToneDone.setBackground(
                (active && mToneFocusIndex == 4) ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
    }

    private void styleToneStepperButton(TextView btn, ThemePalette p) {
        if (btn == null) return;
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(6));
        d.setColor(p.tabActiveBg);
        d.setStroke(Math.max(1, dp(1)), p.headerDivider);
        btn.setBackground(d);
    }

    private static String formatDb(int db) {
        if (db > 0) return "+" + db + " dB";
        return db + " dB";
    }

    private String formatToneSummary() {
        if (mToneBassDb == 0 && mToneMidDb == 0 && mToneTrebleDb == 0) {
            return "Flat";
        }
        return formatShortDb(mToneBassDb) + " / " + formatShortDb(mToneMidDb) + " / " + formatShortDb(mToneTrebleDb);
    }

    private static String formatShortDb(int db) {
        return db > 0 ? ("+" + db) : String.valueOf(db);
    }

    private static int clampToneDb(int db) {
        if (db < -6) return -6;
        if (db > 6) return 6;
        return db;
    }

    private void scrollListToFocusedRow(ListView list, int pos, boolean center) {
        if (list == null || pos < 0 || pos >= list.getCount()) return;
        int first = list.getFirstVisiblePosition();
        int last = list.getLastVisiblePosition();
        if (center || list.getHeight() <= 0 || pos <= first || pos >= last) {
            if (list.getHeight() > 0) {
                list.setSelectionFromTop(pos, list.getHeight() / 3);
            } else {
                list.setSelection(pos);
            }
        }
    }

    private void showFastScrollLetter(String label) {
        if (mTxtFastScrollLetter == null) return;
        mTxtFastScrollLetter.setText(HardwareWheelController.extractFastScrollLetter(label));
        mTxtFastScrollLetter.setVisibility(View.VISIBLE);
        mUiHandler.removeCallbacks(mHideFastScrollHud);
        mUiHandler.postDelayed(mHideFastScrollHud, 650L);
    }

    private void hideFastScrollHud() {
        mUiHandler.removeCallbacks(mHideFastScrollHud);
        if (mTxtFastScrollLetter != null) {
            mTxtFastScrollLetter.setVisibility(View.GONE);
        }
    }

    private void updateTrackMenuFocus() {
        if (mTrackMenuOverlay == null) return;
        boolean active = mHardwareControlsEnabled && isTrackMenuOpen();
        boolean hasRemove = mBtnTrackMenuRemovePlaylist != null
                && mBtnTrackMenuRemovePlaylist.getVisibility() == View.VISIBLE;
        int cancelIndex = hasRemove ? 2 : 1;
        mBtnTrackMenuAddPlaylist.setBackground(
                (active && mTrackMenuFocusIndex == 0) ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
        if (hasRemove) {
            mBtnTrackMenuRemovePlaylist.setBackground(
                    (active && mTrackMenuFocusIndex == 1) ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
        }
        mBtnTrackMenuCancel.setBackground(
                (active && mTrackMenuFocusIndex == cancelIndex) ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
    }

    private int getPlaylistPickerTotalItems() {
        int listCount = mPlaylistPickerAdapter.getCount();
        return mPickerShowingImportFiles ? (listCount + 1) : (listCount + 2);
    }

    private void updatePlaylistPickerFocus(boolean allowScroll) {
        if (mPlaylistPickerOverlay == null) return;
        boolean active = mHardwareControlsEnabled && isPlaylistPickerOpen();
        int listCount = mPlaylistPickerAdapter.getCount();
        int newBtnIdx = mPickerShowingImportFiles ? -1 : listCount;
        int cancelBtnIdx = mPickerShowingImportFiles ? listCount : (listCount + 1);

        if (mBtnPlaylistPickerNew.getVisibility() == View.VISIBLE) {
            mBtnPlaylistPickerNew.setBackground(
                    (active && mPlaylistPickerFocusIndex == newBtnIdx)
                            ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
        }
        mBtnPlaylistPickerCancel.setBackground(
                (active && mPlaylistPickerFocusIndex == cancelBtnIdx)
                        ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);

        mPlaylistPickerAdapter.notifyDataSetChanged();
        if (active && allowScroll && mPlaylistPickerFocusIndex >= 0 && mPlaylistPickerFocusIndex < listCount) {
            scrollListToFocusedRow(mListPlaylistPicker, mPlaylistPickerFocusIndex, false);
        }
    }

    private void updatePlaylistMenuFocus() {
        if (mPlaylistMenuOverlay == null) return;
        boolean active = mHardwareControlsEnabled && isPlaylistMenuOpen();
        mBtnPlaylistMenuRename.setBackground(
                (active && mPlaylistMenuFocusIndex == 0) ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
        mBtnPlaylistMenuDelete.setBackground(
                (active && mPlaylistMenuFocusIndex == 1) ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
        mBtnPlaylistMenuCancel.setBackground(
                (active && mPlaylistMenuFocusIndex == 2) ? makeFocusHighlightDrawable(mTheme, 8, 0) : null);
    }

    private boolean isHardwareLongPressTarget() {
        if (isHwMenuOpen() || isAnyLibraryPopupOpen() || mLibraryOverlay.getVisibility() != View.VISIBLE) {
            return false;
        }
        int listStart = getLibraryListStart();
        if (mLibFocusIndex < listStart) return false;
        int row = mLibFocusIndex - listStart;
        if (mLibraryMode == MODE_PLAYLISTS) {
            return row >= 0 && row < mPlaylists.size();
        }
        return getTrackAtLibraryPosition(row) != null;
    }

    private void handleHardwareLongPress() {
        if (mLibraryOverlay.getVisibility() != View.VISIBLE || isAnyLibraryPopupOpen()) {
            return;
        }
        int row = mLibFocusIndex - getLibraryListStart();
        if (handleLibraryLongPress(row)) {
            mLibraryOverlay.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!mHardwareControlsEnabled) {
            return super.dispatchKeyEvent(event);
        }
        if (isPlaylistNameOpen()) {
            return super.dispatchKeyEvent(event);
        }
        int keyCode = event.getKeyCode();
        int action = event.getAction();
        long now = SystemClock.uptimeMillis();

        boolean inOverlay = isHwMenuOpen()
                || isToneOpen()
                || isHardwareNavigablePopupOpen()
                || mLibraryOverlay.getVisibility() == View.VISIBLE
                || mAppsOverlay.getVisibility() == View.VISIBLE
                || mThemeOverlay.getVisibility() == View.VISIBLE;

        if (HardwareWheelController.isSelectKey(keyCode)) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    boolean trackLongPress = isHardwareLongPressTarget();
                    mWheelController.onSelectDown(now, trackLongPress);
                    mUiHandler.removeCallbacks(mSelectLongPressRunnable);
                    if (trackLongPress) {
                        mUiHandler.postDelayed(mSelectLongPressRunnable, HardwareWheelController.SELECT_LONG_PRESS_MS);
                    } else {
                        handleHardwareSelect();
                    }
                } else if (event.isLongPress() && mWheelController.onSelectLongPressTimeout()) {
                    mUiHandler.removeCallbacks(mSelectLongPressRunnable);
                    handleHardwareLongPress();
                }
                return true;
            }
            if (action == KeyEvent.ACTION_UP) {
                mUiHandler.removeCallbacks(mSelectLongPressRunnable);
                boolean shouldClick = mWheelController.onSelectUpShouldClick(now, event.isCanceled());
                if (shouldClick) {
                    handleHardwareSelect();
                }
                return true;
            }
            return true;
        }

        if (HardwareWheelController.isScrollDownKey(keyCode)
                || HardwareWheelController.isScrollUpKey(keyCode)) {
            if (!inOverlay) {
                return super.dispatchKeyEvent(event);
            }
            if (action == KeyEvent.ACTION_DOWN && !mWheelController.shouldIgnoreScroll(now)) {
                int dir = HardwareWheelController.isScrollDownKey(keyCode) ? 1 : -1;
                handleHardwareScroll(dir, now);
            }
            return true;
        }

        return super.dispatchKeyEvent(event);
    }

    private void handleHardwareSelect() {
        if (isToneOpen()) {
            if (mToneFocusIndex >= 0 && mToneFocusIndex <= 2) {
                mToneAdjustingBand = !mToneAdjustingBand;
                updateToneFocus();
            } else if (mToneFocusIndex == 3) {
                mBtnToneReset.performClick();
            } else {
                mBtnToneDone.performClick();
            }
            return;
        }

        if (isTrackMenuOpen()) {
            boolean hasRemove = mBtnTrackMenuRemovePlaylist.getVisibility() == View.VISIBLE;
            int cancelIndex = hasRemove ? 2 : 1;
            if (mTrackMenuFocusIndex == 0) {
                mBtnTrackMenuAddPlaylist.performClick();
            } else if (hasRemove && mTrackMenuFocusIndex == 1) {
                mBtnTrackMenuRemovePlaylist.performClick();
            } else if (mTrackMenuFocusIndex == cancelIndex) {
                mBtnTrackMenuCancel.performClick();
            }
            return;
        }

        if (isPlaylistPickerOpen()) {
            int listCount = mPlaylistPickerAdapter.getCount();
            if (mPlaylistPickerFocusIndex >= 0 && mPlaylistPickerFocusIndex < listCount) {
                handlePlaylistPickerItemClick(mPlaylistPickerFocusIndex);
            } else if (!mPickerShowingImportFiles && mPlaylistPickerFocusIndex == listCount) {
                mBtnPlaylistPickerNew.performClick();
            } else {
                mBtnPlaylistPickerCancel.performClick();
            }
            return;
        }

        if (isPlaylistMenuOpen()) {
            if (mPlaylistMenuFocusIndex == 0) {
                mBtnPlaylistMenuRename.performClick();
            } else if (mPlaylistMenuFocusIndex == 1) {
                mBtnPlaylistMenuDelete.performClick();
            } else {
                mBtnPlaylistMenuCancel.performClick();
            }
            return;
        }

        if (isHwMenuOpen()) {
            if (mHwMenuFocusIndex == 0) {
                closeHwMenu();
                openLibrary();
            } else if (mHwMenuFocusIndex == 1) {
                closeHwMenu();
                openApps();
            } else {
                closeHwMenu();
            }
            return;
        }

        if (mThemeOverlay.getVisibility() == View.VISIBLE) {
            if (mThemeFocusIndex == 0) {
                showNowPlaying();
            } else {
                activateSettingsRow(mThemeFocusIndex - 1);
            }
            return;
        }

        if (mLibraryOverlay.getVisibility() == View.VISIBLE) {
            int listStart = getLibraryListStart();
            if (mLibFocusIndex == 0) {
                showNowPlaying();
            } else if (mLibFocusIndex == 1) {
                mBtnLibRescan.performClick();
            } else if (mLibFocusIndex == 2) {
                setLibraryMode(MODE_TRACKS);
            } else if (mLibFocusIndex == 3) {
                setLibraryMode(MODE_ALBUMS);
            } else if (mLibFocusIndex == 4) {
                setLibraryMode(MODE_ARTISTS);
            } else if (mLibFocusIndex == 5) {
                setLibraryMode(MODE_PLAYLISTS);
            } else if (isLibraryDrillMode() && mLibFocusIndex == 6) {
                if (mLibraryMode == MODE_ALBUM_TRACKS) setLibraryMode(MODE_ALBUMS);
                else if (mLibraryMode == MODE_ARTIST_TRACKS) setLibraryMode(MODE_ARTISTS);
                else if (mLibraryMode == MODE_PLAYLIST_TRACKS) setLibraryMode(MODE_PLAYLISTS);
            } else if (mLibraryMode == MODE_PLAYLISTS && mLibFocusIndex == 6) {
                mBtnPlaylistNew.performClick();
            } else if (mLibraryMode == MODE_PLAYLISTS && mLibFocusIndex == 7) {
                mBtnPlaylistImport.performClick();
            } else {
                activateLibraryRow(mLibFocusIndex - listStart);
            }
            return;
        }

        if (mAppsOverlay.getVisibility() == View.VISIBLE) {
            if (mAppsFocusIndex == 0) {
                showNowPlaying();
            } else if (mAppsFocusIndex == 1) {
                openThemePicker();
            } else {
                int row = mAppsFocusIndex - 2;
                if (row >= 0 && row < mAppEntries.size()) {
                    launchAppEntry(mAppEntries.get(row));
                }
            }
            return;
        }

        openHwMenu();
    }

    private void handleHardwareScroll(int dir, long now) {
        if (isToneOpen()) {
            if (mToneAdjustingBand && mToneFocusIndex >= 0 && mToneFocusIndex <= 2) {
                adjustToneBand(mToneFocusIndex, -dir);
            } else {
                mToneFocusIndex = HardwareWheelController.stepIndex(mToneFocusIndex, dir, 1, 0, 5);
                updateToneFocus();
            }
            return;
        }

        if (isTrackMenuOpen()) {
            int total = (mBtnTrackMenuRemovePlaylist.getVisibility() == View.VISIBLE) ? 3 : 2;
            mTrackMenuFocusIndex = HardwareWheelController.stepIndex(mTrackMenuFocusIndex, dir, 1, 0, total);
            updateTrackMenuFocus();
            return;
        }

        if (isPlaylistPickerOpen()) {
            int total = getPlaylistPickerTotalItems();
            mPlaylistPickerFocusIndex = HardwareWheelController.stepIndex(mPlaylistPickerFocusIndex, dir, 1, 0, total);
            updatePlaylistPickerFocus(true);
            return;
        }

        if (isPlaylistMenuOpen()) {
            mPlaylistMenuFocusIndex = HardwareWheelController.stepIndex(mPlaylistMenuFocusIndex, dir, 1, 0, 3);
            updatePlaylistMenuFocus();
            return;
        }

        if (isHwMenuOpen()) {
            mHwMenuFocusIndex = HardwareWheelController.stepIndex(mHwMenuFocusIndex, dir, 1, 0, 3);
            updateHwMenuFocus();
            return;
        }

        if (mThemeOverlay.getVisibility() == View.VISIBLE) {
            mThemeFocusIndex = stepSettingsFocus(mThemeFocusIndex, dir);
            updateThemeHardwareFocus(true);
            return;
        }

        if (mLibraryOverlay.getVisibility() == View.VISIBLE) {
            int listStart = getLibraryListStart();
            int listCount = mLibraryAdapter.getCount();
            int total = listStart + listCount;
            boolean allowAccel = (mLibFocusIndex >= listStart)
                    && (mLibraryMode == MODE_TRACKS
                    || mLibraryMode == MODE_ALBUMS
                    || mLibraryMode == MODE_ALBUM_TRACKS
                    || mLibraryMode == MODE_ARTISTS
                    || mLibraryMode == MODE_ARTIST_TRACKS
                    || mLibraryMode == MODE_PLAYLISTS
                    || mLibraryMode == MODE_PLAYLIST_TRACKS);
            int step = mWheelController.computeScrollStep(dir, now, allowAccel, listCount);
            mLibFocusIndex = HardwareWheelController.stepIndex(mLibFocusIndex, dir, step, listStart, total);
            boolean fast = step >= 3;
            updateLibraryHardwareFocus(false);
            if (mLibFocusIndex >= listStart && mLibraryAdapter.getCount() > 0) {
                int row = Math.min(mLibraryAdapter.getCount() - 1, mLibFocusIndex - listStart);
                scrollListToFocusedRow(mListLibrary, row, fast);
                if (fast && (mLibraryMode == MODE_TRACKS || mLibraryMode == MODE_ALBUMS
                        || mLibraryMode == MODE_ARTISTS || mLibraryMode == MODE_PLAYLISTS)) {
                    String label;
                    if (mLibraryMode == MODE_TRACKS) label = mAllTracks.get(row).title;
                    else if (mLibraryMode == MODE_ALBUMS) label = mAllAlbums.get(row).name;
                    else if (mLibraryMode == MODE_ARTISTS) label = mAllArtists.get(row).name;
                    else label = mPlaylists.get(row).name;
                    showFastScrollLetter(label);
                }
            }
            return;
        }

        if (mAppsOverlay.getVisibility() == View.VISIBLE) {
            mAppsFocusTouched = true;
            int total = 2 + mAppEntries.size();
            mAppsFocusIndex = HardwareWheelController.stepIndex(mAppsFocusIndex, dir, 1, 2, total);
            updateAppsHardwareFocus(true);
        }
    }

    private void registerBackInvokedCallbackIfSupported() {
        if (Build.VERSION.SDK_INT >= 33 && mOnBackInvokedCallback == null) {
            android.window.OnBackInvokedCallback cb = new android.window.OnBackInvokedCallback() {
                @Override
                public void onBackInvoked() {
                    handleBackNavigation();
                }
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            mOnBackInvokedCallback = cb;
        }
    }

    private void unregisterBackInvokedCallbackIfSupported() {
        if (Build.VERSION.SDK_INT >= 33 && mOnBackInvokedCallback != null) {
            try {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                        (android.window.OnBackInvokedCallback) mOnBackInvokedCallback);
            } catch (Throwable ignored) {}
            mOnBackInvokedCallback = null;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        handleBackNavigation();
    }

    private void handleBackNavigation() {
        if (isToneOpen()) {
            closeToneDialog();
            return;
        }
        if (mPlaylistNameOverlay != null && mPlaylistNameOverlay.getVisibility() == View.VISIBLE) {
            closePlaylistNameDialog(true);
            return;
        }
        if (mPlaylistPickerOverlay != null && mPlaylistPickerOverlay.getVisibility() == View.VISIBLE) {
            closePlaylistPicker(true);
            return;
        }
        if (mTrackMenuOverlay != null && mTrackMenuOverlay.getVisibility() == View.VISIBLE) {
            closeTrackMenu(true);
            return;
        }
        if (mPlaylistMenuOverlay != null && mPlaylistMenuOverlay.getVisibility() == View.VISIBLE) {
            closePlaylistMenu(true);
            return;
        }
        if (isHwMenuOpen()) {
            closeHwMenu();
            return;
        }
        if (mThemeOverlay.getVisibility() == View.VISIBLE) {
            showNowPlaying();
            return;
        }
        if (mLibraryOverlay.getVisibility() == View.VISIBLE) {
            if (mLibraryMode == MODE_ALBUM_TRACKS) {
                setLibraryMode(MODE_ALBUMS);
            } else if (mLibraryMode == MODE_ARTIST_TRACKS) {
                setLibraryMode(MODE_ARTISTS);
            } else if (mLibraryMode == MODE_PLAYLIST_TRACKS) {
                setLibraryMode(MODE_PLAYLISTS);
            } else {
                showNowPlaying();
            }
            return;
        }
        if (mAppsOverlay.getVisibility() == View.VISIBLE) {
            showNowPlaying();
            return;
        }
        /* Intentionally keep Home launcher on Now Playing when Back is pressed */
    }

    private void switchToLocalFromLibrary(List<Track> queue, int startIndex) {
        if (mExternalBridge != null) {
            mExternalBridge.stopExternalPlayback();
        }
        mShowingExternal = false;
        mSuppressExternalUntilMs = SystemClock.uptimeMillis() + 1800L;
        mLoadedArtKey = null;
        mUiHandler.removeCallbacks(mExternalProgressTick);
        mService.setQueueAndPlay(queue, startIndex);
        showNowPlaying();
    }

    @Override
    public void onExternalMediaChanged(final ExternalMediaState state) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mUiHandler.post(new Runnable() {
                @Override
                public void run() {
                    onExternalMediaChanged(state);
                }
            });
            return;
        }
        mExternalState = state;
        boolean shouldShow = ExternalMediaBridge.shouldDisplayExternal(
                state, mLastLocalPlaying, mShowingExternal,
                SystemClock.uptimeMillis(), mSuppressExternalUntilMs);
        if (shouldShow) {
            boolean switched = !mShowingExternal;
            mShowingExternal = true;
            if (switched) {
                mLoadedArtKey = null;
            }
            renderExternalNowPlaying(state);
        } else {
            mUiHandler.removeCallbacks(mExternalProgressTick);
            if (mShowingExternal) {
                mShowingExternal = false;
                mLoadedArtKey = null;
                mActiveTrackPath = null;
                renderLocalNowPlaying(mLastLocalTrack, mLastLocalPlaying, mLastLocalPosMs, mLastLocalDurMs);
            }
        }
    }

    @Override
    public void onPlaybackStateChanged(final Track track, final boolean isPlaying, final int posMs, final int durMs) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mUiHandler.post(new Runnable() {
                @Override
                public void run() {
                    onPlaybackStateChanged(track, isPlaying, posMs, durMs);
                }
            });
            return;
        }

        mLastLocalTrack = track;
        mLastLocalPlaying = isPlaying;
        mLastLocalPosMs = posMs;
        mLastLocalDurMs = durMs;

        if (isPlaying) {
            mShowingExternal = false;
            mUiHandler.removeCallbacks(mExternalProgressTick);
        } else if (ExternalMediaBridge.shouldDisplayExternal(
                mExternalState, false, mShowingExternal,
                SystemClock.uptimeMillis(), mSuppressExternalUntilMs)) {
            if (!mShowingExternal) {
                mShowingExternal = true;
                mLoadedArtKey = null;
                renderExternalNowPlaying(mExternalState);
            }
            return;
        } else if (mShowingExternal) {
            return;
        }

        renderLocalNowPlaying(track, isPlaying, posMs, durMs);
    }

    @Override
    public void onPlaybackError(final String message) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mUiHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && !isDestroyed()) {
                        showBottomNotice(message);
                    }
                }
            });
            return;
        }
        if (!isFinishing() && !isDestroyed()) {
            showBottomNotice(message);
        }
    }

    private void renderLocalNowPlaying(Track track, boolean isPlaying, int posMs, int durMs) {
        mBtnPlayPause.setPlaying(isPlaying);
        mBtnShuffle.setAlpha(1.0f);
        if (mService != null) {
            mBtnShuffle.setShuffleEnabled(mService.isShuffleEnabled());
        }

        if (track == null) {
            mActiveTrackPath = null;
            mActiveOutputLabel = "";
            mTxtTitle.setText("No Track Loaded");
            mTxtSubtitle.setText("Tap top-left for Library");
            mTxtFormat.setText("");
            mSeekBar.setMax(100);
            mSeekBar.setProgress(0);
            mTxtElapsed.setText("00:00");
            mTxtTotal.setText("00:00");
            mImgArt.setImageDrawable(null);
            mArtFallback.setVisibility(View.VISIBLE);
            return;
        }

        String outputLabel = mService != null ? mService.getOutputModeLabel() : "";
        boolean trackChanged = !track.path.equals(mActiveTrackPath) || mLoadedArtKey == null;
        boolean modeChanged = !outputLabel.equals(mActiveOutputLabel);
        if (trackChanged) {
            mActiveTrackPath = track.path;
            mTxtTitle.setText(track.title);
            mTxtTitle.setSelected(true);
            String sub = track.getSubtitle();
            mTxtSubtitle.setText(sub.length() > 0 ? sub : "Unknown");
            loadCoverArtAsync(track);
            if (mLibraryOverlay.getVisibility() == View.VISIBLE) {
                mLibraryAdapter.notifyDataSetChanged();
            }
        }
        if (trackChanged || modeChanged) {
            mActiveOutputLabel = outputLabel;
            String fmtText = track.getFormatLabel();
            if (outputLabel.length() > 0) {
                fmtText = fmtText + " \u00B7 " + outputLabel;
            }
            mTxtFormat.setText(fmtText);
        }

        int effectiveDur = durMs > 0 ? durMs : track.durationMs;
        if (effectiveDur > 0) {
            mSeekBar.setMax(effectiveDur);
            if (!mUserSeeking) {
                mSeekBar.setProgress(Math.min(posMs, effectiveDur));
                mTxtElapsed.setText(Track.formatTime(posMs));
            }
            mTxtTotal.setText(Track.formatTime(effectiveDur));
        } else {
            mSeekBar.setMax(100);
            mSeekBar.setProgress(0);
            mTxtElapsed.setText("00:00");
            mTxtTotal.setText("00:00");
        }
    }

    private void renderExternalNowPlaying(ExternalMediaState ext) {
        if (ext == null) return;
        mActiveTrackPath = null;
        mActiveOutputLabel = "";

        mBtnPlayPause.setPlaying(ext.isPlaying);
        mBtnShuffle.setAlpha(0.35f);

        String title = !ext.title.isEmpty() ? ext.title : ext.appLabel;
        if (!TextUtils.equals(mTxtTitle.getText(), title)) {
            mTxtTitle.setText(title);
            mTxtTitle.setSelected(true);
        }
        String sub = ExternalMediaState.formatSubtitle(ext.artist, ext.album);
        mTxtSubtitle.setText(!sub.isEmpty() ? sub : ext.appLabel);
        mTxtFormat.setText(ExternalMediaState.formatSourceBadge(ext.appLabel, ext.packageName));

        if (ext.durationMs > 0) {
            int dur = (int) Math.min(Integer.MAX_VALUE, ext.durationMs);
            int pos = ExternalMediaState.computeInterpolatedPositionMs(
                    ext.basePositionMs, ext.updateTimeMs, ext.playbackSpeed,
                    ext.isPlaying, SystemClock.elapsedRealtime(), ext.durationMs);
            mSeekBar.setMax(dur);
            if (!mUserSeeking) {
                mSeekBar.setProgress(Math.min(pos, dur));
                mTxtElapsed.setText(Track.formatTime(pos));
            }
            mTxtTotal.setText(Track.formatTime(dur));
        } else {
            mSeekBar.setMax(100);
            mSeekBar.setProgress(0);
            mTxtElapsed.setText("00:00");
            mTxtTotal.setText("00:00");
        }

        mUiHandler.removeCallbacks(mExternalProgressTick);
        if (ext.isPlaying && ext.durationMs > 0) {
            mUiHandler.postDelayed(mExternalProgressTick, 400);
        }

        loadExternalCoverArt(ext);
    }

    private void loadExternalCoverArt(final ExternalMediaState ext) {
        final String key = ext.artCacheKey;
        if (key.equals(mLoadedArtKey)) return;
        mLoadedArtKey = key;

        if (ext.artwork != null && !ext.artwork.isRecycled()) {
            mImgArt.setImageBitmap(ext.artwork);
            mArtFallback.setVisibility(View.GONE);
            return;
        }

        if (ext.artUri.isEmpty()) {
            mImgArt.setImageDrawable(null);
            mArtFallback.setVisibility(View.VISIBLE);
            return;
        }

        Bitmap cached = mThumbCache.get(key + "@ext");
        if (cached != null && !cached.isRecycled()) {
            mImgArt.setImageBitmap(cached);
            mArtFallback.setVisibility(View.GONE);
            return;
        }

        mImgArt.setImageDrawable(null);
        mArtFallback.setVisibility(View.VISIBLE);

        if (mFastIoPool.isShutdown()) return;
        final int targetPx = Math.max(mCurrentArtSizePx,
                Math.max(dp(232), getResources().getDimensionPixelSize(R.dimen.art_size)));
        final String uriStr = ext.artUri;
        mFastIoPool.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = decodeExternalArtUri(uriStr, targetPx);
                if (bmp != null) {
                    mThumbCache.put(key + "@ext", bmp);
                }
                mUiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (mShowingExternal && key.equals(mLoadedArtKey) && bmp != null) {
                            mImgArt.setImageBitmap(bmp);
                            mArtFallback.setVisibility(View.GONE);
                        }
                    }
                });
            }
        });
    }

    private Bitmap decodeExternalArtUri(String uriStr, int targetPx) {
        try {
            Uri uri = Uri.parse(uriStr);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is1 = getContentResolver().openInputStream(uri)) {
                if (is1 == null) return null;
                BitmapFactory.decodeStream(is1, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            int target = Math.max(128, targetPx);
            while ((maxDim / sample) >= target * 2) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream is2 = getContentResolver().openInputStream(uri)) {
                if (is2 == null) return null;
                return BitmapFactory.decodeStream(is2, null, opts);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void loadCoverArtAsync(final Track track) {
        final String key = track.artLength > 0
                ? (track.path + "#" + track.artOffset)
                : (track.folderArtPath != null ? track.folderArtPath : track.path);
        if (key.equals(mLoadedArtKey)) return;
        mLoadedArtKey = key;

        Bitmap cached = mThumbCache.get(key + "@lg");
        if (cached != null) {
            mImgArt.setImageBitmap(cached);
            mArtFallback.setVisibility(View.GONE);
            return;
        }

        mImgArt.setImageDrawable(null);
        mArtFallback.setVisibility(View.VISIBLE);

        if (mFastIoPool.isShutdown()) return;
        final int targetPx = Math.max(mCurrentArtSizePx,
                Math.max(dp(232), getResources().getDimensionPixelSize(R.dimen.art_size)));
        mFastIoPool.execute(new Runnable() {
            @Override
            public void run() {
                if (!key.equals(mLoadedArtKey)) return;
                final Bitmap bmp = MusicLibrary.loadArtBitmap(
                        track.path, track.artOffset, track.artLength, track.folderArtPath, targetPx);
                if (bmp != null) {
                    mThumbCache.put(key + "@lg", bmp);
                }
                mUiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (key.equals(mLoadedArtKey) && bmp != null) {
                            mImgArt.setImageBitmap(bmp);
                            mArtFallback.setVisibility(View.GONE);
                        }
                    }
                });
            }
        });
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void loadSmallThumbAsync(
            final ImageView icon,
            final String trackPath,
            final long artOffset,
            final int artLength,
            final String folderArtPath) {
        if (artLength <= 0 && folderArtPath == null) {
            icon.setTag(null);
            icon.setImageDrawable(null);
            return;
        }
        final String key = (artLength > 0 ? trackPath : folderArtPath) + "@sm";
        Bitmap cached = mThumbCache.get(key);
        icon.setTag(key);
        if (cached != null) {
            icon.setImageBitmap(cached);
        } else {
            icon.setImageDrawable(null);
            if (mFastIoPool.isShutdown()) return;
            final int px = dp(42);
            mFastIoPool.execute(new Runnable() {
                @Override
                public void run() {
                    if (!key.equals(icon.getTag())) return;
                    final Bitmap bmp = MusicLibrary.loadArtBitmap(
                            trackPath, artOffset, artLength, folderArtPath, px);
                    if (bmp != null) {
                        mThumbCache.put(key, bmp);
                        mUiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                if (key.equals(icon.getTag())) {
                                    icon.setImageBitmap(bmp);
                                }
                            }
                        });
                    }
                }
            });
        }
    }

    private final class LibraryAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            if (mLibraryMode == MODE_TRACKS) return mAllTracks.size();
            if (mLibraryMode == MODE_ALBUMS) return mAllAlbums.size();
            if (mLibraryMode == MODE_ALBUM_TRACKS && mSelectedAlbum != null) return mSelectedAlbum.tracks.size();
            if (mLibraryMode == MODE_ARTISTS) return mAllArtists.size();
            if (mLibraryMode == MODE_ARTIST_TRACKS && mSelectedArtist != null) return mSelectedArtist.tracks.size();
            if (mLibraryMode == MODE_PLAYLISTS) return mPlaylists.size();
            if (mLibraryMode == MODE_PLAYLIST_TRACKS) return mSelectedPlaylistTracks.size();
            return 0;
        }

        @Override
        public Object getItem(int position) {
            if (mLibraryMode == MODE_TRACKS) return mAllTracks.get(position);
            if (mLibraryMode == MODE_ALBUMS) return mAllAlbums.get(position);
            if (mLibraryMode == MODE_ALBUM_TRACKS) return mSelectedAlbum.tracks.get(position);
            if (mLibraryMode == MODE_ARTISTS) return mAllArtists.get(position);
            if (mLibraryMode == MODE_ARTIST_TRACKS) return mSelectedArtist.tracks.get(position);
            if (mLibraryMode == MODE_PLAYLISTS) return mPlaylists.get(position);
            return mSelectedPlaylistTracks.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            ImageView icon;
            TextView title;
            TextView sub;

            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(8), dp(12), dp(8));

                icon = new ImageView(MainActivity.this);
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(42), dp(42));
                ip.rightMargin = dp(10);
                icon.setLayoutParams(ip);
                icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                row.addView(icon);

                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                title = new TextView(MainActivity.this);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                col.addView(title);

                sub = new TextView(MainActivity.this);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                col.addView(sub);

                row.addView(col);
                row.setTag(new View[]{icon, title, sub});
            } else {
                row = (LinearLayout) convertView;
                View[] refs = (View[]) row.getTag();
                icon = (ImageView) refs[0];
                title = (TextView) refs[1];
                sub = (TextView) refs[2];
            }

            icon.setBackgroundColor(mTheme.thumbPlaceholder);
            sub.setTextColor(mTheme.rowSubText);
            boolean focused = mHardwareControlsEnabled
                    && mLibraryOverlay.getVisibility() == View.VISIBLE
                    && (position == (mLibFocusIndex - getLibraryListStart()));

            if (mLibraryMode == MODE_ALBUMS) {
                Track.Album album = mAllAlbums.get(position);
                row.setBackground(focused ? makeFocusHighlightDrawable(mTheme, 4, 0) : null);
                icon.setVisibility(View.VISIBLE);
                title.setText(album.name);
                title.setTextColor(0xFFFFFFFF);
                title.setTypeface(null, Typeface.NORMAL);
                int cnt = album.tracks.size();
                String aSub = (album.artist != null && album.artist.length() > 0)
                        ? (album.artist + " \u00B7 " + cnt + (cnt == 1 ? " track" : " tracks"))
                        : (cnt + (cnt == 1 ? " track" : " tracks"));
                sub.setText(aSub);
                loadSmallThumbAsync(icon, album.coverTrackPath, album.artOffset, album.artLength, album.folderArtPath);
            } else if (mLibraryMode == MODE_ARTISTS) {
                Track.Artist artist = mAllArtists.get(position);
                row.setBackground(focused ? makeFocusHighlightDrawable(mTheme, 4, 0) : null);
                icon.setVisibility(View.VISIBLE);
                title.setText(artist.name);
                title.setTextColor(0xFFFFFFFF);
                title.setTypeface(null, Typeface.NORMAL);
                int trkCnt = artist.tracks.size();
                int albCnt = artist.albumCount;
                String albLabel = albCnt + (albCnt == 1 ? " album" : " albums");
                String trkLabel = trkCnt + (trkCnt == 1 ? " track" : " tracks");
                sub.setText(albLabel + " \u00B7 " + trkLabel);
                loadSmallThumbAsync(icon, artist.coverTrackPath, artist.artOffset, artist.artLength, artist.folderArtPath);
            } else if (mLibraryMode == MODE_PLAYLISTS) {
                Playlist pl = mPlaylists.get(position);
                row.setBackground(focused ? makeFocusHighlightDrawable(mTheme, 4, 0) : null);
                icon.setVisibility(View.VISIBLE);
                title.setText(pl.name);
                title.setTextColor(0xFFFFFFFF);
                title.setTypeface(null, Typeface.NORMAL);
                PlaylistSummary summary = mPlaylistSummaries.get(pl.id);
                int cnt = summary != null ? summary.count : 0;
                sub.setText(cnt + (cnt == 1 ? " track" : " tracks"));
                Track artTrack = summary != null ? summary.coverTrack : null;
                if (artTrack != null) {
                    loadSmallThumbAsync(icon, artTrack.path, artTrack.artOffset, artTrack.artLength, artTrack.folderArtPath);
                } else {
                    icon.setTag(null);
                    icon.setImageDrawable(null);
                }
            } else {
                Track t = getTrackAtLibraryPosition(position);
                icon.setVisibility(View.GONE);
                if (t == null) {
                    row.setBackgroundColor(0x00000000);
                    title.setText("");
                    sub.setText("");
                    return row;
                }
                boolean active = t.path != null && t.path.equals(mActiveTrackPath);
                if (focused) {
                    row.setBackground(makeFocusHighlightDrawable(
                            mTheme, 4, active ? mTheme.activeRowBg : 0));
                } else {
                    row.setBackgroundColor(active ? mTheme.activeRowBg : 0x00000000);
                }
                String numPrefix = (mLibraryMode == MODE_ALBUM_TRACKS && t.trackNumber > 0)
                        ? (t.trackNumber + ". ")
                        : "";
                String activePrefix = active ? "\u25B6 " : "";
                title.setText(activePrefix + numPrefix + t.title);
                title.setTextColor(active ? mTheme.activeTrackText : mTheme.inactiveTrackText);
                title.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);

                String dur = Track.formatTime(t.durationMs);
                String info = t.getFormatLabel();
                if (mLibraryMode == MODE_PLAYLIST_TRACKS) {
                    String meta = t.getSubtitle();
                    sub.setText((meta.length() > 0 ? meta + " \u00B7 " : "") + dur + " \u00B7 " + info);
                } else if ((mLibraryMode == MODE_TRACKS || mLibraryMode == MODE_ARTIST_TRACKS)
                        && t.album != null && t.album.length() > 0) {
                    sub.setText(t.album + " \u00B7 " + dur + " \u00B7 " + info);
                } else {
                    sub.setText(dur + " \u00B7 " + info);
                }
            }
            return row;
        }
    }

    private final class PlaylistPickerAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mPickerShowingImportFiles ? mFallbackImportFiles.size() : mPlaylists.size();
        }

        @Override
        public Object getItem(int position) {
            return mPickerShowingImportFiles ? mFallbackImportFiles.get(position) : mPlaylists.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            TextView title;
            TextView sub;
            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));

                title = new TextView(MainActivity.this);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setTextColor(0xFFFFFFFF);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                row.addView(title);

                sub = new TextView(MainActivity.this);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                row.addView(sub);

                row.setTag(new View[]{title, sub});
            } else {
                row = (LinearLayout) convertView;
                View[] refs = (View[]) row.getTag();
                title = (TextView) refs[0];
                sub = (TextView) refs[1];
            }
            boolean focused = mHardwareControlsEnabled
                    && isPlaylistPickerOpen()
                    && (position == mPlaylistPickerFocusIndex);
            if (focused) {
                row.setBackground(makeFocusHighlightDrawable(mTheme, 4, 0));
            } else {
                row.setBackgroundColor(0x00000000);
            }
            sub.setTextColor(mTheme.rowSubText);
            if (mPickerShowingImportFiles) {
                File f = mFallbackImportFiles.get(position);
                title.setText(f.getName());
                File p = f.getParentFile();
                sub.setText(p != null ? p.getAbsolutePath() : "");
            } else {
                Playlist pl = mPlaylists.get(position);
                title.setText(pl.name);
                PlaylistSummary summary = mPlaylistSummaries.get(pl.id);
                int cnt = summary != null ? summary.count : 0;
                sub.setText(cnt + (cnt == 1 ? " track" : " tracks"));
            }
            return row;
        }
    }

    private final class AppsAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mAppEntries.size();
        }

        @Override
        public Object getItem(int position) {
            return mAppEntries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            ImageView icon;
            TextView label;

            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(9), dp(12), dp(9));

                icon = new ImageView(MainActivity.this);
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(34), dp(34));
                ip.rightMargin = dp(12);
                icon.setLayoutParams(ip);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                row.addView(icon);

                label = new TextView(MainActivity.this);
                label.setSingleLine(true);
                label.setEllipsize(TextUtils.TruncateAt.END);
                label.setTextColor(0xFFFFFFFF);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                row.addView(label);

                row.setTag(new View[]{icon, label});
            } else {
                row = (LinearLayout) convertView;
                View[] refs = (View[]) row.getTag();
                icon = (ImageView) refs[0];
                label = (TextView) refs[1];
            }

            AppEntry e = mAppEntries.get(position);
            icon.setImageDrawable(e.icon);
            label.setText(e.label);
            boolean focused = mHardwareControlsEnabled
                    && mAppsOverlay.getVisibility() == View.VISIBLE
                    && (position == (mAppsFocusIndex - 2));
            if (focused) {
                row.setBackground(makeFocusHighlightDrawable(mTheme, 4, 0));
            } else {
                row.setBackgroundColor(0x00000000);
            }
            return row;
        }
    }

    private final class SettingsAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mSettingsRows.size();
        }

        @Override
        public Object getItem(int position) {
            return mSettingsRows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(int position) {
            return mSettingsRows.get(position).type != SettingsRow.TYPE_HEADER;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return mSettingsRows.get(position).type == SettingsRow.TYPE_HEADER ? 0 : 1;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            SettingsRow item = mSettingsRows.get(position);
            if (item.type == SettingsRow.TYPE_HEADER) {
                TextView header;
                if (convertView instanceof TextView) {
                    header = (TextView) convertView;
                } else {
                    header = new TextView(MainActivity.this);
                    header.setPadding(dp(14), dp(12), dp(14), dp(5));
                    header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    header.setTypeface(null, Typeface.BOLD);
                }
                header.setText(item.label);
                header.setTextColor(mTheme.rowSubText);
                header.setBackgroundColor(0x00000000);
                return header;
            }

            LinearLayout row;
            View swatch;
            TextView label;
            TextView badge;

            if (convertView instanceof LinearLayout && convertView.getTag() instanceof View[]) {
                row = (LinearLayout) convertView;
                View[] refs = (View[]) row.getTag();
                swatch = refs[0];
                label = (TextView) refs[1];
                badge = (TextView) refs[2];
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));

                swatch = new View(MainActivity.this);
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(24), dp(24));
                sp.rightMargin = dp(12);
                swatch.setLayoutParams(sp);
                row.addView(swatch);

                label = new TextView(MainActivity.this);
                label.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                label.setSingleLine(true);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                row.addView(label);

                badge = new TextView(MainActivity.this);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                badge.setTypeface(null, Typeface.BOLD);
                row.addView(badge);

                row.setTag(new View[]{swatch, label, badge});
            }

            boolean focused = mHardwareControlsEnabled
                    && mThemeOverlay.getVisibility() == View.VISIBLE
                    && (position == (mThemeFocusIndex - 1));

            if (item.type == SettingsRow.TYPE_THEME && item.palette != null) {
                ThemePalette p = item.palette;
                boolean selected = p.id.equals(mTheme.id);
                if (focused) {
                    row.setBackground(makeFocusHighlightDrawable(
                            mTheme, 4, selected ? mTheme.activeRowBg : 0));
                } else {
                    row.setBackgroundColor(selected ? mTheme.activeRowBg : 0x00000000);
                }
                swatch.setVisibility(View.VISIBLE);
                swatch.setBackground(makeCircleDrawable(
                        p.swatchColor,
                        selected ? 0xFFFFFFFF : 0x66FFFFFF,
                        selected ? dp(2) : dp(1)));
                label.setText(p.name);
                label.setTextColor(selected ? 0xFFFFFFFF : mTheme.inactiveTrackText);
                label.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
                badge.setPadding(0, 0, 0, 0);
                badge.setBackground(null);
                badge.setText("\u2713");
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
                badge.setTextColor(p.swatchColor);
                badge.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
            } else if (item.type == SettingsRow.TYPE_TONE) {
                swatch.setVisibility(View.GONE);
                row.setBackground(focused ? makeFocusHighlightDrawable(mTheme, 4, 0) : null);
                label.setText(item.label);
                label.setTextColor(0xFFFFFFFF);
                label.setTypeface(null, Typeface.BOLD);
                boolean flat = (mToneBassDb == 0 && mToneMidDb == 0 && mToneTrebleDb == 0);
                badge.setVisibility(View.VISIBLE);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                badge.setPadding(dp(10), dp(3), dp(10), dp(3));
                badge.setText(formatToneSummary());
                stylePillBadge(badge, !flat);
            } else {
                swatch.setVisibility(View.GONE);
                row.setBackground(focused ? makeFocusHighlightDrawable(mTheme, 4, 0) : null);
                label.setText(item.label);
                label.setTextColor(0xFFFFFFFF);
                label.setTypeface(null, Typeface.BOLD);
                boolean on = isSettingEnabled(item.id);
                badge.setVisibility(View.VISIBLE);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                badge.setPadding(dp(10), dp(3), dp(10), dp(3));
                badge.setText(on ? "ON" : "OFF");
                stylePillBadge(badge, on);
            }
            return row;
        }

        private boolean isSettingEnabled(int id) {
            if (id == SettingsRow.ID_DIRECT_OUTPUT) return mDirectOutputEnabled;
            if (id == SettingsRow.ID_NORMALIZATION) return mNormEnabled;
            if (id == SettingsRow.ID_WAVE_ANIM) return mWaveAnimEnabled;
            if (id == SettingsRow.ID_EXTERNAL_SOURCES) {
                return MediaNotificationListener.isAccessGranted(MainActivity.this);
            }
            if (id == SettingsRow.ID_HARDWARE_CONTROLS) return mHardwareControlsEnabled;
            return false;
        }

        private void stylePillBadge(TextView pillView, boolean enabled) {
            GradientDrawable pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(dp(12));
            if (enabled) {
                pill.setColor(mTheme.shuffleOnTop);
                pill.setStroke(dp(1), mTheme.shuffleOnRim);
                pillView.setTextColor(mTheme.shuffleOnIcon);
            } else {
                pill.setColor(mTheme.shuffleOffTop);
                pill.setStroke(dp(1), mTheme.shuffleOffRim);
                pillView.setTextColor(mTheme.shuffleOffIcon);
            }
            pillView.setBackground(pill);
        }
    }
}
