package com.retrocorner.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * Pill button for Shuffle toggle with live ThemePalette coloring.
 */
public final class ShuffleButtonView extends View {
    private boolean mShuffleEnabled = false;
    private boolean mPressedVisual = false;
    private ThemePalette mPalette = ThemePalette.MONO;

    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mArrowFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final Path mPath1 = new Path();
    private final Path mPath2 = new Path();
    private final Path mHead1 = new Path();
    private final Path mHead2 = new Path();

    public ShuffleButtonView(Context context) {
        super(context);
        init();
    }

    public ShuffleButtonView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setClickable(true);
        mFillPaint.setStyle(Paint.Style.FILL);
        mRimPaint.setStyle(Paint.Style.STROKE);
        mGlowPaint.setStyle(Paint.Style.STROKE);
        mIconPaint.setStyle(Paint.Style.STROKE);
        mIconPaint.setStrokeCap(Paint.Cap.ROUND);
        mIconPaint.setStrokeJoin(Paint.Join.ROUND);
        mArrowFillPaint.setStyle(Paint.Style.FILL);
    }

    public void setShuffleEnabled(boolean enabled) {
        if (mShuffleEnabled != enabled) {
            mShuffleEnabled = enabled;
            updateShaders(getWidth(), getHeight());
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
        float d = getResources().getDisplayMetrics().density;
        mRimPaint.setStrokeWidth(1.4f * d);
        mGlowPaint.setStrokeWidth(3.2f * d);
        mIconPaint.setStrokeWidth(1.9f * d);

        int cTop;
        int cBot;
        if (mPressedVisual || mShuffleEnabled) {
            cTop = mPalette.shuffleOnTop;
            cBot = mPalette.shuffleOnBot;
        } else {
            cTop = mPalette.shuffleOffTop;
            cBot = mPalette.shuffleOffBot;
        }
        mFillPaint.setShader(new LinearGradient(0, 0, 0, h, cTop, cBot, Shader.TileMode.CLAMP));

        if (mPressedVisual || mShuffleEnabled) {
            mRimPaint.setColor(mPalette.shuffleOnRim);
            mGlowPaint.setColor(mPalette.shuffleOnGlow);
            mIconPaint.setColor(mPalette.shuffleOnIcon);
            mArrowFillPaint.setColor(mPalette.shuffleOnIcon);
        } else {
            mRimPaint.setColor(mPalette.shuffleOffRim);
            mGlowPaint.setColor(0x00000000);
            mIconPaint.setColor(mPalette.shuffleOffIcon);
            mArrowFillPaint.setColor(mPalette.shuffleOffIcon);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int w = getWidth();
        int h = getHeight();
        float x = event.getX();
        float y = event.getY();
        boolean inside = x >= 0f && x <= w && y >= 0f && y <= h;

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

        float d = getResources().getDisplayMetrics().density;
        float pad = 2.0f * d;
        float rad = (h - pad * 2f) * 0.5f;

        mRect.set(pad, pad, w - pad, h - pad);
        canvas.drawRoundRect(mRect, rad, rad, mFillPaint);
        if (mShuffleEnabled || mPressedVisual) {
            canvas.drawRoundRect(mRect, rad, rad, mGlowPaint);
        }
        canvas.drawRoundRect(mRect, rad, rad, mRimPaint);

        /* Draw crisp crossed shuffle arrows */
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float left = cx - 9.5f * d;
        float right = cx + 7.5f * d;
        float topY = cy - 4.8f * d;
        float botY = cy + 4.8f * d;
        float midL = cx - 3.2f * d;
        float midR = cx + 3.2f * d;

        mPath1.reset();
        mPath1.moveTo(left, botY);
        mPath1.lineTo(midL, botY);
        mPath1.lineTo(midR, topY);
        mPath1.lineTo(right, topY);
        canvas.drawPath(mPath1, mIconPaint);

        mPath2.reset();
        mPath2.moveTo(left, topY);
        mPath2.lineTo(midL, topY);
        mPath2.lineTo(midR, botY);
        mPath2.lineTo(right, botY);
        canvas.drawPath(mPath2, mIconPaint);

        float aw = 3.8f * d;
        float ah = 3.0f * d;
        mHead1.reset();
        mHead1.moveTo(right + aw, topY);
        mHead1.lineTo(right - 0.5f * d, topY - ah);
        mHead1.lineTo(right - 0.5f * d, topY + ah);
        mHead1.close();
        canvas.drawPath(mHead1, mArrowFillPaint);

        mHead2.reset();
        mHead2.moveTo(right + aw, botY);
        mHead2.lineTo(right - 0.5f * d, botY - ah);
        mHead2.lineTo(right - 0.5f * d, botY + ah);
        mHead2.close();
        canvas.drawPath(mHead2, mArrowFillPaint);
    }
}
