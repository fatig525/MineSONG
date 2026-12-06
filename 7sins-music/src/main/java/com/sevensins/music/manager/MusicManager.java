package com.sevensins.music.manager;

import com.sevensins.music.config.ConfigManager;
import com.sevensins.music.model.Source;
import com.sevensins.music.model.Track;
import com.sevensins.music.provider.LocalMusicProvider;
import com.sevensins.music.provider.MusicProvider;
import com.sevensins.music.provider.SpotifyProvider;
import com.sevensins.music.provider.YouTubeMusicProvider;
import com.sevensins.music.ui.DynamicIslandManager;
import com.sevensins.music.ui.UIManager;

import java.util.List;

/** Central facade that wires every manager and provider together. */
public final class MusicManager {
    private static final MusicManager INSTANCE = new MusicManager();

    public static MusicManager get() { return INSTANCE; }

    private final ConfigManager config = new ConfigManager();
    private final MusicLibraryManager library = new MusicLibraryManager();
    private final MusicQueueManager queue = new MusicQueueManager();
    private final LyricsManager lyrics = new LyricsManager();
    private final HardwareMonitor hardware = new HardwareMonitor();
    private final LocalMusicProvider local = new LocalMusicProvider(config);
    private final SpotifyProvider spotify = new SpotifyProvider(config);
    private final YouTubeMusicProvider youtube = new YouTubeMusicProvider(config);
    private final MusicSearchManager search = new MusicSearchManager(config, List.<MusicProvider>of(spotify, youtube, local));
    private final MusicPlaybackManager playback = new MusicPlaybackManager(this);
    private final DynamicIslandManager island = new DynamicIslandManager(this);
    private final UIManager ui = new UIManager(this);

    private volatile String status = "";
    private volatile long statusUntil;

    private MusicManager() {}

    public void init() {
        config.load();
        library.load();
        hardware.start();
        local.scan();
    }

    public void shutdown() {
        config.save();
        library.save();
        playback.shutdown();
        hardware.shutdown();
        lyrics.shutdown();
        local.shutdown();
        ui.artwork().shutdown();
    }

    public ConfigManager.Data cfg() { return config.get(); }
    public ConfigManager config() { return config; }
    public MusicLibraryManager library() { return library; }
    public MusicQueueManager queue() { return queue; }
    public LyricsManager lyrics() { return lyrics; }
    public HardwareMonitor hardware() { return hardware; }
    public LocalMusicProvider local() { return local; }
    public SpotifyProvider spotify() { return spotify; }
    public YouTubeMusicProvider youtube() { return youtube; }
    public MusicSearchManager search() { return search; }
    public MusicPlaybackManager playback() { return playback; }
    public DynamicIslandManager island() { return island; }
    public UIManager ui() { return ui; }

    public void setStatus(String s) {
        status = s == null ? "" : s;
        statusUntil = System.currentTimeMillis() + 6000;
    }

    public String status() {
        return System.currentTimeMillis() < statusUntil ? status : "";
    }

    // ------------------------------------------------------------------ high level actions

    public void playTrack(Track t, List<Track> context) {
        if (!cfg().musicPlayerEnabled) {
            setStatus("Music player is disabled in Settings");
            return;
        }
        if (t.kind == Track.Kind.TRACK) {
            queue.setQueue(context == null ? List.of(t) : context, t);
            library.addRecent(t);
        }
        playback.play(t);
        island.onTrackStarted();
    }

    public void togglePlay() {
        if (playback.current() == null) {
            Track first = firstPlayable();
            if (first != null) playTrack(first, library.recent());
            return;
        }
        playback.togglePlay();
    }

    public void next() {
        Track cur = playback.current();
        if (cur != null && cur.source == Source.SPOTIFY && cur.kind != Track.Kind.TRACK) {
            playback.skipSpotify(true);
            return;
        }
        Track n = queue.next(false);
        if (n != null) {
            playback.play(n);
            library.addRecent(n);
            island.onTrackStarted();
        } else if (cur != null && cur.source == Source.SPOTIFY) {
            playback.skipSpotify(true);
        }
    }

    public void previous() {
        Track cur = playback.current();
        if (cur != null && playback.position() > 4000 && cur.source == Source.LOCAL) {
            playback.seekFraction(0f);
            return;
        }
        Track p = queue.previous();
        if (p != null) {
            playback.play(p);
            island.onTrackStarted();
        } else if (cur != null && cur.source == Source.SPOTIFY) {
            playback.skipSpotify(false);
        }
    }

    /** Called by the playback manager when a track finishes on its own. */
    void onTrackEnded() {
        Track n = queue.next(true);
        if (n != null) {
            playback.play(n);
            library.addRecent(n);
            island.onTrackStarted();
        }
    }

    private Track firstPlayable() {
        for (Track t : library.recent()) return t;
        List<Track> l = local.all();
        return l.isEmpty() ? null : l.get(0);
    }
}
