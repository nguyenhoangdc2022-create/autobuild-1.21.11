package com.autobuild.gui;

import com.autobuild.analysis.MaterialCounter;
import com.autobuild.config.AutoBuildConfig;
import com.autobuild.engine.AutoBuildEngine;
import com.autobuild.schematic.LitematicLoader;
import com.autobuild.schematic.LitematicaBridge;
import com.autobuild.schematic.SchematicData;
import com.autobuild.supply.SupplyManager;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class AutoBuildScreen extends Screen {
    public enum Tab { DECK, FILES, PLACE, ENGINE, VIEW, HUB }

    private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm:ss  EEE dd/MM");

    private final AutoBuildConfig config;
    private final AutoBuildEngine engine;
    private final SupplyManager supply;

    private Tab activeTab = Tab.DECK;
    private boolean filesShowItems = false;
    private int listScrollOffset = 0;

    private List<Path> schematicFiles = new ArrayList<>();
    private List<MaterialCounter.ItemStat> cachedItems = new ArrayList<>();
    private int selectedFileIdx = 0;
    private String lastMessage = "";

    private int px, py, pw, ph;
    private int cx, cy, cw, ch;

    public AutoBuildScreen(AutoBuildConfig config, AutoBuildEngine engine, SupplyManager supply) {
        super(Text.literal("AutoBuild"));
        this.config = config;
        this.engine = engine;
        this.supply = supply;
        refreshFiles();
    }

    private void refreshFiles() {
        this.schematicFiles = LitematicLoader.scanFiles();
        if (selectedFileIdx >= schematicFiles.size()) selectedFileIdx = 0;
        if (client != null) {
            this.cachedItems = MaterialCounter.analyze(client, engine.getSchematic(), config, supply);
        }
    }

    @Override
    protected void init() {
        super.init();
        pw = Math.min(390, this.width - 12);
        ph = Math.min(238, this.height - 12);
        px = (this.width - pw) / 2;
        py = (this.height - ph) / 2;

        int sidebarW = 68;
        cx = px + sidebarW + 8;
        cy = py + 26;
        cw = pw - sidebarW - 14;
        ch = ph - 52;

        if (client != null) {
            this.cachedItems = MaterialCounter.analyze(client, engine.getSchematic(), config, supply);
        }

        // Sidebar tabs
        Tab[] tabs = Tab.values();
        int tabH = 24;
        for (int i = 0; i < tabs.length; i++) {
            Tab tab = tabs[i];
            String label = (tab == activeTab ? "▶ " : "") + tab.name();
            addBtn(px + 6, py + 26 + i * (tabH + 4), sidebarW - 10, tabH, label, () -> {
                activeTab = tab;
                listScrollOffset = 0;
                if (tab == Tab.FILES) refreshFiles();
                rebuild();
            });
        }

        // Đóng menu nhanh
        addBtn(px + pw - 22, py + 4, 18, 16, "×", this::close);

        switch (activeTab) {
            case DECK -> buildDeckTab();
            case FILES -> buildFilesTab();
            case PLACE -> buildPlaceTab();
            case ENGINE -> buildEngineTab();
            case VIEW -> buildViewTab();
            case HUB -> buildHubTab();
        }
    }

    private void buildDeckTab() {
        boolean running = engine.getState() == AutoBuildEngine.State.BUILDING
                || engine.getState() == AutoBuildEngine.State.WALKING_TO_CHEST
                || engine.getState() == AutoBuildEngine.State.REFILLING
                || engine.getState() == AutoBuildEngine.State.CLEANUP;

        int bw = (cw - 8) / 3;
        addBtn(cx, cy + 84, bw, 24, running ? "PAUSE" : "START", () -> {
            if (client != null) engine.toggleStartPause(client);
            rebuild();
        });
        addBtn(cx + bw + 4, cy + 84, bw, 24, "STEP", () -> {
            if (client != null) engine.stepOnce(client);
            rebuild();
        });
        addBtn(cx + (bw + 4) * 2, cy + 84, bw, 24, "DRY RUN", () -> {
            if (client != null) engine.runDryRun(client);
            lastMessage = "Đã chạy thử (xem log chat)";
            rebuild();
        });

        int qw = (cw - 12) / 4;
        addBtn(cx, cy + 120, qw, 20, toggleTxt("MOVE", config.move), () -> {
            config.move = !config.move; config.save(); rebuild();
        });
        addBtn(cx + qw + 4, cy + 120, qw, 20, toggleTxt("FIX", config.fix), () -> {
            config.fix = !config.fix; config.save(); rebuild();
        });
        addBtn(cx + (qw + 4) * 2, cy + 120, qw, 20, toggleTxt("AUTO L", config.autoNextLayer), () -> {
            config.autoNextLayer = !config.autoNextLayer; config.save(); rebuild();
        });
        addBtn(cx + (qw + 4) * 3, cy + 120, qw, 20, "+ RƯƠNG", () -> {
            if (client != null) supply.addLookedAtChest(client);
            rebuild();
        });
    }

    private void buildFilesTab() {
        addBtn(cx, cy, 62, 18, !filesShowItems ? "▶ LIST" : "LIST", () -> {
            filesShowItems = false; listScrollOffset = 0; rebuild();
        });
        addBtn(cx + 66, cy, 62, 18, filesShowItems ? "▶ ITEMS" : "ITEMS", () -> {
            filesShowItems = true; listScrollOffset = 0; refreshFiles(); rebuild();
        });
        addBtn(cx + cw - 66, cy, 66, 18, "LÀM MỚI", () -> {
            refreshFiles(); rebuild();
        });

        if (!filesShowItems) {
            int maxShow = 5;
            for (int i = 0; i < maxShow; i++) {
                int idx = listScrollOffset + i;
                if (idx >= schematicFiles.size()) break;
                Path f = schematicFiles.get(idx);
                String name = f.getFileName().toString();
                if (name.length() > 24) name = name.substring(0, 21) + "...";
                String prefix = (idx == selectedFileIdx) ? "▶ " : "";
                int finalIdx = idx;
                addBtn(cx, cy + 24 + i * 22, cw - 76, 19, prefix + name, () -> {
                    selectedFileIdx = finalIdx;
                    rebuild();
                });
            }

            addBtn(cx + cw - 70, cy + 24, 32, 19, "▲", () -> {
                listScrollOffset = Math.max(0, listScrollOffset - 1); rebuild();
            });
            addBtn(cx + cw - 34, cy + 24, 32, 19, "▼", () -> {
                if (listScrollOffset + 5 < schematicFiles.size()) listScrollOffset++;
                rebuild();
            });
            addBtn(cx + cw - 70, cy + 56, 68, 22, "ĐỌC LITE", () -> {
                if (client != null) {
                    boolean ok = LitematicaBridge.tryLoadSelected(client, config, engine);
                    lastMessage = ok
                            ? ("Đã đồng bộ: " + engine.getSchematic().getName())
                            : "Không đọc được từ Litematica (xem chat).";
                    refreshFiles();
                    rebuild();
                }
            });

            SchematicData loaded = engine.getSchematic();
            addBtn(cx + cw - 70, cy + 92, 68, 22, "LOAD", () -> {
                if (client != null && selectedFileIdx < schematicFiles.size()) {
                    try {
                        SchematicData sch = LitematicLoader.load(schematicFiles.get(selectedFileIdx));
                        engine.setSchematic(sch, client);
                        lastMessage = "Đã nạp: " + sch.getName() + " (" + sch.getTotalBlocks() + " block)";
                        refreshFiles();
                    } catch (Exception e) {
                        lastMessage = "Lỗi nạp file: " + e.getMessage();
                    }
                    rebuild();
                }
            });
            if (loaded != null) {
                addBtn(cx + cw - 70, cy + 118, 68, 20, "UNLOAD", () -> {
                    if (client != null) engine.setSchematic(null, client);
                    lastMessage = "Đã gỡ schematic.";
                    rebuild();
                });
            }
        } else {
            addBtn(cx + cw - 68, cy + 24, 32, 19, "▲", () -> {
                listScrollOffset = Math.max(0, listScrollOffset - 1); rebuild();
            });
            addBtn(cx + cw - 32, cy + 24, 32, 19, "▼", () -> {
                if (listScrollOffset + 6 < cachedItems.size()) listScrollOffset++;
                rebuild();
            });
        }
    }

    private void buildPlaceTab() {
        int step = config.nudgeStep;
        int w = 52;
        addBtn(cx, cy + 22, w, 20, "X-" + step, () -> { config.anchorX -= step; config.anchorSet = true; config.save(); rebuild(); });
        addBtn(cx + w + 4, cy + 22, w, 20, "X+" + step, () -> { config.anchorX += step; config.anchorSet = true; config.save(); rebuild(); });
        addBtn(cx + (w + 4) * 2, cy + 22, w, 20, "Y-" + step, () -> { config.anchorY -= step; config.anchorSet = true; config.save(); rebuild(); });
        addBtn(cx + (w + 4) * 3, cy + 22, w, 20, "Y+" + step, () -> { config.anchorY += step; config.anchorSet = true; config.save(); rebuild(); });

        addBtn(cx, cy + 46, w, 20, "Z-" + step, () -> { config.anchorZ -= step; config.anchorSet = true; config.save(); rebuild(); });
        addBtn(cx + w + 4, cy + 46, w, 20, "Z+" + step, () -> { config.anchorZ += step; config.anchorSet = true; config.save(); rebuild(); });
        addBtn(cx + (w + 4) * 2, cy + 46, w * 2 + 4, 20, "BƯỚC: " + step, () -> { config.cycleNudgeStep(); config.save(); rebuild(); });

        int aw = (cw - 8) / 2;
        addBtn(cx, cy + 72, aw, 22, "TO ME (Đặt tại tôi)", () -> {
            if (client != null && client.player != null) {
                config.setAnchorPos(client.player.getBlockPos());
                config.save();
                lastMessage = "Đã dời Anchor về vị trí hiện tại.";
                rebuild();
            }
        });
        addBtn(cx + aw + 6, cy + 72, aw, 22, "ROTATE: " + config.rotationDeg + "°", () -> {
            config.rotateClockwise();
            config.save();
            rebuild();
        });

        SchematicData sch = engine.getSchematic();
        int maxL = sch != null ? Math.max(0, sch.getHeight() - 1) : 0;

        addBtn(cx, cy + 122, 46, 20, "L-", () -> {
            config.currentLayer = Math.max(0, config.currentLayer - 1); config.save(); rebuild();
        });
        addBtn(cx + 50, cy + 122, 46, 20, "L+", () -> {
            config.currentLayer = Math.min(maxL, config.currentLayer + 1); config.save(); rebuild();
        });
        addBtn(cx + 102, cy + 122, 92, 20, toggleTxt("BY LAYER", config.byLayer), () -> {
            config.byLayer = !config.byLayer; config.save(); rebuild();
        });
        addBtn(cx + 198, cy + 122, cw - 198, 20, toggleTxt("AUTO NEXT", config.autoNextLayer), () -> {
            config.autoNextLayer = !config.autoNextLayer; config.save(); rebuild();
        });
    }

    private void buildEngineTab() {
        int colW = (cw - 8) / 2;
        int lx = cx, rx = cx + colW + 8;

        addBtn(lx, cy + 2, colW, 18, toggleTxt("MOVE", config.move), () -> { config.move = !config.move; config.save(); rebuild(); });
        addBtn(lx, cy + 23, colW, 18, toggleTxt("FIX", config.fix), () -> { config.fix = !config.fix; config.save(); rebuild(); });
        addBtn(lx, cy + 44, colW, 18, toggleTxt("FAST", config.fast), () -> { config.fast = !config.fast; config.save(); rebuild(); });
        addBtn(lx, cy + 65, colW, 18, toggleTxt("SCAFFOLD", config.scaffold), () -> { config.scaffold = !config.scaffold; config.save(); rebuild(); });
        addBtn(lx, cy + 86, colW, 18, toggleTxt("AIR PLACE", config.airPlace), () -> { config.airPlace = !config.airPlace; config.save(); rebuild(); });

        addBtn(rx, cy + 2, colW, 18, toggleTxt("PISTON LAST", config.pistonLast), () -> { config.pistonLast = !config.pistonLast; config.save(); rebuild(); });
        addBtn(rx, cy + 23, colW, 18, toggleTxt("CLEAN", config.cleanScaffold), () -> { config.cleanScaffold = !config.cleanScaffold; config.save(); rebuild(); });
        addBtn(rx, cy + 44, colW, 18, toggleTxt("SPOOF", config.spoof), () -> { config.spoof = !config.spoof; config.save(); rebuild(); });
        addBtn(rx, cy + 65, colW, 18, toggleTxt("REFILL", config.refill), () -> { config.refill = !config.refill; config.save(); rebuild(); });
        addBtn(rx, cy + 86, (colW - 4) / 2, 18, "-ms", () -> {
            config.refillDelayMs = Math.max(50, config.refillDelayMs - 20); config.save(); rebuild();
        });
        addBtn(rx + (colW + 4) / 2, cy + 86, (colW - 4) / 2, 18, "+ms", () -> {
            config.refillDelayMs = Math.min(500, config.refillDelayMs + 20); config.save(); rebuild();
        });

        // Khung SUPPLY
        int sy = cy + 132;
        addBtn(cx, sy, 28, 20, "<", () -> { supply.cycleSelected(-1); rebuild(); });
        addBtn(cx + 32, sy, 28, 20, ">", () -> { supply.cycleSelected(1); rebuild(); });
        addBtn(cx + 66, sy, 92, 20, "+ THÊM RƯƠNG", () -> {
            if (client != null) supply.addLookedAtChest(client);
            rebuild();
        });
        addBtn(cx + 162, sy, 32, 20, "×", () -> {
            if (client != null) supply.removeSelectedChest(client);
            rebuild();
        });
        addBtn(cx + 198, sy, cw - 198, 20, "XÓA CACHE", () -> {
            supply.clearCache();
            lastMessage = "Đã làm mới bộ nhớ vật liệu trong rương.";
            rebuild();
        });
    }

    private void buildViewTab() {
        int colW = (cw - 8) / 2;
        int lx = cx, rx = cx + colW + 8;

        addBtn(lx, cy + 4, colW, 20, toggleTxt("HOLOGRAM", config.hologram), () -> { config.hologram = !config.hologram; config.save(); rebuild(); });
        addBtn(lx, cy + 28, colW, 20, toggleTxt("BOUNDS", config.bounds), () -> { config.bounds = !config.bounds; config.save(); rebuild(); });
        addBtn(lx, cy + 52, colW, 20, toggleTxt("SMOOTH AIM", config.smoothAim), () -> { config.smoothAim = !config.smoothAim; config.save(); rebuild(); });
        addBtn(lx, cy + 76, colW, 20, toggleTxt("HUD GÓC", config.showHud), () -> { config.showHud = !config.showHud; config.save(); rebuild(); });

        addBtn(rx, cy + 4, colW, 20, toggleTxt("TARGET", config.target), () -> { config.target = !config.target; config.save(); rebuild(); });
        addBtn(rx, cy + 28, colW, 20, toggleTxt("ONE LAYER", config.oneLayer), () -> { config.oneLayer = !config.oneLayer; config.save(); rebuild(); });
        addBtn(rx, cy + 52, colW, 20, toggleTxt("DRY MARK", config.dryMark), () -> { config.dryMark = !config.dryMark; config.save(); rebuild(); });

        addBtn(cx, cy + 116, cw, 22, "MÀU UI: " + config.uiTheme.label + "  (Chạm để đổi)", () -> {
            config.uiTheme = config.uiTheme.next();
            config.save();
            rebuild();
        });
    }

    private void buildHubTab() {
        addBtn(cx, cy + 88, cw / 2 - 4, 22, "RESET ĐỒNG HỒ BOT", () -> {
            engine.resetTimer(); rebuild();
        });
        addBtn(cx + cw / 2 + 4, cy + 88, cw / 2 - 4, 22, "XÓA DRY MARK", () -> {
            engine.clearDryRun();
            lastMessage = "Đã xóa khung đánh dấu chạy thử.";
            rebuild();
        });
        addBtn(cx, cy + 116, cw, 22, "LÀM MỚI DANH SÁCH .LITEMATIC", () -> {
            refreshFiles();
            lastMessage = "Tìm thấy " + schematicFiles.size() + " file .litematic.";
            rebuild();
        });
    }

    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // Đã tự vẽ nền tối 0x88000000 trong render(), để trống để không đè lên menu và giữ FPS trên Zalith
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, this.width, this.height, 0x88000000);
        ctx.fill(px, py, px + pw, py + ph, 0xF210151C);
        drawOutline(ctx, px, py, pw, ph, config.uiTheme.accent);

        // Header bar
        ctx.fill(px + 1, py + 1, px + pw - 1, py + 22, config.uiTheme.accentDark);
        SchematicData sch = engine.getSchematic();
        String head = "AUTOBUILD  |  " + (sch != null ? sch.getName() : "Chưa nạp file")
                + "  •  " + engine.getState().label;
        ctx.drawText(this.textRenderer, head, px + 8, py + 7, 0xFFFFFFFF, false);

        // Divider sidebar
        ctx.fill(px + 68, py + 22, px + 69, py + ph - 22, 0xFF334155);

        renderTabContent(ctx);

        // Footer progress bar
        int fy = py + ph - 22;
        ctx.fill(px + 1, fy, px + pw - 1, py + ph - 1, 0xFF0B1117);
        int total = sch != null ? sch.getTotalBlocks() : 0;
        int placed = engine.getPlacedCached();
        int pct = total > 0 ? Math.min(100, (placed * 100) / total) : 0;
        int maxL = sch != null ? Math.max(0, sch.getHeight() - 1) : 0;

        int barX = px + 8, barW = pw - 120;
        ctx.fill(barX, fy + 8, barX + barW, fy + 13, 0xFF1F2937);
        ctx.fill(barX, fy + 8, barX + (barW * pct / 100), fy + 13, config.uiTheme.accent);
        String foot = String.format("%d%%  %d/%d  L%d/%d", pct, placed, total, config.currentLayer, maxL);
        ctx.drawText(this.textRenderer, foot, barX + barW + 8, fy + 6, 0xFFE2E8F0, false);

        super.render(ctx, mouseX, mouseY, delta);
    }

    private void renderTabContent(DrawContext ctx) {
        SchematicData sch = engine.getSchematic();
        int placed = engine.getPlacedCached();
        int total = sch != null ? sch.getTotalBlocks() : 0;
        int pct = total > 0 ? Math.min(100, (placed * 100) / total) : 0;
        int maxL = sch != null ? Math.max(0, sch.getHeight() - 1) : 0;

        switch (activeTab) {
            case DECK -> {
                ctx.fill(cx, cy, cx + cw, cy + 74, 0xFF161D26);
                drawOutline(ctx, cx, cy, cw, 74, 0xFF283546);
                ctx.drawText(this.textRenderer, pct + "%", cx + 10, cy + 10, config.uiTheme.accent, true);
                ctx.drawText(this.textRenderer,
                        sch != null ? ("Kích thước: " + sch.getSizeString() + "  •  " + total + " block") : "No Schematic Loaded",
                        cx + 58, cy + 10, 0xFFE2E8F0, false);
                ctx.drawText(this.textRenderer,
                        "Tầng: L" + config.currentLayer + "/" + maxL + "  •  Rương: ×" + config.supplyChests.size(),
                        cx + 10, cy + 28, 0xFF94A3B8, false);

                ctx.fill(cx + 10, cy + 46, cx + cw - 10, cy + 54, 0xFF273445);
                ctx.fill(cx + 10, cy + 46, cx + 10 + ((cw - 20) * pct / 100), cy + 54, config.uiTheme.accent);
                ctx.drawText(this.textRenderer, "Phím nhanh: B=Menu  N=DryRun  R=Xoay  G=+Rương", cx + 10, cy + 60, 0xFF64748B, false);

                if (!lastMessage.isEmpty()) {
                    ctx.drawText(this.textRenderer, lastMessage, cx, cy + 150, 0xFFFDE047, false);
                }
            }
            case FILES -> {
                if (!filesShowItems) {
                    if (schematicFiles.isEmpty()) {
                        ctx.drawText(this.textRenderer, "Thư mục schematics/ trống.", cx, cy + 34, 0xFF94A3B8, false);
                        ctx.drawText(this.textRenderer, "Hãy thả file .litematic vào gameDir/schematics/", cx, cy + 48, 0xFF64748B, false);
                    }
                    if (sch != null) {
                        ctx.drawText(this.textRenderer, "Đang nạp: " + sch.getName(), cx, cy + 142, config.uiTheme.accent, false);
                        ctx.drawText(this.textRenderer,
                                "Size " + sch.getSizeString() + " | " + total + " blocks | " + (sch.getFileSizeBytes() / 1024) + " KB",
                                cx, cy + 154, 0xFFCBD5E1, false);
                    }
                } else {
                    if (cachedItems.isEmpty()) {
                        ctx.drawText(this.textRenderer, "Chưa có dữ liệu vật liệu (hãy nạp .litematic).", cx, cy + 34, 0xFF94A3B8, false);
                    } else {
                        for (int i = 0; i < 6; i++) {
                            int idx = listScrollOffset + i;
                            if (idx >= cachedItems.size()) break;
                            MaterialCounter.ItemStat s = cachedItems.get(idx);
                            int rowY = cy + 28 + i * 20;
                            String name = s.item().getName().getString();
                            if (name.length() > 18) name = name.substring(0, 16) + "..";
                            int col = s.missing() > 0 ? 0xFFF87171 : 0xFF4ADE80;
                            String line = String.format("%s | cần %d | túi %d | thiếu %d",
                                    name, s.remainingToPlace(), s.inInventory(), s.missing());
                            ctx.drawText(this.textRenderer, line, cx, rowY, col, false);
                        }
                    }
                }
            }
            case PLACE -> {
                BlockPos a = config.getAnchorPos();
                ctx.drawText(this.textRenderer,
                        "ANCHOR:  X " + a.getX() + "   Y " + a.getY() + "   Z " + a.getZ() + "   (" + config.rotationDeg + "°)",
                        cx, cy + 6, config.uiTheme.accent, false);
                ctx.drawText(this.textRenderer,
                        "LAYER:  L" + config.currentLayer + "/" + maxL + "   (Y thực tế: " + (a.getY() + config.currentLayer) + ")",
                        cx, cy + 106, 0xFFE2E8F0, false);
                if (!lastMessage.isEmpty()) {
                    ctx.drawText(this.textRenderer, lastMessage, cx, cy + 152, 0xFFFDE047, false);
                }
            }
            case ENGINE -> {
                ctx.drawText(this.textRenderer, "Delay lấy đồ: " + config.refillDelayMs + "ms", cx + (cw / 2) + 4, cy + 108, 0xFF94A3B8, false);
                AutoBuildConfig.ChestCoord sel = supply.getSelectedChest();
                String chestLine = sel == null
                        ? "SUPPLY ×0 — Nhìn vào rương rồi bấm + THÊM RƯƠNG"
                        : String.format("SUPPLY ×%d [%d/%d]  (%d, %d, %d)",
                        config.supplyChests.size(), config.selectedChestIndex + 1,
                        config.supplyChests.size(), sel.x, sel.y, sel.z);
                ctx.drawText(this.textRenderer, chestLine, cx, cy + 118, config.uiTheme.accent, false);
                if (!lastMessage.isEmpty()) {
                    ctx.drawText(this.textRenderer, lastMessage, cx, cy + 158, 0xFFFDE047, false);
                }
            }
            case VIEW -> ctx.drawText(this.textRenderer, "UI phẳng 2D tối ưu cho cảm ứng Zalith Launcher 2", cx, cy + 148, 0xFF64748B, false);
            case HUB -> {
                String realClock = LocalDateTime.now().format(CLOCK_FMT).toUpperCase();
                long sec = engine.getBotElapsedSeconds();
                String botTimer = String.format("%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
                long day = 0, mcHour = 0, mcMin = 0;
                if (client != null && client.world != null) {
                    long t = client.world.getTimeOfDay();
                    day = (t / 24000L) + 1;
                    long dayTick = (t % 24000L + 6000L) % 24000L;
                    mcHour = dayTick / 1000L;
                    mcMin = (dayTick % 1000L) * 60L / 1000L;
                }
                ctx.fill(cx, cy + 6, cx + cw, cy + 72, 0xFF161D26);
                drawOutline(ctx, cx, cy + 6, cw, 66, 0xFF283546);
                ctx.drawText(this.textRenderer, "REAL TIME:  " + realClock, cx + 10, cy + 16, 0xFFE2E8F0, false);
                ctx.drawText(this.textRenderer, String.format("IN-GAME:    DAY %d  •  %02d:%02d", day, mcHour, mcMin), cx + 10, cy + 34, 0xFF94A3B8, false);
                ctx.drawText(this.textRenderer, "BOT RUN:    " + botTimer, cx + 10, cy + 52, config.uiTheme.accent, false);
                if (!lastMessage.isEmpty()) {
                    ctx.drawText(this.textRenderer, lastMessage, cx, cy + 150, 0xFFFDE047, false);
                }
            }
        }
    }

    private void addBtn(int x, int y, int w, int h, String label, Runnable onClick) {
        this.addDrawableChild(ButtonWidget.builder(Text.literal(label), b -> onClick.run())
                .dimensions(x, y, w, h)
                .build());
    }

    private void drawOutline(DrawContext ctx, int x, int y, int w, int h, int color) {
        ctx.fill(x, y, x + w, y + 1, color);
        ctx.fill(x, y + h - 1, x + w, y + h, color);
        ctx.fill(x, y, x + 1, y + h, color);
        ctx.fill(x + w - 1, y, x + w, y + h, color);
    }

    private String toggleTxt(String name, boolean value) {
        return name + ": " + (value ? "ON" : "OFF");
    }

    private void rebuild() {
        this.clearChildren();
        this.init();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
