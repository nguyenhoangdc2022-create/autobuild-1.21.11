package com.autobuild;

import com.autobuild.builder.SafeWalkState;
import com.autobuild.config.AutoBuildConfig;
import com.autobuild.engine.AutoBuildEngine;
import com.autobuild.gui.AutoBuildScreen;
import com.autobuild.gui.FreelookState;
import com.autobuild.render.MarkerRenderer;
import com.autobuild.schematic.LitematicaBridge;
import com.autobuild.supply.SupplyManager;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public class AutoBuildClient implements ClientModInitializer {
    private static final KeyBinding.Category CATEGORY =
            KeyBinding.Category.create(Identifier.of("autobuild", "controls"));

    private static AutoBuildConfig config;
    private static SupplyManager supplyManager;
    private static AutoBuildEngine engine;
    private static MarkerRenderer renderer;

    private static KeyBinding openMenuKey;
    private static KeyBinding dryRunKey;
    private static KeyBinding rotateKey;
    private static KeyBinding addChestKey;
    private static KeyBinding freelookKey;

    @Override
    public void onInitializeClient() {
        config = AutoBuildConfig.load();
        supplyManager = new SupplyManager(config);
        engine = new AutoBuildEngine(config, supplyManager);
        renderer = new MarkerRenderer();

        openMenuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuild.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY));
        dryRunKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuild.dry_run", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_N, CATEGORY));
        rotateKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuild.rotate", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_R, CATEGORY));
        addChestKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuild.add_chest", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY));
        freelookKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuild.freelook", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_V, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openMenuKey.wasPressed()) {
                openGui(client);
            }
            while (dryRunKey.wasPressed()) {
                if (engine.getSchematic() == null && !LitematicaBridge.tryLoadSelected(client, config, engine)) {
                    continue;
                }
                engine.runDryRun(client);
            }
            while (rotateKey.wasPressed()) {
                config.rotateClockwise();
                config.save();
                if (client.player != null) {
                    client.player.sendMessage(Text.translatable("autobuild.msg.rotated", config.rotationDeg), false);
                }
            }
            while (addChestKey.wasPressed()) {
                supplyManager.addLookedAtChest(client);
            }
            while (freelookKey.wasPressed()) {
                if (client.player != null) {
                    FreelookState.toggle(client.player.getYaw(), client.player.getPitch());
                    client.player.sendMessage(Text.translatable(
                            FreelookState.isEnabled() ? "autobuild.msg.freelook_on" : "autobuild.msg.freelook_off"
                    ), true);
                }
            }

            engine.tick(client);
            renderer.tickParticles(client, config, engine, supplyManager);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            engine.pause();
            SafeWalkState.reset();
            FreelookState.disable();
        });

        HudRenderCallback.EVENT.register((drawContext, tickCounter) -> renderer.renderHud(drawContext, config, engine));
    }

    public static void openGui(MinecraftClient client) {
        if (client != null) {
            client.setScreen(new AutoBuildScreen(config, engine, supplyManager));
        }
    }
}
