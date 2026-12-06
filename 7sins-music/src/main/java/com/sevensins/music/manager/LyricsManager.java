package com.sevensins.music.manager;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sevensins.music.model.Track;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fetches time-synced lyrics from the public LRCLIB service (no API key). */
public final class LyricsManager {
    public record Line(long timeMs, String text) {}

    private static final Pattern LRC = Pattern.compile("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]\\s*(.*)");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "7sins-lyrics");
        t.setDaemon(true);
        return t;
    });
    private volatile List<Line> synced = List.of();
    private volatile List<String> plain = List.of();
    private volatile String forKey = "";
    private volatile boolean loading;

    public boolean isLoading() { return loading; }
    public boolean hasSynced() { return !synced.isEmpty(); }
    public boolean hasAny() { return !synced.isEmpty() || !plain.isEmpty(); }
    public List<Line> synced() { return synced; }
    public List<String> plain() { return plain; }

    public void load(Track t) {
        if (t == null || t.kind != Track.Kind.TRACK) {
            synced = List.of();
            plain = List.of();
            return;
        }
        final String key = t.cacheKey();
        forKey = key;
        synced = List.of();
        plain = List.of();
        loading = true;
        exec.submit(() -> {
            try {
                String url = "https://lrclib.net/api/get?track_name=" + enc(t.title) + "&artist_name=" + enc(t.artist)
                        + (t.album == null || t.album.isEmpty() ? "" : "&album_name=" + enc(t.album))
                        + (t.durationMs > 0 ? "&duration=" + (t.durationMs / 1000) : "");
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url))
                        .header("User-Agent", "7SinsMusic/1.0 (Minecraft Fabric mod)")
                        .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
                if (!key.equals(forKey)) return;
                if (r.statusCode() / 100 == 2) {
                    JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
                    if (o.has("syncedLyrics") && !o.get("syncedLyrics").isJsonNull()) {
                        synced = parse(o.get("syncedLyrics").getAsString());
                    }
                    if (o.has("plainLyrics") && !o.get("plainLyrics").isJsonNull()) {
                        List<String> p = new ArrayList<>();
                        for (String s : o.get("plainLyrics").getAsString().split("\\R")) p.add(s);
                        plain = p;
                    }
                }
            } catch (Exception ignored) {
                // lyrics are optional
            } finally {
                if (key.equals(forKey)) loading = false;
            }
        });
    }

    private static List<Line> parse(String lrc) {
        List<Line> out = new ArrayList<>();
        for (String raw : lrc.split("\\R")) {
            Matcher m = LRC.matcher(raw.trim());
            if (!m.matches()) continue;
            long ms = Long.parseLong(m.group(1)) * 60_000L + Long.parseLong(m.group(2)) * 1000L;
            if (m.group(3) != null) {
                String f = (m.group(3) + "00").substring(0, 3);
                ms += Long.parseLong(f);
            }
            out.add(new Line(ms, m.group(4)));
        }
        return out;
    }

    /** Index of the line active at the given position, or -1. */
    public int indexAt(long positionMs) {
        List<Line> l = synced;
        int idx = -1;
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).timeMs() <= positionMs) idx = i; else break;
        }
        return idx;
    }

    public String lineAt(int idx) {
        List<Line> l = synced;
        return idx >= 0 && idx < l.size() ? l.get(idx).text() : "";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    public void shutdown() { exec.shutdownNow(); }
}
