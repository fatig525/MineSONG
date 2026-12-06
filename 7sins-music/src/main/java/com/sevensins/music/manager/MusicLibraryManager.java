package com.sevensins.music.manager;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.sevensins.music.model.Track;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Favorites, recently played and local playlists - persisted to config/sevensins_music_library.json. */
public final class MusicLibraryManager {
    private static final int MAX_RECENT = 60;

    private static final class Data {
        List<Track> favorites = new ArrayList<>();
        List<Track> recent = new ArrayList<>();
        Map<String, List<Track>> playlists = new LinkedHashMap<>();
    }

    private final Path file = FabricLoader.getInstance().getConfigDir().resolve("sevensins_music_library.json");
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private Data data = new Data();

    public synchronized void load() {
        try {
            if (Files.exists(file)) {
                Data d = gson.fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
                if (d != null) {
                    if (d.favorites == null) d.favorites = new ArrayList<>();
                    if (d.recent == null) d.recent = new ArrayList<>();
                    if (d.playlists == null) d.playlists = new LinkedHashMap<>();
                    data = d;
                }
            }
        } catch (Exception e) {
            System.err.println("[7Sins Music] Could not read library: " + e);
        }
    }

    public synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, gson.toJson(data), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("[7Sins Music] Could not save library: " + e);
        }
    }

    public synchronized List<Track> favorites() { return new ArrayList<>(data.favorites); }
    public synchronized List<Track> recent() { return new ArrayList<>(data.recent); }
    public synchronized List<String> playlistNames() { return new ArrayList<>(data.playlists.keySet()); }
    public synchronized List<Track> playlist(String name) {
        return new ArrayList<>(data.playlists.getOrDefault(name, List.of()));
    }

    public synchronized boolean isFavorite(Track t) { return data.favorites.contains(t); }

    public synchronized void toggleFavorite(Track t) {
        if (!data.favorites.remove(t)) data.favorites.add(0, t);
        save();
    }

    public synchronized void addRecent(Track t) {
        if (t.kind != Track.Kind.TRACK) return;
        data.recent.remove(t);
        data.recent.add(0, t);
        while (data.recent.size() > MAX_RECENT) data.recent.remove(data.recent.size() - 1);
        save();
    }

    public synchronized String createPlaylist() {
        int n = data.playlists.size() + 1;
        String name = "Playlist " + n;
        while (data.playlists.containsKey(name)) name = "Playlist " + (++n);
        data.playlists.put(name, new ArrayList<>());
        save();
        return name;
    }

    public synchronized void deletePlaylist(String name) {
        data.playlists.remove(name);
        save();
    }

    public synchronized void addToPlaylist(String name, Track t) {
        List<Track> l = data.playlists.get(name);
        if (l != null && t.kind == Track.Kind.TRACK && !l.contains(t)) {
            l.add(t);
            save();
        }
    }

    public synchronized void removeFromPlaylist(String name, Track t) {
        List<Track> l = data.playlists.get(name);
        if (l != null && l.remove(t)) save();
    }
}
