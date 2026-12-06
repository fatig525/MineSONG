package com.sevensins.music.util;

import com.sevensins.music.manager.MusicManager;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.User32;

/**
 * Hardware media keys (Play/Pause, Next, Previous). GLFW has no media-key codes, so on Windows
 * the physical key state is polled through JNA (already shipped with Minecraft). On other systems
 * the rebindable keyboard shortcuts from Options > Controls are used instead.
 */
public final class MediaKeys {
    private static final int VK_MEDIA_NEXT_TRACK = 0xB0;
    private static final int VK_MEDIA_PREV_TRACK = 0xB1;
    private static final int VK_MEDIA_PLAY_PAUSE = 0xB3;

    private static boolean wasNext, wasPrev, wasPlay;
    private static boolean broken;

    private MediaKeys() {}

    public static void poll(MusicManager mm) {
        if (broken || !Platform.isWindows() || !mm.cfg().musicPlayerEnabled) return;
        try {
            boolean next = down(VK_MEDIA_NEXT_TRACK);
            boolean prev = down(VK_MEDIA_PREV_TRACK);
            boolean play = down(VK_MEDIA_PLAY_PAUSE);
            if (next && !wasNext) mm.next();
            if (prev && !wasPrev) mm.previous();
            if (play && !wasPlay) mm.togglePlay();
            wasNext = next;
            wasPrev = prev;
            wasPlay = play;
        } catch (Throwable t) {
            broken = true; // JNA unavailable: fall back to the keybinds only
        }
    }

    private static boolean down(int vk) {
        return (User32.INSTANCE.GetAsyncKeyState(vk) & 0x8000) != 0;
    }
}
