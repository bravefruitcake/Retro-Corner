package com.retrocorner.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * Circular Play/Pause center button with live ThemePalette coloring and tap feedback.
 */
public final class PlayPauseButtonView extends View {
    private boolean mPlaying = false;
    private boolean mPressedVisual = false;
    private ThemePalette mPalette = ThemePalette.MONO;

    private final Paint mOuterRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGlossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPlayPath = new Path();

    public PlayPauseButtonView(Context context) {
        super(context);
        init();
    }

    public PlayPauseButtonView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setClickable(true);
        mOuterRingPaint.setStyle(Paint.Style.STROKE);
        mBodyPaint.setStyle(Paint.Style.FILL);
        mGlossPaint.setStyle(Paint.Style.FILL);
        mIconPaint.setStyle(Paint.Style.FILL);
        mIconPaint.setColor(mPalette.playIcon);
    }

    public void setPlaying(boolean playing) {
        if (mPlaying != playing) {
            mPlaying = playing;
            invalidate();
        }
    }

    public void setTheme(ThemePalette palette) {
        if (palette == null) return;
        mPalette = palette;
        updateShaders(getWidth(), getHeight());
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateShaders(w, h);
    }

    private void updateShaders(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float r = Math.min(w, h) * 0.46f;
        float d = getResources().getDisplayMetrics().density;

        mOuterRingPaint.setStrokeWidth(1.8f * d);
        mOuterRingPaint.setColor(mPalette.playRing);

        mBodyPaint.setShader(new RadialGradient(
                cx, cy - r * 0.25f, r * 1.15f,
                mPressedVisual ? mPalette.playPressedTop : mPalette.playBodyTop,
                mPressedVisual ? mPalette.playPressedBot : mPalette.playBodyBot,
                Shader.TileMode.CLAMP));

        mGlossPaint.setShader(new LinearGradient(
                0, cy - r, 0, cy,
                0x38FFFFFF, 0x04FFFFFF, Shader.TileMode.CLAMP));

        mIconPaint.setColor(mPressedVisual ? mPalette.playIconPressed : mPalette.playIcon);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int w = getWidth();
        int h = getHeight();
        float x = event.getX();
        float y = event.getY();
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float r = Math.min(w, h) * 0.52f;
        float dx = x - cx;
        float dy = y - cy;
        boolean inside = (dx * dx + dy * dy) <= (r * r);

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mPressedVisual = true;
            updateShaders(w, h);
            invalidate();
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (mPressedVisual != inside) {
                mPressedVisual = inside;
                updateShaders(w, h);
                invalidate();
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            mPressedVisual = false;
            updateShaders(w, h);
            invalidate();
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float r = Math.min(w, h) * 0.45f;
        float d = getResources().getDisplayMetrics().density;

        canvas.drawCircle(cx, cy, r, mBodyPaint);
        if (!mPressedVisual) {
            canvas.drawCircle(cx, cy - r * 0.34f, r * 0.62f, mGlossPaint);
        }
        canvas.drawCircle(cx, cy, r, mOuterRingPaint);

        if (mPlaying) {
            float barW = 4.2f * d;
            float barH = 16f * d;
            float gap = 3.2f * d;
            canvas.drawRect(cx - gap - barW, cy - barH * 0.5f, cx - gap, cy + barH * 0.5f, mIconPaint);
            canvas.drawRect(cx + gap, cy - barH * 0.5f, cx + gap + barW, cy + barH * 0.5f, mIconPaint);
        } else {
            float s = 9.5f * d;
            float ox = 1.8f * d;
            mPlayPath.reset();
            mPlayPath.moveTo(cx - s * 0.65f + ox, cy - s);
            mPlayPath.lineTo(cx + s * 0.95f + ox, cy);
            mPlayPath.lineTo(cx - s * 0.65f + ox, cy + s);
            mPlayPath.close();
            canvas.drawPath(mPlayPath, mIconPaint);
        }
    }
}
