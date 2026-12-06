package com.sevensins.music.manager;

import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;
import com.sevensins.music.provider.SpotifyProvider;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Plays audio and exposes transport state.
 *  LOCAL   - decoded in-process (MP3 via JLayer, WAV/FLAC via javax.sound) and written to the sound card.
 *  SPOTIFY - remote-controls the user's Spotify Connect device through the official Web API.
 *  YOUTUBE - opens the official YouTube Music player in the browser (no API exists to stream its audio).
 * All of this runs on its own threads; the render thread only reads volatile fields.
 */
public final class MusicPlaybackManager {
    public static final int BANDS = 16;

    private final MusicManager mm;
    private final ScheduledExecutorService sched = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "7sins-playback");
        t.setDaemon(true);
        return t;
    });

    private volatile Track current;
    private volatile boolean playing;
    private volatile boolean paused;
    private volatile boolean external;
    private volatile boolean controllable = true;
    private volatile long positionMs;
    private volatile long posStamp;
    private volatile long durationMs;
    private volatile int generation;
    private volatile long startedAt;
    private final float[] bands = new float[BANDS];

    private Thread audioThread;
    private ScheduledFuture<?> poll;
    private volatile long lastSpotifyPos;

    public MusicPlaybackManager(MusicManager mm) {
        this.mm = mm;
    }

    // ------------------------------------------------------------------ state

    public Track current() { return current; }
    public boolean isPlaying() { return playing; }
    public boolean isControllable() { return controllable; }
    public long duration() { return durationMs; }
    public long startedAtMillis() { return startedAt; }
    public float[] bands() { return bands; }

    public long position() {
        if (external && playing && current != null && current.source == Source.SPOTIFY) {
            long p = positionMs + (System.currentTimeMillis() - posStamp);
            return durationMs > 0 ? Math.min(p, durationMs) : p;
        }
        return positionMs;
    }

    // ------------------------------------------------------------------ transport

    public synchronized void play(Track t) {
        stopInternal();
        current = t;
        durationMs = t.durationMs;
        positionMs = 0;
        posStamp = System.currentTimeMillis();
        paused = false;
        startedAt = System.currentTimeMillis();
        int gen = ++generation;
        mm.lyrics().load(t);
        switch (t.source) {
            case LOCAL -> startLocal(t, 0, gen);
            case SPOTIFY -> startSpotify(t, gen);
            case YOUTUBE -> startYouTube(t);
        }
    }

    public void togglePlay() {
        Track t = current;
        if (t == null) return;
        switch (t.source) {
            case LOCAL -> {
                paused = !paused;
                playing = !paused;
            }
            case SPOTIFY -> {
                boolean wasPlaying = playing;
                playing = !wasPlaying;
                posStamp = System.currentTimeMillis();
                async(() -> {
                    if (wasPlaying) mm.spotify().pause(); else mm.spotify().resume();
                });
            }
            case YOUTUBE -> mm.setStatus("YouTube Music plays in your browser - control it there");
        }
    }

    public void seekFraction(float f) {
        Track t = current;
        if (t == null || durationMs <= 0) return;
        long ms = (long) (Math.max(0, Math.min(1, f)) * durationMs);
        switch (t.source) {
            case LOCAL -> {
                synchronized (this) {
                    Thread old = audioThread;
                    int gen = ++generation;
                    if (old != null) old.interrupt();
                    paused = false;
                    startLocal(t, ms, gen);
                }
            }
            case SPOTIFY -> {
                positionMs = ms;
                posStamp = System.currentTimeMillis();
                async(() -> mm.spotify().seek(ms));
            }
            case YOUTUBE -> { }
        }
    }

    public void skipSpotify(boolean forward) {
        async(() -> {
            if (forward) mm.spotify().next(); else mm.spotify().previous();
        });
    }

    public void applyVolumeToSpotify() {
        if (current != null && current.source == Source.SPOTIFY) {
            int pct = Math.round(mm.cfg().volume * 100);
            async(() -> mm.spotify().setVolume(pct));
        }
    }

    public synchronized void stop() {
        stopInternal();
        playing = false;
        current = null;
    }

    private void stopInternal() {
        boolean wasSpotify = current != null && current.source == Source.SPOTIFY && external;
        generation++;
        paused = false;
        if (audioThread != null) {
            audioThread.interrupt();
            audioThread = null;
        }
        if (poll != null) {
            poll.cancel(false);
            poll = null;
        }
        if (wasSpotify) async(() -> mm.spotify().pause());
        playing = false;
        external = false;
    }

    // ------------------------------------------------------------------ LOCAL

    private void startLocal(Track t, long startMs, int gen) {
        external = false;
        controllable = true;
        playing = true;
        positionMs = startMs;
        File f = new File(t.uri);
        Thread th = new Thread(() -> {
            boolean ok = false;
            try {
                if (t.uri.toLowerCase().endsWith(".mp3")) decodeMp3(f, startMs, gen);
                else decodePcm(f, startMs, gen);
                ok = true;
            } catch (InterruptedException ignored) {
                // superseded by another track / seek
            } catch (Throwable e) {
                if (gen == generation) mm.setStatus("Playback error: " + e.getMessage());
            } finally {
                if (gen == generation) {
                    playing = false;
                    if (ok) sched.execute(() -> mm.onTrackEnded());
                }
            }
        }, "7sins-audio");
        th.setDaemon(true);
        audioThread = th;
        th.start();
    }

    private void decodeMp3(File f, long startMs, int gen) throws Exception {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(f.toPath()), 64 * 1024)) {
            Bitstream bs = new Bitstream(in);
            Decoder dec = new Decoder();
            SourceDataLine line = null;
            double pos = 0;
            try {
                while (pos < startMs && gen == generation) {
                    Header h = bs.readFrame();
                    if (h == null) return;
                    pos += h.ms_per_frame();
                    bs.closeFrame();
                }
                while (gen == generation) {
                    Header h = bs.readFrame();
                    if (h == null) break;
                    SampleBuffer out = (SampleBuffer) dec.decodeFrame(h, bs);
                    if (line == null) {
                        AudioFormat fmt = new AudioFormat(dec.getOutputFrequency(), 16, dec.getOutputChannels(), true, false);
                        line = AudioSystem.getSourceDataLine(fmt);
                        line.open(fmt, 32 * 1024);
                        line.start();
                    }
                    short[] s = out.getBuffer();
                    int n = out.getBufferLength();
                    byte[] buf = new byte[n * 2];
                    for (int i = 0; i < n; i++) {
                        buf[2 * i] = (byte) s[i];
                        buf[2 * i + 1] = (byte) (s[i] >> 8);
                    }
                    pump(line, buf, n * 2, gen);
                    pos += h.ms_per_frame();
                    positionMs = (long) pos;
                    bs.closeFrame();
                }
                if (line != null && gen == generation) line.drain();
            } finally {
                if (line != null) {
                    line.stop();
                    line.close();
                }
                bs.close();
            }
        }
    }

    private void decodePcm(File f, long startMs, int gen) throws Exception {
        try (AudioInputStream raw = AudioSystem.getAudioInputStream(f)) {
            AudioFormat base = raw.getFormat();
            AudioFormat pcm = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, base.getSampleRate(), 16,
                    base.getChannels(), base.getChannels() * 2, base.getSampleRate(), false);
            try (AudioInputStream in = base.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED)
                    && base.getSampleSizeInBits() == 16 && !base.isBigEndian() ? raw : AudioSystem.getAudioInputStream(pcm, raw)) {
                AudioFormat fmt = in.getFormat();
                double bytesPerMs = fmt.getFrameRate() * fmt.getFrameSize() / 1000.0;
                long skip = (long) (startMs * bytesPerMs);
                skip -= skip % fmt.getFrameSize();
                while (skip > 0) {
                    long s = in.skip(skip);
                    if (s <= 0) break;
                    skip -= s;
                }
                SourceDataLine line = AudioSystem.getSourceDataLine(fmt);
                line.open(fmt, 32 * 1024);
                line.start();
                try {
                    byte[] buf = new byte[8192];
                    long played = (long) (startMs * bytesPerMs);
                    int n;
                    while (gen == generation && (n = in.read(buf)) > 0) {
                        pump(line, buf, n, gen);
                        played += n;
                        positionMs = (long) (played / bytesPerMs);
                    }
                    if (gen == generation) line.drain();
                } finally {
                    line.stop();
                    line.close();
                }
            }
        }
    }

    /** Pause handling, volume, visualiser analysis and the actual write. */
    private void pump(SourceDataLine line, byte[] buf, int len, int gen) throws InterruptedException {
        while (paused && gen == generation) {
            if (line.isRunning()) line.stop();
            Thread.sleep(40);
        }
        if (gen != generation) return;
        if (!line.isRunning()) line.start();

        float v = mm.cfg().volume;
        float gain = v * v;
        int samples = len / 2;
        double[] energy = new double[BANDS];
        int[] count = new int[BANDS];
        for (int i = 0; i < samples; i++) {
            int lo = buf[2 * i] & 0xFF;
            int s = (short) (lo | (buf[2 * i + 1] << 8));
            int b = (int) ((long) i * BANDS / Math.max(1, samples));
            energy[b] += Math.abs(s);
            count[b]++;
            int scaled = Math.max(-32768, Math.min(32767, Math.round(s * gain)));
            buf[2 * i] = (byte) scaled;
            buf[2 * i + 1] = (byte) (scaled >> 8);
        }
        for (int b = 0; b < BANDS; b++) {
            float target = count[b] == 0 ? 0 : (float) Math.min(1.0, (energy[b] / count[b]) / 9000.0);
            bands[b] = Math.max(target, bands[b] * 0.82f);
        }
        line.write(buf, 0, len);
    }

    // ------------------------------------------------------------------ SPOTIFY

    private void startSpotify(Track t, int gen) {
        external = true;
        controllable = true;
        playing = true;
        positionMs = 0;
        posStamp = System.currentTimeMillis();
        lastSpotifyPos = 0;
        async(() -> mm.spotify().play(t));
        poll = sched.scheduleWithFixedDelay(() -> pollSpotify(gen), 1500, 1500, TimeUnit.MILLISECONDS);
    }

    private void pollSpotify(int gen) {
        if (gen != generation) return;
        try {
            SpotifyProvider.PlayerState s = mm.spotify().playerState();
            if (s == null || gen != generation) return;
            boolean wasPlaying = playing;
            playing = s.playing;
            positionMs = s.progressMs;
            posStamp = System.currentTimeMillis();
            if (s.item != null && current != null && !s.item.id.equals(current.id)) {
                current = s.item;
                durationMs = s.item.durationMs;
                mm.lyrics().load(s.item);
                mm.library().addRecent(s.item);
            }
            if (wasPlaying && !s.playing && durationMs > 0 && lastSpotifyPos >= durationMs - 3500) {
                lastSpotifyPos = 0;
                sched.execute(() -> mm.onTrackEnded());
            }
            lastSpotifyPos = s.progressMs;
        } catch (Exception e) {
            // transient network problem: try again on the next poll
        }
    }

    // ------------------------------------------------------------------ YOUTUBE

    private void startYouTube(Track t) {
        external = true;
        controllable = false;
        playing = true;
        positionMs = 0;
        mm.youtube().play(t);
        mm.setStatus("Opened in YouTube Music (browser)");
    }

    // ------------------------------------------------------------------ visualiser / helpers

    /** Called every client tick: decays bars when idle, animates them for external playback. */
    public void tickVisual() {
        if (!playing || paused) {
            for (int i = 0; i < BANDS; i++) bands[i] *= 0.88f;
        } else if (external) {
            double t = System.currentTimeMillis() / 1000.0;
            for (int i = 0; i < BANDS; i++) {
                float target = (float) (0.25 + 0.35 * Math.abs(Math.sin(t * (1.6 + i * 0.37) + i)) + 0.15 * Math.sin(t * 5.1 + i * 1.7));
                bands[i] += (Math.max(0.05f, target) - bands[i]) * 0.3f;
            }
        }
    }

    @FunctionalInterface
    private interface IoTask { void run() throws Exception; }

    private void async(IoTask task) {
        sched.execute(() -> {
            try {
                task.run();
            } catch (Exception e) {
                mm.setStatus(e.getMessage() == null ? e.toString() : e.getMessage());
            }
        });
    }

    public void shutdown() {
        stop();
        sched.shutdownNow();
    }
}
