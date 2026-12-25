package com.autobuild.config;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.server.integrated.IntegratedServer;

public class WorldSessionHelper {
    private final WorldStateManager manager;
    private String activeWorldKey = "";
    private WorldStateManager.SessionData current = new WorldStateManager.SessionData();

    public WorldSessionHelper() {
        this.manager = new WorldStateManager(FabricLoader.getInstance().getConfigDir());
    }

    public static String resolveWorldKey(MinecraftClient client) {
        if (client == null) return "default";
        if (client.isIntegratedServerRunning()) {
            IntegratedServer server = client.getServer();
            if (server != null && server.getSaveProperties() != null) {
                return "sp_" + server.getSaveProperties().getLevelName();
            }
            return "sp_local";
        }
        ServerInfo entry = client.getCurrentServerEntry();
        if (entry != null && entry.address != null && !entry.address.isBlank()) {
            return "mp_" + entry.address;
        }
        return "default";
    }

    public WorldStateManager.SessionData onJoin(MinecraftClient client) {
        activeWorldKey = resolveWorldKey(client);
        current = manager.load(activeWorldKey);
        return current;
    }

    public void save() {
        if (!activeWorldKey.isBlank()) {
            manager.save(activeWorldKey, current);
        }
    }

    public void onDisconnect() {
        save();
        activeWorldKey = "";
    }

    public WorldStateManager.SessionData getCurrent() {
        return current;
    }

    public String getActiveWorldKey() {
        return activeWorldKey;
    }
}
