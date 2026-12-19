// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.lemon.yingshi.tv;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.widget.TextView;

/**
 * Canvas-drawn TV chrome icons. Avoid Unicode/emoji in button labels — many Android TV fonts
 * render them as tofu (□).
 */
final class TvGlyphs {
    private TvGlyphs() {}

    /** Strip leading/trailing decorative glyphs commonly used as fake icons. */
    static String plain(String label) {
        if (label == null) return "";
        String s = label.trim();
        while (!s.isEmpty()) {
            int cp = s.codePointAt(0);
            if (isDecorative(cp) || Character.isWhitespace(cp)) {
                s = s.substring(Character.charCount(cp)).trim();
                continue;
            }
            break;
        }
        while (!s.isEmpty()) {
            int cp = s.codePointBefore(s.length());
            if (isDecorative(cp) || Character.isWhitespace(cp)) {
                s = s.substring(0, s.length() - Character.charCount(cp)).trim();
                continue;
            }
            break;
        }
        return s;
    }

    private static boolean isDecorative(int cp) {
        switch (cp) {
            case 0x25BA: // ►
            case 0x25B6: // ▶
            case 0x25B7: // ▷
            case 0x23F5: // ⏵
            case 0x2630: // ☰
            case 0x2637: // ☷
            case 0x1F50D: // 🔍
            case 0x2665: // ♥
            case 0x2661: // ♡
            case 0x2303: // ⌃
            case 0x2304: // ⌄
            case 0x25BE: // ▾
            case 0x25B4: // ▴
            case 0x21C4: // ⇄
            case 0x00B7: // · (only when alone; keep mid-label ·)
                return true;
            default:
                return false;
        }
    }

    static void attachLeft(TextView view, Drawable icon, int padDp) {
        if (view == null) return;
        if (icon != null) icon.setBounds(0, 0, icon.getIntrinsicWidth(), icon.getIntrinsicHeight());
        view.setCompoundDrawablePadding(view.getContext() instanceof MainActivity
                ? ((MainActivity) view.getContext()).dp(padDp)
                : Math.max(8, padDp * 3));
        view.setCompoundDrawables(icon, null, null, null);
    }

    static void attachRight(TextView view, Drawable icon, int padDp) {
        if (view == null) return;
        if (icon != null) icon.setBounds(0, 0, icon.getIntrinsicWidth(), icon.getIntrinsicHeight());
        view.setCompoundDrawablePadding(view.getContext() instanceof MainActivity
                ? ((MainActivity) view.getContext()).dp(padDp)
                : Math.max(8, padDp * 3));
        view.setCompoundDrawables(null, null, icon, null);
    }

    static void tintCompounds(TextView view, int color) {
        if (view == null) return;
        Drawable[] d = view.getCompoundDrawables();
        if (d == null) return;
        for (Drawable icon : d) {
            if (icon != null) icon.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
        }
    }

    static Drawable play(MainActivity a, int color) {
        return new Glyph(a, color, a.dp(14), a.dp(14)) {
            @Override
            void paintIcon(Canvas c, Rect b, Paint p) {
                p.setStyle(Paint.Style.FILL);
                Path path = new Path();
                float cx = b.exactCenterX(), cy = b.exactCenterY(), r = Math.min(b.width(), b.height()) * 0.42f;
                path.moveTo(cx - r * 0.28f, cy - r * 0.48f);
                path.lineTo(cx + r * 0.52f, cy);
                path.lineTo(cx - r * 0.28f, cy + r * 0.48f);
                path.close();
                c.drawPath(path, p);
            }
        };
    }

    static Drawable lines(MainActivity a, int color) {
        return new Glyph(a, color, a.dp(15), a.dp(13)) {
            @Override
            void paintIcon(Canvas c, Rect b, Paint p) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.5f, a.dp(1.5f)));
                p.setStrokeCap(Paint.Cap.ROUND);
                float l = b.left + b.width() * 0.12f;
                float r = b.left + b.width() * 0.88f;
                float mid = b.exactCenterX();
                float y1 = b.top + b.height() * 0.22f;
                float y2 = b.exactCenterY();
                float y3 = b.top + b.height() * 0.78f;
                c.drawLine(l, y1, r, y1, p);
                c.drawLine(l, y2, r, y2, p);
                c.drawLine(l, y3, mid + (r - mid) * 0.35f, y3, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(r - a.dp(1), y1, a.dp(1.6f), p);
                c.drawCircle(r - a.dp(1), y2, a.dp(1.6f), p);
            }
        };
    }

    static Drawable search(MainActivity a, int color) {
        return new Glyph(a, color, a.dp(14), a.dp(14)) {
            @Override
            void paintIcon(Canvas c, Rect b, Paint p) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.5f, a.dp(1.5f)));
                p.setStrokeCap(Paint.Cap.ROUND);
                float cx = b.left + b.width() * 0.42f;
                float cy = b.top + b.height() * 0.42f;
                float r = Math.min(b.width(), b.height()) * 0.28f;
                c.drawCircle(cx, cy, r, p);
                c.drawLine(cx + r * 0.72f, cy + r * 0.72f, b.left + b.width() * 0.86f, b.top + b.height() * 0.86f, p);
            }
        };
    }

    static Drawable heart(MainActivity a, boolean filled, int color) {
        // Square glyph so circular favorite buttons can center the mark optically.
        return new Glyph(a, color, a.dp(18), a.dp(18)) {
            @Override
            void paintIcon(Canvas c, Rect b, Paint p) {
                p.setStyle(filled ? Paint.Style.FILL : Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.6f, a.dp(1.55f)));
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeCap(Paint.Cap.ROUND);
                Path path = new Path();
                float l = b.left;
                float t = b.top;
                float w = b.width();
                float h = b.height();
                // Classic symmetric heart: tip at bottom center, lobes at top.
                path.moveTo(l + w * 0.50f, t + h * 0.88f);
                path.cubicTo(
                        l + w * 0.18f,
                        t + h * 0.68f,
                        l + w * 0.02f,
                        t + h * 0.42f,
                        l + w * 0.18f,
                        t + h * 0.26f);
                path.cubicTo(
                        l + w * 0.30f,
                        t + h * 0.12f,
                        l + w * 0.44f,
                        t + h * 0.16f,
                        l + w * 0.50f,
                        t + h * 0.32f);
                path.cubicTo(
                        l + w * 0.56f,
                        t + h * 0.16f,
                        l + w * 0.70f,
                        t + h * 0.12f,
                        l + w * 0.82f,
                        t + h * 0.26f);
                path.cubicTo(
                        l + w * 0.98f,
                        t + h * 0.42f,
                        l + w * 0.82f,
                        t + h * 0.68f,
                        l + w * 0.50f,
                        t + h * 0.88f);
                path.close();
                c.drawPath(path, p);
            }
        };
    }

    static Drawable chevron(MainActivity a, boolean expanded, int color) {
        return new Glyph(a, color, a.dp(10), a.dp(10)) {
            @Override
            void paintIcon(Canvas c, Rect b, Paint p) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.35f, a.dp(1.35f)));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                Path path = new Path();
                float yEdge = b.top + b.height() * (expanded ? 0.66f : 0.34f);
                float yTip = b.top + b.height() * (expanded ? 0.34f : 0.66f);
                path.moveTo(b.left + b.width() * 0.15f, yEdge);
                path.lineTo(b.exactCenterX(), yTip);
                path.lineTo(b.left + b.width() * 0.85f, yEdge);
                c.drawPath(path, p);
            }
        };
    }

    private abstract static class Glyph extends Drawable {
        final MainActivity a;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int w;
        final int h;

        Glyph(MainActivity a, int color, int w, int h) {
            this.a = a;
            this.w = w;
            this.h = h;
            paint.setColor(color);
            setBounds(0, 0, w, h);
        }

        abstract void paintIcon(Canvas c, Rect b, Paint p);

        @Override
        public void draw(Canvas canvas) {
            paintIcon(canvas, getBounds(), paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return w;
        }

        @Override
        public int getIntrinsicHeight() {
            return h;
        }
    }
}
