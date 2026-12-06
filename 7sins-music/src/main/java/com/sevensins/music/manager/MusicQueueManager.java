package com.sevensins.music.manager;

import com.sevensins.music.model.Track;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class MusicQueueManager {
    public enum Repeat { OFF, ALL, ONE }

    private final List<Track> original = new ArrayList<>();
    private final List<Track> queue = new ArrayList<>();
    private int index = -1;
    private boolean shuffle;
    private Repeat repeat = Repeat.OFF;
    private final Random random = new Random();

    public synchronized void setQueue(List<Track> tracks, Track start) {
        original.clear();
        for (Track t : tracks) if (t.kind == Track.Kind.TRACK) original.add(t);
        if (start != null && !original.contains(start)) original.add(0, start);
        rebuild(start);
    }

    private void rebuild(Track current) {
        queue.clear();
        queue.addAll(original);
        if (shuffle) {
            Collections.shuffle(queue, random);
            if (current != null && queue.remove(current)) queue.add(0, current);
        }
        index = current == null ? -1 : queue.indexOf(current);
    }

    public synchronized List<Track> snapshot() { return new ArrayList<>(queue); }
    public synchronized int index() { return index; }
    public synchronized boolean shuffle() { return shuffle; }
    public synchronized Repeat repeat() { return repeat; }

    public synchronized void toggleShuffle() {
        shuffle = !shuffle;
        Track cur = index >= 0 && index < queue.size() ? queue.get(index) : null;
        rebuild(cur);
    }

    public synchronized void cycleRepeat() {
        repeat = Repeat.values()[(repeat.ordinal() + 1) % Repeat.values().length];
    }

    public synchronized void add(Track t) {
        if (t.kind != Track.Kind.TRACK) return;
        original.add(t);
        queue.add(t);
    }

    public synchronized void select(Track t) {
        index = queue.indexOf(t);
    }

    /** @param auto true when the song ended by itself (repeat-one applies) */
    public synchronized Track next(boolean auto) {
        if (queue.isEmpty()) return null;
        if (auto && repeat == Repeat.ONE && index >= 0) return queue.get(index);
        int n = index + 1;
        if (n >= queue.size()) {
            if (repeat == Repeat.ALL || !auto) n = 0;
            else return null;
        }
        index = n;
        return queue.get(n);
    }

    public synchronized Track previous() {
        if (queue.isEmpty()) return null;
        index = index <= 0 ? queue.size() - 1 : index - 1;
        return queue.get(index);
    }
}
