package com.autobuild.schematic;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public class LitematicLoader {

    public static List<Path> getSchematicFolders() {
        Path gameDir = FabricLoader.getInstance().getGameDir();
        return List.of(
                gameDir.resolve("schematics"),
                FabricLoader.getInstance().getConfigDir().resolve("autobuild").resolve("schematics")
        );
    }

    public static List<Path> scanFiles() {
        List<Path> found = new ArrayList<>();
        for (Path dir : getSchematicFolders()) {
            try {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                    continue;
                }
                try (Stream<Path> stream = Files.list(dir)) {
                    stream.filter(p -> p.toString().toLowerCase().endsWith(".litematic"))
                            .forEach(found::add);
                }
            } catch (IOException e) {
                System.err.println("[AutoBuild] Lỗi quét thư mục schematic: " + e.getMessage());
            }
        }
        found.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase()));
        return found;
    }

    public static SchematicData load(Path file) throws IOException {
        long fileSize = Files.size(file);
        NbtCompound root = NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes());
        NbtCompound regions = root.getCompoundOrEmpty("Regions");

        record RawBlock(int gx, int gy, int gz, BlockState state) {}
        List<RawBlock> rawBlocks = new ArrayList<>();

        int minGX = Integer.MAX_VALUE, minGY = Integer.MAX_VALUE, minGZ = Integer.MAX_VALUE;
        int maxGX = Integer.MIN_VALUE, maxGY = Integer.MIN_VALUE, maxGZ = Integer.MIN_VALUE;

        for (String regionName : regions.getKeys()) {
            NbtCompound region = regions.getCompoundOrEmpty(regionName);
            NbtCompound posTag = region.getCompoundOrEmpty("Position");
            NbtCompound sizeTag = region.getCompoundOrEmpty("Size");

            int px = posTag.getInt("x", 0);
            int py = posTag.getInt("y", 0);
            int pz = posTag.getInt("z", 0);

            int sx = sizeTag.getInt("x", 0);
            int sy = sizeTag.getInt("y", 0);
            int sz = sizeTag.getInt("z", 0);

            int absX = Math.abs(sx);
            int absY = Math.abs(sy);
            int absZ = Math.abs(sz);
            if (absX == 0 || absY == 0 || absZ == 0) continue;

            int regMinX = sx < 0 ? px + sx + 1 : px;
            int regMinY = sy < 0 ? py + sy + 1 : py;
            int regMinZ = sz < 0 ? pz + sz + 1 : pz;

            NbtList paletteNbt = region.getListOrEmpty("BlockStatePalette");
            List<BlockState> palette = new ArrayList<>(paletteNbt.size());
            for (int i = 0; i < paletteNbt.size(); i++) {
                palette.add(parseBlockState(paletteNbt.getCompoundOrEmpty(i)));
            }
            if (palette.isEmpty()) continue;

            long[] states = region.getLongArray("BlockStates").orElse(new long[0]);
            if (states.length == 0) continue;

            int bitsPerEntry = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
            long mask = (1L << bitsPerEntry) - 1L;
            long totalVolume = (long) absX * absY * absZ;

            for (long idx = 0; idx < totalVolume; idx++) {
                long startOffset = idx * bitsPerEntry;
                int startArr = (int) (startOffset >>> 6);
                int endArr = (int) (((idx + 1L) * bitsPerEntry - 1L) >>> 6);
                int bitOffset = (int) (startOffset & 63L);

                if (startArr >= states.length) break;

                long val;
                if (startArr == endArr || endArr >= states.length) {
                    val = (states[startArr] >>> bitOffset) & mask;
                } else {
                    int endShift = 64 - bitOffset;
                    val = ((states[startArr] >>> bitOffset) | (states[endArr] << endShift)) & mask;
                }

                int paletteIdx = (int) val;
                if (paletteIdx < 0 || paletteIdx >= palette.size()) continue;

                BlockState state = palette.get(paletteIdx);
                if (state.isAir()) continue;

                int x = (int) (idx % absX);
                int z = (int) ((idx / absX) % absZ);
                int y = (int) (idx / ((long) absX * absZ));

                int gx = regMinX + x;
                int gy = regMinY + y;
                int gz = regMinZ + z;

                if (gx < minGX) minGX = gx;
                if (gy < minGY) minGY = gy;
                if (gz < minGZ) minGZ = gz;
                if (gx > maxGX) maxGX = gx;
                if (gy > maxGY) maxGY = gy;
                if (gz > maxGZ) maxGZ = gz;

                rawBlocks.add(new RawBlock(gx, gy, gz, state));
            }
        }

        List<SchematicData.BlockEntry> normalized = new ArrayList<>(rawBlocks.size());
        int w = 1, h = 1, l = 1;
        if (!rawBlocks.isEmpty()) {
            w = (maxGX - minGX) + 1;
            h = (maxGY - minGY) + 1;
            l = (maxGZ - minGZ) + 1;
            for (RawBlock rb : rawBlocks) {
                normalized.add(new SchematicData.BlockEntry(
                        new BlockPos(rb.gx - minGX, rb.gy - minGY, rb.gz - minGZ),
                        rb.state
                ));
            }
        }

        String displayName = file.getFileName().toString();
        if (displayName.toLowerCase().endsWith(".litematic")) {
            displayName = displayName.substring(0, displayName.length() - 10);
        }
        return new SchematicData(displayName, fileSize, w, h, l, normalized);
    }

    private static BlockState parseBlockState(NbtCompound tag) {
        String idStr = tag.getString("Name", "minecraft:air");
        Identifier id = Identifier.tryParse(idStr);
        if (id == null) return Blocks.AIR.getDefaultState();

        Block block = Registries.BLOCK.get(id);
        BlockState state = block.getDefaultState();

        NbtCompound props = tag.getCompoundOrEmpty("Properties");
        for (String key : props.getKeys()) {
            Property<?> prop = block.getStateManager().getProperty(key);
            if (prop != null) {
                String value = props.getString(key, "");
                state = applyProperty(state, prop, value);
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> property, String value) {
        Optional<T> parsed = property.parse(value);
        return parsed.map(v -> state.with(property, v)).orElse(state);
    }
}
