package com.autobuild.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class AutoBuildConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
            .getConfigDir()
            .resolve("autobuild")
            .resolve("config.json");

    // --- PLACE / ANCHOR ---
    public boolean anchorSet = false;
    public int anchorX = 0;
    public int anchorY = 64;
    public int anchorZ = 0;
    public int rotationDeg = 0; // 0, 90, 180, 270
    public int nudgeStep = 1;   // 1, 5, 10
    public int currentLayer = 0;
    public boolean byLayer = true;
    public boolean autoNextLayer = true;
    public String selectedSchematicName = "";

    // --- ENGINE ---
    public boolean move = true;
    public boolean fix = true;
    public boolean fast = false;
    public boolean scaffold = true;
    public boolean airPlace = false;
    public boolean spoof = false;
    public boolean cleanScaffold = true;
    public boolean pistonLast = true;
    public boolean refill = true;
    public int refillDelayMs = 120;
    public int placeDelayTicks = 2; // An toàn cho server anti-cheat như KingMC
    public String scaffoldBlockId = "minecraft:lime_stained_glass";

    // --- VIEW ---
    public boolean hologram = true;
    public boolean bounds = true;
    public boolean smoothAim = true;
    public boolean target = true;
    public boolean oneLayer = false;
    public boolean dryMark = true;
    public boolean showHud = true;
    public UiTheme uiTheme = UiTheme.GREEN;

    // --- SUPPLY CHESTS ---
    public List<ChestCoord> supplyChests = new ArrayList<>();
    public int selectedChestIndex = 0;

    public enum UiTheme {
        GREEN("GREEN", 0xFF22C55E, 0xFF14532D),
        MONO_NEON("MONO NEON", 0xFFC084FC, 0xFF581C87),
        RED("RED", 0xFFEF4444, 0xFF7F1D1D),
        CYAN("CYAN", 0xFF06B6D4, 0xFF164E63),
        AMBER("AMBER", 0xFFF59E0B, 0xFF78350F);

        public final String label;
        public final int accent;
        public final int accentDark;

        UiTheme(String label, int accent, int accentDark) {
            this.label = label;
            this.accent = accent;
            this.accentDark = accentDark;
        }

        public UiTheme next() {
            UiTheme[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public static class ChestCoord {
        public int x;
        public int y;
        public int z;

        public ChestCoord() {}

        public ChestCoord(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public BlockPos toBlockPos() {
            return new BlockPos(x, y, z);
        }

        public boolean matches(BlockPos pos) {
            return x == pos.getX() && y == pos.getY() && z == pos.getZ();
        }
    }

    public BlockPos getAnchorPos() {
        return new BlockPos(anchorX, anchorY, anchorZ);
    }

    public void setAnchorPos(BlockPos pos) {
        this.anchorSet = true;
        this.anchorX = pos.getX();
        this.anchorY = pos.getY();
        this.anchorZ = pos.getZ();
    }

    public void rotateClockwise() {
        this.rotationDeg = (this.rotationDeg + 90) % 360;
    }

    public void cycleNudgeStep() {
        if (nudgeStep == 1) nudgeStep = 5;
        else if (nudgeStep == 5) nudgeStep = 10;
        else nudgeStep = 1;
    }

    public static AutoBuildConfig load() {
        try {
            if (Files.exists(CONFIG_PATH)) {
                try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
                    AutoBuildConfig cfg = GSON.fromJson(reader, AutoBuildConfig.class);
                    if (cfg != null) {
                        if (cfg.supplyChests == null) cfg.supplyChests = new ArrayList<>();
                        if (cfg.uiTheme == null) cfg.uiTheme = UiTheme.GREEN;
                        if (cfg.refillDelayMs < 50) cfg.refillDelayMs = 120;
                        if (cfg.placeDelayTicks < 1) cfg.placeDelayTicks = 1;
                        if (cfg.nudgeStep != 1 && cfg.nudgeStep != 5 && cfg.nudgeStep != 10) cfg.nudgeStep = 1;
                        if (cfg.rotationDeg % 90 != 0) cfg.rotationDeg = 0;
                        if (cfg.scaffoldBlockId == null || cfg.scaffoldBlockId.isBlank()) {
                            cfg.scaffoldBlockId = "minecraft:lime_stained_glass";
                        }
                        if (cfg.selectedSchematicName == null) cfg.selectedSchematicName = "";
                        return cfg;
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("[AutoBuild] Không đọc được config, tạo mới: " + e.getMessage());
        }
        AutoBuildConfig fresh = new AutoBuildConfig();
        fresh.save();
        return fresh;
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (Writer writer = Files.newBufferedWriter(CONFIG_PATH)) {
                GSON.toJson(this, writer);
            }
        } catch (IOException e) {
            System.err.println("[AutoBuild] Không lưu được config: " + e.getMessage());
        }
    }
}
