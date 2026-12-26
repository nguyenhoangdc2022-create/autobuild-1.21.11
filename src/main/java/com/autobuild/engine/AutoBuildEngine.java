package com.autobuild.engine;

import com.autobuild.builder.SafeWalkState;

import com.autobuild.analysis.DryRunSimulator;
import com.autobuild.config.AutoBuildConfig;
import com.autobuild.schematic.SchematicData;
import com.autobuild.supply.SupplyManager;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ComparatorBlock;
import net.minecraft.block.LeverBlock;
import net.minecraft.block.ObserverBlock;
import net.minecraft.block.PistonBlock;
import net.minecraft.block.RedstoneTorchBlock;
import net.minecraft.block.RepeaterBlock;
import net.minecraft.block.WallTorchBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class AutoBuildEngine {
    public enum State {
        IDLE("IDLE"),
        BUILDING("BUILDING"),
        PAUSED("PAUSED"),
        WALKING_TO_CHEST("TO CHEST"),
        REFILLING("REFILLING"),
        CLEANUP("CLEANUP"),
        DONE("DONE");

        public final String label;
        State(String label) { this.label = label; }
    }

    private final AutoBuildConfig config;
    private final SupplyManager supply;

    private SchematicData schematic;
    private State state = State.IDLE;
    private BlockPos currentTarget = null;
    private BlockPos activeChestTarget = null;
    private Item missingItemToFetch = null;

    private final Set<BlockPos> placedScaffolds = new HashSet<>();
    private final Set<BlockPos> checkedChestsThisCycle = new HashSet<>();

    private BlockPos pendingPillarPos = null;
    private int pendingPillarTicks = 0;
    private long lastScaffoldWarnMs = 0L;

    private int tickCooldown = 0;
    private long lastRefillClickMs = 0L;
    private int chestOpenWaitTicks = 0;
    private int refillClicksThisChest = 0;
    private int placedCached = 0;
    private long botStartTimeMs = 0L;
    private long botElapsedMs = 0L;
    private int tickCounter = 0;

    private DryRunSimulator.DryRunResult lastDryRun = null;

    public AutoBuildEngine(AutoBuildConfig config, SupplyManager supply) {
        this.config = config;
        this.supply = supply;
    }

    public void setSchematic(SchematicData data, MinecraftClient client) {
        this.schematic = data;
        this.lastDryRun = null;
        this.placedScaffolds.clear();
        this.checkedChestsThisCycle.clear();
        this.currentTarget = null;
        this.pendingPillarPos = null;
        this.pendingPillarTicks = 0;
        this.placedCached = 0;
        this.state = data == null ? State.IDLE : State.PAUSED;
        this.botElapsedMs = 0L;
        if (data != null && client.player != null) {
            config.selectedSchematicName = data.getName();
            if (!config.anchorSet) {
                config.setAnchorPos(client.player.getBlockPos());
            }
            config.currentLayer = Math.min(config.currentLayer, Math.max(0, data.getHeight() - 1));
            config.save();
        }
    }

    public SchematicData getSchematic() { return schematic; }
    public State getState() { return state; }
    public BlockPos getCurrentTarget() { return currentTarget; }
    public DryRunSimulator.DryRunResult getLastDryRun() { return lastDryRun; }
    public void clearDryRun() { this.lastDryRun = null; }
    public int getPlacedCached() { return placedCached; }

    public long getBotElapsedSeconds() {
        long extra = (state != State.IDLE && state != State.PAUSED && state != State.DONE && botStartTimeMs > 0)
                ? (System.currentTimeMillis() - botStartTimeMs) : 0;
        return (botElapsedMs + extra) / 1000L;
    }

    public void resetTimer() {
        botElapsedMs = 0L;
        botStartTimeMs = System.currentTimeMillis();
    }

    public void toggleStartPause(MinecraftClient client) {
        if (schematic == null) {
            if (client.player != null) {
                client.player.sendMessage(Text.literal("§c[AutoBuild] Chưa nạp file .litematic trong tab FILES."), false);
            }
            return;
        }
        if (state == State.BUILDING || state == State.WALKING_TO_CHEST || state == State.REFILLING || state == State.CLEANUP) {
            pause();
        } else {
            start(client);
        }
    }

    public void start(MinecraftClient client) {
        if (schematic == null) return;
        if (!config.anchorSet && client.player != null) {
            config.setAnchorPos(client.player.getBlockPos());
            config.save();
        }
        this.checkedChestsThisCycle.clear();
        this.missingItemToFetch = null;
        this.pendingPillarPos = null;
        this.pendingPillarTicks = 0;
        this.botStartTimeMs = System.currentTimeMillis();
        this.state = State.BUILDING;
        SafeWalkState.setActive(config.scaffold);
    }

    public void pause() {
        SafeWalkState.setActive(false);
        if (botStartTimeMs > 0 && state != State.PAUSED && state != State.IDLE && state != State.DONE) {
            botElapsedMs += System.currentTimeMillis() - botStartTimeMs;
        }
        botStartTimeMs = 0L;
        currentTarget = null;
        pendingPillarPos = null;
        pendingPillarTicks = 0;
        if (schematic != null && state != State.DONE) {
            state = State.PAUSED;
        } else if (schematic == null) {
            state = State.IDLE;
        }
    }

    public void runDryRun(MinecraftClient client) {
        this.lastDryRun = DryRunSimulator.simulate(client, schematic, config, supply);
    }

    public void stepOnce(MinecraftClient client) {
        if (schematic == null || client.player == null || client.world == null) return;
        boolean wasRunning = (state == State.BUILDING);
        if (!wasRunning) state = State.BUILDING;
        tickBuildStep(client);
        if (!wasRunning && state == State.BUILDING) {
            state = State.PAUSED;
        }
    }

    public void tick(MinecraftClient client) {
        tickCounter++;
        if (client.player == null || client.world == null || schematic == null) return;

        if (tickCounter % 10 == 0 && config.anchorSet) {
            int count = 0;
            BlockPos anchor = config.getAnchorPos();
            for (SchematicData.BlockEntry e : schematic.getBlocks()) {
                BlockPos wp = schematic.toWorldPos(e.relPos(), anchor, config.rotationDeg);
                BlockState exp = schematic.toWorldState(e.state(), config.rotationDeg);
                if (client.world.getBlockState(wp).isOf(exp.getBlock())) {
                    count++;
                }
            }
            this.placedCached = count;
        }

        if (state == State.IDLE || state == State.PAUSED || state == State.DONE) return;

        if (tickCooldown > 0) {
            tickCooldown--;
            return;
        }

        switch (state) {
            case BUILDING -> tickBuildStep(client);
            case WALKING_TO_CHEST -> tickWalkToChest(client);
            case REFILLING -> tickRefill(client);
            case CLEANUP -> tickCleanupScaffold(client);
            default -> {}
        }
    }

    private void tickBuildStep(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) return;

        if (pendingPillarPos != null) {
            tickPendingPillar(client, player);
            return;
        }

        int maxLayer = schematic.getHeight() - 1;
        int startY = config.byLayer ? MathHelper.clamp(config.currentLayer, 0, maxLayer) : 0;
        int endY = config.byLayer ? startY : maxLayer;

        List<SchematicData.BlockEntry> normalPending = new ArrayList<>();
        List<SchematicData.BlockEntry> deferredPending = new ArrayList<>();

        BlockPos anchor = config.getAnchorPos();
        for (int y = startY; y <= endY; y++) {
            for (SchematicData.BlockEntry e : schematic.getLayerBlocks(y)) {
                BlockPos wPos = schematic.toWorldPos(e.relPos(), anchor, config.rotationDeg);
                BlockState exp = schematic.toWorldState(e.state(), config.rotationDeg);
                if (exp.getBlock().asItem() == Items.AIR) continue;
                if (!client.world.getBlockState(wPos).isOf(exp.getBlock())) {
                    if (config.pistonLast && isDeferredBlock(exp.getBlock())) {
                        deferredPending.add(e);
                    } else {
                        normalPending.add(e);
                    }
                }
            }
        }

        List<SchematicData.BlockEntry> candidates = !normalPending.isEmpty() ? normalPending : deferredPending;
        if (candidates.isEmpty()) {
            // Lên tầng kế tiếp trước khi dọn kính để không tự phá chân đang đứng
            if (config.byLayer && config.autoNextLayer && config.currentLayer < maxLayer) {
                config.currentLayer++;
                config.save();
                player.sendMessage(Text.literal("§a[AutoBuild] Chuyển lên tầng L" + config.currentLayer), false);
                return;
            }
            if (config.cleanScaffold && !placedScaffolds.isEmpty()) {
                state = State.CLEANUP;
                return;
            }
            pause();
            state = State.DONE;
            if (config.byLayer && !config.autoNextLayer && config.currentLayer < maxLayer) {
                player.sendMessage(Text.literal("§a[AutoBuild] Hoàn tất tầng L" + config.currentLayer + "!"), false);
            } else {
                player.sendMessage(Text.literal("§a[AutoBuild] Hoàn tất 100%! (" + schematic.getTotalBlocks() + "/" + schematic.getTotalBlocks() + ")"), false);
            }
            return;
        }

        Vec3d eye = player.getEyePos();
        candidates.sort(Comparator.comparingDouble(e ->
                Vec3d.ofCenter(schematic.toWorldPos(e.relPos(), anchor, config.rotationDeg)).squaredDistanceTo(eye)));

        SchematicData.BlockEntry chosen = null;
        Item chosenItem = Items.AIR;
        for (SchematicData.BlockEntry e : candidates) {
            BlockPos wp = schematic.toWorldPos(e.relPos(), anchor, config.rotationDeg);
            if (Vec3d.ofCenter(wp).squaredDistanceTo(eye) > 4.2 * 4.2) break;
            Item item = schematic.toWorldState(e.state(), config.rotationDeg).getBlock().asItem();
            if (item == Items.AIR || findItemSlot(player.getInventory(), item) == -1) continue;
            if (findPlacementHit(client, wp) == null) continue;
            if (player.getBoundingBox().maxX > wp.getX() && player.getBoundingBox().minX < wp.getX() + 1.0
                    && player.getBoundingBox().maxY > wp.getY() && player.getBoundingBox().minY < wp.getY() + 1.0
                    && player.getBoundingBox().maxZ > wp.getZ() && player.getBoundingBox().minZ < wp.getZ() + 1.0) continue;
            chosen = e;
            chosenItem = item;
            break;
        }
        if (chosen == null) {
            for (SchematicData.BlockEntry e : candidates) {
                Item item = schematic.toWorldState(e.state(), config.rotationDeg).getBlock().asItem();
                if (item == Items.AIR) continue;
                if (findItemSlot(player.getInventory(), item) != -1) {
                    chosen = e;
                    chosenItem = item;
                    break;
                }
            }
        }

        if (chosen == null) {
            Item need = schematic.toWorldState(candidates.getFirst().state(), config.rotationDeg).getBlock().asItem();
            if (tryStartRefill(player, need)) return;
            tickCooldown = 20;
            return;
        }

        BlockPos targetPos = schematic.toWorldPos(chosen.relPos(), anchor, config.rotationDeg);
        currentTarget = targetPos;
        Vec3d targetCenter = Vec3d.ofCenter(targetPos);
        double dist = targetCenter.distanceTo(eye);

        BlockPos feet = player.getBlockPos();
        int dy = targetPos.getY() - feet.getY();
        double hDist = Math.hypot(targetCenter.x - player.getX(), targetCenter.z - player.getZ());

        // Mục tiêu cao hơn 2 block -> nhảy bắc trụ kính dưới chân
        if (config.scaffold && config.move && (dy >= 3 || (dy == 2 && (findPlacementHit(client, targetPos) == null || player.horizontalCollision))) && (hDist <= 3.5 || player.horizontalCollision)) {
            if (tryStartPillarUp(client, player)) return;
        }

        if (dist > 4.2) {
            if (config.move) {
                if (config.scaffold && tryBridgeStep(client, player, targetCenter)) return;
                walkToward(player, targetCenter);
            }
            return;
        }

        BlockHitResult hit = findPlacementHit(client, targetPos);
        if (hit == null) {
            if (config.scaffold) {
                BlockPos scPos = targetPos.down();
                if (client.world.getBlockState(scPos).isReplaceable()) {
                    Item scItem = findAvailableScaffoldItem(player.getInventory());
                    if (scItem != Items.AIR) {
                        BlockHitResult scHit = findPlacementHit(client, scPos);
                        if (scHit != null && selectAndPlace(client, scItem, scHit)) {
                            placedScaffolds.add(scPos);
                            tickCooldown = config.fast ? 1 : config.placeDelayTicks;
                            return;
                        }
                    } else if (tryStartRefill(player, getScaffoldItem())) {
                        return;
                    }
                }
            }
            if (config.airPlace) {
                hit = new BlockHitResult(targetCenter, Direction.UP, targetPos, false);
            } else {
                tickCooldown = 4;
                return;
            }
        }

        if (selectAndPlace(client, chosenItem, hit)) {
            tickCooldown = config.fast ? 1 : config.placeDelayTicks;
        } else {
            tickCooldown = 2;
        }
    }

    private int pillarCenterTicks = 0;

    private final java.util.Map<BlockPos, Long> failBlacklist = new java.util.HashMap<>();
    private final java.util.Map<BlockPos, Integer> failCounts = new java.util.HashMap<>();
    private final java.util.Map<BlockPos, Long> pendingVerify = new java.util.HashMap<>();
    private long nextPillarAllowedMs = 0L;
    private Item pickedItem = Items.AIR;
    private BlockPos pickedPos = null;
    private BlockHitResult pickedHit = null;
    private boolean pickedAnyWithItem = false;
    private Item pickedMissingItem = Items.AIR;

    private void updateVerifyAndBlacklist(MinecraftClient client, long nowMs) {
        if (client.world != null && !pendingVerify.isEmpty()) {
            var it = pendingVerify.entrySet().iterator();
            while (it.hasNext()) {
                var en = it.next();
                BlockPos p = en.getKey();
                if (client.player != null && Vec3d.ofCenter(p).squaredDistanceTo(client.player.getEyePos()) > 256.0) {
                    it.remove();
                    continue;
                }
                if (!client.world.getBlockState(p).isReplaceable()) {
                    failCounts.remove(p);
                    failBlacklist.remove(p);
                    it.remove();
                } else if (nowMs >= en.getValue()) {
                    it.remove();
                    markPlaceFailed(p, nowMs);
                }
            }
        }
        if (!failBlacklist.isEmpty()) {
            failBlacklist.entrySet().removeIf(en -> en.getValue() <= nowMs);
        }
    }

    private void markPlaceFailed(BlockPos pos, long nowMs) {
        BlockPos key = pos.toImmutable();
        int fails = failCounts.merge(key, 1, Integer::sum);
        long banMs = fails == 1 ? 1500L : (fails == 2 ? 4000L : 10000L);
        failBlacklist.put(key, nowMs + banMs);
    }

    private boolean isBetterScan(BlockPos a, BlockPos b) {
        if (a.getY() != b.getY()) return a.getY() < b.getY();
        int sa = Math.floorDiv(a.getZ(), 4);
        int sb = Math.floorDiv(b.getZ(), 4);
        if (sa != sb) return sa < sb;
        int xa = (sa & 1) == 0 ? a.getX() : -a.getX();
        int xb = (sb & 1) == 0 ? b.getX() : -b.getX();
        if (xa != xb) return xa < xb;
        return a.getZ() < b.getZ();
    }

    private boolean isFrontFace(Vec3d eye, BlockHitResult hit) {
        Vec3d pos = hit.getPos();
        Direction f = hit.getSide();
        return (eye.x - pos.x) * f.getOffsetX() + (eye.y - pos.y) * f.getOffsetY() + (eye.z - pos.z) * f.getOffsetZ() > 0.0;
    }

    private boolean hasSolidNeighbor(MinecraftClient client, BlockPos pos) {
        if (client.world == null) return false;
        for (Direction dir : Direction.values()) {
            if (!client.world.getBlockState(pos.offset(dir)).isReplaceable()) return true;
        }
        return false;
    }

    private boolean pickSmartTarget(MinecraftClient client, ClientPlayerEntity player, Vec3d eye, java.lang.Iterable<SchematicData.BlockEntry> candidates, long nowMs) {
        pickedItem = Items.AIR; pickedPos = null; pickedHit = null;
        pickedAnyWithItem = false; pickedMissingItem = Items.AIR;
        Item backItem = Items.AIR, adjItem = Items.AIR, anyItem = Items.AIR;
        BlockPos backPos = null, adjPos = null, anyPos = null;
        BlockHitResult backHit = null;
        Item lastItem = Items.AIR; boolean lastHas = false;
        var bb = player.getBoundingBox();
        double maxSq = 4.2 * 4.2;
        for (SchematicData.BlockEntry e : candidates) {
            Item item = schematic.toWorldState(e.state(), config.rotationDeg).getBlock().asItem();
            if (item == Items.AIR) continue;
            boolean has = (item == lastItem) ? lastHas : (findItemSlot(player.getInventory(), item) != -1);
            lastItem = item; lastHas = has;
            if (!has) {
                if (pickedMissingItem == Items.AIR) pickedMissingItem = item;
                continue;
            }
            pickedAnyWithItem = true;
            BlockPos wp = schematic.toWorldPos(e.relPos(), anchor, config.rotationDeg);
            Long ban = failBlacklist.get(wp);
            if (ban != null && ban > nowMs) continue;
            if (pendingVerify.containsKey(wp)) continue;
            boolean collides = bb.maxX > wp.getX() + 0.001 && bb.minX < wp.getX() + 0.999
                    && bb.maxY > wp.getY() + 0.001 && bb.minY < wp.getY() + 0.999
                    && bb.maxZ > wp.getZ() + 0.001 && bb.minZ < wp.getZ() + 0.999;
            if (!collides && Vec3d.ofCenter(wp).squaredDistanceTo(eye) <= maxSq) {
                BlockHitResult ch = findPlacementHit(client, wp);
                if (ch != null) {
                    if (isFrontFace(eye, ch)) {
                        if (pickedPos == null || isBetterScan(wp, pickedPos)) {
                            pickedPos = wp; pickedItem = item; pickedHit = ch;
                        }
                    } else if (pickedPos == null && (backPos == null || isBetterScan(wp, backPos))) {
                        backPos = wp; backItem = item; backHit = ch;
                    }
                    continue;
                }
            }
            if (pickedPos != null) continue;
            if (anyPos == null || isBetterScan(wp, anyPos)) { anyPos = wp; anyItem = item; }
            if (!collides && (adjPos == null || isBetterScan(wp, adjPos)) && hasSolidNeighbor(client, wp)) {
                adjPos = wp; adjItem = item;
            }
        }
        if (pickedPos != null) return true;
        if (backPos != null) { pickedPos = backPos; pickedItem = backItem; pickedHit = backHit; return true; }
        if (adjPos != null) { pickedPos = adjPos; pickedItem = adjItem; return true; }
        if (anyPos != null) { pickedPos = anyPos; pickedItem = anyItem; return true; }
        return false;
    }

    private boolean tryStartPillarUp(MinecraftClient client, ClientPlayerEntity player) {
        if (client.world == null || !player.isOnGround()) return false;
        BlockPos feet = player.getBlockPos();
        BlockPos below = feet.down();
        if (client.world.getBlockState(below).isReplaceable()) return false;
        if (!client.world.getBlockState(feet).isReplaceable()) return false;
        if (!client.world.getBlockState(feet.up(1)).isReplaceable()) return false;
        if (!client.world.getBlockState(feet.up(2)).isReplaceable()) return false;

        Item scItem = findAvailableScaffoldItem(player.getInventory());
        if (scItem == Items.AIR) {
            if (tryStartRefill(player, getScaffoldItem())) return true;
            warnNoGlass(player);
            return false;
        }

        double ox = (feet.getX() + 0.5) - player.getX();
        double oz = (feet.getZ() + 0.5) - player.getZ();
        double offset = Math.hypot(ox, oz);
        if (offset > 0.25 && pillarCenterTicks < 6) {
            double spd = Math.min(0.15, offset * 0.5);
            player.setVelocity(ox / offset * spd, player.getVelocity().y, oz / offset * spd);
            pillarCenterTicks++;
            return true;
        }
        pillarCenterTicks = 0;
        player.setVelocity(0, player.getVelocity().y, 0);

        aimAt(player, Vec3d.ofCenter(below).add(0, 0.5, 0));
        pendingPillarPos = feet;
        pendingPillarTicks = 0;
        player.jump();
        return true;
    }

    private void tickPendingPillar(MinecraftClient client, ClientPlayerEntity player) {
        if (client.world == null || pendingPillarPos == null) {
            pendingPillarPos = null;
            pendingPillarTicks = 0;
            return;
        }
        pendingPillarTicks++;
        if (pendingPillarTicks > 15
                || (pendingPillarTicks > 3 && player.isOnGround())
                || player.getY() < pendingPillarPos.getY() - 0.5) {
            pendingPillarPos = null;
            pendingPillarTicks = 0;
            return;
        }

        double cx = pendingPillarPos.getX() + 0.5;
        double cz = pendingPillarPos.getZ() + 0.5;
        player.setVelocity((cx - player.getX()) * 0.2, player.getVelocity().y, (cz - player.getZ()) * 0.2);

        BlockPos below = pendingPillarPos.down();
        Vec3d topFace = Vec3d.ofCenter(below).add(0, 0.5, 0);
        aimAt(player, topFace);

        if (player.getY() >= pendingPillarPos.getY() + 1.01
                && client.world.getBlockState(pendingPillarPos).isReplaceable()
                && !client.world.getBlockState(below).isReplaceable()) {
            Item scItem = findAvailableScaffoldItem(player.getInventory());
            if (scItem != Items.AIR) {
                BlockHitResult hit = new BlockHitResult(topFace, Direction.UP, below, false);
                if (selectAndPlace(client, scItem, hit)) {
                    placedScaffolds.add(pendingPillarPos);
                    tickCooldown = config.fast ? 2 : Math.max(2, config.placeDelayTicks);
                }
            }
            pendingPillarPos = null;
            pendingPillarTicks = 0;
        }
    }

    private boolean tryBridgeStep(MinecraftClient client, ClientPlayerEntity player, Vec3d targetCenter) {
        if (client.world == null || !player.isOnGround()) return false;
        double dx = targetCenter.x - player.getX();
        double dz = targetCenter.z - player.getZ();
        double len = Math.hypot(dx, dz);
        if (len < 0.3) return false;

        BlockPos feet = player.getBlockPos();
        BlockPos ahead = new BlockPos(
                MathHelper.floor(player.getX() + (dx / len) * 0.7),
                feet.getY(),
                MathHelper.floor(player.getZ() + (dz / len) * 0.7)
        );
        if (ahead.equals(feet)) return false;

        BlockPos bridgeFeet = null;
        if (ahead.getX() != feet.getX() && ahead.getZ() != feet.getZ()) {
            BlockPos stepX = new BlockPos(ahead.getX(), feet.getY(), feet.getZ());
            BlockPos stepZ = new BlockPos(feet.getX(), feet.getY(), ahead.getZ());
            if (needsHighBridge(client, stepX)) bridgeFeet = stepX;
            else if (needsHighBridge(client, stepZ)) bridgeFeet = stepZ; else if (needsHighBridge(client, ahead)) bridgeFeet = ahead;
        } else if (needsHighBridge(client, ahead)) {
            bridgeFeet = ahead;
        }

        if (bridgeFeet == null) { SafeWalkState.setAllowLedgeDrop(true); return false; } SafeWalkState.setAllowLedgeDrop(false);

        player.setVelocity(0, player.getVelocity().y, 0);
        BlockPos bridgeBlockPos = bridgeFeet.down();
        Item scItem = findAvailableScaffoldItem(player.getInventory());
        if (scItem == Items.AIR) {
            if (tryStartRefill(player, getScaffoldItem())) return true;
            warnNoGlass(player);
            return true;
        }

        BlockHitResult hit = findPlacementHit(client, bridgeBlockPos);
        if (hit != null && selectAndPlace(client, scItem, hit)) {
            placedScaffolds.add(bridgeBlockPos);
            tickCooldown = config.fast ? 1 : config.placeDelayTicks;
            return true;
        }
        return false;
    }

    private boolean needsHighBridge(MinecraftClient client, BlockPos aheadFeet) {
        if (client.world == null) return false;
        if (!client.world.getBlockState(aheadFeet).isReplaceable()) return false;
        return client.world.getBlockState(aheadFeet.down()).isReplaceable()
                && client.world.getBlockState(aheadFeet.down(2)).isReplaceable()
                && client.world.getBlockState(aheadFeet.down(3)).isReplaceable();
    }

    private long lastNoChestWarnMs = 0L;

    private boolean tryStartRefill(ClientPlayerEntity player, Item need) {
        if (!config.refill || config.supplyChests.isEmpty() || need == Items.AIR) return false;
        BlockPos chest = findNextUncheckedChest(need, player);
        if (chest != null) {
            this.missingItemToFetch = need;
            this.activeChestTarget = chest;
            this.chestOpenWaitTicks = 0;
            this.refillClicksThisChest = 0;
            this.state = State.WALKING_TO_CHEST;
            return true;
        }
        long now = System.currentTimeMillis();
        if (now - lastNoChestWarnMs >= 10000L) {
            lastNoChestWarnMs = now;
            player.sendMessage(Text.literal("§e[AutoBuild] Đã kiểm tra hết rương tiếp tế. Tiếp tục với vật liệu hiện có."), false);
        }
        return false;
    }

    private void warnNoGlass(ClientPlayerEntity player) {
        long now = System.currentTimeMillis();
        if (now - lastScaffoldWarnMs >= 5000L) {
            lastScaffoldWarnMs = now;
            player.sendMessage(Text.literal("§e[AutoBuild] Cần kính (lime_stained_glass hoặc glass) để bắc cầu lên cao."), false);
        }
    }

    private void tickWalkToChest(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null || activeChestTarget == null) {
            state = State.BUILDING;
            return;
        }
        Vec3d chestVec = Vec3d.ofCenter(activeChestTarget);
        double dist = chestVec.distanceTo(player.getEyePos());
        if (dist > 3.8) {
            if (config.move) {
                walkToward(player, chestVec);
                return;
            }
            checkedChestsThisCycle.add(activeChestTarget);
            state = State.BUILDING;
            return;
        }
        Direction face = player.getEyePos().y < chestVec.y ? Direction.DOWN : Direction.UP;
        Vec3d hitPos = chestVec.add(0, face == Direction.DOWN ? -0.5 : 0.5, 0);
        aimAt(player, hitPos);
        BlockHitResult bhr = new BlockHitResult(hitPos, face, activeChestTarget, false);
        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, bhr);
        checkedChestsThisCycle.add(activeChestTarget);
        state = State.REFILLING;
        chestOpenWaitTicks = 0;
        refillClicksThisChest = 0;
    }

    private void tickRefill(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) {
            state = State.BUILDING;
            return;
        }
        ScreenHandler handler = player.currentScreenHandler;
        int containerSize = 0;
        if (handler instanceof GenericContainerScreenHandler g) {
            containerSize = g.getRows() * 9;
        } else if (handler instanceof ShulkerBoxScreenHandler) {
            containerSize = 27;
        }

        if (containerSize == 0) {
            chestOpenWaitTicks++;
            if (chestOpenWaitTicks > 25) state = State.BUILDING;
            return;
        }

        if (activeChestTarget != null) supply.snapshotOpenContainer(activeChestTarget, handler);

        long now = System.currentTimeMillis();
        if (now - lastRefillClickMs < config.refillDelayMs) return;

        if (refillClicksThisChest < 54) {
            Set<Item> neededItems = schematic.getTotalItemCounts().keySet();
            for (int i = 0; i < Math.min(containerSize, handler.slots.size()); i++) {
                ItemStack stack = handler.slots.get(i).getStack();
                if (stack.isEmpty()) continue;
                Item it = stack.getItem();
                if ((it == missingItemToFetch || neededItems.contains(it) || (config.scaffold && isGlassScaffoldItem(it)))
                        && canFitInInventory(player.getInventory(), stack)) {
                    client.interactionManager.clickSlot(handler.syncId, i, 0, SlotActionType.QUICK_MOVE, player);
                    lastRefillClickMs = now;
                    refillClicksThisChest++;
                    return;
                }
            }
        }

        player.closeHandledScreen();
        if (activeChestTarget != null) supply.snapshotOpenContainer(activeChestTarget, handler);
        state = State.BUILDING;
        tickCooldown = 6;
    }

    private boolean canFitInInventory(PlayerInventory inv, ItemStack incoming) {
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty()) return true;
            if (ItemStack.areItemsAndComponentsEqual(st, incoming) && st.getCount() < st.getMaxCount()) return true;
        }
        return false;
    }

    private void tickCleanupScaffold(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            state = State.BUILDING;
            return;
        }
        placedScaffolds.removeIf(pos ->
                !isGlassScaffoldBlock(client.world.getBlockState(pos).getBlock()) || isSchematicBlockPos(pos));
        if (placedScaffolds.isEmpty()) {
            state = State.BUILDING;
            return;
        }
        Vec3d eye = player.getEyePos();
        BlockPos underFeet = player.getBlockPos().down();
        BlockPos scPos = placedScaffolds.stream()
                .filter(p -> !p.equals(underFeet))
                .min(Comparator.comparingDouble(p -> Vec3d.ofCenter(p).
squaredDistanceTo(eye)))
                .orElse(placedScaffolds.iterator().next());

        currentTarget = scPos;
        Vec3d center = Vec3d.ofCenter(scPos);
        if (center.distanceTo(eye) > 4.4) {
            if (config.move) walkToward(player, center);
            return;
        }
        aimAt(player, center);
        client.interactionManager.updateBlockBreakingProgress(scPos, Direction.UP);
        player.swingHand(Hand.MAIN_HAND);
    }

    private BlockPos findNextUncheckedChest(Item needed, ClientPlayerEntity player) {
        Vec3d eye = player.getEyePos();
        return supply.getAllChests().stream()
                .filter(pos -> !checkedChestsThisCycle.contains(pos))
                .filter(pos -> supply.chestMightHaveItem(pos, needed)
                        || (config.scaffold && isGlassScaffoldItem(needed) && supply.chestMightHaveItem(pos, Items.GLASS)))
                .min(Comparator.comparingDouble(pos -> Vec3d.ofCenter(pos).squaredDistanceTo(eye)))
                .orElse(null);
    }

    private boolean selectAndPlace(MinecraftClient client, Item item, BlockHitResult hit) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) return false;
        if (player.currentScreenHandler != player.playerScreenHandler) return false;

        int slot = findItemSlot(player.getInventory(), item);
        if (slot == -1) return false;

        if (slot >= 9) {
            int targetHotbar = pickHotbarSlot(player.getInventory());
            client.interactionManager.clickSlot(
                    player.playerScreenHandler.syncId, slot, targetHotbar, SlotActionType.SWAP, player
            );
            slot = targetHotbar;
        }

        if (player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
            if (client.getNetworkHandler() != null) {
                client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(slot));
            }
        }

        if (config.fix || config.smoothAim) aimAt(player, hit.getPos());

        var _res = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit); if (!_res.isAccepted()) return false;
        player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    private BlockHitResult findPlacementHit(MinecraftClient client, BlockPos targetPos) {
        if (client.world == null) return null;
        Vec3d eye = client.player != null ? client.player.getEyePos() : Vec3d.ofCenter(targetPos);
        BlockHitResult bestFront = null;
        double bestFrontDist = Double.MAX_VALUE;
        BlockHitResult bestAny = null;
        double bestAnyDist = Double.MAX_VALUE;
        double maxReachSq = 4.5 * 4.5;
        for (Direction dir : Direction.values()) {
            BlockPos neighbor = targetPos.offset(dir);
            if (client.world.getBlockState(neighbor).isReplaceable()) continue;
            Direction clickFace = dir.getOpposite();
            Vec3d hitVec = Vec3d.ofCenter(neighbor).add(
                    clickFace.getOffsetX() * 0.5,
                    clickFace.getOffsetY() * 0.5,
                    clickFace.getOffsetZ() * 0.5);
            double distSq = hitVec.squaredDistanceTo(eye);
            if (distSq > maxReachSq) continue;
            double dot = (eye.x - hitVec.x) * clickFace.getOffsetX()
                    + (eye.y - hitVec.y) * clickFace.getOffsetY()
                    + (eye.z - hitVec.z) * clickFace.getOffsetZ();
            if (dot > 0.0 && distSq < bestFrontDist) {
                bestFrontDist = distSq;
                bestFront = new BlockHitResult(hitVec, clickFace, neighbor, false);
            } else if (distSq < bestAnyDist) {
                bestAnyDist = distSq;
                bestAny = new BlockHitResult(hitVec, clickFace, neighbor, false);
            }
        }
        return bestFront != null ? bestFront : bestAny;
    }
    private int walkJumpCooldown = 0;

    private void walkToward(ClientPlayerEntity player, Vec3d target) {
        if (walkJumpCooldown > 0) walkJumpCooldown--;
        double dx = target.x - player.getX();
        double dz = target.z - player.getZ();
        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        if (config.smoothAim) {
            float diff = MathHelper.wrapDegrees(targetYaw - player.getYaw());
            player.setYaw(player.getYaw() + diff * 0.35f);
        } else {
            player.setYaw(targetYaw);
        }
        double len = Math.hypot(dx, dz);
        if (len <= 0.25) {
            SafeWalkState.setAllowLedgeDrop(false);
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        BlockPos feet = player.getBlockPos();
        BlockPos ahead = new BlockPos(
                MathHelper.floor(player.getX() + (dx / len) * 0.7),
                feet.getY(),
                MathHelper.floor(player.getZ() + (dz / len) * 0.7));
        boolean allowDrop = false;
        boolean stepUpClear = false;
        if (mc != null && mc.world != null && !ahead.equals(feet)) {
            boolean highDrop = needsHighBridge(mc, ahead);
            if (ahead.getX() != feet.getX() && ahead.getZ() != feet.getZ()) {
                BlockPos sx = new BlockPos(ahead.getX(), feet.getY(), feet.getZ());
                BlockPos sz = new BlockPos(feet.getX(), feet.getY(), ahead.getZ());
                highDrop = highDrop || needsHighBridge(mc, sx) || needsHighBridge(mc, sz);
            }
            allowDrop = !highDrop;
            stepUpClear = !mc.world.getBlockState(ahead).isReplaceable()
                    && mc.world.getBlockState(ahead.up()).isReplaceable()
                    && mc.world.getBlockState(ahead.up(2)).isReplaceable();
        }
        SafeWalkState.setAllowLedgeDrop(allowDrop);
        double speed = Math.min(0.16, len * 0.45);
        if (!player.isOnGround()) speed *= 0.85;
        player.setVelocity(dx / len * speed, player.getVelocity().y, dz / len * speed);
        if (player.isOnGround() && player.horizontalCollision && stepUpClear && walkJumpCooldown == 0) {
            player.jump();
            walkJumpCooldown = 10;
        }
    }

    private void aimAt(ClientPlayerEntity player, Vec3d target) {
        Vec3d eye = player.getEyePos();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float wantYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float wantPitch = (float) (-Math.toDegrees(Math.atan2(dy, horiz)));

        if (config.smoothAim) {
            player.setYaw(player.getYaw() + MathHelper.wrapDegrees(wantYaw - player.getYaw()) * 0.45f);
            player.setPitch(MathHelper.clamp(player.getPitch() + (wantPitch - player.getPitch()) * 0.45f, -90f, 90f));
        } else {
            player.setYaw(wantYaw);
            player.setPitch(MathHelper.clamp(wantPitch, -90f, 90f));
        }
    }

    private int findItemSlot(PlayerInventory inv, Item item) {
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getStack(i);
            if (!st.isEmpty() && st.isOf(item)) return i;
        }
        return -1;
    }

    private int pickHotbarSlot(PlayerInventory inv) {
        for (int i = 8; i >= 0; i--) {
            if (inv.getStack(i).isEmpty()) return i;
        }
        return 7;
    }
    private boolean isDeferredBlock(Block block) {
        return block instanceof PistonBlock
                || block instanceof ObserverBlock
                || block instanceof RepeaterBlock
                || block instanceof ComparatorBlock
                || block instanceof RedstoneTorchBlock
                || block instanceof WallTorchBlock
                || block instanceof LeverBlock;
    }

    private boolean isSchematicBlockPos(BlockPos worldPos) {
        if (schematic == null || !config.anchorSet) return false;
        BlockPos anchor = config.getAnchorPos();
        int relY = worldPos.getY() - anchor.getY();
        if (relY < 0 || relY >= schematic.getHeight()) return false;
        for (SchematicData.BlockEntry e : schematic.getLayerBlocks(relY)) {
            if (e.state().getBlock().asItem() == Items.AIR) continue;
            if (schematic.toWorldPos(e.relPos(), anchor, config.rotationDeg).equals(worldPos)) return true;
        }
        return false;
    }

    private boolean isGlassScaffoldBlock(Block block) {
        if (block == Blocks.AIR) return false;
        if (block == getScaffoldBlock()) return true;
        String path = Registries.BLOCK.getId(block).getPath();
        return path.equals("glass") || path.endsWith("_stained_glass");
    }

    private boolean isGlassScaffoldItem(Item item) {
        if (item == Items.AIR) return false;
        if (item == getScaffoldItem()) return true;
        String path = Registries.ITEM.getId(item).getPath();
        return path.equals("glass") || path.endsWith("_stained_glass");
    }

    private Item findAvailableScaffoldItem(PlayerInventory inv) {
        Item primary = getScaffoldItem();
        if (primary != Items.AIR && findItemSlot(inv, primary) != -1) return primary;
        if (findItemSlot(inv, Items.GLASS) != -1) return Items.GLASS;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty()) continue;
            if (Registries.ITEM.getId(st.getItem()).getPath().endsWith("_stained_glass")) return st.getItem();
        }
        return Items.AIR;
    }

    private Block getScaffoldBlock() {
        Identifier id = Identifier.tryParse(config.scaffoldBlockId);
        if (id == null) return Blocks.LIME_STAINED_GLASS;
        Block block = Registries.BLOCK.get(id);
        return block == Blocks.AIR ? Blocks.LIME_STAINED_GLASS : block;
    }

    private Item getScaffoldItem() {
        return getScaffoldBlock().asItem();
    }
}
