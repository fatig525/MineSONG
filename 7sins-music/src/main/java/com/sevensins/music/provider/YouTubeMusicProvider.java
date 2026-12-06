package com.sevensins.music.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sevensins.music.config.ConfigManager;
import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;
import com.sevensins.music.util.Browser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * YouTube Music through the official YouTube Data API v3 (user supplies an API key; no scraping).
 * Google does not offer an API that streams audio to third-party apps, so playback is handed to
 * the official music.youtube.com player in the user's browser.
 */
public final class YouTubeMusicProvider implements MusicProvider {
    private final ConfigManager config;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public YouTubeMusicProvider(ConfigManager config) {
        this.config = config;
    }

    @Override public Source source() { return Source.YOUTUBE; }
    @Override public boolean isReady() { return !config.get().youtubeApiKey.isBlank(); }
    @Override public String notReadyReason() { return "YouTube Music: set a YouTube Data API key in Settings"; }

    @Override
    public CompletableFuture<List<Track>> search(String query, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String key = config.get().youtubeApiKey.trim();
                JsonObject res = get("https://www.googleapis.com/youtube/v3/search?part=snippet&type=video"
                        + "&videoCategoryId=10&maxResults=" + Math.min(limit, 25)
                        + "&q=" + enc(query) + "&key=" + enc(key));
                List<Track> out = new ArrayList<>();
                StringBuilder ids = new StringBuilder();
                JsonArray items = res.has("items") ? res.getAsJsonArray("items") : new JsonArray();
                for (JsonElement e : items) {
                    JsonObject o = e.getAsJsonObject();
                    if (!o.has("id") || !o.getAsJsonObject("id").has("videoId")) continue;
                    String vid = o.getAsJsonObject("id").get("videoId").getAsString();
                    JsonObject sn = o.getAsJsonObject("snippet");
                    Track t = new Track();
                    t.source = Source.YOUTUBE;
                    t.id = vid;
                    t.uri = "https://music.youtube.com/watch?v=" + vid;
                    t.title = unescape(sn.get("title").getAsString());
                    t.artist = sn.get("channelTitle").getAsString().replace(" - Topic", "");
                    if (sn.has("thumbnails")) {
                        JsonObject th = sn.getAsJsonObject("thumbnails");
                        for (String k : new String[]{"medium", "high", "default"}) {
                            if (th.has(k)) { t.artworkUrl = th.getAsJsonObject(k).get("url").getAsString(); break; }
                        }
                    }
                    out.add(t);
                    if (ids.length() > 0) ids.append(',');
                    ids.append(vid);
                }
                if (!out.isEmpty()) {
                    try {
                        JsonObject det = get("https://www.googleapis.com/youtube/v3/videos?part=contentDetails&id="
                                + ids + "&key=" + enc(key));
                        Map<String, Long> dur = new HashMap<>();
                        for (JsonElement e : det.getAsJsonArray("items")) {
                            JsonObject o = e.getAsJsonObject();
                            dur.put(o.get("id").getAsString(),
                                    Duration.parse(o.getAsJsonObject("contentDetails").get("duration").getAsString()).toMillis());
                        }
                        for (Track t : out) t.durationMs = dur.getOrDefault(t.id, 0L);
                    } catch (Exception ignored) {
                        // durations are optional
                    }
                }
                return out;
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        });
    }

    /** Opens the official YouTube Music player for this track. */
    public void play(Track t) {
        Browser.open(t.uri);
    }

    private JsonObject get(String url) throws IOException, InterruptedException {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() == 403) throw new IOException("YouTube API quota exceeded or key invalid");
        if (r.statusCode() / 100 != 2) throw new IOException("YouTube API error HTTP " + r.statusCode());
        return JsonParser.parseString(r.body()).getAsJsonObject();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">");
    }
}
