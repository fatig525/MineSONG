package com.sevensins.music.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Persists all user settings to config/sevensins_music.json. */
public final class ConfigManager {

    public static class Data {
        public boolean musicPlayerEnabled = true;
        public boolean dynamicIslandEnabled = true;
        public boolean lyrics3d = true;
        public boolean lyricsAnimation = true;
        public boolean visualizer = true;
        public boolean autoSyncLyrics = true;
        public boolean hideIslandWhenPaused = false;

        /** 0..100 - controls how frosted the glass panels are. */
        public int blur = 60;
        public float uiScale = 1.0f;
        public float animSpeed = 1.0f;
        public float volume = 0.7f;
        /** ALL, SPOTIFY, YOUTUBE or LOCAL. */
        public String defaultSource = "ALL";

        public String spotifyClientId = "";
        public String spotifyRefreshToken = "";
        public int spotifyPort = 8888;
        public String youtubeApiKey = "";

        public List<String> musicFolders = new ArrayList<>();
        public List<String> searchHistory = new ArrayList<>();
    }

    private final Path file = FabricLoader.getInstance().getConfigDir().resolve("sevensins_music.json");
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private volatile Data data = new Data();

    public Data get() {
        return data;
    }

    public void load() {
        try {
            if (Files.exists(file)) {
                Data d = gson.fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
                if (d != null) {
                    if (d.musicFolders == null) d.musicFolders = new ArrayList<>();
                    if (d.searchHistory == null) d.searchHistory = new ArrayList<>();
                    data = d;
                }
            }
        } catch (Exception e) {
            System.err.println("[7Sins Music] Could not read config, using defaults: " + e);
        }
        if (data.musicFolders.isEmpty()) {
            Path music = Path.of(System.getProperty("user.home", "."), "Music");
            if (Files.isDirectory(music)) data.musicFolders.add(music.toString());
        }
    }

    public synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, gson.toJson(data), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("[7Sins Music] Could not save config: " + e);
        }
    }
}
