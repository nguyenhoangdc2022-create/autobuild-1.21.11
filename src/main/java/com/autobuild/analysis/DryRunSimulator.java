package com.autobuild.analysis;

import com.autobuild.config.AutoBuildConfig;
import com.autobuild.schematic.SchematicData;
import com.autobuild.supply.SupplyManager;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class DryRunSimulator {
    private static final double BUILD_REACH = 4.2;

    public record DryRunResult(
            int totalRemainingBlocks,
            int activeLayers,
            int refillTrips,
            List<BlockPos> stopPoints,
            double estimatedWalkMeters,
            Map<Item, Integer> missingItems
    ) {}

    public static DryRunResult simulate(MinecraftClient client, SchematicData schematic, AutoBuildConfig config, SupplyManager supply) {
        if (client.player == null || client.world == null || schematic == null) {
            if (client.player != null) {
                client.player.sendMessage(Text.literal("§c[AutoBuild] Chưa nạp file .litematic để chạy thử."), false);
            }
            return null;
        }
        if (!config.anchorSet) {
            config.setAnchorPos(client.player.getBlockPos());
            config.save();
        }

        // Không gửi bất kỳ gói tin nào lên server — 100% tính toán cục bộ phía client
        BlockPos anchor = config.getAnchorPos();
        Map<Integer, List<BlockPos>> remainingByLayer = new LinkedHashMap<>();
        Map<Item, Integer> requiredRemaining = new HashMap<>();
        int totalRem = 0;

        for (int y = 0; y < schematic.getHeight(); y++) {
            List<BlockPos> layerPositions = new ArrayList<>();
            for (SchematicData.BlockEntry entry : schematic.getLayerBlocks(y)) {
                BlockPos wPos = schematic.toWorldPos(entry.relPos(), anchor, config.rotationDeg);
                BlockState expected = schematic.toWorldState(entry.state(), config.rotationDeg);
                if (!client.world.getBlockState(wPos).isOf(expected.getBlock())) {
                    layerPositions.add(wPos);
                    totalRem++;
                    Item item = expected.getBlock().asItem();
                    if (item != Items.AIR) {
                        requiredRemaining.merge(item, 1, Integer::sum);
                    }
                }
            }
            if (!layerPositions.isEmpty()) {
                remainingByLayer.put(y, layerPositions);
            }
        }

        // Tìm các điểm dừng tối ưu (greedy cluster theo bán kính với tay 4.2 block)
        Vec3d currentPos = new Vec3d(client.player.getX(), client.player.getY(), client.player.getZ());
        List<BlockPos> allStops = new ArrayList<>();
        double walkMeters = 0.0;

        for (Map.Entry<Integer, List<BlockPos>> entry : remainingByLayer.entrySet()) {
            List<BlockPos> pending = new ArrayList<>(entry.getValue());
            while (!pending.isEmpty()) {
                Vec3d ref = currentPos;
                pending.sort(Comparator.comparingDouble(p -> Vec3d.ofCenter(p).squaredDistanceTo(ref)));
                BlockPos pivot = pending.getFirst();
                BlockPos standPos = pivot.add(0, 1, 0);
                allStops.add(standPos);

                Vec3d nextVec = Vec3d.ofCenter(standPos);
                walkMeters += currentPos.distanceTo(nextVec);
                currentPos = nextVec;

                double reachSq = BUILD_REACH * BUILD_REACH;
                pending.removeIf(p -> Vec3d.ofCenter(p).squaredDistanceTo(nextVec) <= reachSq);
            }
        }

        // Đối chiếu vật liệu với túi đồ
        Map<Item, Integer> inInv = MaterialCounter.countPlayerInventory(client.player.getInventory());
        Map<Item, Integer> missing = new LinkedHashMap<>();
        int totalMissingStacks = 0;

        List<Map.Entry<Item, Integer>> sortedReq = requiredRemaining.entrySet().stream()
                .sorted(Comparator.comparingInt(Map.Entry<Item, Integer>::getValue).reversed())
                .toList();

        for (Map.Entry<Item, Integer> e : sortedReq) {
            Item item = e.getKey();
            int need = e.getValue();
            int have = inInv.getOrDefault(item, 0);
            int miss = need - have;
            if (miss > 0) {
                missing.put(item, miss);
                int maxStack = Math.max(1, item.getMaxCount());
                totalMissingStacks += (int) Math.ceil((double) miss / maxStack);
            }
        }

        // Ước tính số lần quay về rương tiếp tế
        int freeSlots = 0;
        for (int i = 0; i < 36; i++) {
            if (client.player.getInventory().getStack(i).isEmpty()) freeSlots++;
        }
        int usableSlots = Math.max(1, freeSlots - (config.scaffold ? 2 : 1));
        int refillTrips = 0;
        if (totalMissingStacks > 0) {
            refillTrips = Math.max(1, (int) Math.ceil((double) totalMissingStacks / usableSlots));
            List<BlockPos> chests = supply.getAllChests();
            if (!chests.isEmpty()) {
                BlockPos nearestChest = chests.stream()
                        .min(Comparator.comparingDouble(c -> Vec3d.ofCenter(c).squaredDistanceTo(Vec3d.ofCenter(anchor))))
                        .orElse(chests.getFirst());
                double oneWay = Vec3d.ofCenter(anchor).distanceTo(Vec3d.ofCenter(nearestChest));
                walkMeters += refillTrips * 2.0 * oneWay;
            }
        }

        DryRunResult result = new DryRunResult(
                totalRem,
                remainingByLayer.size(),
                refillTrips,
                allStops,
                walkMeters,
                missing
        );

        client.player.sendMessage(Text.literal("§b[AutoBuild] Đang chạy thử (Dry Run) — KHÔNG gửi gói tin nào lên server."), false);
        client.player.sendMessage(Text.literal("§fKết quả: §a" + result.totalRemainingBlocks() + " block, "
                + result.activeLayers() + " tầng"), false);
        client.player.sendMessage(Text.literal(String.format(Locale.US,
                "§fƯớc tính: §e%d lần lấy đồ, %d chỗ dừng, đi bộ ~%.1f m",
                result.refillTrips(), result.stopPoints().size(), result.estimatedWalkMeters())), false);
        client.player.sendMessage(Text.literal("§7Tối ưu: 1 lượt/tầng (hành trình gần nhất)"), false);

        if (!missing.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (Map.Entry<Item, Integer> e : missing.entrySet()) {
                if (shown > 0) sb.append(", ");
                sb.append(e.getValue()).append("× ").append(e.getKey().getName().getString());
                shown++;
                if (shown >= 8) {
                    int rest = missing.size() - shown;
                    if (rest > 0) sb.append(" (+").append(rest).append(" loại)");
                    break;
                }
            }
            client.player.sendMessage(Text.literal("§cThiếu vật liệu: §f" + sb), false);
            client.player.sendMessage(Text.literal("§7Hãy chuẩn bị các block trên trong rương tiếp tế."), false);
        } else {
            client.player.sendMessage(Text.literal("§aTúi đồ đã đủ vật liệu cho phần còn lại!"), false);
        }
        return result;
    }
}
