package com.lemon.yingshi.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Compact dual-arc spinner for playback loading (replaces the brand ribbon loader on the
 * player card).
 */
final class PlaybackSpinnerView extends View {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private ValueAnimator animation;
    private float angle;
    private boolean reducedMotion;
    private boolean active = true;

    PlaybackSpinnerView(Context context) {
        super(context);
        setTag("playback-spinner");
        setFocusable(false);
        setContentDescription("正在加载");

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(0x40a8b4c8);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(0xff7dd3fc);

        tipPaint.setStyle(Paint.Style.FILL);
        tipPaint.setColor(0xfff0f9ff);
    }

    void setReducedMotion(boolean reduced) {
        this.reducedMotion = reduced;
        syncAnimation();
        invalidate();
    }

    void setActive(boolean value) {
        if (this.active == value) return;
        this.active = value;
        syncAnimation();
        invalidate();
    }

    private void syncAnimation() {
        if (!active || reducedMotion || getWindowVisibility() != VISIBLE || !isAttachedToWindow()) {
            stopAnimation();
            return;
        }
        startAnimation();
    }

    private void startAnimation() {
        if (animation != null) return;
        animation = ValueAnimator.ofFloat(0f, 360f);
        animation.setDuration(900);
        animation.setRepeatCount(ValueAnimator.INFINITE);
        animation.setInterpolator(new LinearInterpolator());
        animation.addUpdateListener(
                v -> {
                    angle = (float) v.getAnimatedValue();
                    invalidate();
                });
        animation.start();
    }

    private void stopAnimation() {
        if (animation == null) return;
        animation.removeAllUpdateListeners();
        animation.cancel();
        animation = null;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncAnimation();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float stroke = Math.max(2.5f, Math.min(w, h) * 0.11f);
        float inset = stroke * 0.55f + 1f;
        oval.set(inset, inset, w - inset, h - inset);

        trackPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeWidth(stroke);

        canvas.drawArc(oval, 0f, 360f, false, trackPaint);

        float sweep = reducedMotion ? 220f : 96f;
        float start = reducedMotion ? -90f : angle - 90f;
        canvas.drawArc(oval, start, sweep, false, arcPaint);

        // Soft leading tip for a more modern feel than a plain ring.
        if (!reducedMotion) {
            float radius = oval.width() * 0.5f;
            float cx = oval.centerX();
            float cy = oval.centerY();
            double rad = Math.toRadians(start + sweep);
            float tipX = cx + (float) Math.cos(rad) * radius;
            float tipY = cy + (float) Math.sin(rad) * radius;
            canvas.drawCircle(tipX, tipY, stroke * 0.55f, tipPaint);
        }
    }
}
