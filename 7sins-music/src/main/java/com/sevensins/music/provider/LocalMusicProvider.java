package com.sevensins.music.provider;

import com.sevensins.music.config.ConfigManager;
import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;
import com.sevensins.music.util.Id3;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Header;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/** Scans folders on the PC and serves them as a searchable library. */
public final class LocalMusicProvider implements MusicProvider {
    private final ConfigManager config;
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "7sins-local-scan");
        t.setDaemon(true);
        return t;
    });
    private volatile List<Track> index = List.of();
    private final AtomicBoolean scanning = new AtomicBoolean();

    public LocalMusicProvider(ConfigManager config) {
        this.config = config;
    }

    @Override public Source source() { return Source.LOCAL; }
    @Override public boolean isReady() { return !index.isEmpty(); }
    @Override public String notReadyReason() { return scanning.get() ? "Scanning music folders..." : "No local files found - add a folder in Settings"; }
    public boolean isScanning() { return scanning.get(); }
    public List<Track> all() { return index; }

    public static boolean isSupported(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".mp3") || n.endsWith(".wav") || n.endsWith(".flac");
    }

    /** Re-scan all configured folders in the background. */
    public CompletableFuture<Integer> scan() {
        if (!scanning.compareAndSet(false, true)) return CompletableFuture.completedFuture(index.size());
        return CompletableFuture.supplyAsync(() -> {
            List<Track> out = new ArrayList<>();
            try {
                for (String folder : new ArrayList<>(config.get().musicFolders)) {
                    Path root = Path.of(folder);
                    if (!Files.isDirectory(root)) continue;
                    try (Stream<Path> walk = Files.walk(root, 8)) {
                        walk.filter(Files::isRegularFile).filter(LocalMusicProvider::isSupported).forEach(p -> {
                            try {
                                out.add(readTrack(p));
                            } catch (Exception ignored) {
                                // skip unreadable file
                            }
                        });
                    } catch (IOException ignored) {
                        // folder not accessible
                    }
                }
                Collections.sort(out, (a, b) -> a.title.compareToIgnoreCase(b.title));
                index = List.copyOf(out);
            } finally {
                scanning.set(false);
            }
            return out.size();
        }, exec);
    }

    private Track readTrack(Path p) {
        Track t = new Track();
        t.source = Source.LOCAL;
        t.id = p.toString();
        t.uri = p.toString();
        String name = p.getFileName().toString();
        String base = name.substring(0, name.lastIndexOf('.'));
        String lower = name.toLowerCase(Locale.ROOT);

        Id3.Tags tags = lower.endsWith(".mp3") ? Id3.read(p, false) : new Id3.Tags();
        t.title = tags.title != null ? tags.title : base;
        t.artist = tags.artist != null ? tags.artist : "Unknown Artist";
        t.album = tags.album != null ? tags.album : "";
        if (tags.title == null) {
            int dash = base.indexOf(" - ");
            if (dash > 0) {
                t.artist = base.substring(0, dash).trim();
                t.title = base.substring(dash + 3).trim();
            }
        }
        t.durationMs = durationOf(p.toFile(), lower);
        return t;
    }

    private long durationOf(File f, String lower) {
        try {
            if (lower.endsWith(".mp3")) {
                try (InputStream in = new BufferedInputStream(Files.newInputStream(f.toPath()))) {
                    Bitstream bs = new Bitstream(in);
                    Header h = bs.readFrame();
                    long ms = h == null ? 0 : (long) h.total_ms((int) f.length());
                    bs.close();
                    return ms;
                }
            }
            AudioFileFormat aff = AudioSystem.getAudioFileFormat(f);
            if (aff.getFrameLength() > 0 && aff.getFormat().getFrameRate() > 0) {
                return (long) (aff.getFrameLength() * 1000.0 / aff.getFormat().getFrameRate());
            }
        } catch (Exception ignored) {
            // duration unknown
        }
        return 0;
    }

    @Override
    public CompletableFuture<List<Track>> search(String query, int limit) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        List<Track> hits = new ArrayList<>();
        for (Track t : index) {
            if (t.title.toLowerCase(Locale.ROOT).contains(q)
                    || t.artist.toLowerCase(Locale.ROOT).contains(q)
                    || t.album.toLowerCase(Locale.ROOT).contains(q)) {
                hits.add(t);
                if (hits.size() >= limit) break;
            }
        }
        return CompletableFuture.completedFuture(hits);
    }

    public void shutdown() {
        exec.shutdownNow();
    }
}
