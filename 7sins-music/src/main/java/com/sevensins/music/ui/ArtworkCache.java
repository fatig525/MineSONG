package com.sevensins.music.ui;

import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;
import com.sevensins.music.util.Id3;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import javax.imageio.ImageIO;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Downloads / extracts album art off-thread, decodes it to a 128x128 image, and uploads it to the GPU
 * on the render thread. Textures are cached (LRU) and destroyed on eviction to avoid leaks.
 */
public final class ArtworkCache {
    private static final int SIZE = 128;
    private static final int MAX_TEXTURES = 120;

    private final Map<String, Identifier> ready = new ConcurrentHashMap<>();
    private final Map<String, NativeImage> pending = new ConcurrentHashMap<>();
    private final Set<String> loading = ConcurrentHashMap.newKeySet();
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private final Deque<String> order = new ArrayDeque<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ExecutorService exec = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "7sins-artwork");
        t.setDaemon(true);
        return t;
    });

    /** Render thread only. Returns the texture id, or null while it is still loading / unavailable. */
    public Identifier get(Track t) {
        if (t == null) return null;
        String key = t.cacheKey();
        Identifier id = ready.get(key);
        if (id != null) return id;
        uploadPending();
        id = ready.get(key);
        if (id != null) return id;
        if (!failed.contains(key) && loading.add(key)) {
            exec.execute(() -> load(t, key));
        }
        return null;
    }

    private void load(Track t, String key) {
        try {
            byte[] bytes = null;
            if (t.artworkUrl != null && !t.artworkUrl.isEmpty()) {
                HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(t.artworkUrl))
                        .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                if (r.statusCode() / 100 == 2) bytes = r.body();
            } else if (t.source == Source.LOCAL && t.uri.toLowerCase().endsWith(".mp3")) {
                bytes = Id3.read(Path.of(t.uri), true).art;
            }
            if (bytes == null) {
                failed.add(key);
                return;
            }
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(bytes));
            if (src == null) {
                failed.add(key);
                return;
            }
            BufferedImage sq = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = sq.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            int side = Math.min(src.getWidth(), src.getHeight());
            int sx = (src.getWidth() - side) / 2;
            int sy = (src.getHeight() - side) / 2;
            g.drawImage(src, 0, 0, SIZE, SIZE, sx, sy, sx + side, sy + side, null);
            g.dispose();
            NativeImage img = new NativeImage(NativeImage.Format.RGBA, SIZE, SIZE, false);
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    img.setColorArgb(x, y, sq.getRGB(x, y));
                }
            }
            pending.put(key, img);
        } catch (Exception e) {
            failed.add(key);
        } finally {
            loading.remove(key);
        }
    }

    private void uploadPending() {
        if (pending.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        int n = 0;
        for (String key : pending.keySet()) {
            NativeImage img = pending.remove(key);
            if (img == null) continue;
            Identifier id = Identifier.of("sevensins_music", "art/" + Integer.toHexString(key.hashCode()) + "_" + key.length());
            mc.getTextureManager().registerTexture(id, new NativeImageBackedTexture(() -> "7sins_art", img));
            ready.put(key, id);
            order.addLast(key);
            while (order.size() > MAX_TEXTURES) {
                String old = order.pollFirst();
                Identifier oid = ready.remove(old);
                if (oid != null) mc.getTextureManager().destroyTexture(oid);
            }
            if (++n >= 3) break; // spread uploads across frames
        }
    }

    public void shutdown() {
        exec.shutdownNow();
    }
}
