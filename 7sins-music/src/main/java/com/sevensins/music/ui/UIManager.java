package com.sevensins.music.ui;

import com.sevensins.music.manager.MusicManager;
import com.sevensins.music.manager.LyricsManager;
import com.sevensins.music.model.Track;
import com.sevensins.music.util.MediaKeys;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

/** Owns keybinds, HUD rendering (Dynamic Island + floating lyrics), screen opening and artwork. */
public final class UIManager {
    private final MusicManager mm;
    private final ArtworkCache artwork = new ArtworkCache();

    private KeyBinding keyOpen, keyIsland, keyPlayPause, keyNext, keyPrev;

    private int lyricIndex = -2;
    private long lyricChangedAt;

    public UIManager(MusicManager mm) {
        this.mm = mm;
    }

    public ArtworkCache artwork() { return artwork; }

    public void register() {
        KeyBinding.Category cat = KeyBinding.Category.create(Identifier.of("sevensins_music", "main"));
        keyOpen = reg("open", GLFW.GLFW_KEY_M, cat);
        keyIsland = reg("island", GLFW.GLFW_KEY_N, cat);
        keyPlayPause = reg("playpause", GLFW.GLFW_KEY_BACKSLASH, cat);
        keyNext = reg("next", GLFW.GLFW_KEY_RIGHT_BRACKET, cat);
        keyPrev = reg("previous", GLFW.GLFW_KEY_LEFT_BRACKET, cat);

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);

        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
                Identifier.of("sevensins_music", "hud"), (ctx, tickCounter) -> {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc.player == null) return;
                    mm.island().render(ctx, mc);
                    renderLyrics(ctx, mc);
                });
    }

    private KeyBinding reg(String name, int key, KeyBinding.Category cat) {
        return KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.sevensins_music." + name, InputUtil.Type.KEYSYM, key, cat));
    }

    public KeyBinding keyOpen() { return keyOpen; }
    public KeyBinding keyIsland() { return keyIsland; }
    public KeyBinding keyPlayPause() { return keyPlayPause; }
    public KeyBinding keyNext() { return keyNext; }
    public KeyBinding keyPrev() { return keyPrev; }

    private void tick(MinecraftClient mc) {
        mm.playback().tickVisual();
        MediaKeys.poll(mm);
        if (mc.player == null) return;

        // wasPressed() is only fed while no screen has focus; the MusicScreen handles M itself
        while (keyOpen.wasPressed()) {
            if (mm.cfg().musicPlayerEnabled) openMain();
        }
        while (keyIsland.wasPressed()) {
            if (mm.cfg().dynamicIslandEnabled && mc.currentScreen == null) mc.setScreen(new IslandScreen());
        }
        while (keyPlayPause.wasPressed()) mm.togglePlay();
        while (keyNext.wasPressed()) mm.next();
        while (keyPrev.wasPressed()) mm.previous();
    }

    public void openMain() {
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> mc.setScreen(new MusicScreen()));
    }

    // ------------------------------------------------------------------ floating lyrics

    private void renderLyrics(DrawContext ctx, MinecraftClient mc) {
        var cfg = mm.cfg();
        var pb = mm.playback();
        if (!cfg.lyrics3d || !cfg.musicPlayerEnabled || pb.current() == null || !pb.isPlaying()) return;
        if (mc.currentScreen instanceof MusicScreen || mc.options.hudHidden) return;
        LyricsManager ly = mm.lyrics();
        if (!ly.hasSynced() || !cfg.autoSyncLyrics) return;

        int idx = ly.indexAt(pb.position());
        if (idx != lyricIndex) {
            lyricIndex = idx;
            lyricChangedAt = System.currentTimeMillis();
        }
        String line = ly.lineAt(idx);
        if (line.isBlank()) return;

        float age = Math.min(1f, (System.currentTimeMillis() - lyricChangedAt) / (cfg.lyricsAnimation ? 350f / Math.max(0.2f, cfg.animSpeed) : 1f));
        float e = 1f - (1f - age) * (1f - age);
        float scale = cfg.lyricsAnimation ? 1.25f + 0.2f * e : 1.4f;
        float rise = cfg.lyricsAnimation ? (1f - e) * 8f : 0f;
        float bob = cfg.lyricsAnimation ? (float) Math.sin(System.currentTimeMillis() / 900.0) * 1.2f : 0f;

        var tr = mc.textRenderer;
        int sw = ctx.getScaledWindowWidth();
        int sh = ctx.getScaledWindowHeight();
        String s = line.length() > 70 ? line.substring(0, 67) + "..." : line;
        int tw = tr.getWidth(s);

        var m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(sw / 2f, sh * 0.22f + rise + bob);
        m.scale(scale, scale);
        int pad = 6;
        GlassRender.fillRound(ctx, -tw / 2 - pad, -4, tw + pad * 2, 17, 8, GlassRender.argb(Math.round(70 * e), 12, 16, 28));
        ctx.drawText(tr, s, -tw / 2 + 1, 1, GlassRender.argb(Math.round(110 * e), 0, 0, 0), false);
        ctx.drawText(tr, s, -tw / 2, 0, GlassRender.argb(Math.round(255 * e), 255, 255, 255), false);
        m.popMatrix();
    }

    // ------------------------------------------------------------------ shared drawing

    public void drawArt(DrawContext ctx, Track t, int x, int y, int size) {
        Identifier id = artwork.get(t);
        if (id == null) {
            GlassRender.fillRound(ctx, x, y, size, size, Math.max(3, size / 6), GlassRender.argb(90, 150, 160, 200));
            var tr = MinecraftClient.getInstance().textRenderer;
            GlassRender.textCentered(ctx, tr, "♪", x + size / 2, y + size / 2 - 4, GlassRender.argb(200, 255, 255, 255));
            return;
        }
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, id, x, y, 0f, 0f, size, size, 128, 128, 128, 128);
    }
}
