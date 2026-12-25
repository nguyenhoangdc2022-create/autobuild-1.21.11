package com.autobuild.schematic;

import com.autobuild.config.AutoBuildConfig;
import com.autobuild.engine.AutoBuildEngine;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public class LitematicaBridge {
    private static final long MAX_SCAN_VOLUME = 2_000_000L;

    private record LoadedResult(SchematicData data, BlockPos anchor, int rotationDeg, String source) {}

    public static boolean tryLoadSelected(MinecraftClient client, AutoBuildConfig config, AutoBuildEngine engine) {
        if (client.player == null || client.world == null) return false;

        if (!FabricLoader.getInstance().isModLoaded("litematica")) {
            client.player.sendMessage(Text.literal("§c[AutoBuild] Không thấy mod Litematica đang chạy."), false);
            return false;
        }

        try {
            Object placement = findActivePlacement();
            if (placement == null) {
                client.player.sendMessage(Text.literal("§e[AutoBuild] Litematica chưa có schematic nào đang chọn/bật."), false);
                return false;
            }

            Object nameObj = invokeAnyNoArg(placement, "getName");
            String name = (nameObj instanceof String s && !s.isBlank()) ? s : "litematica_active";

            LoadedResult result = loadFromSchematicWorld(placement, name);

            if (result == null) {
                result = loadFromPlacementFile(placement, client.player.getBlockPos());
            }

            if (result == null) {
                client.player.sendMessage(Text.literal(
                        "§c[AutoBuild] Không lấy được dữ liệu block hoặc đường dẫn file từ Litematica. Hãy nạp thủ công trong tab FILES."), false);
                return false;
            }

            config.setAnchorPos(result.anchor());
            config.rotationDeg = result.rotationDeg();
            config.currentLayer = 0;
            config.save();
            engine.setSchematic(result.data(), client);

            client.player.sendMessage(Text.literal(String.format(
                    "§a[AutoBuild] Đã đồng bộ từ Litematica (%s): §f%s §7(%d block, Anchor %d %d %d)",
                    result.source(),
                    result.data().getName(),
                    result.data().getTotalBlocks(),
                    result.anchor().getX(), result.anchor().getY(), result.anchor().getZ()
            )), false);
            return true;
        } catch (Throwable t) {
            client.player.sendMessage(Text.literal(
                    "§c[AutoBuild] Lỗi đọc Litematica: " + t.getClass().getSimpleName() + ": " + t.getMessage()), false);
            return false;
        }
    }

    private static Object findActivePlacement() throws Exception {
        Class<?> dataManagerCls = Class.forName("fi.dy.masa.litematica.data.DataManager");
        Object pm = dataManagerCls.getMethod("getSchematicPlacementManager").invoke(null);
        if (pm == null) return null;

        Object selected = invokeAnyNoArg(pm, "getSelectedSchematicPlacement");
        if (selected != null) return selected;

        Object all = invokeAnyNoArg(pm, "getAllSchematicsPlacements", "getAllPlacements");
        if (all instanceof Collection<?> list) {
            Object fallback = null;
            for (Object item : list) {
                if (item == null) continue;
                if (fallback == null) fallback = item;
                Object enabled = invokeAnyNoArg(item, "isEnabled");
                if (Boolean.TRUE.equals(enabled)) return item;
            }
            return fallback;
        }
        return null;
    }

    private static LoadedResult loadFromSchematicWorld(Object placement, String name) throws Exception {
        Class<?> handlerCls = Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler");
        Object worldObj = handlerCls.getMethod("getSchematicWorld").invoke(null);
        if (!(worldObj instanceof World schWorld)) return null;

        int[] bounds = extractBounds(placement);
        if (bounds == null) return null;

        int minX = bounds[0], minY = bounds[1], minZ = bounds[2];
        int maxX = bounds[3], maxY = bounds[4], maxZ = bounds[5];

        long sx = (long) maxX - minX + 1L;
        long sy = (long) maxY - minY + 1L;
        long sz = (long) maxZ - minZ + 1L;
        if (sx <= 0 || sy <= 0 || sz <= 0 || sx > 4096 || sy > 4096 || sz > 4096) return null;
        if (sx * sy * sz > MAX_SCAN_VOLUME) return null;

        record RawBlock(int x, int y, int z, BlockState state) {}
        List<RawBlock> raw = new ArrayList<>();

        int rMinX = Integer.MAX_VALUE, rMinY = Integer.MAX_VALUE, rMinZ = Integer.MAX_VALUE;
        int rMaxX = Integer.MIN_VALUE, rMaxY = Integer.MIN_VALUE, rMaxZ = Integer.MIN_VALUE;

        BlockPos.Mutable mpos = new BlockPos.Mutable();
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    mpos.set(x, y, z);
                    BlockState st = schWorld.getBlockState(mpos);
                    if (st.isAir()) continue;
                    if (x < rMinX) rMinX = x;
                    if (y < rMinY) rMinY = y;
                    if (z < rMinZ) rMinZ = z;
                    if (x > rMaxX) rMaxX = x;
                    if (y > rMaxY) rMaxY = y;
                    if (z > rMaxZ) rMaxZ = z;
                    raw.add(new RawBlock(x, y, z, st));
                }
            }
        }
        if (raw.isEmpty()) return null;

        List<SchematicData.BlockEntry> normalized = new ArrayList<>(raw.size());
        for (RawBlock rb : raw) {
            normalized.add(new SchematicData.BlockEntry(
                    new BlockPos(rb.x - rMinX, rb.y - rMinY, rb.z - rMinZ),
                    rb.state
            ));
        }

        int w = (rMaxX - rMinX) + 1;
        int h = (rMaxY - rMinY) + 1;
        int l = (rMaxZ - rMinZ) + 1;
        SchematicData data = new SchematicData(name, 0L, w, h, l, normalized);
        return new LoadedResult(data, new BlockPos(rMinX, rMinY, rMinZ), 0, "WorldSchematic");
    }

    private static LoadedResult loadFromPlacementFile(Object placement, BlockPos fallbackPos) throws Exception {
        Object fileObj = invokeAnyNoArg(placement, "getSchematicFile");
        if (fileObj == null) {
            Object schematic = invokeAnyNoArg(placement, "getSchematic");
            if (schematic != null) {
                fileObj = invokeAnyNoArg(schematic, "getFile");
            }
        }

        Path path = null;
        if (fileObj instanceof Path p) path = p;
        else if (fileObj instanceof File f) path = f.toPath();
        if (path == null || !Files.exists(path)) return null;

        SchematicData data = LitematicLoader.load(path);
        Object originObj = invokeAnyNoArg(placement, "getOrigin");
        BlockPos origin = (originObj instanceof BlockPos bp) ? bp : fallbackPos;
        int rotDeg = blockRotationToDeg(invokeAnyNoArg(placement, "getRotation"));
        return new LoadedResult(data, origin, rotDeg, "file .litematic");
    }

    private static int[] extractBounds(Object placement) {
        Object box = invokeAnyNoArg(placement, "getEnclosingBox", "getEclosingBox");
        int[] parsed = readBoundsFromObject(box);
        if (parsed != null) return parsed;

        Object boxesObj = invokeSubRegionBoxes(placement);
        if (boxesObj instanceof Map<?, ?> map) {
            return unionBounds(map.values());
        } else if (boxesObj instanceof Collection<?> col) {
            return unionBounds(col);
        }
        return null;
    }

    private static int[] unionBounds(Collection<?> boxes) {
        boolean found = false;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        for (Object b : boxes) {
            int[] arr = readBoundsFromObject(b);
            if (arr == null) continue;
            found = true;
            if (arr[0] < minX) minX = arr[0];
            if (arr[1] < minY) minY = arr[1];
            if (arr[2] < minZ) minZ = arr[2];
            if (arr[3] > maxX) maxX = arr[3];
            if (arr[4] > maxY) maxY = arr[4];
            if (arr[5] > maxZ) maxZ = arr[5];
        }
        return found ? new int[]{minX, minY, minZ, maxX, maxY, maxZ} : null;
    }

    private static int[] readBoundsFromObject(Object box) {
        if (box == null) return null;

        Object p1 = invokeAnyNoArg(box, "getPos1");
        Object p2 = invokeAnyNoArg(box, "getPos2");
        if (p1 instanceof BlockPos a && p2 instanceof BlockPos b) {
            return new int[]{
                    Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
                    Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ())
            };
        }

        Integer minX = readInt(box, "minX", "getMinX");
        Integer minY = readInt(box, "minY", "getMinY");
        Integer minZ = readInt(box, "minZ", "getMinZ");
        Integer maxX = readInt(box, "maxX", "getMaxX");
        Integer maxY = readInt(box, "maxY", "getMaxY");
        Integer maxZ = readInt(box, "maxZ", "getMaxZ");
        if (minX != null && minY != null && minZ != null && maxX != null && maxY != null && maxZ != null) {
            return new int[]{minX, minY, minZ, maxX, maxY, maxZ};
        }
        return null;
    }

    private static Object invokeSubRegionBoxes(Object placement) {
        for (Method m : placement.getClass().getMethods()) {
            if (!m.getName().equals("getSubRegionBoxes") && !m.getName().equals("getAllSubRegionBoxes")) continue;
            try {
                if (m.getParameterCount() == 0) {
                    return m.invoke(placement);
                }
                if (m.getParameterCount() == 1 && m.getParameterTypes()[0].isEnum()) {
                    Object[] constants = m.getParameterTypes()[0].getEnumConstants();
                    if (constants != null && constants.length > 0) {
                        Object pick = constants[0];
                        for (Object c : constants) {
                            String n = c.toString();
                            if (n.contains("ENABLED")) {
                                pick = c;
                                break;
                            }
                        }
                        return m.invoke(placement, pick);
                    }
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static Object invokeAnyNoArg(Object target, String... names) {
        if (target == null) return null;
        for (String name : names) {
            try {
                Method m = target.getClass().getMethod(name);
                return m.invoke(target);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static Integer readInt(Object target, String fieldName, String methodName) {
        try {
            Field f = target.getClass().getField(fieldName);
            return f.getInt(target);
        } catch (Throwable ignored) {}
        Object val = invokeAnyNoArg(target, methodName);
        if (val instanceof Number n) return n.intValue();
        return null;
    }

    private static int blockRotationToDeg(Object rot) {
        if (rot instanceof BlockRotation br) {
            return switch (br) {
                case CLOCKWISE_90 -> 90;
                case CLOCKWISE_180 -> 180;
                case COUNTERCLOCKWISE_90 -> 270;
                default -> 0;
            };
        }
        return 0;
    }
}
