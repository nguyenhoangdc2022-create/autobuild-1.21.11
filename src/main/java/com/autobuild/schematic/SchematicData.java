package com.autobuild.schematic;

import net.minecraft.block.BlockState;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SchematicData {
    public record BlockEntry(BlockPos relPos, BlockState state) {}

    private final String name;
    private final long fileSizeBytes;
    private final int width;
    private final int height;
    private final int length;
    private final List<BlockEntry> blocks;
    private final Map<Integer, List<BlockEntry>> blocksByLayer = new HashMap<>();
    private final Map<Item, Integer> totalItemCounts = new HashMap<>();

    public SchematicData(String name, long fileSizeBytes, int width, int height, int length, List<BlockEntry> blocks) {
        this.name = name;
        this.fileSizeBytes = fileSizeBytes;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        this.length = Math.max(1, length);
        this.blocks = new ArrayList<>(blocks);

        for (BlockEntry entry : this.blocks) {
            int y = entry.relPos().getY();
            blocksByLayer.computeIfAbsent(y, k -> new ArrayList<>()).add(entry);
            Item item = entry.state().getBlock().asItem();
            if (item != Items.AIR) {
                totalItemCounts.merge(item, 1, Integer::sum);
            }
        }
    }

    public String getName() { return name; }
    public long getFileSizeBytes() { return fileSizeBytes; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getLength() { return length; }
    public int getTotalBlocks() { return blocks.size(); }
    public List<BlockEntry> getBlocks() { return blocks; }
    public Map<Item, Integer> getTotalItemCounts() { return totalItemCounts; }

    public List<BlockEntry> getLayerBlocks(int layerY) {
        return blocksByLayer.getOrDefault(layerY, List.of());
    }

    public String getSizeString() {
        return width + "×" + height + "×" + length;
    }

    public BlockRotation toBlockRotation(int rotationDeg) {
        return switch (((rotationDeg % 360) + 360) % 360) {
            case 90 -> BlockRotation.CLOCKWISE_90;
            case 180 -> BlockRotation.CLOCKWISE_180;
            case 270 -> BlockRotation.COUNTERCLOCKWISE_90;
            default -> BlockRotation.NONE;
        };
    }

    public BlockPos toWorldPos(BlockPos rel, BlockPos anchor, int rotationDeg) {
        int maxX = width - 1;
        int maxZ = length - 1;
        int x = rel.getX();
        int y = rel.getY();
        int z = rel.getZ();
        return switch (((rotationDeg % 360) + 360) % 360) {
            case 90 -> anchor.add(maxZ - z, y, x);
            case 180 -> anchor.add(maxX - x, y, maxZ - z);
            case 270 -> anchor.add(z, y, maxX - x);
            default -> anchor.add(x, y, z);
        };
    }

    public BlockState toWorldState(BlockState relState, int rotationDeg) {
        return relState.rotate(toBlockRotation(rotationDeg));
    }

    public BlockPos getMaxCorner(BlockPos anchor, int rotationDeg) {
        boolean swapped = (((rotationDeg % 360) + 360) % 360) == 90
                || (((rotationDeg % 360) + 360) % 360) == 270;
        int dx = swapped ? length - 1 : width - 1;
        int dz = swapped ? width - 1 : length - 1;
        return anchor.add(dx, height - 1, dz);
    }
}
