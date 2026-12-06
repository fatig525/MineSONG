package com.sevensins.music.ui;

import com.sevensins.music.config.ConfigManager;
import com.sevensins.music.manager.HardwareMonitor;
import com.sevensins.music.manager.LyricsManager;
import com.sevensins.music.manager.MusicManager;
import com.sevensins.music.manager.MusicPlaybackManager;
import com.sevensins.music.manager.MusicQueueManager;
import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;
import com.sevensins.music.provider.MusicProvider;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;

/** The full 7Sins Music GUI: MENU, MUSIC (search + player), SPEC and SETTINGS pages. */
public final class MusicScreen extends Screen {
    private enum Page { MENU, MUSIC, SPEC, SETTINGS }
    private enum View { BROWSE, PLAYER }
    private enum Side { SEARCH, RECENT, FAVORITES, PLAYLISTS, LOCAL }
    private enum PTab { QUEUE, LIBRARY, RECENT, FAVORITES, LYRICS }
    private enum Field { NONE, SEARCH, SPOTIFY_ID, YT_KEY, FOLDER }

    private static final int WHITE = 0xFFFFFFFF;
    private static final int DIM = GlassRender.argb(185, 224, 230, 246);
    private static final int ROW_H = 40;

    private static final class Hit {
        int x, y, w, h;
        Runnable click;
        DoubleConsumer drag;
        Runnable release;
    }

    private static final class Area {
        int x, y, w, h, content;
        String key;
    }

    private final MusicManager mm = MusicManager.get();
    private final List<Hit> hits = new ArrayList<>();
    private final List<Area> areas = new ArrayList<>();
    private final Map<String, Float> scrolls = new HashMap<>();

    private static Page lastPage = Page.MUSIC;
    private Page page = lastPage;
    private View view = View.BROWSE;
    private Side side = Side.SEARCH;
    private PTab ptab = PTab.QUEUE;
    private Source filter;
    private Field focus = Field.NONE;
    private String query = "";
    private String folderInput = "";
    private volatile List<Track> results = List.of();
    private volatile boolean searching;
    private volatile int seq;
    private boolean pendingSearch;
    private long lastTypeMs;
    private String selectedPlaylist;
    private String lastPlaylist;

    private int vw, vh, mx, my;
    private int clipT = Integer.MIN_VALUE, clipB = Integer.MAX_VALUE;
    private Hit dragHit;
    private float seekPreview = -1f;
    private Float scalePreview;
    private List<String> dropdown = List.of();

    public MusicScreen() {
        super(Text.literal("7Sins Music"));
        filter = Source.parse(mm.cfg().defaultSource);
    }

    private ConfigManager.Data cfg() { return mm.cfg(); }

    @Override public boolean shouldPause() { return false; }

    @Override
    public void renderBackground(DrawContext c, int mouseX, int mouseY, float delta) {
        if (cfg().blur > 0) applyBlur(c);
        c.fill(0, 0, width, height, GlassRender.argb(Math.round(cfg().blur * 0.35f), 8, 12, 24));
    }

    @Override
    public void removed() {
        lastPage = page;
        mm.config().save();
    }

    // ================================================================== frame

    @Override
    public void render(DrawContext c, int mouseX, int mouseY, float delta) {
        renderBackground(c, mouseX, mouseY, delta);
        float s = cfg().uiScale;
        vw = Math.round(width / s);
        vh = Math.round(height / s);
        mx = Math.round(mouseX / s);
        my = Math.round(mouseY / s);
        hits.clear();
        areas.clear();
        dropdown = List.of();
        clipT = Integer.MIN_VALUE;
        clipB = Integer.MAX_VALUE;

        if (pendingSearch && System.currentTimeMillis() - lastTypeMs > 450) triggerSearch();

        var m = c.getMatrices();
        m.pushMatrix();
        m.scale(s, s);
        drawMiniIsland(c);
        drawNav(c);
        int px = 36, py = 96, pw = vw - 72, ph = vh - py - 22;
        switch (page) {
            case MENU -> drawMenu(c, px, py, pw, ph);
            case MUSIC -> {
                if (view == View.BROWSE) drawBrowse(c, px, py, pw, ph);
                else drawPlayer(c, px, py, pw, ph);
            }
            case SPEC -> drawSpec(c, px, py, pw, ph);
            case SETTINGS -> drawSettings(c, px, py, pw, ph);
        }
        drawDropdown(c);
        String st = mm.status();
        if (!st.isEmpty()) {
            int w = textRenderer.getWidth(st) + 20;
            GlassRender.panel(c, (vw - w) / 2, vh - 20, w, 16, 8, GlassRender.argb(150, 14, 18, 30), GlassRender.argb(90, 255, 255, 255));
            GlassRender.textCentered(c, textRenderer, st, vw / 2, vh - 16, WHITE);
        }
        m.popMatrix();
    }

    // ================================================================== shared widgets

    private Hit addHit(int x, int y, int w, int h, Runnable click) {
        int y0 = Math.max(y, clipT), y1 = Math.min(y + h, clipB);
        if (y1 <= y0) return null;
        Hit hit = new Hit();
        hit.x = x;
        hit.y = y0;
        hit.w = w;
        hit.h = y1 - y0;
        hit.click = click;
        hits.add(hit);
        return hit;
    }

    private boolean over(int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h && my >= clipT && my < clipB;
    }

    private int panelFill() { return GlassRender.argb(36 + Math.round(cfg().blur * 0.6f), 26, 34, 54); }
    private int borderCol() { return GlassRender.argb(105, 255, 255, 255); }

    private void panel(DrawContext c, int x, int y, int w, int h, int r) {
        GlassRender.panel(c, x, y, w, h, r, panelFill(), borderCol());
    }

    private void pillButton(DrawContext c, int x, int y, int w, int h, String label, boolean active, Runnable r) {
        boolean hov = over(x, y, w, h);
        int a = active ? 95 : hov ? 62 : 34;
        GlassRender.fillRound(c, x, y, w, h, h / 2, GlassRender.argb(a, 255, 255, 255));
        GlassRender.textCentered(c, textRenderer, label, x + w / 2, y + (h - 8) / 2, WHITE);
        addHit(x, y, w, h, r);
    }

    private void circleButton(DrawContext c, int x, int y, int size, boolean active) {
        boolean hov = over(x, y, size, size);
        GlassRender.fillRound(c, x, y, size, size, size / 2, GlassRender.argb(active ? 100 : hov ? 70 : 40, 255, 255, 255));
    }

    private void bars(DrawContext c, int x, int y, int w, int h, int n) {
        if (!cfg().visualizer) return;
        float[] b = mm.playback().bands();
        int gap = 2;
        int bw = Math.max(2, (w - gap * (n - 1)) / n);
        for (int i = 0; i < n; i++) {
            float v = b[i * MusicPlaybackManager.BANDS / n];
            int bh = Math.max(2, Math.round(h * Math.min(1f, v)));
            c.fill(x + i * (bw + gap), y + h - bh, x + i * (bw + gap) + bw, y + h, GlassRender.argb(215, 232, 240, 255));
        }
    }

    private void badge(DrawContext c, Source s, int x, int y, int w) {
        GlassRender.fillRound(c, x, y, w, 16, 8, GlassRender.argb(60, 255, 255, 255));
        c.fill(x + 7, y + 5, x + 13, y + 11, s.color);
        GlassRender.text(c, textRenderer, s.label, x + 17, y + 4, WHITE);
    }

    private void textField(DrawContext c, Field f, int x, int y, int w, int h, String placeholder, boolean secret) {
        boolean focused = focus == f;
        GlassRender.fillRound(c, x, y, w, h, h / 2, GlassRender.argb(focused ? 70 : 42, 255, 255, 255));
        String v = fieldGet(f);
        String shown = v;
        if (secret && !focused && v.length() > 6) shown = v.substring(0, 4) + "..." + v.substring(v.length() - 2);
        int tx = x + 12;
        if (v.isEmpty() && !focused) {
            GlassRender.text(c, textRenderer, placeholder, tx, y + (h - 8) / 2, GlassRender.argb(130, 235, 240, 255));
        } else {
            String fit = textRenderer.trimToWidth(shown, w - 24, true);
            GlassRender.text(c, textRenderer, fit, tx, y + (h - 8) / 2, WHITE);
            if (focused && (System.currentTimeMillis() / 500) % 2 == 0) {
                c.fill(tx + textRenderer.getWidth(fit), y + (h - 10) / 2, tx + textRenderer.getWidth(fit) + 1, y + (h + 10) / 2, WHITE);
            }
        }
        addHit(x, y, w, h, () -> focus = f);
    }

    private String fieldGet(Field f) {
        return switch (f) {
            case SEARCH -> query;
            case SPOTIFY_ID -> cfg().spotifyClientId;
            case YT_KEY -> cfg().youtubeApiKey;
            case FOLDER -> folderInput;
            case NONE -> "";
        };
    }

    private void fieldSet(Field f, String v) {
        switch (f) {
            case SEARCH -> {
                query = v;
                lastTypeMs = System.currentTimeMillis();
                pendingSearch = true;
                if (v.isBlank()) {
                    pendingSearch = false;
                    results = List.of();
                    seq++;
                    searching = false;
                }
            }
            case SPOTIFY_ID -> cfg().spotifyClientId = v.trim();
            case YT_KEY -> cfg().youtubeApiKey = v.trim();
            case FOLDER -> folderInput = v;
            case NONE -> { }
        }
    }

    // ================================================================== top bar

    private void drawMiniIsland(DrawContext c) {
        Track t = mm.playback().current();
        if (t == null || !cfg().dynamicIslandEnabled) return;
        int w = 270, h = 36, x = (vw - w) / 2, y = 6;
        GlassRender.panel(c, x, y, w, h, 18, GlassRender.argb(120 + Math.round(cfg().blur * 0.5f), 16, 22, 36), borderCol());
        mm.ui().drawArt(c, t, x + 7, y + 5, 26);
        int tx = x + 42;
        GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, t.title, 120), tx, y + 8, WHITE);
        GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, t.artist, 120), tx, y + 20, DIM);
        bars(c, x + w - 112, y + 11, 26, 14, 6);
        int by = y + 6;
        circleButton(c, x + w - 80, by, 24, false);
        if (mm.playback().isPlaying()) GlassRender.iconPause(c, x + w - 68, by + 12, 10, WHITE);
        else GlassRender.iconPlay(c, x + w - 68, by + 12, 11, WHITE);
        addHit(x + w - 80, by, 24, 24, mm::togglePlay);
        circleButton(c, x + w - 50, by, 24, false);
        GlassRender.iconNext(c, x + w - 38, by + 12, 10, WHITE);
        addHit(x + w - 50, by, 24, 24, mm::next);
    }

    private void drawNav(DrawContext c) {
        String[] names = {"MENU", "MUSIC", "SPEC", "SETTINGS"};
        int tabW = 100, pad = 7, total = tabW * 4 + pad * 2, h = 34;
        int x0 = (vw - total) / 2, y = 46;
        panel(c, x0, y, total, h, 17);
        for (int i = 0; i < 4; i++) {
            int tx = x0 + pad + i * tabW;
            Page p = Page.values()[i];
            boolean active = page == p;
            boolean hov = over(tx, y + 4, tabW, h - 8);
            if (active || hov) GlassRender.fillRound(c, tx + 2, y + 4, tabW - 4, h - 8, (h - 8) / 2,
                    GlassRender.argb(active ? 90 : 40, 255, 255, 255));
            GlassRender.textCentered(c, textRenderer, names[i], tx + tabW / 2, y + (h - 8) / 2, WHITE);
            addHit(tx, y + 4, tabW, h - 8, () -> {
                page = p;
                focus = Field.NONE;
            });
        }
    }

    // ================================================================== MENU

    private void drawMenu(DrawContext c, int px, int py, int pw, int ph) {
        int gap = 10;
        int wL = (pw - 2 * gap) * 34 / 100;
        int wC = (pw - 2 * gap - wL) / 2;
        int wR = pw - 2 * gap - wL - wC;

        // now playing / quick actions
        panel(c, px, py, wL, ph, 20);
        Track t = mm.playback().current();
        int art = Math.min(wL - 40, Math.max(40, ph - 120));
        int ax = px + (wL - art) / 2;
        if (t != null) {
            mm.ui().drawArt(c, t, ax, py + 14, art);
            GlassRender.textCentered(c, textRenderer, GlassRender.fit(textRenderer, t.title, wL - 24), px + wL / 2, py + art + 22, WHITE);
            GlassRender.textCentered(c, textRenderer, GlassRender.fit(textRenderer, t.artist, wL - 24), px + wL / 2, py + art + 34, DIM);
        } else {
            GlassRender.textCentered(c, textRenderer, "Nothing playing", px + wL / 2, py + 30, DIM);
            GlassRender.textCentered(c, textRenderer, "Search or pick a song", px + wL / 2, py + 44, DIM);
        }
        int by = py + ph - 62;
        int bw = (wL - 36) / 2;
        pillButton(c, px + 12, by, bw, 22, "Search", false, () -> { page = Page.MUSIC; view = View.BROWSE; side = Side.SEARCH; focus = Field.SEARCH; });
        pillButton(c, px + 24 + bw, by, bw, 22, "Player", false, () -> { page = Page.MUSIC; view = View.PLAYER; });
        pillButton(c, px + 12, by + 28, wL - 24, 22, mm.local().isScanning() ? "Scanning..." : "Rescan local folders", false, () -> mm.local().scan().thenAccept(n -> mm.setStatus(n + " local tracks found")));

        // recent
        panel(c, px + wL + gap, py, wC, ph, 20);
        GlassRender.text(c, textRenderer, "Recently Played", px + wL + gap + 16, py + 12, WHITE);
        trackList(c, "menu-recent", mm.library().recent(), px + wL + gap + 6, py + 30, wC - 12, ph - 38, "Nothing played yet");

        // favourites
        panel(c, px + wL + wC + 2 * gap, py, wR, ph, 20);
        GlassRender.text(c, textRenderer, "Favorites", px + wL + wC + 2 * gap + 16, py + 12, WHITE);
        trackList(c, "menu-fav", mm.library().favorites(), px + wL + wC + 2 * gap + 6, py + 30, wR - 12, ph - 38, "Tap the heart on a song");
    }

    // ================================================================== MUSIC: browse / search

    private void drawBrowse(DrawContext c, int px, int py, int pw, int ph) {
        panel(c, px, py, pw, ph, 22);
        int sbW = Math.min(150, pw / 4);

        // sidebar
        String[] names = {"Search", "Recently Played", "Favorites", "Playlists", "Local Files"};
        String[] icons = {"\u2315", "\u25F7", "\u2665", "\u266A", "\u25A4"};
        for (int i = 0; i < 5; i++) {
            int iy = py + 12 + i * 30;
            Side sd = Side.values()[i];
            boolean act = side == sd;
            boolean hov = over(px + 10, iy, sbW - 14, 26);
            if (act || hov) GlassRender.fillRound(c, px + 10, iy, sbW - 14, 26, 13, GlassRender.argb(act ? 85 : 38, 255, 255, 255));
            GlassRender.text(c, textRenderer, icons[i], px + 20, iy + 9, WHITE);
            GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, names[i], sbW - 56), px + 36, iy + 9, WHITE);
            addHit(px + 10, iy, sbW - 14, 26, () -> {
                side = sd;
                selectedPlaylist = null;
                scrolls.clear();
                if (sd == Side.LOCAL && mm.local().all().isEmpty() && !mm.local().isScanning()) mm.local().scan();
            });
        }
        pillButton(c, px + 10, py + ph - 38, sbW - 14, 26, "Now Playing", false, () -> view = View.PLAYER);
        c.fill(px + sbW, py + 14, px + sbW + 1, py + ph - 14, GlassRender.argb(60, 255, 255, 255));

        int x0 = px + sbW + 14, w0 = pw - sbW - 28;

        // search bar
        int sy = py + 12;
        textFieldSearch(c, x0, sy, w0 - 0, 28);

        // source filters
        int fy = sy + 36;
        int fx = x0;
        Source[] fs = {null, Source.SPOTIFY, Source.YOUTUBE, Source.LOCAL};
        for (Source f : fs) {
            String label = f == null ? "All" : f.label;
            int w = textRenderer.getWidth(label) + 28;
            boolean act = filter == f;
            boolean hov = over(fx, fy, w, 22);
            GlassRender.fillRound(c, fx, fy, w, 22, 11, GlassRender.argb(act ? 100 : hov ? 56 : 30, 255, 255, 255));
            if (f != null) c.fill(fx + 8, fy + 8, fx + 14, fy + 14, f.color);
            GlassRender.text(c, textRenderer, label, fx + (f == null ? 14 : 19), fy + 7, WHITE);
            addHit(fx, fy, w, 22, () -> {
                filter = f;
                if (!query.isBlank()) triggerSearch();
            });
            fx += w + 8;
        }

        // hint line (missing credentials, errors)
        String hint = hint();
        if (!hint.isEmpty()) {
            GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, hint, w0 - fx + x0 - 8), fx + 4, fy + 7, GlassRender.argb(230, 255, 214, 130));
        }

        // body
        int hy = fy + 32;
        int ly = hy + 16;
        int lh = py + ph - ly - 10;
        switch (side) {
            case SEARCH -> {
                if (query.isBlank()) {
                    GlassRender.text(c, textRenderer, "Search history", x0 + 4, hy, WHITE);
                    List<String> hist = cfg().searchHistory;
                    if (hist.isEmpty()) GlassRender.text(c, textRenderer, "Type to search songs, artists, albums and playlists", x0 + 4, ly + 6, DIM);
                    for (int i = 0; i < Math.min(hist.size(), Math.max(1, lh / 22)); i++) {
                        String h = hist.get(i);
                        int ry = ly + i * 22;
                        if (over(x0, ry, w0, 20)) GlassRender.fillRound(c, x0, ry, w0, 20, 10, GlassRender.argb(36, 255, 255, 255));
                        GlassRender.text(c, textRenderer, "\u25F7  " + GlassRender.fit(textRenderer, h, w0 - 30), x0 + 8, ry + 6, WHITE);
                        addHit(x0, ry, w0, 20, () -> { fieldSet(Field.SEARCH, h); triggerSearch(); });
                    }
                    if (!hist.isEmpty()) {
                        int cw = 60;
                        pillButton(c, x0 + w0 - cw, hy - 6, cw, 18, "Clear", false, () -> mm.search().clearHistory());
                    }
                } else {
                    GlassRender.text(c, textRenderer, searching ? "Searching..." : "Results", x0 + 4, hy, WHITE);
                    trackList(c, "search", results, x0 - 4, ly, w0 + 8, lh,
                            searching ? "" : "No results");
                }
            }
            case RECENT -> {
                GlassRender.text(c, textRenderer, "Recently Played", x0 + 4, hy, WHITE);
                trackList(c, "recent", filtered(mm.library().recent()), x0 - 4, ly, w0 + 8, lh, "Nothing played yet");
            }
            case FAVORITES -> {
                GlassRender.text(c, textRenderer, "Favorites", x0 + 4, hy, WHITE);
                trackList(c, "fav", filtered(mm.library().favorites()), x0 - 4, ly, w0 + 8, lh, "Tap the heart on any song");
            }
            case PLAYLISTS -> drawPlaylists(c, x0, hy, ly, w0, lh);
            case LOCAL -> {
                GlassRender.text(c, textRenderer, "Local Files (" + mm.local().all().size() + ")", x0 + 4, hy, WHITE);
                pillButton(c, x0 + w0 - 90, hy - 6, 90, 18, mm.local().isScanning() ? "Scanning" : "Rescan", false,
                        () -> mm.local().scan().thenAccept(n -> mm.setStatus(n + " local tracks found")));
                trackList(c, "local", mm.local().all(), x0 - 4, ly, w0 + 8, lh,
                        mm.local().isScanning() ? "Scanning..." : "No music found - add a folder in Settings");
            }
        }
    }

    private void textFieldSearch(DrawContext c, int x, int y, int w, int h) {
        boolean focused = focus == Field.SEARCH;
        GlassRender.fillRound(c, x, y, w, h, h / 2, GlassRender.argb(focused ? 72 : 44, 255, 255, 255));
        GlassRender.text(c, textRenderer, "\u2315", x + 12, y + (h - 8) / 2, WHITE);
        int tx = x + 30;
        if (query.isEmpty() && !focused) {
            GlassRender.text(c, textRenderer, "Search songs, artists, albums...", tx, y + (h - 8) / 2, GlassRender.argb(140, 235, 240, 255));
        } else {
            String fit = textRenderer.trimToWidth(query, w - 64, true);
            GlassRender.text(c, textRenderer, fit, tx, y + (h - 8) / 2, WHITE);
            if (focused && (System.currentTimeMillis() / 500) % 2 == 0) {
                c.fill(tx + textRenderer.getWidth(fit), y + (h - 10) / 2, tx + textRenderer.getWidth(fit) + 1, y + (h + 10) / 2, WHITE);
            }
        }
        addHit(x, y, w, h, () -> focus = Field.SEARCH);
        if (!query.isEmpty()) {
            GlassRender.text(c, textRenderer, "x", x + w - 18, y + (h - 8) / 2, WHITE);
            addHit(x + w - 28, y, 28, h, () -> fieldSet(Field.SEARCH, ""));
        }
        if (focused) {
            dropdown = mm.search().suggest(query);
            dropX = x;
            dropY = y + h + 2;
            dropW = w;
        }
    }

    private int dropX, dropY, dropW;

    private void drawDropdown(DrawContext c) {
        if (dropdown.isEmpty()) return;
        int h = dropdown.size() * 20 + 8;
        GlassRender.panel(c, dropX, dropY, dropW, h, 14, GlassRender.argb(215, 18, 24, 40), borderCol());
        for (int i = 0; i < dropdown.size(); i++) {
            String s = dropdown.get(i);
            int ry = dropY + 4 + i * 20;
            if (over(dropX + 4, ry, dropW - 8, 20)) GlassRender.fillRound(c, dropX + 4, ry, dropW - 8, 20, 10, GlassRender.argb(50, 255, 255, 255));
            GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, s, dropW - 30), dropX + 14, ry + 6, WHITE);
            addHit(dropX + 4, ry, dropW - 8, 20, () -> { fieldSet(Field.SEARCH, s); triggerSearch(); });
        }
    }

    private void drawPlaylists(DrawContext c, int x0, int hy, int ly, int w0, int lh) {
        if (selectedPlaylist == null) {
            GlassRender.text(c, textRenderer, "Playlists", x0 + 4, hy, WHITE);
            pillButton(c, x0 + w0 - 110, hy - 6, 110, 18, "+ New playlist", false, () -> {
                String n = mm.library().createPlaylist();
                lastPlaylist = n;
            });
            List<String> names = mm.library().playlistNames();
            if (names.isEmpty()) GlassRender.text(c, textRenderer, "No playlists yet - create one, then use + on any song", x0 + 4, ly + 6, DIM);
            for (int i = 0; i < names.size() && (i + 1) * 28 <= lh + 28; i++) {
                String n = names.get(i);
                int ry = ly + i * 28;
                boolean hov = over(x0, ry, w0, 26);
                GlassRender.fillRound(c, x0, ry, w0, 26, 13, GlassRender.argb(hov ? 56 : 30, 255, 255, 255));
                GlassRender.text(c, textRenderer, "\u266A  " + n + "  (" + mm.library().playlist(n).size() + ")", x0 + 12, ry + 9, WHITE);
                addHit(x0 + w0 - 24, ry + 4, 20, 18, () -> {
                    mm.library().deletePlaylist(n);
                    if (n.equals(lastPlaylist)) lastPlaylist = null;
                });
                GlassRender.text(c, textRenderer, "x", x0 + w0 - 18, ry + 9, DIM);
                // row click registered before the delete button so the button wins
                Hit row = addHit(x0, ry, w0 - 28, 26, () -> {
                    selectedPlaylist = n;
                    lastPlaylist = n;
                    scrolls.clear();
                });
                if (row != null) { hits.remove(row); hits.add(hits.size() - 1, row); }
            }
        } else {
            GlassRender.text(c, textRenderer, selectedPlaylist, x0 + 4, hy, WHITE);
            pillButton(c, x0 + w0 - 64, hy - 6, 64, 18, "< Back", false, () -> selectedPlaylist = null);
            trackList(c, "pl-" + selectedPlaylist, filtered(mm.library().playlist(selectedPlaylist)), x0 - 4, ly, w0 + 8, lh, "Empty - use + on any song to add it");
        }
    }

    private String hint() {
        List<String> parts = new ArrayList<>();
        for (MusicProvider p : List.of(mm.spotify(), mm.youtube())) {
            if ((filter == null || filter == p.source()) && !p.isReady()) parts.add(p.notReadyReason());
        }
        if (filter == Source.LOCAL && mm.local().all().isEmpty()) parts.add(mm.local().notReadyReason());
        for (String e : mm.search().errors()) if (!parts.contains(e)) parts.add(e);
        return parts.isEmpty() ? "" : parts.get(0);
    }

    private List<Track> filtered(List<Track> in) {
        if (filter == null) return in;
        List<Track> out = new ArrayList<>();
        for (Track t : in) if (t.source == filter) out.add(t);
        return out;
    }

    private void triggerSearch() {
        pendingSearch = false;
        String q = query.trim();
        if (q.isEmpty()) {
            results = List.of();
            searching = false;
            return;
        }
        mm.search().remember(q);
        int my = ++seq;
        searching = true;
        mm.search().search(q, filter).whenComplete((r, e) -> {
            if (my != seq) return;
            if (r != null) results = r;
            searching = false;
        });
        scrolls.remove("search");
    }

    // ================================================================== track list

    private void trackList(DrawContext c, String key, List<Track> list, int x, int y, int w, int h, String empty) {
        if (h < 10) return;
        if (list.isEmpty()) {
            if (!empty.isEmpty()) GlassRender.text(c, textRenderer, empty, x + 12, y + 8, DIM);
            return;
        }
        int total = list.size() * ROW_H;
        float sc = Math.max(0, Math.min(scrolls.getOrDefault(key, 0f), Math.max(0, total - h)));
        scrolls.put(key, sc);
        Area a = new Area();
        a.x = x; a.y = y; a.w = w; a.h = h; a.content = total; a.key = key;
        areas.add(a);

        int oT = clipT, oB = clipB;
        clipT = Math.max(clipT, y);
        clipB = Math.min(clipB, y + h);
        c.enableScissor(x, y, x + w, y + h);
        int first = (int) (sc / ROW_H);
        for (int i = first; i < list.size(); i++) {
            int ry = y + i * ROW_H - (int) sc;
            if (ry >= y + h) break;
            trackRow(c, list.get(i), list, x, ry, w - 8);
        }
        c.disableScissor();
        if (total > h) {
            int th = Math.max(16, h * h / total);
            int ty = y + (int) ((h - th) * (sc / (total - h)));
            GlassRender.fillRound(c, x + w - 4, ty, 3, th, 2, GlassRender.argb(110, 255, 255, 255));
        }
        clipT = oT;
        clipB = oB;
    }

    private void trackRow(DrawContext c, Track t, List<Track> ctx, int x, int y, int w) {
        boolean hov = over(x, y, w, ROW_H - 2);
        if (hov) GlassRender.fillRound(c, x + 2, y, w - 4, ROW_H - 2, 10, GlassRender.argb(34, 255, 255, 255));
        Track cur = mm.playback().current();
        boolean isCur = cur != null && cur.equals(t);
        mm.ui().drawArt(c, t, x + 8, y + 3, 32);

        int playX = x + w - 34;
        int heartX = playX - 24;
        int plusX = heartX - 22;
        int durRight = plusX - 8;
        String dur = t.durationText();
        int badgeW = 84;
        int badgeX = durRight - textRenderer.getWidth(dur) - 10 - badgeW;
        int textX = x + 48;
        int textW = Math.max(30, badgeX - textX - 8);
        GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, t.title, textW), textX, y + 8, isCur ? GlassRender.argb(255, 140, 220, 255) : WHITE);
        GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, t.artist, textW), textX, y + 21, DIM);
        if (badgeX > textX + 40) badge(c, t.source, badgeX, y + 11, badgeW);
        GlassRender.textRight(c, textRenderer, dur, durRight, y + 15, DIM);

        // row click plays (registered first so the buttons below win)
        addHit(x, y, w, ROW_H - 2, () -> mm.playTrack(t, ctx));

        boolean fav = mm.library().isFavorite(t);
        GlassRender.text(c, textRenderer, fav ? "\u2665" : "\u2661", heartX + 6, y + 15, fav ? GlassRender.argb(255, 255, 110, 140) : WHITE);
        addHit(heartX, y + 6, 22, 26, () -> mm.library().toggleFavorite(t));
        if (t.kind == Track.Kind.TRACK) {
            GlassRender.text(c, textRenderer, "+", plusX + 7, y + 15, WHITE);
            addHit(plusX, y + 6, 20, 26, () -> addToPlaylist(t));
        }
        circleButton(c, playX, y + 5, 26, isCur && mm.playback().isPlaying());
        if (isCur && mm.playback().isPlaying()) GlassRender.iconPause(c, playX + 13, y + 18, 10, WHITE);
        else GlassRender.iconPlay(c, playX + 13, y + 18, 11, WHITE);
        addHit(playX, y + 5, 26, 26, () -> {
            if (isCur) mm.togglePlay(); else mm.playTrack(t, ctx);
        });
    }

    private void addToPlaylist(Track t) {
        String target = selectedPlaylist != null ? selectedPlaylist : lastPlaylist;
        if (target == null || !mm.library().playlistNames().contains(target)) {
            List<String> names = mm.library().playlistNames();
            target = names.isEmpty() ? mm.library().createPlaylist() : names.get(names.size() - 1);
        }
        lastPlaylist = target;
        mm.library().addToPlaylist(target, t);
        mm.setStatus("Added to " + target);
    }

    // ================================================================== MUSIC: player view

    private void drawPlayer(DrawContext c, int px, int py, int pw, int ph) {
        int gap = 10;
        int wL = (pw - 2 * gap) * 36 / 100;
        int wC = (pw - 2 * gap) * 36 / 100;
        int wR = pw - 2 * gap - wL - wC;
        MusicPlaybackManager pb = mm.playback();
        Track t = pb.current();

        // ---- left: player
        panel(c, px, py, wL, ph, 20);
        int art = Math.max(40, Math.min(wL - 36, ph - 150));
        int ax = px + (wL - art) / 2;
        int y = py + 14;
        if (t != null) mm.ui().drawArt(c, t, ax, y, art);
        else GlassRender.fillRound(c, ax, y, art, art, 10, GlassRender.argb(50, 255, 255, 255));
        y += art + 8;
        GlassRender.textCentered(c, textRenderer, GlassRender.fit(textRenderer, t == null ? "Nothing playing" : t.title, wL - 24), px + wL / 2, y, WHITE);
        GlassRender.textCentered(c, textRenderer, GlassRender.fit(textRenderer, t == null ? "" : t.artist, wL - 24), px + wL / 2, y + 12, DIM);
        y += 28;
        bars(c, px + 20, y, wL - 40, 14, 16);
        y += 20;

        // progress
        int bx = px + 20, bw = wL - 40;
        long dur = pb.duration();
        float p = seekPreview >= 0 ? seekPreview : (dur > 0 ? Math.min(1f, pb.position() / (float) dur) : 0f);
        c.fill(bx, y, bx + bw, y + 4, GlassRender.argb(70, 255, 255, 255));
        c.fill(bx, y, bx + Math.round(bw * p), y + 4, WHITE);
        c.fill(bx + Math.round(bw * p) - 2, y - 2, bx + Math.round(bw * p) + 3, y + 6, WHITE);
        Hit prog = addHit(bx, y - 5, bw, 14, null);
        if (prog != null) {
            prog.drag = f -> seekPreview = (float) f;
            prog.release = () -> {
                if (seekPreview >= 0) pb.seekFraction(seekPreview);
                seekPreview = -1f;
            };
        }
        long posShown = seekPreview >= 0 ? (long) (seekPreview * dur) : pb.position();
        GlassRender.text(c, textRenderer, Track.formatMs(posShown), bx, y + 8, DIM);
        GlassRender.textRight(c, textRenderer, Track.formatMs(dur), bx + bw, y + 8, DIM);
        y += 24;

        // controls
        int cx = px + wL / 2;
        MusicQueueManager q = mm.queue();
        GlassRender.text(c, textRenderer, "\u21C4", cx - 84, y + 8, q.shuffle() ? GlassRender.argb(255, 140, 220, 255) : WHITE);
        addHit(cx - 92, y, 24, 24, q::toggleShuffle);
        circleButton(c, cx - 54, y, 24, false);
        GlassRender.iconPrev(c, cx - 42, y + 12, 10, WHITE);
        addHit(cx - 54, y, 24, 24, mm::previous);
        circleButton(c, cx - 17, y - 3, 30, true);
        if (pb.isPlaying()) GlassRender.iconPause(c, cx - 2, y + 12, 12, WHITE);
        else GlassRender.iconPlay(c, cx - 2, y + 12, 13, WHITE);
        addHit(cx - 17, y - 3, 30, 30, mm::togglePlay);
        circleButton(c, cx + 20, y, 24, false);
        GlassRender.iconNext(c, cx + 32, y + 12, 10, WHITE);
        addHit(cx + 20, y, 24, 24, mm::next);
        String rep = q.repeat() == MusicQueueManager.Repeat.ONE ? "\u21BB1" : "\u21BB";
        GlassRender.text(c, textRenderer, rep, cx + 68, y + 8, q.repeat() == MusicQueueManager.Repeat.OFF ? WHITE : GlassRender.argb(255, 140, 220, 255));
        addHit(cx + 60, y, 28, 24, q::cycleRepeat);

        // ---- centre: queue / library
        int cxp = px + wL + gap;
        panel(c, cxp, py, wC, ph, 20);
        PTab[] tabs = PTab.values();
        String[] tn = {"Queue", "Library", "Recent", "Favs", "Lyrics"};
        int tx = cxp + 10;
        for (int i = 0; i < tabs.length; i++) {
            int w = textRenderer.getWidth(tn[i]) + 16;
            boolean act = ptab == tabs[i];
            PTab tb = tabs[i];
            GlassRender.fillRound(c, tx, py + 10, w, 20, 10, GlassRender.argb(act ? 95 : over(tx, py + 10, w, 20) ? 50 : 26, 255, 255, 255));
            GlassRender.text(c, textRenderer, tn[i], tx + 8, py + 16, WHITE);
            addHit(tx, py + 10, w, 20, () -> ptab = tb);
            tx += w + 4;
        }
        int ly = py + 36, lh = ph - 44;
        switch (ptab) {
            case QUEUE -> trackList(c, "p-queue", mm.queue().snapshot(), cxp + 4, ly, wC - 8, lh, "Queue is empty");
            case LIBRARY -> trackList(c, "p-lib", mm.local().all(), cxp + 4, ly, wC - 8, lh, "No local files yet");
            case RECENT -> trackList(c, "p-recent", mm.library().recent(), cxp + 4, ly, wC - 8, lh, "Nothing played yet");
            case FAVORITES -> trackList(c, "p-fav", mm.library().favorites(), cxp + 4, ly, wC - 8, lh, "No favorites yet");
            case LYRICS -> drawLyrics(c, cxp + 10, ly, wC - 20, lh);
        }

        // ---- right: music settings
        int rx = cxp + wC + gap;
        panel(c, rx, py, wR, ph, 20);
        GlassRender.text(c, textRenderer, "Music Settings", rx + 16, py + 12, WHITE);
        int sy = py + 32;
        sy = slider(c, rx + 16, sy, wR - 32, "Volume", 0f, 1f, () -> cfg().volume, v -> cfg().volume = v, v -> Math.round(v * 100) + "%", () -> {
            mm.config().save();
            mm.playback().applyVolumeToSpotify();
        });
        sy = toggle(c, rx + 16, sy, wR - 32, "Audio visualizer", () -> cfg().visualizer, v -> cfg().visualizer = v);
        sy = toggle(c, rx + 16, sy, wR - 32, "Dynamic Island", () -> cfg().dynamicIslandEnabled, v -> cfg().dynamicIslandEnabled = v);
        sy = toggle(c, rx + 16, sy, wR - 32, "Floating lyrics", () -> cfg().lyrics3d, v -> cfg().lyrics3d = v);
        GlassRender.text(c, textRenderer, "Default source", rx + 16, sy + 2, DIM);
        sourceChips(c, rx + 16, sy + 14, wR - 32);
        pillButton(c, rx + 16, py + ph - 34, wR - 32, 22, "Search music", false, () -> {
            view = View.BROWSE;
            side = Side.SEARCH;
            focus = Field.SEARCH;
        });
    }

    private void drawLyrics(DrawContext c, int x, int y, int w, int h) {
        LyricsManager ly = mm.lyrics();
        if (ly.isLoading()) {
            GlassRender.text(c, textRenderer, "Loading lyrics...", x, y + 6, DIM);
            return;
        }
        if (!ly.hasAny()) {
            GlassRender.text(c, textRenderer, "No lyrics found for this track", x, y + 6, DIM);
            return;
        }
        c.enableScissor(x, y, x + w, y + h);
        if (ly.hasSynced() && cfg().autoSyncLyrics) {
            int idx = ly.indexAt(mm.playback().position());
            int lineH = 16;
            int centerY = y + h / 2;
            for (int i = Math.max(0, idx - 8); i < Math.min(ly.synced().size(), idx + 9); i++) {
                int ly0 = centerY + (i - idx) * lineH;
                boolean cur = i == idx;
                String s = GlassRender.fit(textRenderer, ly.synced().get(i).text(), w);
                int col = cur ? WHITE : GlassRender.argb(Math.max(60, 170 - Math.abs(i - idx) * 25), 225, 232, 248);
                GlassRender.textCentered(c, textRenderer, s, x + w / 2, ly0, col);
            }
        } else {
            List<String> lines = ly.plain().isEmpty() ? synced2plain(ly) : ly.plain();
            int total = lines.size() * 12;
            float sc = Math.max(0, Math.min(scrolls.getOrDefault("lyrics", 0f), Math.max(0, total - h)));
            scrolls.put("lyrics", sc);
            Area a = new Area();
            a.x = x; a.y = y; a.w = w; a.h = h; a.content = total; a.key = "lyrics";
            areas.add(a);
            for (int i = (int) (sc / 12); i < lines.size(); i++) {
                int ry = y + i * 12 - (int) sc;
                if (ry > y + h) break;
                GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, lines.get(i), w), x, ry, WHITE);
            }
        }
        c.disableScissor();
    }

    private static List<String> synced2plain(LyricsManager ly) {
        List<String> out = new ArrayList<>();
        for (LyricsManager.Line l : ly.synced()) out.add(l.text());
        return out;
    }

    private void sourceChips(DrawContext c, int x, int y, int w) {
        String[] names = {"All", "Spotify", "YT Music", "Local"};
        String[] vals = {"ALL", "SPOTIFY", "YOUTUBE", "LOCAL"};
        int cw = (w - 12) / 4;
        for (int i = 0; i < 4; i++) {
            int cx = x + i * (cw + 4);
            boolean act = cfg().defaultSource.equalsIgnoreCase(vals[i]);
            GlassRender.fillRound(c, cx, y, cw, 20, 10, GlassRender.argb(act ? 100 : over(cx, y, cw, 20) ? 56 : 30, 255, 255, 255));
            GlassRender.textCentered(c, textRenderer, GlassRender.fit(textRenderer, names[i], cw - 4), cx + cw / 2, y + 6, WHITE);
            String v = vals[i];
            addHit(cx, y, cw, 20, () -> {
                cfg().defaultSource = v;
                filter = Source.parse(v);
                mm.config().save();
            });
        }
    }

    // ================================================================== SPEC

    private void drawSpec(DrawContext c, int px, int py, int pw, int ph) {
        HardwareMonitor.Snapshot s = mm.hardware().snapshot();
        int gap = 10;
        int w = (pw - 2 * gap) / 3;
        specCard(c, px, py, w, ph, "CPU", s.cpuName,
                new String[]{"Usage", "Temperature"},
                new String[]{pct(s.cpuUsage), temp(s.cpuTemp)},
                s.cpuUsage);
        specCard(c, px + w + gap, py, w, ph, "GPU", s.gpuName,
                new String[]{"Usage", "Temperature", "VRAM"},
                new String[]{pct(s.gpuUsage), temp(s.gpuTemp), vram(s)},
                s.gpuUsage);
        double ramPct = s.ramTotal > 0 ? s.ramUsed * 100.0 / s.ramTotal : Double.NaN;
        specCard(c, px + 2 * (w + gap), py, pw - 2 * (w + gap), ph, "RAM", "System memory",
                new String[]{"Total", "Used", "Available", "Usage"},
                new String[]{gb(s.ramTotal), gb(s.ramUsed), gb(s.ramAvailable), pct(ramPct)},
                ramPct);
    }

    private void specCard(DrawContext c, int x, int y, int w, int h, String title, String name, String[] labels, String[] values, double bar) {
        panel(c, x, y, w, h, 20);
        GlassRender.text(c, textRenderer, title, x + 16, y + 14, WHITE);
        int ny = y + 30;
        var lines = textRenderer.wrapLines(net.minecraft.text.Text.literal(name), w - 32);
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            c.drawText(textRenderer, lines.get(i), x + 16, ny + i * 11, DIM, false);
        }
        int ry = ny + 32;
        for (int i = 0; i < labels.length; i++) {
            GlassRender.text(c, textRenderer, labels[i], x + 16, ry, DIM);
            GlassRender.textRight(c, textRenderer, values[i], x + w - 16, ry, WHITE);
            ry += 18;
        }
        int bw = w - 32;
        int by = y + h - 26;
        GlassRender.fillRound(c, x + 16, by, bw, 8, 4, GlassRender.argb(55, 255, 255, 255));
        if (!Double.isNaN(bar)) {
            int fw = (int) Math.max(8, Math.min(bw, bw * bar / 100.0));
            int col = bar > 90 ? GlassRender.argb(235, 255, 120, 120) : bar > 70 ? GlassRender.argb(235, 255, 205, 110) : GlassRender.argb(235, 150, 225, 255);
            GlassRender.fillRound(c, x + 16, by, fw, 8, 4, col);
        }
    }

    private static String pct(double v) { return Double.isNaN(v) ? "N/A" : String.format(Locale.ROOT, "%.0f%%", v); }
    private static String temp(double v) { return Double.isNaN(v) ? "N/A" : String.format(Locale.ROOT, "%.0f \u00B0C", v); }
    private static String gb(long bytes) { return bytes <= 0 ? "N/A" : String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0); }
    private static String vram(HardwareMonitor.Snapshot s) {
        if (Double.isNaN(s.vramTotalMb)) return "N/A";
        if (Double.isNaN(s.vramUsedMb)) return String.format(Locale.ROOT, "%.1f GB total", s.vramTotalMb / 1024.0);
        return String.format(Locale.ROOT, "%.1f / %.1f GB", s.vramUsedMb / 1024.0, s.vramTotalMb / 1024.0);
    }

    // ================================================================== SETTINGS

    private void drawSettings(DrawContext c, int px, int py, int pw, int ph) {
        panel(c, px, py, pw, ph, 20);
        int top = py + 8, h = ph - 16;
        float sc = Math.max(0, scrolls.getOrDefault("settings", 0f));
        int colGap = 24;
        int colW = (pw - 40 - colGap) / 2;
        int lx = px + 20, rx = lx + colW + colGap;

        int oT = clipT, oB = clipB;
        clipT = top;
        clipB = top + h;
        c.enableScissor(px + 4, top, px + pw - 4, top + h);
        int yl = top + 6 - (int) sc;
        int yr = yl;

        // left column
        GlassRender.text(c, textRenderer, "Player", lx, yl, WHITE);
        yl += 16;
        yl = toggle(c, lx, yl, colW, "Music player", () -> cfg().musicPlayerEnabled, v -> cfg().musicPlayerEnabled = v);
        yl = toggle(c, lx, yl, colW, "Dynamic Island", () -> cfg().dynamicIslandEnabled, v -> cfg().dynamicIslandEnabled = v);
        yl = toggle(c, lx, yl, colW, "Hide island when paused", () -> cfg().hideIslandWhenPaused, v -> cfg().hideIslandWhenPaused = v);
        yl = toggle(c, lx, yl, colW, "Floating lyrics", () -> cfg().lyrics3d, v -> cfg().lyrics3d = v);
        yl = toggle(c, lx, yl, colW, "Lyrics animation", () -> cfg().lyricsAnimation, v -> cfg().lyricsAnimation = v);
        yl = toggle(c, lx, yl, colW, "Audio visualizer", () -> cfg().visualizer, v -> cfg().visualizer = v);
        yl = toggle(c, lx, yl, colW, "Auto sync lyrics", () -> cfg().autoSyncLyrics, v -> cfg().autoSyncLyrics = v);
        yl += 6;
        GlassRender.text(c, textRenderer, "Appearance & audio", lx, yl, WHITE);
        yl += 16;
        yl = slider(c, lx, yl, colW, "Blur intensity", 0f, 100f, () -> (float) cfg().blur, v -> cfg().blur = Math.round(v), v -> Math.round(v) + "", () -> mm.config().save());
        float scaleShown = scalePreview != null ? scalePreview : cfg().uiScale;
        yl = slider(c, lx, yl, colW, "UI scale", 0.7f, 1.6f, () -> scaleShown, v -> scalePreview = Math.round(v * 20) / 20f, v -> String.format(Locale.ROOT, "%.2fx", v), () -> {
            if (scalePreview != null) cfg().uiScale = scalePreview;
            scalePreview = null;
            mm.config().save();
        });
        yl = slider(c, lx, yl, colW, "Animation speed", 0.25f, 2f, () -> cfg().animSpeed, v -> cfg().animSpeed = Math.round(v * 20) / 20f, v -> String.format(Locale.ROOT, "%.2fx", v), () -> mm.config().save());
        yl = slider(c, lx, yl, colW, "Music volume", 0f, 1f, () -> cfg().volume, v -> cfg().volume = v, v -> Math.round(v * 100) + "%", () -> {
            mm.config().save();
            mm.playback().applyVolumeToSpotify();
        });

        // right column
        GlassRender.text(c, textRenderer, "Default music source", rx, yr, WHITE);
        yr += 14;
        sourceChips(c, rx, yr, colW);
        yr += 32;

        GlassRender.text(c, textRenderer, "Spotify", rx, yr, WHITE);
        GlassRender.textRight(c, textRenderer, mm.spotify().isAuthorized() ? "Connected" : "Not connected", rx + colW, yr,
                mm.spotify().isAuthorized() ? GlassRender.argb(255, 120, 230, 150) : DIM);
        yr += 14;
        textField(c, Field.SPOTIFY_ID, rx, yr, colW, 22, "Spotify Client ID (developer.spotify.com)", true);
        yr += 28;
        int hw = (colW - 6) / 2;
        pillButton(c, rx, yr, hw, 22, "Connect", false, () -> {
            mm.config().save();
            mm.setStatus("Complete the login in your browser...");
            mm.spotify().authorize().whenComplete((ok, e) -> mm.setStatus(e == null ? "Spotify connected" : "Spotify: " + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage())));
        });
        pillButton(c, rx + hw + 6, yr, hw, 22, "Disconnect", false, () -> mm.spotify().disconnect());
        yr += 26;
        GlassRender.text(c, textRenderer, "Redirect URI: http://127.0.0.1:" + cfg().spotifyPort + "/callback", rx, yr, DIM);
        yr += 10;
        GlassRender.text(c, textRenderer, "Playback needs Spotify Premium + an open Spotify app", rx, yr, DIM);
        yr += 20;

        GlassRender.text(c, textRenderer, "YouTube Music", rx, yr, WHITE);
        yr += 14;
        textField(c, Field.YT_KEY, rx, yr, colW, 22, "YouTube Data API v3 key", true);
        yr += 26;
        GlassRender.text(c, textRenderer, "Search is official API; playback opens in browser", rx, yr, DIM);
        yr += 20;

        GlassRender.text(c, textRenderer, "Local music folders", rx, yr, WHITE);
        yr += 14;
        for (String f : new ArrayList<>(cfg().musicFolders)) {
            GlassRender.text(c, textRenderer, GlassRender.fit(textRenderer, f, colW - 24), rx, yr + 2, DIM);
            GlassRender.text(c, textRenderer, "x", rx + colW - 10, yr + 2, WHITE);
            addHit(rx + colW - 18, yr - 2, 18, 14, () -> {
                cfg().musicFolders.remove(f);
                mm.config().save();
            });
            yr += 14;
        }
        textField(c, Field.FOLDER, rx, yr, colW - 70, 22, "C:\\Users\\you\\Music", false);
        pillButton(c, rx + colW - 64, yr, 64, 22, "Add", false, this::addFolder);
        yr += 28;
        pillButton(c, rx, yr, colW, 22, mm.local().isScanning() ? "Scanning..." : "Scan folders now", false,
                () -> mm.local().scan().thenAccept(n -> mm.setStatus(n + " local tracks found")));
        yr += 32;

        GlassRender.text(c, textRenderer, "Keyboard shortcuts (change in Options > Controls)", rx, yr, WHITE);
        yr += 14;
        UIManager u = mm.ui();
        String[][] keys = {
                {"Open / close GUI", u.keyOpen().getBoundKeyLocalizedText().getString()},
                {"Play / pause", u.keyPlayPause().getBoundKeyLocalizedText().getString()},
                {"Next / previous", u.keyNext().getBoundKeyLocalizedText().getString() + " / " + u.keyPrev().getBoundKeyLocalizedText().getString()},
                {"Interact with island", u.keyIsland().getBoundKeyLocalizedText().getString()},
                {"Media keys (Windows)", "Play/Pause, Next, Previous"},
        };
        for (String[] k : keys) {
            GlassRender.text(c, textRenderer, k[0], rx, yr, DIM);
            GlassRender.textRight(c, textRenderer, k[1], rx + colW, yr, WHITE);
            yr += 13;
        }

        c.disableScissor();
        clipT = oT;
        clipB = oB;

        int content = Math.max(yl, yr) + (int) sc - top + 10;
        Area a = new Area();
        a.x = px; a.y = top; a.w = pw; a.h = h; a.content = content; a.key = "settings";
        areas.add(a);
        scrolls.put("settings", Math.min(sc, Math.max(0, content - h)));
        if (content > h) {
            int th = Math.max(16, h * h / content);
            int ty = top + (int) ((h - th) * (sc / Math.max(1, content - h)));
            GlassRender.fillRound(c, px + pw - 8, ty, 3, th, 2, GlassRender.argb(110, 255, 255, 255));
        }
    }

    private void addFolder() {
        String f = folderInput.trim();
        if (f.isEmpty()) return;
        if (!java.nio.file.Files.isDirectory(java.nio.file.Path.of(f))) {
            mm.setStatus("Folder not found: " + f);
            return;
        }
        if (!cfg().musicFolders.contains(f)) cfg().musicFolders.add(f);
        folderInput = "";
        mm.config().save();
        mm.local().scan().thenAccept(n -> mm.setStatus(n + " local tracks found"));
    }

    private int toggle(DrawContext c, int x, int y, int w, String label, BooleanSupplier get, Consumer<Boolean> set) {
        boolean on = get.getAsBoolean();
        GlassRender.text(c, textRenderer, label, x, y + 5, WHITE);
        int tw = 28, th = 14, tx = x + w - tw;
        GlassRender.fillRound(c, tx, y + 2, tw, th, th / 2, on ? GlassRender.argb(220, 110, 210, 140) : GlassRender.argb(70, 255, 255, 255));
        int kx = on ? tx + tw - th + 1 : tx + 1;
        GlassRender.fillRound(c, kx, y + 3, th - 2, th - 2, (th - 2) / 2, WHITE);
        addHit(x, y, w, 20, () -> {
            set.accept(!on);
            mm.config().save();
        });
        return y + 22;
    }

    private int slider(DrawContext c, int x, int y, int w, String label, float min, float max,
                       Supplier<Float> get, Consumer<Float> set, java.util.function.Function<Float, String> fmt, Runnable onRelease) {
        float v = get.get();
        GlassRender.text(c, textRenderer, label, x, y, WHITE);
        GlassRender.textRight(c, textRenderer, fmt.apply(v), x + w, y, DIM);
        int ty = y + 15;
        float f = (v - min) / (max - min);
        f = Math.max(0, Math.min(1, f));
        GlassRender.fillRound(c, x, ty, w, 4, 2, GlassRender.argb(65, 255, 255, 255));
        GlassRender.fillRound(c, x, ty, Math.max(4, Math.round(w * f)), 4, 2, GlassRender.argb(230, 255, 255, 255));
        int kx = x + Math.round((w - 8) * f);
        GlassRender.fillRound(c, kx, ty - 3, 10, 10, 5, WHITE);
        Hit h = addHit(x, y + 8, w, 18, null);
        if (h != null) {
            h.drag = fr -> set.accept(min + (max - min) * (float) fr);
            h.release = onRelease;
        }
        return y + 32;
    }

    // ================================================================== input

    private Hit hitAt(double sx, double sy) {
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (sx >= h.x && sx < h.x + h.w && sy >= h.y && sy < h.y + h.h) return h;
        }
        return null;
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        float s = cfg().uiScale;
        double x = click.x() / s, y = click.y() / s;
        focus = Field.NONE;
        Hit h = hitAt(x, y);
        if (h == null) return true;
        if (h.click != null) h.click.run();
        if (h.drag != null) {
            dragHit = h;
            h.drag.accept(Math.max(0, Math.min(1, (x - h.x) / h.w)));
        }
        return true;
    }

    @Override
    public boolean mouseDragged(Click click, double offsetX, double offsetY) {
        if (dragHit != null && dragHit.drag != null) {
            double x = click.x() / cfg().uiScale;
            dragHit.drag.accept(Math.max(0, Math.min(1, (x - dragHit.x) / dragHit.w)));
            return true;
        }
        return super.mouseDragged(click, offsetX, offsetY);
    }

    @Override
    public boolean mouseReleased(Click click) {
        if (dragHit != null) {
            Hit h = dragHit;
            dragHit = null;
            if (h.release != null) h.release.run();
            return true;
        }
        return super.mouseReleased(click);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        double x = mouseX / cfg().uiScale, y = mouseY / cfg().uiScale;
        for (int i = areas.size() - 1; i >= 0; i--) {
            Area a = areas.get(i);
            if (x >= a.x && x < a.x + a.w && y >= a.y && y < a.y + a.h) {
                float cur = scrolls.getOrDefault(a.key, 0f);
                scrolls.put(a.key, Math.max(0, Math.min(Math.max(0, a.content - a.h), cur - (float) vertical * 28f)));
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean charTyped(CharInput input) {
        if (focus == Field.NONE) return false;
        int cp = input.codepoint();
        if (cp < 32 || cp == 127) return true;
        fieldSet(focus, fieldGet(focus) + new String(Character.toChars(cp)));
        return true;
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        int key = input.key();
        if (focus != Field.NONE) {
            Field f = focus;
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                focus = Field.NONE;
                mm.config().save();
                return true;
            }
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                String v = fieldGet(f);
                if (!v.isEmpty()) fieldSet(f, v.substring(0, v.length() - 1));
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (f == Field.SEARCH) triggerSearch();
                else if (f == Field.FOLDER) addFolder();
                focus = Field.NONE;
                mm.config().save();
                return true;
            }
            long win = client.getWindow().getHandle();
            boolean ctrl = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                    || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS
                    || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_LEFT_SUPER) == GLFW.GLFW_PRESS;
            if (key == GLFW.GLFW_KEY_V && ctrl) {
                String clip = client.keyboard.getClipboard();
                if (clip != null) fieldSet(f, fieldGet(f) + clip.replaceAll("[\\r\\n\\t]", "").trim());
                return true;
            }
            return true; // swallow everything else (including M) while typing
        }
        if (key == GLFW.GLFW_KEY_ESCAPE || mm.ui().keyOpen().matchesKey(input)) {
            close();
            return true;
        }
        if (key == GLFW.GLFW_KEY_SPACE) {
            mm.togglePlay();
            return true;
        }
        if (mm.ui().keyNext().matchesKey(input)) { mm.next(); return true; }
        if (mm.ui().keyPrev().matchesKey(input)) { mm.previous(); return true; }
        return super.keyPressed(input);
    }
}
