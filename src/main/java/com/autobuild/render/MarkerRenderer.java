package com.autobuild.render;

import com.autobuild.analysis.DryRunSimulator;
import com.autobuild.builder.SafeWalkState;
import com.autobuild.config.AutoBuildConfig;
import com.autobuild.engine.AutoBuildEngine;
import com.autobuild.gui.FreelookState;
import com.autobuild.gui.UiTheme;
import com.autobuild.schematic.SchematicData;
import com.autobuild.supply.SupplyManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.util.math.BlockPos;

import java.util.List;

public class MarkerRenderer {
    private static final DustParticleEffect BLUE_DRY = new DustParticleEffect(0x3B82F6, 1.0f);
    private static final DustParticleEffect WHITE_CHEST = new DustParticleEffect(0xFFFFFF, 0.9f);
    private static final DustParticleEffect GREEN_BOUNDS = new DustParticleEffect(0x22C55E, 0.9f);
    private static final DustParticleEffect YELLOW_TARGET = new DustParticleEffect(0xFACC15, 1.2f);
    private static final DustParticleEffect CYAN_HOLO = new DustParticleEffect(0x06B6D4, 0.65f);

    private final CelebrationState celebration = new CelebrationState();
    private int tick = 0;

    public void tickParticles(MinecraftClient client, AutoBuildConfig config, AutoBuildEngine engine, SupplyManager supply) {
        if (client.world == null || client.player == null) return;
        tick++;

        // 0. Hiệu ứng pháo hoa/ăn mừng khi xây xong (1 lần cho mỗi lượt DONE)
        AutoBuildEngine.State st = engine.getState();
        celebration.onEngineState(st == AutoBuildEngine.State.DONE, st == AutoBuildEngine.State.BUILDING);
        if (celebration.tickActive() && tick % 3 == 0) {
            for (int i = 0; i < 6; i++) {
                double angle = (tick * 0.35) + (i * Math.PI / 3.0);
                double px = client.player.getX() + Math.cos(angle) * 1.4;
                double py = client.player.getY() + 1.2 + (i % 3) * 0.45;
                double pz = client.player.getZ() + Math.sin(angle) * 1.4;
                spawnPoint(client, new DustParticleEffect(celebration.colorForStep(i), 1.1f), px, py, pz);
            }
        }

        if (tick % 8 != 0) return;

        // 1. Đánh dấu rương tiếp tế (SUPPLY viền trắng)
        for (BlockPos chest : supply.getAllChests()) {
            if (chest.isWithinDistance(client.player.getBlockPos(), 48)) {
                spawnPoint(client, WHITE_CHEST, chest.getX() + 0.5, chest.getY() + 1.15, chest.getZ() + 0.5);
            }
        }

        // 2. Đánh dấu các điểm dừng DRY MARK (xanh lam)
        DryRunSimulator.DryRunResult dry = engine.getLastDryRun();
        if (config.dryMark && dry != null) {
            List<BlockPos> stops = dry.stopPoints();
            int limit = Math.min(stops.size(), 24);
            for (int i = 0; i < limit; i++) {
                BlockPos s = stops.get(i);
                spawnPoint(client, BLUE_DRY, s.getX() + 0.5, s.getY() + 0.25, s.getZ() + 0.5);
                spawnPoint(client, BLUE_DRY, s.getX() + 0.5, s.getY() + 1.25, s.getZ() + 0.5);
            }
        }

cat << 'EOF' > src/main/java/com/autobuild/render/MarkerRenderer.java
package com.autobuild.render;

import com.autobuild.analysis.DryRunSimulator;
import com.autobuild.builder.SafeWalkState;
import com.autobuild.config.AutoBuildConfig;
import com.autobuild.engine.AutoBuildEngine;
import com.autobuild.gui.FreelookState;
import com.autobuild.gui.UiTheme;
import com.autobuild.schematic.SchematicData;
import com.autobuild.supply.SupplyManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.util.math.BlockPos;

import java.util.List;

public class MarkerRenderer {
    private static final DustParticleEffect BLUE_DRY = new DustParticleEffect(0x3B82F6, 1.0f);
    private static final DustParticleEffect WHITE_CHEST = new DustParticleEffect(0xFFFFFF, 0.9f);
    private static final DustParticleEffect GREEN_BOUNDS = new DustParticleEffect(0x22C55E, 0.9f);
    private static final DustParticleEffect YELLOW_TARGET = new DustParticleEffect(0xFACC15, 1.2f);
    private static final DustParticleEffect CYAN_HOLO = new DustParticleEffect(0x06B6D4, 0.65f);

    private final CelebrationState celebration = new CelebrationState();
    private int tick = 0;

    public void tickParticles(MinecraftClient client, AutoBuildConfig config, AutoBuildEngine engine, SupplyManager supply) {
        if (client.world == null || client.player == null) return;
        tick++;

        // 0. Hiệu ứng pháo hoa/ăn mừng khi xây xong (1 lần cho mỗi lượt DONE)
        AutoBuildEngine.State st = engine.getState();
        celebration.onEngineState(st == AutoBuildEngine.State.DONE, st == AutoBuildEngine.State.BUILDING);
        if (celebration.tickActive() && tick % 3 == 0) {
            for (int i = 0; i < 6; i++) {
                double angle = (tick * 0.35) + (i * Math.PI / 3.0);
                double px = client.player.getX() + Math.cos(angle) * 1.4;
                double py = client.player.getY() + 1.2 + (i % 3) * 0.45;
                double pz = client.player.getZ() + Math.sin(angle) * 1.4;
                spawnPoint(client, new DustParticleEffect(celebration.colorForStep(i), 1.1f), px, py, pz);
            }
        }

        if (tick % 8 != 0) return;

        // 1. Đánh dấu rương tiếp tế (SUPPLY viền trắng)
        for (BlockPos chest : supply.getAllChests()) {
            if (chest.isWithinDistance(client.player.getBlockPos(), 48)) {
                spawnPoint(client, WHITE_CHEST, chest.getX() + 0.5, chest.getY() + 1.15, chest.getZ() + 0.5);
            }
        }

        // 2. Đánh dấu các điểm dừng DRY MARK (xanh lam)
        DryRunSimulator.DryRunResult dry = engine.getLastDryRun();
        if (config.dryMark && dry != null) {
            List<BlockPos> stops = dry.stopPoints();
            int limit = Math.min(stops.size(), 24);
            for (int i = 0; i < limit; i++) {
                BlockPos s = stops.get(i);
                spawnPoint(client, BLUE_DRY, s.getX() + 0.5, s.getY() + 0.25, s.getZ() + 0.5);
                spawnPoint(client, BLUE_DRY, s.getX() + 0.5, s.getY() + 1.25, s.getZ() + 0.5);
            }
        }


        SchematicData sch = engine.getSchematic();
        if (sch == null || !config.anchorSet) return;
        BlockPos min = config.getAnchorPos();
        BlockPos max = sch.getMaxCorner(min, config.rotationDeg);

        // 3. Khung bao BOUNDS (xanh lá)
        if (config.bounds) {
            int[][] corners = {
                {min.getX(), min.getY(), min.getZ()},
                {max.getX() + 1, min.getY(), min.getZ()},
                {min.getX(), min.getY(), max.getZ() + 1},
                {max.getX() + 1, min.getY(), max.getZ() + 1},
                {min.getX(), max.getY() + 1, min.getZ()},
                {max.getX() + 1, max.getY() + 1, min.getZ()},
                {min.getX(), max.getY() + 1, max.getZ() + 1},
                {max.getX() + 1, max.getY() + 1, max.getZ() + 1}
            };
            for (int[] c : corners) {
                spawnPoint(client, GREEN_BOUNDS, c[0], c[1], c[2]);
            }
        }

        // 4. Hologram nhẹ (tối đa 48 điểm để giữ FPS ổn định trên Zalith)
        if (config.hologram && tick % 16 == 0) {
            int layer = config.currentLayer;
            List<SchematicData.BlockEntry> sample = config.oneLayer ? sch.getLayerBlocks(layer) : sch.getBlocks();
            int step = Math.max(1, sample.size() / 48);
            for (int i = 0; i < sample.size(); i += step) {
                BlockPos wp = sch.toWorldPos(sample.get(i).relPos(), min, config.rotationDeg);
                if (client.world.getBlockState(wp).isAir()) {
                    spawnPoint(client, CYAN_HOLO, wp.getX() + 0.5, wp.getY() + 0.5, wp.getZ() + 0.5);
                }
            }
        }

        // 5. Block mục tiêu đang đặt (vàng)
        if (config.target && engine.getCurrentTarget() != null) {
            BlockPos t = engine.getCurrentTarget();
            spawnPoint(client, YELLOW_TARGET, t.getX() + 0.5, t.getY() + 0.5, t.getZ() + 0.5);
        }
    }

    private void spawnPoint(MinecraftClient client, DustParticleEffect fx, double x, double y, double z) {
        if (client.world != null) {
            client.world.addParticleClient(fx, x, y, z, 0, 0, 0);
        }
    }

    public void renderHud(DrawContext ctx, AutoBuildConfig config, AutoBuildEngine engine) {
        if (!config.showHud) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.options.hudHidden) return;
        SchematicData sch = engine.getSchematic();
        if (sch == null && engine.getState() == AutoBuildEngine.State.IDLE) return;

        TextRenderer tr = client.textRenderer;
        int placed = engine.getPlacedCached();
        int total = sch != null ? sch.getTotalBlocks() : 0;
        int pct = total > 0 ? Math.min(100, (placed * 100) / total) : 0;
        int maxL = sch != null ? Math.max(0, sch.getHeight() - 1) : 0;

        int x = 6, y = 6, w = UiTheme.HUD_WIDTH, h = 34;
        ctx.fill(x, y, x + w, y + h, UiTheme.BG_PANEL);
        ctx.fill(x, y, x + 3, y + h, config.uiTheme.accent);

        String flags = (FreelookState.isEnabled() ? " [FL]" : "") + (SafeWalkState.isActive() ? " [SW]" : "");
        String title = "AUTOBUILD - " + engine.getState().label + flags;
        ctx.drawText(tr, title, x + 8, y + 5, config.uiTheme.accent, false);

        String info = String.format("L%d/%d  %d/%d (%d%%)", config.currentLayer, maxL, placed, total, pct);
        ctx.drawText(tr, info, x + 8, y + 17, UiTheme.TEXT_PRIMARY, false);

        int barX = x + 8, barY = y + 28, barW = w - 14;
        ctx.fill(barX, barY, barX + barW, barY + 3, UiTheme.BORDER);
        ctx.fill(barX, barY, barX + (barW * pct / 100), barY + 3, config.uiTheme.accent);
    }
}
