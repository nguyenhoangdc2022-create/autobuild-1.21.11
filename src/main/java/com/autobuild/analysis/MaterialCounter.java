package com.autobuild.analysis;

import com.autobuild.config.AutoBuildConfig;
import com.autobuild.schematic.SchematicData;
import com.autobuild.supply.SupplyManager;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MaterialCounter {
    public record ItemStat(Item item, int totalRequired, int remainingToPlace, int inInventory, int inKnownChests, int missing) {}

    public static Map<Item, Integer> countPlayerInventory(PlayerInventory inv) {
        Map<Item, Integer> counts = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getStack(i);
            if (!stack.isEmpty()) {
                counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        return counts;
    }

    public static List<ItemStat> analyze(MinecraftClient client, SchematicData schematic, AutoBuildConfig config, SupplyManager supply) {
        if (schematic == null || client.player == null) return List.of();

        Map<Item, Integer> totalReq = schematic.getTotalItemCounts();
        Map<Item, Integer> remaining = new HashMap<>();

        if (client.world != null && config.anchorSet) {
            BlockPos anchor = config.getAnchorPos();
            for (SchematicData.BlockEntry entry : schematic.getBlocks()) {
                BlockPos wPos = schematic.toWorldPos(entry.relPos(), anchor, config.rotationDeg);
                BlockState expected = schematic.toWorldState(entry.state(), config.rotationDeg);
                BlockState actual = client.world.getBlockState(wPos);
                if (!actual.isOf(expected.getBlock())) {
                    Item item = expected.getBlock().asItem();
                    if (item != Items.AIR) {
                        remaining.merge(item, 1, Integer::sum);
                    }
                }
            }
        } else {
            remaining.putAll(totalReq);
        }

        Map<Item, Integer> invCounts = countPlayerInventory(client.player.getInventory());
        List<ItemStat> list = new ArrayList<>();
        for (Map.Entry<Item, Integer> e : totalReq.entrySet()) {
            Item item = e.getKey();
            int total = e.getValue();
            int rem = remaining.getOrDefault(item, 0);
            int inInv = invCounts.getOrDefault(item, 0);
            int inChest = supply != null ? supply.getTotalKnownInChests(item) : 0;
            int missing = Math.max(0, rem - inInv);
            list.add(new ItemStat(item, total, rem, inInv, inChest, missing));
        }

        list.sort(Comparator.comparingInt(ItemStat::missing).reversed()
                .thenComparing(s -> s.item().getName().getString()));
        return list;
    }

    public static int countPlacedBlocks(MinecraftClient client, SchematicData schematic, AutoBuildConfig config) {
        if (schematic == null || client.world == null || !config.anchorSet) return 0;
        int placed = 0;
        BlockPos anchor = config.getAnchorPos();
        for (SchematicData.BlockEntry entry : schematic.getBlocks()) {
            BlockPos wPos = schematic.toWorldPos(entry.relPos(), anchor, config.rotationDeg);
            BlockState expected = schematic.toWorldState(entry.state(), config.rotationDeg);
            if (client.world.getBlockState(wPos).isOf(expected.getBlock())) {
                placed++;
            }
        }
        return placed;
    }
}
