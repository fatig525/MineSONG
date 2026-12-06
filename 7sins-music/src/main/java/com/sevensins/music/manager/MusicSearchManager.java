package com.sevensins.music.manager;

import com.sevensins.music.config.ConfigManager;
import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;
import com.sevensins.music.provider.MusicProvider;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/** Fans a query out to every enabled provider in parallel and merges the answers into one list. */
public final class MusicSearchManager {
    private final ConfigManager config;
    private final List<MusicProvider> providers;
    private final List<String> errors = new CopyOnWriteArrayList<>();
    private final Set<String> knownTitles = java.util.Collections.synchronizedSet(new LinkedHashSet<>());

    public MusicSearchManager(ConfigManager config, List<MusicProvider> providers) {
        this.config = config;
        this.providers = providers;
    }

    public List<String> errors() { return errors; }

    /** @param filter null = ALL sources */
    public CompletableFuture<List<Track>> search(String query, Source filter) {
        errors.clear();
        List<CompletableFuture<List<Track>>> futures = new ArrayList<>();
        for (MusicProvider p : providers) {
            if (filter != null && p.source() != filter) continue;
            if (!p.isReady()) {
                if (filter != null || p.source() == Source.SPOTIFY || p.source() == Source.YOUTUBE) {
                    if (filter != null) errors.add(p.notReadyReason());
                }
                continue;
            }
            futures.add(p.search(query, 12).exceptionally(e -> {
                Throwable c = e.getCause() != null ? e.getCause() : e;
                errors.add(p.source().label + ": " + c.getMessage());
                return List.of();
            }));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).thenApply(v -> {
            List<List<Track>> lists = new ArrayList<>();
            for (CompletableFuture<List<Track>> f : futures) lists.add(f.join());
            // interleave so no single source dominates the top of the list
            List<Track> merged = new ArrayList<>();
            int max = lists.stream().mapToInt(List::size).max().orElse(0);
            for (int i = 0; i < max; i++) {
                for (List<Track> l : lists) if (i < l.size()) merged.add(l.get(i));
            }
            for (Track t : merged) {
                knownTitles.add(t.title);
                if (knownTitles.size() > 400) knownTitles.remove(knownTitles.iterator().next());
            }
            return merged;
        });
    }

    public void remember(String query) {
        String q = query.trim();
        if (q.length() < 2) return;
        List<String> h = config.get().searchHistory;
        h.removeIf(s -> s.equalsIgnoreCase(q));
        h.add(0, q);
        while (h.size() > 20) h.remove(h.size() - 1);
        config.save();
    }

    public void clearHistory() {
        config.get().searchHistory.clear();
        config.save();
    }

    /** Auto-complete from search history and titles seen in earlier results. */
    public List<String> suggest(String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT).trim();
        List<String> out = new ArrayList<>();
        if (p.isEmpty()) return out;
        for (String s : config.get().searchHistory) {
            if (s.toLowerCase(Locale.ROOT).startsWith(p) && !s.equalsIgnoreCase(p)) out.add(s);
        }
        synchronized (knownTitles) {
            for (String s : knownTitles) {
                if (out.size() >= 5) break;
                if (s.toLowerCase(Locale.ROOT).startsWith(p) && !s.equalsIgnoreCase(p) && !out.contains(s)) out.add(s);
            }
        }
        return out.size() > 5 ? out.subList(0, 5) : out;
    }
}
