package com.lemon.yingshi.tv;

import android.animation.*;
import android.graphics.*;
import android.view.*;
import android.view.animation.LinearInterpolator;
import android.widget.*;

/** Silent brand motion composed at the display's resolution, with no decoded video. */
final class StartupIntro extends FrameLayout {
    final MainActivity a;
    final BrandView artwork;
    ValueAnimator timeline;
    boolean closing, released, rendered;
    final Runnable timeout = () -> finish(false);

    static void show(MainActivity a) {
        if (a.reduced
                || !a.prefs.getBoolean(Prefs.STARTUP_ANIMATION, true)
                || a.startupIntro != null) return;
        StartupIntro intro = new StartupIntro(a);
        a.startupIntro = intro;
        ((FrameLayout) a.findViewById(android.R.id.content))
                .addView(intro, new FrameLayout.LayoutParams(-1, -1));
        intro.postDelayed(intro.timeout, 1500);
    }

    StartupIntro(MainActivity a) {
        super(a);
        this.a = a;
        setTag("startup-intro");
        setBackgroundColor(Color.BLACK);
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        artwork = new BrandView(a);
        addView(artwork, new FrameLayout.LayoutParams(-1, -1));
        setOnClickListener(v -> finish(true));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        timeline = ValueAnimator.ofFloat(0, 1);
        timeline.setDuration(950);
        timeline.setInterpolator(new LinearInterpolator());
        timeline.addUpdateListener(
                v -> {
                    artwork.progress = (Float) v.getAnimatedValue();
                    artwork.invalidate();
                });
        timeline.addListener(
                new AnimatorListenerAdapter() {
                    public void onAnimationEnd(Animator animation) {
                        if (!closing) finish(true);
                    }
                });
        timeline.start();
    }

    void release() {
        if (released) return;
        released = true;
        if (timeline != null) {
            timeline.removeAllListeners();
            timeline.removeAllUpdateListeners();
            timeline.cancel();
            timeline = null;
        }
        artwork.releaseBitmaps();
    }

    void finish(boolean fade) {
        if (closing) return;
        closing = true;
        removeCallbacks(timeout);
        release();
        if (fade && isAttachedToWindow() && !a.reduced) {
            animate().alpha(0).setDuration(160).withEndAction(this::remove).start();
        } else remove();
    }

    void remove() {
        animate().cancel();
        release();
        if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
        if (a.startupIntro == this) a.startupIntro = null;
    }

    void cancel() {
        closing = true;
        removeCallbacks(timeout);
        remove();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(timeout);
        animate().cancel();
        release();
        if (a.startupIntro == this) a.startupIntro = null;
        super.onDetachedFromWindow();
    }

    /**
     * Draw the lemon mark in real screen pixels (not a tiny design-space rect upscaled by canvas
     * scale), so 1080p/4K TVs stay sharp instead of looking mosaic/blocky.
     */
    final class BrandView extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Bitmap source;
        final Path logoClip = new Path();
        final RectF logoBounds = new RectF();
        final RectF roundTmp = new RectF();
        final Shader light =
                new LinearGradient(
                        -1,
                        0,
                        1,
                        0,
                        new int[] {0x00ffffff, 0x66ffffff, 0x00ffffff},
                        null,
                        Shader.TileMode.CLAMP);
        final PorterDuffXfermode sweepMode = new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP);
        final Matrix sweep = new Matrix();
        Bitmap displayLogo;
        int displayLogoSize;
        float progress;

        BrandView(MainActivity a) {
            super(a);
            setTag("startup-native-art");
            setFocusable(false);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            paint.setFilterBitmap(true);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inScaled = false;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap decoded = BitmapFactory.decodeResource(getResources(), R.drawable.logo_mark, opts);
            source = decoded != null ? decoded : Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        }

        void releaseBitmaps() {
            if (displayLogo != null && displayLogo != source && !displayLogo.isRecycled()) {
                displayLogo.recycle();
                displayLogo = null;
            }
        }

        float reveal(float start, float duration) {
            float value = Math.max(0, Math.min(1, (progress - start) / duration));
            return 1 - (1 - value) * (1 - value) * (1 - value);
        }

        private void ensureDisplayLogo(int sizePx) {
            sizePx = Math.max(128, Math.min(sizePx, 1024));
            if (displayLogo != null && displayLogoSize == sizePx && !displayLogo.isRecycled()) return;
            releaseBitmaps();
            displayLogoSize = sizePx;
            if (source.getWidth() == sizePx && source.getHeight() == sizePx) {
                displayLogo = source;
            } else {
                displayLogo = Bitmap.createScaledBitmap(source, sizePx, sizePx, true);
            }
        }

        private void drawRoundedLogo(Canvas c, float cx, float cy, float size, float appear) {
            float half = size * 0.5f;
            logoBounds.set(cx - half, cy - half, cx + half, cy + half);
            float radius = size * 0.22f;
            logoClip.reset();
            logoClip.addRoundRect(logoBounds, radius, radius, Path.Direction.CW);
            int layer = c.saveLayer(logoBounds, null);
            c.clipPath(logoClip);
            paint.setAlpha(Math.round(255 * appear));
            c.drawBitmap(displayLogo, null, logoBounds, paint);
            if (progress > .24f && progress < .65f) {
                float span = size;
                sweep.setScale(span * 0.5f, 1f);
                sweep.postTranslate(cx - span + (progress - .24f) / .41f * span * 2f, cy);
                light.setLocalMatrix(sweep);
                paint.setShader(light);
                paint.setXfermode(sweepMode);
                paint.setAlpha(Math.round(130 * appear));
                c.drawRect(logoBounds, paint);
                paint.setXfermode(null);
                paint.setShader(null);
            }
            paint.setAlpha(255);
            c.restoreToCount(layer);
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            rendered = true;
            float appear = reveal(0, .26f);
            float type = reveal(.13f, .22f);
            // Keep logo modest so title/subtitle stay clear below on TV.
            float shortSide = Math.min(w, h);
            float logoSize = shortSide * (a.isTvDevice() ? 0.18f : 0.20f);
            float scale = .94f + .06f * appear;
            float drawSize = logoSize * scale;
            ensureDisplayLogo(Math.round(drawSize * (a.isTvDevice() ? 1.35f : 1.15f)));
            float cx = w * 0.5f;
            float cy = h * 0.5f - shortSide * 0.10f - (1f - appear) * shortSide * 0.012f;
            drawRoundedLogo(c, cx, cy, drawSize, appear);

            paint.setShader(null);
            paint.setXfermode(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            float titleSize = shortSide * (a.isTvDevice() ? 0.042f : 0.048f);
            float subSize = shortSide * 0.018f;
            float textTop = cy + drawSize * 0.5f + shortSide * 0.035f;
            paint.setColor(0xfff5f5f7);
            paint.setAlpha(Math.round(255 * type));
            paint.setTextSize(titleSize);
            c.drawText("柠檬影视TV", cx, textTop + titleSize * 0.85f, paint);
            paint.setColor(0xff9298a1);
            paint.setAlpha(Math.round(255 * type));
            paint.setTextSize(subSize);
            c.drawText("客厅影院", cx, textTop + titleSize * 1.55f, paint);
            paint.setAlpha(255);
        }
    }
}
