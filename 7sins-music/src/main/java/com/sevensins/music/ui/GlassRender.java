package com.sevensins.music.ui;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

/** Drawing helpers for the frosted "liquid glass" look (rounded translucent shapes, soft shadows). */
public final class GlassRender {
    private GlassRender() {}

    public static int argb(int a, int r, int g, int b) {
        return (clamp(a) << 24) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    public static int withAlpha(int color, int a) {
        return (clamp(a) << 24) | (color & 0xFFFFFF);
    }

    public static int alphaOf(int color) {
        return (color >>> 24) & 0xFF;
    }

    public static int scaleAlpha(int color, float f) {
        return withAlpha(color, Math.round(alphaOf(color) * f));
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static int inset(int i, int h, int r) {
        int d = Math.min(i, h - 1 - i);
        if (d >= r) return 0;
        double dy = r - d - 0.5;
        return (int) Math.ceil(r - Math.sqrt(Math.max(0, (double) r * r - dy * dy)));
    }

    public static void fillRound(DrawContext c, int x, int y, int w, int h, int r, int color) {
        if (w <= 0 || h <= 0 || alphaOf(color) < 4) return;
        r = Math.min(r, Math.min(w, h) / 2);
        for (int i = 0; i < h; i++) {
            int in = inset(i, h, r);
            c.fill(x + in, y + i, x + w - in, y + i + 1, color);
        }
    }

    /**
     * Frosted glass panel: soft shadow, translucent body with a light sheen on the upper half,
     * and a thin white border. The world stays visible through it.
     */
    public static void panel(DrawContext c, int x, int y, int w, int h, int r, int fill, int border) {
        if (w <= 2 || h <= 2) return;
        r = Math.min(r, Math.min(w, h) / 2);
        for (int s = 4; s >= 1; s--) {
            fillRound(c, x - s, y - s + 3, w + 2 * s, h + 2 * s, r + s, argb(9 - s, 0, 0, 0));
        }
        int baseA = alphaOf(fill);
        for (int i = 0; i < h; i++) {
            int in = inset(i, h, r);
            if (i == 0 || i == h - 1) {
                c.fill(x + in, y + i, x + w - in, y + i + 1, border);
                continue;
            }
            int bw = Math.max(1, Math.max(inset(i - 1, h, r), inset(i + 1, h, r)) - in);
            float sheen = i < h / 2 ? 1f - (i / (h / 2f)) : 0f;
            int rowFill = withAlpha(fill, baseA + Math.round(26 * sheen));
            c.fill(x + in, y + i, x + in + bw, y + i + 1, border);
            c.fill(x + w - in - bw, y + i, x + w - in, y + i + 1, border);
            c.fill(x + in + bw, y + i, x + w - in - bw, y + i + 1, rowFill);
        }
    }

    public static void text(DrawContext c, TextRenderer tr, String s, int x, int y, int color) {
        if (alphaOf(color) < 8) return;
        c.drawText(tr, s, x, y, color, false);
    }

    public static void textCentered(DrawContext c, TextRenderer tr, String s, int cx, int y, int color) {
        text(c, tr, s, cx - tr.getWidth(s) / 2, y, color);
    }

    public static void textRight(DrawContext c, TextRenderer tr, String s, int right, int y, int color) {
        text(c, tr, s, right - tr.getWidth(s), y, color);
    }

    public static String fit(TextRenderer tr, String s, int maxW) {
        if (tr.getWidth(s) <= maxW) return s;
        return tr.trimToWidth(s, Math.max(0, maxW - tr.getWidth("..."))) + "...";
    }

    // ------------------------------------------------------------------ icons drawn from primitives

    public static void iconPlay(DrawContext c, int cx, int cy, int size, int color) {
        int w = size * 3 / 4;
        int x0 = cx - w / 3;
        for (int x = 0; x < w; x++) {
            int hh = Math.max(1, Math.round(size * (1f - x / (float) w)));
            c.fill(x0 + x, cy - hh / 2, x0 + x + 1, cy - hh / 2 + hh, color);
        }
    }

    public static void iconPause(DrawContext c, int cx, int cy, int size, int color) {
        int bw = Math.max(2, size / 4);
        c.fill(cx - bw - 1, cy - size / 2, cx - 1, cy + size / 2, color);
        c.fill(cx + 1, cy - size / 2, cx + bw + 1, cy + size / 2, color);
    }

    public static void iconNext(DrawContext c, int cx, int cy, int size, int color) {
        iconPlay(c, cx - size / 5, cy, size, color);
        c.fill(cx + size / 2 - 1, cy - size / 2, cx + size / 2 + 1, cy + size / 2, color);
    }

    public static void iconPrev(DrawContext c, int cx, int cy, int size, int color) {
        int w = size * 3 / 4;
        int x0 = cx + size / 5 + w / 3;
        for (int x = 0; x < w; x++) {
            int hh = Math.max(1, Math.round(size * (1f - x / (float) w)));
            c.fill(x0 - x, cy - hh / 2, x0 - x + 1, cy - hh / 2 + hh, color);
        }
        c.fill(cx - size / 2 - 1, cy - size / 2, cx - size / 2 + 1, cy + size / 2, color);
    }
}
