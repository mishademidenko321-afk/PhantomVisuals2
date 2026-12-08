package com.phantomvisuals;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

public class PhantomVisualsClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        Config.load();
        ClientTickEvents.END_CLIENT_TICK.register(PhantomManager::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> PhantomManager.clear());
    }
}
