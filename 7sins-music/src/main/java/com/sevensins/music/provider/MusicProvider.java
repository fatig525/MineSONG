package com.sevensins.music.provider;

import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Implement this to add a new music source; register it in MusicManager. */
public interface MusicProvider {
    Source source();

    /** True when the provider can currently serve requests (credentials present, etc.). */
    boolean isReady();

    /** Short human-readable reason shown when {@link #isReady()} is false. */
    String notReadyReason();

    /** Always asynchronous. Never call from the render thread and wait on it. */
    CompletableFuture<List<Track>> search(String query, int limit);
}
