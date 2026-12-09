package com.retrocorner.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * Band-free ordered-dithered gradient backdrop with a subtle looping left-to-right wave fade.
 */
public final class WaveBackgroundView extends View {
    private static final float TWO_PI = (float) (Math.PI * 2.0);
    private static final long FRAME_INTERVAL_MS = 33L;
    private static final int MAX_BACKDROP_DIM = 360;
    private static final int WAVE_STEPS = 44;

    /* Normalized 4x4 Bayer matrix in [-0.5, +0.5) for smooth dark-gradient dithering */
    private static final float[] BAYER_4X4 = {
            (0f / 16f) - 0.5f, (8f / 16f) - 0.5f, (2f / 16f) - 0.5f, (10f / 16f) - 0.5f,
            (12f / 16f) - 0.5f, (4f / 16f) - 0.5f, (14f / 16f) - 0.5f, (6f / 16f) - 0.5f,
            (3f / 16f) - 0.5f, (11f / 16f) - 0.5f, (1f / 16f) - 0.5f, (9f / 16f) - 0.5f,
            (15f / 16f) - 0.5f, (7f / 16f) - 0.5f, (13f / 16f) - 0.5f, (5f / 16f) - 0.5f
    };

    private ThemePalette mPalette = ThemePalette.MONO;
    private boolean mAnimEnabled = true;
    private boolean mAnimActive = false;

    private Bitmap mBackdropBitmap;
    private final Rect mSrcRect = new Rect();
    private final Rect mDstRect = new Rect();

    private final Paint mBitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint mSweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint mRibbonPaint1 = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint mRibbonPaint2 = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint mRibbonPaint3 = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint mCrestPaint1 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mCrestPaint2 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mCrestPaint3 = new Paint(Paint.ANTI_ALIAS_FLAG);

    private LinearGradient mSweepShader;
    private final Matrix mSweepMatrix = new Matrix();

    private final Path mRibbonPath1 = new Path();
    private final Path mRibbonPath2 = new Path();
    private final Path mRibbonPath3 = new Path();
    private final Path mCrestPath1 = new Path();
    private final Path mCrestPath2 = new Path();
    private final Path mCrestPath3 = new Path();

    private long mElapsedMs = 0L;
    private long mLastClockMs = 0L;
    private boolean mTickScheduled = false;

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            mTickScheduled = false;
            if (!shouldAnimate()) return;
            long now = SystemClock.uptimeMillis();
            if (mLastClockMs != 0L) {
                long dt = now - mLastClockMs;
                if (dt > 0L) {
                    mElapsedMs += Math.min(dt, 200L);
                }
            }
            mLastClockMs = now;
            invalidate();
            scheduleNextTick();
        }
    };

    public WaveBackgroundView(Context context) {
        super(context);
        init();
    }

    public WaveBackgroundView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        mRibbonPaint1.setStyle(Paint.Style.FILL);
        mRibbonPaint2.setStyle(Paint.Style.FILL);
        mRibbonPaint3.setStyle(Paint.Style.FILL);
        mCrestPaint1.setStyle(Paint.Style.STROKE);
        mCrestPaint1.setStrokeCap(Paint.Cap.ROUND);
        mCrestPaint2.setStyle(Paint.Style.STROKE);
        mCrestPaint2.setStrokeCap(Paint.Cap.ROUND);
        mCrestPaint3.setStyle(Paint.Style.STROKE);
        mCrestPaint3.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setTheme(ThemePalette palette) {
        if (palette == null) return;
        mPalette = palette;
        rebuildShaders(getWidth(), getHeight());
        rebuildBackdrop(getWidth(), getHeight());
        invalidate();
    }

    public void setAnimationEnabled(boolean enabled) {
        mAnimEnabled = enabled;
        if (!enabled) {
            mElapsedMs = 0L;
            mLastClockMs = 0L;
        }
        updateAnimationState();
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateAnimationState();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimationLoop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateAnimationState();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateAnimationState();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        mDstRect.set(0, 0, w, h);
        rebuildShaders(w, h);
        rebuildBackdrop(w, h);
        updateAnimationState();
    }

    private boolean shouldAnimate() {
        return mAnimEnabled
                && isAttachedToWindow()
                && getWindowVisibility() == View.VISIBLE
                && isShown()
                && getWidth() > 0
                && getHeight() > 0;
    }

    private void updateAnimationState() {
        if (shouldAnimate()) {
            if (!mAnimActive) {
                mAnimActive = true;
                mLastClockMs = SystemClock.uptimeMillis();
                scheduleNextTick();
            }
        } else {
            stopAnimationLoop();
        }
    }

    private void scheduleNextTick() {
        if (!mTickScheduled && mAnimActive) {
            mTickScheduled = true;
            postDelayed(mTick, FRAME_INTERVAL_MS);
        }
    }

    private void stopAnimationLoop() {
        mAnimActive = false;
        mTickScheduled = false;
        removeCallbacks(mTick);
    }

    private static int scaleAlpha(int argb, float factor) {
        int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * factor)));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    private void configureCrestPaint(Paint paint, float widthPx, int crestColor, int w, float edgeInset) {
        paint.setStrokeWidth(widthPx);
        paint.setShader(new LinearGradient(
                0f, 0f, (float) w, 0f,
                new int[]{0x00000000, crestColor, crestColor, 0x00000000},
                new float[]{0.0f, edgeInset, 1.0f - edgeInset, 1.0f},
                Shader.TileMode.CLAMP));
    }

    private void rebuildShaders(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;

        int sweepAlpha = Math.max(0, Math.min(255, Math.round(mPalette.sweepAlpha * 255f)));
        int sweepPeak = (sweepAlpha << 24) | (mPalette.sweepRgb & 0x00FFFFFF);
        int sweepMid = ((sweepAlpha / 2) << 24) | (mPalette.sweepRgb & 0x00FFFFFF);
        int sweepZero = mPalette.sweepRgb & 0x00FFFFFF;

        mSweepShader = new LinearGradient(
                0f, 0f, (float) w, 0f,
                new int[]{sweepZero, sweepMid, sweepPeak, sweepMid, sweepZero},
                new float[]{0.0f, 0.25f, 0.50f, 0.75f, 1.0f},
                Shader.TileMode.REPEAT);
        mSweepPaint.setShader(mSweepShader);

        mRibbonPaint1.setShader(new LinearGradient(
                0f, h * 0.38f, 0f, h * 0.84f,
                mPalette.waveFill2, 0x00000000, Shader.TileMode.CLAMP));

        mRibbonPaint2.setShader(new LinearGradient(
                0f, h * 0.44f, 0f, h * 0.88f,
                mPalette.waveFill1, 0x00000000, Shader.TileMode.CLAMP));

        mRibbonPaint3.setShader(new LinearGradient(
                0f, h * 0.50f, 0f, h * 0.92f,
                scaleAlpha(mPalette.waveFill1, 0.75f), 0x00000000, Shader.TileMode.CLAMP));

        configureCrestPaint(mCrestPaint1, 2.2f * d, mPalette.waveCrest2, w, 0.26f);
        configureCrestPaint(mCrestPaint2, 2.8f * d, mPalette.waveCrest1, w, 0.28f);
        configureCrestPaint(mCrestPaint3, 2.0f * d, mPalette.waveCrest2, w, 0.24f);
    }

    private void rebuildBackdrop(int viewW, int viewH) {
        if (viewW <= 0 || viewH <= 0) return;

        int bw = Math.min(viewW, MAX_BACKDROP_DIM);
        int bh = Math.max(1, Math.round((bw / (float) viewW) * viewH));
        if (bh > MAX_BACKDROP_DIM) {
            bh = MAX_BACKDROP_DIM;
            bw = Math.max(1, Math.round((bh / (float) viewH) * viewW));
        }

        int[] pixels = new int[bw * bh];

        float topR = (mPalette.bgTop >> 16) & 0xFF;
        float topG = (mPalette.bgTop >> 8) & 0xFF;
        float topB = mPalette.bgTop & 0xFF;

        float midR = (mPalette.bgMid >> 16) & 0xFF;
        float midG = (mPalette.bgMid >> 8) & 0xFF;
        float midB = mPalette.bgMid & 0xFF;

        float lowR = (mPalette.bgLow >> 16) & 0xFF;
        float lowG = (mPalette.bgLow >> 8) & 0xFF;
        float lowB = mPalette.bgLow & 0xFF;

        float botR = (mPalette.bgBottom >> 16) & 0xFF;
        float botG = (mPalette.bgBottom >> 8) & 0xFF;
        float botB = mPalette.bgBottom & 0xFF;

        float glowR = (mPalette.ambientGlowRgb >> 16) & 0xFF;
        float glowG = (mPalette.ambientGlowRgb >> 8) & 0xFF;
        float glowB = mPalette.ambientGlowRgb & 0xFF;
        float glowAlpha = mPalette.ambientGlowAlpha;

        float gcx = bw * 0.50f;
        float gcy = bh * 0.36f;
        float gradRadius = Math.max(bw, bh) * 0.68f;
        float invRadius = 1.0f / Math.max(1f, gradRadius);

        for (int y = 0; y < bh; y++) {
            float v = bh > 1 ? (y / (float) (bh - 1)) : 0f;
            float baseR;
            float baseG;
            float baseB;
            if (v < 0.42f) {
                float t = smoothStep(v / 0.42f);
                baseR = lerp(topR, midR, t);
                baseG = lerp(topG, midG, t);
                baseB = lerp(topB, midB, t);
            } else if (v < 0.72f) {
                float t = smoothStep((v - 0.42f) / 0.30f);
                baseR = lerp(midR, lowR, t);
                baseG = lerp(midG, lowG, t);
                baseB = lerp(midB, lowB, t);
            } else {
                float t = smoothStep((v - 0.72f) / 0.28f);
                baseR = lerp(lowR, botR, t);
                baseG = lerp(lowG, botG, t);
                baseB = lerp(lowB, botB, t);
            }

            float dy = y - gcy;
            int rowOff = y * bw;
            int by = (y & 3) << 2;

            for (int x = 0; x < bw; x++) {
                float dx = x - gcx;
                float distNorm = (float) Math.sqrt(dx * dx + dy * dy) * invRadius;
                float ga = 0f;
                if (distNorm < 1f) {
                    float falloff = 1f - smoothStep(distNorm);
                    ga = glowAlpha * falloff;
                }

                float r = baseR * (1f - ga) + glowR * ga;
                float g = baseG * (1f - ga) + glowG * ga;
                float b = baseB * (1f - ga) + glowB * ga;

                /* Ordered 4x4 Bayer dithering eliminates 8-bit dark gradient banding */
                float dither = BAYER_4X4[by + (x & 3)] * 1.5f;
                int ir = clampByte(r + dither);
                int ig = clampByte(g + dither);
                int ib = clampByte(b + dither);
                pixels[rowOff + x] = 0xFF000000 | (ir << 16) | (ig << 8) | ib;
            }
        }

        Bitmap nextBmp = Bitmap.createBitmap(pixels, bw, bh, Bitmap.Config.ARGB_8888);
        Bitmap prevBmp = mBackdropBitmap;
        mBackdropBitmap = nextBmp;
        mSrcRect.set(0, 0, bw, bh);
        if (prevBmp != null && !prevBmp.isRecycled()) {
            prevBmp.recycle();
        }
    }

    private static float smoothStep(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        return 0.5f - 0.5f * (float) Math.cos(t * Math.PI);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static int clampByte(float v) {
        int iv = Math.round(v);
        if (iv < 0) return 0;
        if (iv > 255) return 255;
        return iv;
    }

    private static float phaseAt(long elapsedMs, double periodMs, double offsetRad) {
        double turns = elapsedMs / periodMs;
        double frac = turns - Math.floor(turns);
        return (float) (frac * (Math.PI * 2.0) + offsetRad);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (mBackdropBitmap != null && !mBackdropBitmap.isRecycled()) {
            canvas.drawBitmap(mBackdropBitmap, mSrcRect, mDstRect, mBitmapPaint);
        }

        /* Looping left-to-right horizontal light-fade sweep */
        if (mSweepShader != null) {
            float sweepPhase = phaseAt(mElapsedMs, 14500.0, 0.0);
            float dx = (sweepPhase / TWO_PI) * w;
            mSweepMatrix.setTranslate(dx, 0f);
            mSweepShader.setLocalMatrix(mSweepMatrix);
            canvas.drawRect(0f, 0f, (float) w, (float) h, mSweepPaint);
        }

        /* Three thick layered silk waves drifting separately at independent speeds */
        buildWaveRibbon(
                w, h,
                h * 0.49f, h * 0.055f, h * 0.024f, h * 0.165f,
                phaseAt(mElapsedMs, 16000.0, 0.0),
                phaseAt(mElapsedMs, 9300.0, 0.7),
                0.85f, 1.75f,
                mRibbonPath1, mCrestPath1);
        canvas.drawPath(mRibbonPath1, mRibbonPaint1);
        canvas.drawPath(mCrestPath1, mCrestPaint1);

        buildWaveRibbon(
                w, h,
                h * 0.56f, h * 0.048f, h * 0.022f, h * 0.145f,
                phaseAt(mElapsedMs, 10200.0, 1.8),
                phaseAt(mElapsedMs, 6100.0, 2.4),
                1.05f, 2.05f,
                mRibbonPath2, mCrestPath2);
        canvas.drawPath(mRibbonPath2, mRibbonPaint2);
        canvas.drawPath(mCrestPath2, mCrestPaint2);

        buildWaveRibbon(
                w, h,
                h * 0.63f, h * 0.040f, h * 0.018f, h * 0.125f,
                phaseAt(mElapsedMs, 6800.0, 3.7),
                phaseAt(mElapsedMs, 4200.0, 1.1),
                1.25f, 2.35f,
                mRibbonPath3, mCrestPath3);
        canvas.drawPath(mRibbonPath3, mRibbonPaint3);
        canvas.drawPath(mCrestPath3, mCrestPaint3);
    }

    private static void buildWaveRibbon(
            int w, int h,
            float baseY, float amp1, float amp2, float thickness,
            float phase1, float phase2, float freq1, float freq2,
            Path ribbonOut, Path crestOut) {
        ribbonOut.reset();
        crestOut.reset();

        float step = w / (float) WAVE_STEPS;
        for (int i = 0; i <= WAVE_STEPS; i++) {
            float x = i * step;
            float u = (i / (float) WAVE_STEPS) * TWO_PI;
            float y = baseY
                    + amp1 * (float) Math.sin(u * freq1 - phase1)
                    + amp2 * (float) Math.sin(u * freq2 - phase2);
            if (i == 0) {
                ribbonOut.moveTo(x, y);
                crestOut.moveTo(x, y);
            } else {
                ribbonOut.lineTo(x, y);
                crestOut.lineTo(x, y);
            }
        }

        for (int i = WAVE_STEPS; i >= 0; i--) {
            float x = i * step;
            float u = (i / (float) WAVE_STEPS) * TWO_PI;
            float topY = baseY
                    + amp1 * (float) Math.sin(u * freq1 - phase1)
                    + amp2 * (float) Math.sin(u * freq2 - phase2);
            float thickMod = thickness + (thickness * 0.30f) * (float) Math.cos(u * freq1 - phase1 + 1.1f);
            float botY = Math.min((float) h, topY + thickMod);
            ribbonOut.lineTo(x, botY);
        }
        ribbonOut.close();
    }
}
