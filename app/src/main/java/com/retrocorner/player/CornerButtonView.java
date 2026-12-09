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
 * Quarter-circle corner button with live ThemePalette coloring and tap inversion.
 */
public final class CornerButtonView extends View {
    public static final int CORNER_TOP_LEFT = 0;
    public static final int CORNER_TOP_RIGHT = 1;
    public static final int CORNER_BOTTOM_LEFT = 2;
    public static final int CORNER_BOTTOM_RIGHT = 3;

    public static final int ICON_LIBRARY = 0;
    public static final int ICON_APPS = 1;
    public static final int ICON_PREV = 2;
    public static final int ICON_NEXT = 3;

    private int mCorner = CORNER_TOP_LEFT;
    private int mIcon = ICON_LIBRARY;
    private ThemePalette mPalette = ThemePalette.MONO;

    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mTriPath = new Path();
    private final RectF mOval = new RectF();
    private boolean mPressedVisual = false;

    public CornerButtonView(Context context) {
        super(context);
        init();
    }

    public CornerButtonView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setClickable(true);
        mFillPaint.setStyle(Paint.Style.FILL);
        mRimPaint.setStyle(Paint.Style.STROKE);
        mGlowPaint.setStyle(Paint.Style.STROKE);
        mIconPaint.setStyle(Paint.Style.FILL);
        mIconPaint.setColor(mPalette.cornerIcon);
        mIconPaint.setStrokeCap(Paint.Cap.ROUND);
        mIconPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void configure(int corner, int icon) {
        mCorner = corner;
        mIcon = icon;
        updateShaders(getWidth(), getHeight());
        invalidate();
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
        mRimPaint.setStrokeWidth(1.6f * d);
        mGlowPaint.setStrokeWidth(4.0f * d);

        int cStart = mPressedVisual ? mPalette.cornerPressedTop : mPalette.cornerFillTop;
        int cEnd = mPressedVisual ? mPalette.cornerPressedBot : mPalette.cornerFillBot;

        float x0 = (mCorner == CORNER_TOP_LEFT || mCorner == CORNER_BOTTOM_LEFT) ? 0f : w;
        float y0 = (mCorner == CORNER_TOP_LEFT || mCorner == CORNER_TOP_RIGHT) ? 0f : h;
        float x1 = w - x0;
        float y1 = h - y0;

        mFillPaint.setShader(new LinearGradient(x0, y0, x1, y1, cStart, cEnd, Shader.TileMode.CLAMP));
        mRimPaint.setColor(mPressedVisual ? mPalette.cornerRimPressed : mPalette.cornerRim);
        mGlowPaint.setColor(mPressedVisual ? mPalette.cornerGlowPressed : mPalette.cornerGlow);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        int w = getWidth();
        int h = getHeight();
        float cx = (mCorner == CORNER_TOP_LEFT || mCorner == CORNER_BOTTOM_LEFT) ? 0f : w;
        float cy = (mCorner == CORNER_TOP_LEFT || mCorner == CORNER_TOP_RIGHT) ? 0f : h;
        float r = Math.min(w, h) * 0.96f;
        float dx = x - cx;
        float dy = y - cy;
        boolean inside = (dx * dx + dy * dy) <= (r * r * 1.06f);

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!inside) return false;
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

        float r = Math.min(w, h) * 0.94f;
        float cx = (mCorner == CORNER_TOP_LEFT || mCorner == CORNER_BOTTOM_LEFT) ? 0f : w;
        float cy = (mCorner == CORNER_TOP_LEFT || mCorner == CORNER_TOP_RIGHT) ? 0f : h;

        float startAngle;
        if (mCorner == CORNER_TOP_LEFT) startAngle = 0f;
        else if (mCorner == CORNER_TOP_RIGHT) startAngle = 90f;
        else if (mCorner == CORNER_BOTTOM_RIGHT) startAngle = 180f;
        else startAngle = 270f;

        mOval.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawArc(mOval, startAngle, 90f, true, mFillPaint);
        canvas.drawArc(mOval, startAngle + 2f, 86f, false, mGlowPaint);
        canvas.drawArc(mOval, startAngle + 1f, 88f, false, mRimPaint);

        /* Place icon inside the quarter-circle centroid (~0.39 of corner radius) */
        float ix = (mCorner == CORNER_TOP_LEFT || mCorner == CORNER_BOTTOM_LEFT) ? r * 0.39f : w - r * 0.39f;
        float iy = (mCorner == CORNER_TOP_LEFT || mCorner == CORNER_TOP_RIGHT) ? r * 0.39f : h - r * 0.39f;
        float d = getResources().getDisplayMetrics().density;

        drawIcon(canvas, ix, iy, d);
    }

    private void drawIcon(Canvas canvas, float cx, float cy, float d) {
        mIconPaint.setStyle(Paint.Style.FILL);
        mIconPaint.setColor(mPressedVisual ? mPalette.cornerIconPressed : mPalette.cornerIcon);

        if (mIcon == ICON_LIBRARY) {
            float s = 9f * d;
            mIconPaint.setStrokeWidth(2.0f * d);
            mIconPaint.setStyle(Paint.Style.STROKE);
            canvas.drawLine(cx - s, cy - 5.5f * d, cx - 1.5f * d, cy - 5.5f * d, mIconPaint);
            canvas.drawLine(cx - s, cy - 0.5f * d, cx - 1.5f * d, cy - 0.5f * d, mIconPaint);
            canvas.drawLine(cx - s, cy + 4.5f * d, cx - 3.5f * d, cy + 4.5f * d, mIconPaint);

            float nx = cx + 3.5f * d;
            float ny = cy + 4.5f * d;
            mIconPaint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(nx, ny, 3.2f * d, mIconPaint);
            mIconPaint.setStyle(Paint.Style.STROKE);
            canvas.drawLine(nx + 2.3f * d, ny, nx + 2.3f * d, cy - 6.5f * d, mIconPaint);
            canvas.drawLine(nx + 2.3f * d, cy - 6.5f * d, nx + 7.2f * d, cy - 4.0f * d, mIconPaint);
        } else if (mIcon == ICON_APPS) {
            float dot = 3.5f * d;
            float step = 5.8f * d;
            for (int r = -1; r <= 1; r++) {
                for (int c = -1; c <= 1; c++) {
                    float left = cx + c * step - dot * 0.5f;
                    float top = cy + r * step - dot * 0.5f;
                    canvas.drawRect(left, top, left + dot, top + dot, mIconPaint);
                }
            }
        } else if (mIcon == ICON_PREV) {
            float s = 6.5f * d;
            canvas.drawRect(cx - s - 2.2f * d, cy - s, cx - s + 0.6f * d, cy + s, mIconPaint);
            mTriPath.reset();
            mTriPath.moveTo(cx - s + 1.5f * d, cy);
            mTriPath.lineTo(cx + s + 1.5f * d, cy - s);
            mTriPath.lineTo(cx + s + 1.5f * d, cy + s);
            mTriPath.close();
            canvas.drawPath(mTriPath, mIconPaint);
        } else if (mIcon == ICON_NEXT) {
            float s = 6.5f * d;
            mTriPath.reset();
            mTriPath.moveTo(cx + s - 1.5f * d, cy);
            mTriPath.lineTo(cx - s - 1.5f * d, cy - s);
            mTriPath.lineTo(cx - s - 1.5f * d, cy + s);
            mTriPath.close();
            canvas.drawPath(mTriPath, mIconPaint);
            canvas.drawRect(cx + s - 0.6f * d, cy - s, cx + s + 2.2f * d, cy + s, mIconPaint);
        }
    }
}
