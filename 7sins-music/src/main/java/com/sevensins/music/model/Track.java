package com.sevensins.music.model;

import java.util.Objects;

/** One search result / library entry. Plain fields so Gson can persist it. */
public class Track {
    public enum Kind { TRACK, ARTIST, ALBUM, PLAYLIST }

    public String id = "";
    public String title = "";
    public String artist = "";
    public String album = "";
    public String artworkUrl;
    /** Spotify URI, YouTube watch URL, or absolute file path for local files. */
    public String uri = "";
    public long durationMs;
    public Source source = Source.LOCAL;
    public Kind kind = Kind.TRACK;

    public Track() {}

    public String cacheKey() {
        return source.name() + ":" + id;
    }

    public String durationText() {
        if (kind != Kind.TRACK) return kind.name().charAt(0) + kind.name().substring(1).toLowerCase();
        return formatMs(durationMs);
    }

    public static String formatMs(long ms) {
        if (ms <= 0) return "--:--";
        long s = ms / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Track t && t.source == source && Objects.equals(t.id, id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(source, id);
    }
}
