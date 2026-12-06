package com.sevensins.music.model;

public enum Source {
    SPOTIFY("Spotify", 0xFF1DB954),
    YOUTUBE("YouTube Music", 0xFFFF2D3F),
    LOCAL("Local", 0xFF6FB1FF);

    public final String label;
    public final int color;

    Source(String label, int color) {
        this.label = label;
        this.color = color;
    }

    public static Source parse(String s) {
        if (s == null) return null;
        for (Source v : values()) {
            if (v.name().equalsIgnoreCase(s)) return v;
        }
        return null;
    }
}
