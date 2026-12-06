package com.sevensins.music.ui;

import com.sevensins.music.manager.MusicManager;
import com.sevensins.music.manager.MusicPlaybackManager;
import com.sevensins.music.model.Track;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

/**
 * 7Sins Dynamic Island: a floating glass pill at the top-centre of the screen that is drawn as a HUD
 * element during gameplay. Clicks are handled while a screen with a free cursor is open
 * (the Island cursor key opens a transparent screen just for that).
 */
public final class DynamicIslandManager {
    private static final int COLLAPSED_W = 252, COLLAPSED_H = 38;
    private static final int EXPANDED_W = 344, EXPANDED_H = 104;
    private static final int TOP = 6;

    private final MusicManager mm;
    private float expand;          // 0 = pill, 1 = mini player
    private boolean expandTarget;
    private float visible;         // fade in / out
    private float artFade = 1f;
    private long lastNanos = System.nanoTime();
    private long autoExpandUntil;
    private String lastArtKey = "";

    // hit rectangles from the last drawn frame: {x, y, w, h}
    private int[] pill = new int[4], art = new int[4], play = new int[4], next = new int[4], prev = new int[4], bar = new int[4];
    private boolean hit;

    public DynamicIslandManager(MusicManager mm) {
        this.mm = mm;
    }

    /** A new track started: pop open briefly so the player sees what is playing. */
    public void onTrackStarted() {
        autoExpandUntil = System.currentTimeMillis() + 3200;
        artFade = 0f;
    }

    public boolean isExpanded() { return expandTarget; }

    private boolean shouldShow(MinecraftClient mc) {
        var cfg = mm.cfg();
        MusicPlaybackManager pb = mm.playback();
        if (!cfg.musicPlayerEnabled || !cfg.dynamicIslandEnabled || pb.current() == null) return false;
        if (!pb.isPlaying() && cfg.hideIslandWhenPaused) return false;
        if (mc.currentScreen instanceof MusicScreen) return false;
        return !mc.options.hudHidden;
    }

    public void render(DrawContext ctx, MinecraftClient mc) {
        long now = System.nanoTime();
        float dt = Math.min(0.1f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;
        float speed = 7f * Math.max(0.2f, mm.cfg().animSpeed);

        boolean show = shouldShow(mc);
        visible += ((show ? 1f : 0f) - visible) * Math.min(1f, dt * speed);
        if (visible < 0.02f) {
            hit = false;
            return;
        }
        boolean auto = System.currentTimeMillis() < autoExpandUntil;
        float target = (expandTarget || auto) ? 1f : 0f;
        expand += (target - expand) * Math.min(1f, dt * speed);

        Track t = mm.playback().current();
        if (t == null) return;
        String key = t.cacheKey();
        if (!key.equals(lastArtKey)) {
            lastArtKey = key;
            artFade = 0f;
        }
        artFade = Math.min(1f, artFade + dt * 3f * mm.cfg().animSpeed);

        TextRenderer tr = mc.textRenderer;
        int sw = ctx.getScaledWindowWidth();
        boolean interactive = mc.currentScreen != null && !(mc.currentScreen instanceof MusicScreen);
        int mx = -1, my = -1;
        if (interactive) {
            mx = (int) (mc.mouse.getX() * sw / (double) mc.getWindow().getWidth());
            my = (int) (mc.mouse.getY() * ctx.getScaledWindowHeight() / (double) mc.getWindow().getHeight());
        }

        int w = Math.round(COLLAPSED_W + (EXPANDED_W - COLLAPSED_W) * ease(expand));
        int h = Math.round(COLLAPSED_H + (EXPANDED_H - COLLAPSED_H) * ease(expand));
        int x = (sw - w) / 2;
        int y = TOP - Math.round((1f - visible) * 16f);
        boolean hover = interactive && mx >= x && mx < x + w && my >= y && my < y + h;

        float a = visible;
        int blurA = mm.cfg().blur;
        int fill = GlassRender.argb(Math.round((70 + blurA * 0.9f + (hover ? 22 : 0)) * a), 18, 22, 34);
        int border = GlassRender.argb(Math.round((hover ? 150 : 100) * a), 255, 255, 255);
        GlassRender.panel(ctx, x, y, w, h, Math.min(h / 2, 20), fill, border);

        pill = new int[]{x, y, w, h};
        hit = true;

        if (expand < 0.5f) {
            drawCollapsed(ctx, tr, t, x, y, w, h, (1f - expand * 2f) * a, mx, my);
        } else {
            drawExpanded(ctx, tr, t, x, y, w, h, (expand * 2f - 1f) * a, mx, my);
        }
    }

    private static float ease(float t) {
        return t * t * (3f - 2f * t);
    }

    private void drawArt(DrawContext ctx, Track t, int x, int y, int size, float alpha) {
        var id = mm.ui().artwork().get(t);
        float al = alpha * artFade;
        if (id == null) {
            GlassRender.fillRound(ctx, x, y, size, size, size / 4, GlassRender.argb(Math.round(120 * al), 120, 130, 160));
            return;
        }
        ctx.drawTexture(net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED, id, x, y, 0f, 0f, size, size, 128, 128, 128, 128,
                GlassRender.withAlpha(0xFFFFFF, Math.round(255 * al)));
    }

    private void bars(DrawContext ctx, int x, int y, int w, int h, int n, int color, float alpha) {
        if (!mm.cfg().visualizer) return;
        float[] b = mm.playback().bands();
        int gap = 2;
        int bw = Math.max(2, (w - gap * (n - 1)) / n);
        for (int i = 0; i < n; i++) {
            float v = b[i * MusicPlaybackManager.BANDS / n];
            int bh = Math.max(2, Math.round(h * Math.min(1f, v)));
            ctx.fill(x + i * (bw + gap), y + h - bh, x + i * (bw + gap) + bw, y + h,
                    GlassRender.withAlpha(color, Math.round(220 * alpha)));
        }
    }

    private void drawCollapsed(DrawContext ctx, TextRenderer tr, Track t, int x, int y, int w, int h, float a, int mx, int my) {
        if (a < 0.03f) return;
        boolean playing = mm.playback().isPlaying();
        int ay = y + (h - 28) / 2;
        art = new int[]{x + 7, ay, 28, 28};
        drawArt(ctx, t, x + 7, ay, 28, a);

        int tx = x + 43;
        int btnR = x + w - 12;
        next = new int[]{btnR - 24, y + (h - 24) / 2, 24, 24};
        play = new int[]{btnR - 54, y + (h - 24) / 2, 24, 24};
        bar = new int[]{0, 0, 0, 0};
        prev = new int[]{0, 0, 0, 0};
        int textMaxW = play[0] - 44 - tx - 4;
        GlassRender.text(ctx, tr, GlassRender.fit(tr, t.title, textMaxW), tx, y + 8, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
        GlassRender.text(ctx, tr, GlassRender.fit(tr, t.artist, textMaxW), tx, y + 20, GlassRender.argb(Math.round(190 * a), 220, 225, 240));
        bars(ctx, play[0] - 36, y + h / 2 - 7, 28, 14, 6, 0xFFE8F0FF, a);
        button(ctx, play, mx, my, a);
        if (playing) GlassRender.iconPause(ctx, play[0] + 12, play[1] + 12, 10, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
        else GlassRender.iconPlay(ctx, play[0] + 12, play[1] + 12, 11, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
        button(ctx, next, mx, my, a);
        GlassRender.iconNext(ctx, next[0] + 12, next[1] + 12, 10, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
    }

    private void drawExpanded(DrawContext ctx, TextRenderer tr, Track t, int x, int y, int w, int h, float a, int mx, int my) {
        if (a < 0.03f) return;
        boolean playing = mm.playback().isPlaying();
        art = new int[]{x + 12, y + 12, 56, 56};
        drawArt(ctx, t, x + 12, y + 12, 56, a);
        int tx = x + 78;
        int maxW = w - 78 - 96;
        GlassRender.text(ctx, tr, GlassRender.fit(tr, t.title, maxW), tx, y + 16, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
        GlassRender.text(ctx, tr, GlassRender.fit(tr, t.artist, maxW), tx, y + 29, GlassRender.argb(Math.round(190 * a), 220, 225, 240));
        bars(ctx, x + w - 78, y + 14, 60, 26, 12, 0xFFE8F0FF, a);

        // progress bar
        int bx = tx, by = y + 52, bw = w - 78 - 14;
        bar = new int[]{bx, by - 4, bw, 10};
        ctx.fill(bx, by, bx + bw, by + 3, GlassRender.argb(Math.round(70 * a), 255, 255, 255));
        long dur = mm.playback().duration();
        float p = dur > 0 ? Math.min(1f, mm.playback().position() / (float) dur) : 0f;
        ctx.fill(bx, by, bx + Math.round(bw * p), by + 3, GlassRender.argb(Math.round(240 * a), 255, 255, 255));

        // transport
        int cy = y + h - 20;
        int cx = x + w / 2 + 34;
        prev = new int[]{cx - 52, cy - 12, 24, 24};
        play = new int[]{cx - 12, cy - 12, 24, 24};
        next = new int[]{cx + 28, cy - 12, 24, 24};
        pill[3] = h;
        button(ctx, prev, mx, my, a);
        GlassRender.iconPrev(ctx, prev[0] + 12, prev[1] + 12, 10, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
        button(ctx, play, mx, my, a);
        if (playing) GlassRender.iconPause(ctx, play[0] + 12, play[1] + 12, 10, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
        else GlassRender.iconPlay(ctx, play[0] + 12, play[1] + 12, 11, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
        button(ctx, next, mx, my, a);
        GlassRender.iconNext(ctx, next[0] + 12, next[1] + 12, 10, GlassRender.argb(Math.round(255 * a), 255, 255, 255));
        GlassRender.text(ctx, tr, Track.formatMs(mm.playback().position()), tx, cy - 4, GlassRender.argb(Math.round(170 * a), 230, 235, 250));
    }

    private void button(DrawContext ctx, int[] r, int mx, int my, float a) {
        boolean hov = mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3];
        GlassRender.fillRound(ctx, r[0], r[1], r[2], r[3], 12, GlassRender.argb(Math.round((hov ? 90 : 45) * a), 255, 255, 255));
    }

    private static boolean in(int[] r, double mx, double my) {
        return mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3];
    }

    /** @return true when the click landed on the island (and was handled) */
    public boolean click(double mx, double my) {
        if (!hit || visible < 0.3f || !in(pill, mx, my)) return false;
        boolean exp = expand > 0.5f;
        if (in(art, mx, my)) {
            mm.ui().openMain();
        } else if (in(play, mx, my)) {
            mm.togglePlay();
        } else if (in(next, mx, my)) {
            mm.next();
        } else if (exp && in(prev, mx, my)) {
            mm.previous();
        } else if (exp && in(bar, mx, my)) {
            mm.playback().seekFraction((float) ((mx - bar[0]) / bar[2]));
        } else {
            expandTarget = !expandTarget;
            autoExpandUntil = 0;
        }
        return true;
    }
}
