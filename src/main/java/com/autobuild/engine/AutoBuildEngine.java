package com.autobuild.engine;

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
        this.botStartTimeMs = System.currentTimeMillis();
        this.state = State.BUILDING;
    }

    public void pause() {
        if (botStartTimeMs > 0 && state != State.PAUSED && state != State.IDLE && state != State.DONE) {
            botElapsedMs += System.currentTimeMillis() - botStartTimeMs;
        }
        botStartTimeMs = 0L;
        currentTarget = null;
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

        // Cập nhật số block đã đặt định kỳ mỗi 10 tick cho mượt trên điện thoại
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
            if (config.cleanScaffold && !placedScaffolds.isEmpty()) {
                state = State.CLEANUP;
                return;
            }
            if (config.byLayer && config.autoNextLayer && config.currentLayer < maxLayer) {
                config.currentLayer++;
                config.save();
                player.sendMessage(Text.literal("§a[AutoBuild] Chuyển lên tầng L" + config.currentLayer), false);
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

        // Chọn block đầu tiên có vật liệu trong túi
        SchematicData.BlockEntry chosen = null;
        Item chosenItem = Items.AIR;
        for (SchematicData.BlockEntry e : candidates) {
            Item item = schematic.toWorldState(e.state(), config.rotationDeg).getBlock().asItem();
            if (item == Items.AIR) continue;
            if (findItemSlot(player.getInventory(), item) != -1) {
                chosen = e;
                chosenItem = item;
                break;
            }
        }

        // Hết vật liệu trong túi -> tự đi rương nếu bật REFILL
        if (chosen == null) {
            if (config.refill && !config.supplyChests.isEmpty()) {
                Item need = schematic.toWorldState(candidates.getFirst().state(), config.rotationDeg).getBlock().asItem();
                BlockPos chest = findNextUncheckedChest(need, player);
                if (chest != null) {
                    this.missingItemToFetch = need;
                    this.activeChestTarget = chest;
                    this.chestOpenWaitTicks = 0;
                    this.refillClicksThisChest = 0;
                    this.state = State.WALKING_TO_CHEST;
                    return;
                }
                player.sendMessage(Text.literal("§e[AutoBuild] Đã kiểm tra hết rương tiếp tế. Tiếp tục với vật liệu hiện có."), false);
            }
            tickCooldown = 20;
            return;
        }

        BlockPos targetPos = schematic.toWorldPos(chosen.relPos(), anchor, config.rotationDeg);
        currentTarget = targetPos;
        double dist = Vec3d.ofCenter(targetPos).distanceTo(eye);

        // Nếu xa hơn tầm đặt tay -> di chuyển lại gần nếu bật MOVE
        if (dist > 4.4) {
            if (config.move) {
                walkToward(player, Vec3d.ofCenter(targetPos));
            }
            return;
        }

        // Tìm mặt tựa để đặt (hoặc đặt tạm scaffold kính xanh)
        BlockHitResult hit = findPlacementHit(client, targetPos);
        if (hit == null) {
            if (config.scaffold) {
                BlockPos scPos = targetPos.down();
                if (client.world.getBlockState(scPos).isReplaceable()) {
                    Item scItem = getScaffoldItem();
                    if (findItemSlot(player.getInventory(), scItem) != -1) {
                        BlockHitResult scHit = findPlacementHit(client, scPos);
                        if (scHit != null && selectAndPlace(client, scItem, scHit)) {
                            placedScaffolds.add(scPos);
                            tickCooldown = config.fast ? 1 : config.placeDelayTicks;
                            return;
                        }
                    }
                }
            }
            if (config.airPlace) {
                hit = new BlockHitResult(Vec3d.ofCenter(targetPos), Direction.UP, targetPos, false);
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
            }
            return;
        }
        aimAt(player, chestVec);
        BlockHitResult bhr = new BlockHitResult(chestVec, Direction.UP, activeChestTarget, false);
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
            if (chestOpenWaitTicks > 25) {
                state = State.BUILDING;
            }
            return;
        }

        if (activeChestTarget != null) {
            supply.snapshotOpenContainer(activeChestTarget, handler);
        }

        long now = System.currentTimeMillis();
        if (now - lastRefillClickMs < config.refillDelayMs) return;

        // Tránh lặp vô hạn khi túi đầy hoặc rương lag
        if (refillClicksThisChest < 54) {
            Set<Item> neededItems = schematic.getTotalItemCounts().keySet();
            Item scItem = getScaffoldItem();

            for (int i = 0; i < Math.min(containerSize, handler.slots.size()); i++) {
                ItemStack stack = handler.slots.get(i).getStack();
                if (stack.isEmpty()) continue;
                Item it = stack.getItem();
                if ((it == missingItemToFetch || neededItems.contains(it) || (config.scaffold && it == scItem))
                        && canFitInInventory(player.getInventory(), stack)) {
                    client.interactionManager.clickSlot(handler.syncId, i, 0, SlotActionType.QUICK_MOVE, player);
                    lastRefillClickMs = now;
                    refillClicksThisChest++;
                    return;
                }
            }
        }

        // Xong rương này -> đóng lại và tiếp tục xây
        player.closeHandledScreen();
        if (activeChestTarget != null) {
            supply.snapshotOpenContainer(activeChestTarget, handler);
        }
        state = State.BUILDING;
        tickCooldown = 6;
    }

    private boolean canFitInInventory(PlayerInventory inv, ItemStack incoming) {
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty()) return true;
            if (ItemStack.areItemsAndComponentsEqual(st, incoming) && st.getCount() < st.getMaxCount()) {
                return true;
            }
        }
        return false;
    }

    private void tickCleanupScaffold(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            state = State.BUILDING;
            return;
        }
        Block scBlock = getScaffoldBlock();
        placedScaffolds.removeIf(pos -> !client.world.getBlockState(pos).isOf(scBlock));
        if (placedScaffolds.isEmpty()) {
            state = State.BUILDING;
            return;
        }
        BlockPos scPos = placedScaffolds.iterator().next();
        currentTarget = scPos;
        Vec3d center = Vec3d.ofCenter(scPos);
        if (center.distanceTo(player.getEyePos()) > 4.4) {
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
                .filter(pos -> supply.chestMightHaveItem(pos, needed))
                .min(Comparator.comparingDouble(pos -> Vec3d.ofCenter(pos).squaredDistanceTo(eye)))
                .orElse(null);
    }

    private boolean selectAndPlace(MinecraftClient client, Item item, BlockHitResult hit) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) return false;
        if (player.currentScreenHandler != player.playerScreenHandler) return false; // Đang mở rương/GUI khác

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

        if (config.fix || config.smoothAim) {
            aimAt(player, hit.getPos());
        }

        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    private BlockHitResult findPlacementHit(MinecraftClient client, BlockPos targetPos) {
        if (client.world == null) return null;
        for (Direction dir : Direction.values()) {
            BlockPos neighbor = targetPos.offset(dir);
            if (!client.world.getBlockState(neighbor).isReplaceable()) {
                Direction clickFace = dir.getOpposite();
                Vec3d hitVec = Vec3d.ofCenter(neighbor).add(
                        clickFace.getOffsetX() * 0.5,
                        clickFace.getOffsetY() * 0.5,
                        clickFace.getOffsetZ() * 0.5
                );
                return new BlockHitResult(hitVec, clickFace, neighbor, false);
            }
        }
        return null;
    }

    private void walkToward(ClientPlayerEntity player, Vec3d target) {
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
        if (len > 0.2) {
            double speed = 0.16;
            player.setVelocity(dx / len * speed, player.getVelocity().y, dz / len * speed);
            if (player.isOnGround() && player.horizontalCollision) {
                player.jump();
            }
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
