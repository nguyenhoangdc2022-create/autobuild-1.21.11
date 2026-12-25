package com.autobuild.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

public class WorldStateManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path baseDir;

    public static class SessionData {
        public String schematicName = "";
        public boolean anchorSet = false;
        public int anchorX, anchorY, anchorZ;
        public int rotationDeg = 0;
        public List<int[]> knownChests = new ArrayList<>();
        public List<int[]> placedScaffolds = new ArrayList<>();
    }

    public WorldStateManager(Path configDir) {
        this.baseDir = configDir.resolve("autobuild").resolve("worlds");
    }

    private Path fileFor(String worldKey) {
        String key = (worldKey == null || worldKey.isBlank()) ? "default" : worldKey;
        String safe = key.replaceAll("[^a-zA-Z0-9._-]", "_");
        return baseDir.resolve(safe + ".json");
    }

    public SessionData load(String worldKey) {
        Path file = fileFor(worldKey);
        if (!Files.exists(file)) return new SessionData();
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            SessionData data = GSON.fromJson(json, SessionData.class);
            if (data == null) return new SessionData();
            if (data.knownChests == null) data.knownChests = new ArrayList<>();
            if (data.placedScaffolds == null) data.placedScaffolds = new ArrayList<>();
            return data;
        } catch (IOException | JsonParseException e) {
            return new SessionData();
        }
    }

    public void save(String worldKey, SessionData data) {
        try {
            Files.createDirectories(baseDir);
            Path target = fileFor(worldKey);
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(data), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
        }
    }
}
