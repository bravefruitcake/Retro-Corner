package com.retrocorner.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * Disc + eighth-note graphic when album art is absent, themed via ThemePalette.
 */
public final class ArtFallbackView extends View {
    private final Paint mRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mNotePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ThemePalette mPalette = ThemePalette.MONO;

    public ArtFallbackView(Context context) {
        super(context);
        init();
    }

    public ArtFallbackView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        mRingPaint.setStyle(Paint.Style.STROKE);
        mNotePaint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setTheme(ThemePalette palette) {
        if (palette == null) return;
        mPalette = palette;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float r = Math.min(w, h) * 0.36f;

        mRingPaint.setStrokeWidth(1.5f * d);
        mRingPaint.setColor(mPalette.fallbackRingOuter);
        canvas.drawCircle(cx, cy, r, mRingPaint);
        mRingPaint.setColor(mPalette.fallbackRingInner);
        canvas.drawCircle(cx, cy, r * 0.65f, mRingPaint);

        /* Crisp centered eighth note */
        mNotePaint.setColor(mPalette.fallbackNote);
        mNotePaint.setStyle(Paint.Style.FILL);
        float nx = cx - 4f * d;
        float ny = cy + 10f * d;
        canvas.drawCircle(nx, ny, 6.2f * d, mNotePaint);

        mNotePaint.setStyle(Paint.Style.STROKE);
        mNotePaint.setStrokeWidth(3.2f * d);
        canvas.drawLine(nx + 4.5f * d, ny, nx + 4.5f * d, cy - 15f * d, mNotePaint);
        canvas.drawLine(nx + 4.5f * d, cy - 15f * d, nx + 15f * d, cy - 9f * d, mNotePaint);
    }
}
