package com.sevensins.music.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sevensins.music.config.ConfigManager;
import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;
import com.sevensins.music.util.Browser;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Spotify via the official Web API:
 *  - Authorization Code + PKCE (no client secret needed, loopback redirect)
 *  - Search for tracks / artists / albums / playlists
 *  - Playback through Spotify Connect (the official remote-control path): audio plays in the
 *    user's own Spotify app/device. Requires Spotify Premium. The Web API does not hand out audio.
 */
public final class SpotifyProvider implements MusicProvider {
    private static final String SCOPES =
            "user-read-playback-state user-modify-playback-state user-read-currently-playing";

    public static final class PlayerState {
        public boolean playing;
        public long progressMs;
        public Track item;
    }

    private final ConfigManager config;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private volatile String accessToken;
    private volatile long expiresAtMs;
    private HttpServer server;

    public SpotifyProvider(ConfigManager config) {
        this.config = config;
    }

    @Override public Source source() { return Source.SPOTIFY; }

    @Override
    public boolean isReady() {
        return isAuthorized();
    }

    @Override
    public String notReadyReason() {
        if (config.get().spotifyClientId.isBlank()) return "Spotify: set your Client ID in Settings";
        return "Spotify: not connected - use Connect Spotify in Settings";
    }

    public boolean isAuthorized() {
        return !config.get().spotifyClientId.isBlank() && !config.get().spotifyRefreshToken.isBlank();
    }

    // ------------------------------------------------------------------ OAuth (PKCE)

    public synchronized CompletableFuture<Boolean> authorize() {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        String clientId = config.get().spotifyClientId.trim();
        if (clientId.isEmpty()) {
            result.completeExceptionally(new IllegalStateException("Enter your Spotify Client ID first"));
            return result;
        }
        try {
            stopServer();
            int port = config.get().spotifyPort;
            String redirect = "http://127.0.0.1:" + port + "/callback";
            String verifier = randomUrlSafe(64);
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            String state = randomUrlSafe(16);

            server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0);
            server.createContext("/callback", ex -> {
                Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
                String msg;
                try {
                    if (!state.equals(q.get("state")) || q.get("code") == null) {
                        throw new IOException("Authorization was denied or the state did not match");
                    }
                    exchange("grant_type=authorization_code&code=" + enc(q.get("code"))
                            + "&redirect_uri=" + enc(redirect) + "&client_id=" + enc(clientId)
                            + "&code_verifier=" + enc(verifier));
                    msg = "Spotify connected. You can close this tab and go back to Minecraft.";
                    result.complete(true);
                } catch (Exception e) {
                    msg = "Spotify connection failed: " + e.getMessage();
                    result.completeExceptionally(e);
                }
                byte[] body = ("<html><body style='font-family:sans-serif;background:#111;color:#fff;padding:40px'><h2>7Sins Music</h2><p>"
                        + msg + "</p></body></html>").getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
                ex.close();
                stopServerLater();
            });
            server.start();

            Browser.open("https://accounts.spotify.com/authorize?response_type=code&client_id=" + enc(clientId)
                    + "&scope=" + enc(SCOPES) + "&redirect_uri=" + enc(redirect)
                    + "&state=" + state + "&code_challenge_method=S256&code_challenge=" + challenge);

            result.orTimeout(5, java.util.concurrent.TimeUnit.MINUTES)
                    .whenComplete((v, e) -> stopServerLater());
        } catch (Exception e) {
            stopServer();
            result.completeExceptionally(e);
        }
        return result;
    }

    private void stopServerLater() {
        Thread t = new Thread(() -> {
            try { Thread.sleep(500); } catch (InterruptedException ignored) { }
            stopServer();
        }, "7sins-spotify-auth-stop");
        t.setDaemon(true);
        t.start();
    }

    private synchronized void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    public void disconnect() {
        config.get().spotifyRefreshToken = "";
        accessToken = null;
        config.save();
    }

    private void exchange(String form) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://accounts.spotify.com/api/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) throw new IOException("Token endpoint returned HTTP " + r.statusCode());
        JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
        accessToken = o.get("access_token").getAsString();
        expiresAtMs = System.currentTimeMillis() + o.get("expires_in").getAsLong() * 1000L;
        if (o.has("refresh_token")) {
            config.get().spotifyRefreshToken = o.get("refresh_token").getAsString();
            config.save();
        }
    }

    private synchronized String token() throws IOException, InterruptedException {
        if (!isAuthorized()) throw new IOException(notReadyReason());
        if (accessToken == null || System.currentTimeMillis() > expiresAtMs - 30_000) {
            exchange("grant_type=refresh_token&refresh_token=" + enc(config.get().spotifyRefreshToken)
                    + "&client_id=" + enc(config.get().spotifyClientId.trim()));
        }
        return accessToken;
    }

    // ------------------------------------------------------------------ API helper

    private JsonElement api(String method, String path, String body) throws IOException, InterruptedException {
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("https://api.spotify.com/v1" + path))
                    .header("Authorization", "Bearer " + token())
                    .timeout(Duration.ofSeconds(15));
            if (body != null) b.header("Content-Type", "application/json");
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            int c = r.statusCode();
            if (c == 401 && attempt == 0) { accessToken = null; continue; }
            if (c == 204 || r.body() == null || r.body().isBlank()) {
                if (c / 100 == 2) return null;
            }
            if (c == 404) throw new IOException("No active Spotify device - open Spotify on your PC or phone first");
            if (c == 403) throw new IOException("Spotify Premium is required for remote playback control");
            if (c / 100 != 2) throw new IOException("Spotify API error HTTP " + c);
            return JsonParser.parseString(r.body());
        }
        throw new IOException("Spotify authorization expired");
    }

    // ------------------------------------------------------------------ search

    @Override
    public CompletableFuture<List<Track>> search(String query, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                int per = Math.max(3, limit / 2);
                JsonObject root = api("GET", "/search?type=track,artist,album,playlist&limit=" + per
                        + "&q=" + enc(query), null).getAsJsonObject();
                List<Track> out = new ArrayList<>();
                for (JsonElement e : items(root, "tracks")) {
                    if (e.isJsonObject()) out.add(mapTrack(e.getAsJsonObject()));
                }
                for (JsonElement e : items(root, "artists")) {
                    if (!e.isJsonObject()) continue;
                    JsonObject o = e.getAsJsonObject();
                    Track t = base(o, Track.Kind.ARTIST);
                    t.artist = "Artist";
                    t.artworkUrl = image(o);
                    out.add(t);
                }
                for (JsonElement e : items(root, "albums")) {
                    if (!e.isJsonObject()) continue;
                    JsonObject o = e.getAsJsonObject();
                    Track t = base(o, Track.Kind.ALBUM);
                    t.artist = firstArtist(o);
                    t.album = t.title;
                    t.artworkUrl = image(o);
                    out.add(t);
                }
                for (JsonElement e : items(root, "playlists")) {
                    if (!e.isJsonObject()) continue;
                    JsonObject o = e.getAsJsonObject();
                    Track t = base(o, Track.Kind.PLAYLIST);
                    t.artist = o.has("owner") && o.get("owner").isJsonObject() && o.getAsJsonObject("owner").has("display_name")
                            && !o.getAsJsonObject("owner").get("display_name").isJsonNull()
                            ? o.getAsJsonObject("owner").get("display_name").getAsString() : "Playlist";
                    t.artworkUrl = image(o);
                    out.add(t);
                }
                return out;
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        });
    }

    private static JsonArray items(JsonObject root, String key) {
        if (root.has(key) && root.get(key).isJsonObject() && root.getAsJsonObject(key).has("items")) {
            return root.getAsJsonObject(key).getAsJsonArray("items");
        }
        return new JsonArray();
    }

    private static Track base(JsonObject o, Track.Kind kind) {
        Track t = new Track();
        t.source = Source.SPOTIFY;
        t.kind = kind;
        t.id = str(o, "id");
        t.uri = str(o, "uri");
        t.title = str(o, "name");
        return t;
    }

    static Track mapTrack(JsonObject o) {
        Track t = base(o, Track.Kind.TRACK);
        t.artist = firstArtist(o);
        if (o.has("duration_ms") && !o.get("duration_ms").isJsonNull()) t.durationMs = o.get("duration_ms").getAsLong();
        if (o.has("album") && o.get("album").isJsonObject()) {
            JsonObject a = o.getAsJsonObject("album");
            t.album = str(a, "name");
            t.artworkUrl = image(a);
        }
        return t;
    }

    private static String firstArtist(JsonObject o) {
        if (o.has("artists") && o.get("artists").isJsonArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonElement a : o.getAsJsonArray("artists")) {
                if (!a.isJsonObject()) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(str(a.getAsJsonObject(), "name"));
            }
            return sb.toString();
        }
        return "";
    }

    private static String image(JsonObject o) {
        if (o.has("images") && o.get("images").isJsonArray() && o.getAsJsonArray("images").size() > 0) {
            JsonArray a = o.getAsJsonArray("images");
            JsonElement pick = a.get(Math.min(1, a.size() - 1));
            if (pick.isJsonObject() && pick.getAsJsonObject().has("url")) return pick.getAsJsonObject().get("url").getAsString();
        }
        return null;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    // ------------------------------------------------------------------ playback (Spotify Connect)

    public void play(Track t) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        if (t.kind == Track.Kind.TRACK) {
            JsonArray uris = new JsonArray();
            uris.add(t.uri);
            body.add("uris", uris);
        } else {
            body.addProperty("context_uri", t.uri);
        }
        api("PUT", "/me/player/play", body.toString());
    }

    public void resume() throws IOException, InterruptedException { api("PUT", "/me/player/play", null); }
    public void pause() throws IOException, InterruptedException { api("PUT", "/me/player/pause", null); }
    public void next() throws IOException, InterruptedException { api("POST", "/me/player/next", null); }
    public void previous() throws IOException, InterruptedException { api("POST", "/me/player/previous", null); }
    public void seek(long ms) throws IOException, InterruptedException { api("PUT", "/me/player/seek?position_ms=" + ms, null); }
    public void setVolume(int percent) throws IOException, InterruptedException {
        api("PUT", "/me/player/volume?volume_percent=" + Math.max(0, Math.min(100, percent)), null);
    }

    public PlayerState playerState() throws IOException, InterruptedException {
        JsonElement e = api("GET", "/me/player", null);
        if (e == null || !e.isJsonObject()) return null;
        JsonObject o = e.getAsJsonObject();
        PlayerState s = new PlayerState();
        s.playing = o.has("is_playing") && o.get("is_playing").getAsBoolean();
        s.progressMs = o.has("progress_ms") && !o.get("progress_ms").isJsonNull() ? o.get("progress_ms").getAsLong() : 0;
        if (o.has("item") && o.get("item").isJsonObject()) s.item = mapTrack(o.getAsJsonObject("item"));
        return s;
    }

    // ------------------------------------------------------------------ utils

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String randomUrlSafe(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        String s = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        return s.length() > bytes ? s.substring(0, bytes) : s;
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String p : raw.split("&")) {
            int i = p.indexOf('=');
            if (i > 0) m.put(URLDecoder.decode(p.substring(0, i), StandardCharsets.UTF_8),
                    URLDecoder.decode(p.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }
}
