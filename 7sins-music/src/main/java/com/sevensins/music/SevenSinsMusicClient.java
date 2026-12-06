package com.sevensins.music;

import com.sevensins.music.manager.MusicManager;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;

public final class SevenSinsMusicClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        MusicManager mm = MusicManager.get();
        mm.init();
        mm.ui().register();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> mm.shutdown());
    }
}
