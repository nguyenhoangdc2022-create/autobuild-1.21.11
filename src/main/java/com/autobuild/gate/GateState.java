package com.autobuild.gate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class GateState {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;

    public boolean riskAccepted = false;
    public boolean supplyTipEnabled = true;
    public boolean mirrorWarningShown = false;

    public GateState(Path configDir) {
        this.file = configDir.resolve("autobuild").resolve("gate.json");
    }

    private static class Data {
        boolean riskAccepted = false;
        boolean supplyTipEnabled = true;
        boolean mirrorWarningShown = false;
    }

    public void load() {
        if (!Files.exists(file)) return;
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Data d = GSON.fromJson(json, Data.class);
            if (d != null) {
                this.riskAccepted = d.riskAccepted;
                this.supplyTipEnabled = d.supplyTipEnabled;
                this.mirrorWarningShown = d.mirrorWarningShown;
            }
        } catch (IOException | JsonParseException ignored) {
        }
    }

    public void save() {
        try {
            Files.createDirectories(file.getParent());
            Data d = new Data();
            d.riskAccepted = this.riskAccepted;
            d.supplyTipEnabled = this.supplyTipEnabled;
            d.mirrorWarningShown = this.mirrorWarningShown;
            Files.writeString(file, GSON.toJson(d), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }
}
