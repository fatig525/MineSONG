# 7Sins Music (Fabric, Minecraft 1.21.11, Java 21, client-side)

Liquid-glass music player: Spotify + YouTube Music + local files, Dynamic Island, floating lyrics, SPEC hardware monitor.

## Build

1. Install JDK 21 and Gradle 8.14+ (or run `gradle wrapper` once to create `gradlew`).
2. Open https://fabricmc.net/develop , pick 1.21.11, and copy the current `yarn_mappings`,
   `loader_version` and `fabric_version` into `gradle.properties` if the defaults do not resolve.
3. `gradle clean build`  ->  `build/libs/7sins-music-1.0.0.jar`
4. Drop the jar (plus Fabric API) into `.minecraft/mods`.

## Setup in game (Settings page)

* **Local**: add your music folder(s) -> Scan. MP3 / WAV work out of the box, FLAC if the bundled decoder loads.
* **Spotify**: create an app at developer.spotify.com, add the redirect URI
  `http://127.0.0.1:8888/callback`, paste the Client ID, press Connect. Playback is remote control of your own
  Spotify app/device (Spotify Connect) and needs Premium. The Web API never provides raw audio.
* **YouTube Music**: paste a YouTube Data API v3 key (search + metadata + artwork are official API).
  Google has no API for streaming audio to other apps, so Play opens the official music.youtube.com player.

## Keys (rebindable in Options > Controls > 7Sins Music)

M open/close GUI · N interact with Dynamic Island (frees the cursor) · \ play/pause · ] next · [ previous.
On Windows the physical media keys also work (polled via JNA).

## Layout

`manager/` MusicManager, MusicSearchManager, MusicPlaybackManager, MusicQueueManager, MusicLibraryManager,
LyricsManager, HardwareMonitor · `provider/` MusicProvider interface + Spotify / YouTubeMusic / Local ·
`ui/` UIManager, DynamicIslandManager, MusicScreen, IslandScreen, GlassRender, ArtworkCache · `config/` ConfigManager.
