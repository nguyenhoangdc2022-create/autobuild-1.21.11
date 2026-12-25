package com.autobuild.supply;

import com.autobuild.config.AutoBuildConfig;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.Block;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.block.TrappedChestBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SupplyManager {
    private final AutoBuildConfig config;
    private final Map<BlockPos, Map<Item, Integer>> cachedChestContents = new HashMap<>();

    public SupplyManager(AutoBuildConfig config) {
        this.config = config;
    }

    public static boolean isSupplyContainer(Block block) {
        return block instanceof ChestBlock
                || block instanceof TrappedChestBlock
                || block instanceof BarrelBlock
                || block instanceof ShulkerBoxBlock;
    }

    public boolean addLookedAtChest(MinecraftClient client) {
        if (client.player == null || client.world == null) return false;
        HitResult hit = client.crosshairTarget;
        if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) {
            client.player.sendMessage(Text.literal("§e[AutoBuild] Hãy nhìn thẳng vào rương/barrel/shulker trước khi bấm +."), false);
            return false;
        }
        BlockPos pos = bhr.getBlockPos();
        Block block = client.world.getBlockState(pos).getBlock();
        if (!isSupplyContainer(block)) {
            client.player.sendMessage(Text.literal("§c[AutoBuild] Khối đang nhìn không phải rương tiếp tế."), false);
            return false;
        }
        for (AutoBuildConfig.ChestCoord existing : config.supplyChests) {
            if (existing.matches(pos)) {
                client.player.sendMessage(Text.literal("§7[AutoBuild] Rương này đã có sẵn trong danh sách: "
                        + pos.getX() + " " + pos.getY() + " " + pos.getZ()), false);
                return false;
            }
        }
        config.supplyChests.add(new AutoBuildConfig.ChestCoord(pos.getX(), pos.getY(), pos.getZ()));
        config.selectedChestIndex = config.supplyChests.size() - 1;
        config.save();
        client.player.sendMessage(Text.literal("§a[AutoBuild] Thêm rương đang nhìn: §f("
                + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ") §7[×" + config.supplyChests.size() + "]"), false);
        return true;
    }

    public void removeSelectedChest(MinecraftClient client) {
        if (config.supplyChests.isEmpty()) return;
        int idx = Math.min(Math.max(0, config.selectedChestIndex), config.supplyChests.size() - 1);
        AutoBuildConfig.ChestCoord removed = config.supplyChests.remove(idx);
        cachedChestContents.remove(removed.toBlockPos());
        config.selectedChestIndex = Math.max(0, Math.min(idx, config.supplyChests.size() - 1));
        config.save();
        if (client.player != null) {
            client.player.sendMessage(Text.literal("§e[AutoBuild] Đã xóa rương: "
                    + removed.x + " " + removed.y + " " + removed.z), false);
        }
    }

    public void cycleSelected(int delta) {
        int size = config.supplyChests.size();
        if (size == 0) {
            config.selectedChestIndex = 0;
            return;
        }
        config.selectedChestIndex = ((config.selectedChestIndex + delta) % size + size) % size;
        config.save();
    }

    public List<BlockPos> getAllChests() {
        List<BlockPos> result = new ArrayList<>(config.supplyChests.size());
        for (AutoBuildConfig.ChestCoord c : config.supplyChests) {
            result.add(c.toBlockPos());
        }
        return result;
    }

    public AutoBuildConfig.ChestCoord getSelectedChest() {
        if (config.supplyChests.isEmpty()) return null;
        int idx = Math.min(Math.max(0, config.selectedChestIndex), config.supplyChests.size() - 1);
        config.selectedChestIndex = idx;
        return config.supplyChests.get(idx);
    }

    public void snapshotOpenContainer(BlockPos chestPos, ScreenHandler handler) {
        int containerSlots = 0;
        if (handler instanceof GenericContainerScreenHandler g) {
            containerSlots = g.getRows() * 9;
        } else if (handler instanceof ShulkerBoxScreenHandler) {
            containerSlots = 27;
        }
        if (containerSlots == 0) return;

        Map<Item, Integer> counts = new HashMap<>();
        for (int i = 0; i < Math.min(containerSlots, handler.slots.size()); i++) {
            ItemStack stack = handler.slots.get(i).getStack();
            if (!stack.isEmpty()) {
                counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        cachedChestContents.put(chestPos, counts);
    }

    public int getTotalKnownInChests(Item item) {
        int sum = 0;
        for (Map<Item, Integer> map : cachedChestContents.values()) {
            sum += map.getOrDefault(item, 0);
        }
        return sum;
    }

    public boolean chestMightHaveItem(BlockPos pos, Item item) {
        Map<Item, Integer> cached = cachedChestContents.get(pos);
        if (cached == null) return true; // Chưa từng mở kiểm tra
        return cached.getOrDefault(item, 0) > 0;
    }

    public void clearCache() {
        cachedChestContents.clear();
    }
}
