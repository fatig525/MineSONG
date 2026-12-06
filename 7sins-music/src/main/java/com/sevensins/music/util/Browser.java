package com.sevensins.music.util;

import net.minecraft.util.Util;

import java.net.URI;

public final class Browser {
    private Browser() {}

    public static void open(String url) {
        try {
            Util.getOperatingSystem().open(URI.create(url));
        } catch (Exception e) {
            System.err.println("[7Sins Music] Could not open browser: " + e);
        }
    }
}
