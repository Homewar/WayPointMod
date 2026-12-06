package com.example.waypoint;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class WaypointScreen extends Screen {

    private static final int LIST_W = 480;
    private static final int SEARCH_H = 20;
    private static final int MIN_COORDINATE_CELL_W = 30;
    private static final int COORDINATE_CELL_H = 14;
    private static final int COORDINATE_PADDING = 2;

    private static final int ROW_H = 28;
    private static final int ACTION_H = 20;
    private static final int ROW_GAP = 4;

    // row layout
    private static final int BTN_W = 20;
    private static final int BTN_GAP = 2;
    private static final int BTN_COUNT = 5;

    private EditBox search;

    private WaypointButton addBtn;
    private Button doneBtn;
    private static final GlobalWaypointsClient GLOBAL = GlobalWaypointsClient.INSTANCE;
    private int globalGeneration;
    private WaypointButton settingsBtn;

    // tabs
    private enum Tab { ALL, DEATH, FAV, GLOBAL }
    private Tab tab = Tab.ALL;

    private WaypointButton tabAllBtn;
    private WaypointButton tabDeathBtn;
    private WaypointButton tabFavBtn;
    private WaypointButton tabGlobalBtn;

    // list geometry
    private int listLeft, listRight, listWidth;
    private int listTop, listBottom;

    private int scrollY, maxScroll, contentH;
    private int coordinateCellWidth;

    private List<WaypointStorage.Waypoint> filtered = List.of();
    private final List<Row> rows = new ArrayList<>();

    private int rowSlots = 0;

    private static final class Row {
        WaypointButton main, hide, fav, priority, send, del;
        WaypointStorage.Waypoint wp;
        boolean visible;
    }

    public WaypointScreen() {
        super(Component.translatable("screen.waypointmod.title"));
    }

    @Override
    protected void init() {
        String query = search == null ? "" : search.getValue();
        this.clearWidgets();
        rows.clear();

        int cx = this.width / 2;

        listWidth = Math.min(LIST_W, width - 18);
        listLeft = cx - (listWidth / 2);
        listRight = listLeft + listWidth;

        int y = 26;

        // search
        search = new EditBox(this.font, listLeft + 22, y + 6, listWidth - 28, SEARCH_H - 6,
                Component.translatable("screen.waypointmod.search"));
        search.setBordered(false);
        search.setTextColor(WaypointUi.TEXT);
        search.setHint(Component.translatable("screen.waypointmod.search"));
        search.setMaxLength(128);
        search.setValue(query);
        search.setResponder(s -> refreshAndLayout()); // without recreating row buttons
        addRenderableWidget(search);
        y += SEARCH_H + 6;

        // tabs row
        int tabY = y;
        int tabH = 20;
        int tabW = (listWidth - 6) / 4;
        int gap = 2;

        tabAllBtn = addRenderableWidget(new WaypointButton(listLeft, tabY, tabW, tabH,
                "screen.waypointmod.tab.all", b -> setTab(Tab.ALL)));
        tabDeathBtn = addRenderableWidget(new WaypointButton(listLeft + tabW + gap, tabY, tabW, tabH,
                "screen.waypointmod.tab.death", b -> setTab(Tab.DEATH)));
        tabFavBtn = addRenderableWidget(new WaypointButton(listLeft + (tabW + gap) * 2, tabY, tabW, tabH,
                "screen.waypointmod.tab.fav", b -> setTab(Tab.FAV)));
        tabGlobalBtn = addRenderableWidget(new WaypointButton(listLeft + (tabW + gap) * 3, tabY, tabW, tabH,
                "screen.waypointmod.tab.global", b -> setTab(Tab.GLOBAL)));
        tabGlobalBtn.describe(Component.translatable("screen.waypointmod.tab.global"));
        for (WaypointButton button : List.of(tabAllBtn, tabDeathBtn, tabFavBtn)) {
            button.describe(button.getMessage());
        }

        y += tabH + 10;

        // list viewport
        listTop = y;
        listBottom = this.height - 38;


        // bottom buttons
        int btnY = this.height - 28;

        int footerWidth = (listWidth - 8) / 3;
        addBtn = addRenderableWidget(new WaypointButton(listLeft, btnY, footerWidth, 20,
                "screen.waypointmod.add", b -> addHere()));
        addBtn.primary = true;
        addBtn.describe(addBtn.getMessage());
        settingsBtn = addRenderableWidget(new WaypointButton(listLeft + footerWidth + 4, btnY, listWidth - 2 * footerWidth - 8, 20,
                "screen.waypointmod.settings", b -> {
                    if (this.minecraft != null) this.minecraft.gui.setScreen(new WaypointSettingsScreen(this));
                }));
        doneBtn = addRenderableWidget(new WaypointButton(listRight - footerWidth, btnY, footerWidth, 20,
                "screen.waypointmod.done", b -> onClose()));

        settingsBtn.describe(settingsBtn.getMessage());
        settingsBtn.setGlyph(Component.translatable("screen.waypointmod.settings.short").getString());

        // create row slots once for current viewport
        createRowWidgets();

        // fill data
        refreshAndLayout();
        this.setInitialFocus(search);
    }

    private void createRowWidgets() {
        int viewportH = Math.max(1, listBottom - listTop);
        rowSlots = Math.max(1, viewportH / (ROW_H + ROW_GAP)) + 2;

        int buttonWidth = listWidth < 360 ? 14 : BTN_W;
        int rightBtnAreaW = BTN_COUNT * buttonWidth + 3 * BTN_GAP + 8;
        int mainW = listWidth - rightBtnAreaW - 8;

        for (int i = 0; i < rowSlots; i++) {
            final int slot = i;
            Row r = new Row();

            r.main = new WaypointButton(listLeft, 0, mainW, ROW_H, Component.empty(),
                    null, b -> editRowSlot(slot));

            r.main.cardSurface = true;
            int bx = listLeft + mainW + 4;
            int step = buttonWidth + BTN_GAP;
            r.hide = new WaypointButton(bx, 0, buttonWidth, ACTION_H, Component.empty(), "◉",
                    b -> toggleHiddenSlot(slot));
            r.fav = new WaypointButton(bx + step, 0, buttonWidth, ACTION_H, Component.empty(), "★",
                    b -> toggleFavoriteSlot(slot));
            r.priority = new WaypointButton(bx + step * 2, 0, buttonWidth, ACTION_H, Component.empty(), "◆",
                    b -> togglePrioritySlot(slot));
            r.send = new WaypointButton(bx + step * 3, 0, buttonWidth, ACTION_H, Component.empty(), "✉",
                    b -> sendSlotToChat(slot));
            r.del = new WaypointButton(bx + step * 3 + buttonWidth + 8, 0, buttonWidth, ACTION_H, Component.empty(), "×",
                    b -> deleteSlot(slot));
            r.send.describe(Component.translatable("screen.waypointmod.action.share"));
            r.del.destructive = true;
            r.del.describe(Component.translatable("screen.waypointmod.action.delete"));

            rows.add(r);

            addRenderableWidget(r.main);
            addRenderableWidget(r.hide);
            addRenderableWidget(r.fav);
            addRenderableWidget(r.priority);
            addRenderableWidget(r.send);
            addRenderableWidget(r.del);
        }
    }

    private void refreshAndLayout() {
        refreshFiltered();
        coordinateCellWidth = MIN_COORDINATE_CELL_W;
        for (var waypoint : filtered) {
            for (String coordinate : coordinateLabels(waypoint)) {
                coordinateCellWidth = Math.max(coordinateCellWidth,
                        font.width(coordinate) + 2 * COORDINATE_PADDING);
            }
        }
        recomputeScrollLimits();
        layoutRows();
        updateTabButtons();
    }

    private void refreshFiltered() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            filtered = List.of();
            scrollY = 0;
            return;
        }

        List<WaypointStorage.Waypoint> all = switch (tab) {
            case GLOBAL -> GLOBAL.list(false);
            case FAV -> WaypointStorage.listForDisplay(mc);
            default -> WaypointStorage.listForCurrentAll(mc);
        };

        String q = search.getValue().trim().toLowerCase(Locale.ROOT);
        ArrayList<WaypointStorage.Waypoint> tmp = new ArrayList<>();

        for (var w : all) {
            boolean isDeath = "death".equalsIgnoreCase(w.kind);

            if (tab == Tab.DEATH && !isDeath) continue;
            if (tab == Tab.FAV && !w.favorite) continue;
            if (tab == Tab.ALL && isDeath) continue;    // "Метки" без смертей

            String n = (w.name == null ? "" : w.name);
            if (q.isEmpty() || n.toLowerCase(Locale.ROOT).contains(q)) tmp.add(w);
        }

        // favorites first, then distance
        tmp.sort((a, b) -> {
            if (a.priority != b.priority) return a.priority ? -1 : 1;
            if (a.favorite != b.favorite) return a.favorite ? -1 : 1;
            return Double.compare(distSq(mc, a), distSq(mc, b));
        });

        filtered = tmp;
    }

    private void recomputeScrollLimits() {
        contentH = filtered.size() * (ROW_H + ROW_GAP);
        int viewportH = Math.max(1, listBottom - listTop);
        maxScroll = Math.max(0, contentH - viewportH);
        scrollY = Mth.clamp(scrollY, 0, maxScroll);
    }

    private void layoutRows() {
        Minecraft mc = Minecraft.getInstance();

        int step = (ROW_H + ROW_GAP);
        int first = scrollY / step;

        for (int slot = 0; slot < rows.size(); slot++) {
            Row r = rows.get(slot);

            int idx = first + slot;
            WaypointStorage.Waypoint w = (idx >= 0 && idx < filtered.size()) ? filtered.get(idx) : null;

            int y = listTop + slot * step - (scrollY % step);

            boolean vis = (w != null) && (y + ROW_H) > listTop && y < listBottom;

            r.wp = w;
            r.visible = vis;

            int actionY = y + (ROW_H - ACTION_H) / 2;
            setRowWidget(r.main, y, vis);
            setRowWidget(r.hide, actionY, vis);
            setRowWidget(r.fav,  actionY, vis);
            setRowWidget(r.priority, actionY, vis);
            setRowWidget(r.send, actionY, vis);
            setRowWidget(r.del,  actionY, vis);

            if (!vis || w == null) continue;

            String name = (w.name == null ? Component.translatable("screen.waypointmod.unnamed").getString() : w.name);
            int dist = (mc.player == null) ? 0 : (int) Math.round(Math.sqrt(distSq(mc, w)));

            r.main.describe(Component.translatable("screen.waypointmod.row.edit", name, w.x, w.y, w.z,
                    Component.translatable("screen.waypointmod.distance_m", dist)));
            var globalPoint = w.globalId == null ? null : GLOBAL.point(w.globalId);
            if (globalPoint != null) {
                r.main.describe(globalDetails(w, globalPoint));
                r.main.active &= GLOBAL.canChange(globalPoint, org.lmnx.gwp.Wire.EDIT);
                r.del.visible &= GLOBAL.canChange(globalPoint, org.lmnx.gwp.Wire.DELETE) && !GLOBAL.pending(w.globalId);
                r.del.active = r.del.visible;
            }
            r.send.setGlyph(w.globalId == null ? "\u2709" : "i");
            r.send.describe(Component.translatable(w.globalId == null ? "screen.waypointmod.action.share" : "gwp.details_button"));
            r.priority.visible &= w.globalId == null || GLOBAL.canChange(globalPoint, org.lmnx.gwp.Wire.EDIT);
            r.priority.active = r.priority.visible;
            r.hide.setGlyph(w.hidden ? "○" : "◉");
            r.fav.setGlyph(w.favorite ? "★" : "☆");
            r.priority.setGlyph(w.globalId != null ? "✎" : w.priority ? "◆" : "◇");
            r.hide.selected = !w.hidden;
            r.fav.selected = w.favorite;
            r.priority.selected = w.priority;
            r.hide.describe(Component.translatable(w.hidden
                    ? "screen.waypointmod.action.show" : "screen.waypointmod.action.hide"));
            r.fav.describe(Component.translatable(w.favorite
                    ? "screen.waypointmod.action.unfavorite" : "screen.waypointmod.action.favorite"));
            r.priority.describe(Component.translatable(w.globalId != null ? "gwp.edit" : w.priority
                    ? "screen.waypointmod.action.clear_priority" : "screen.waypointmod.action.priority"));
        }
    }

    private void setRowWidget(WaypointButton b, int y, boolean vis) {
        b.setY(y);
        b.clipVertically(listTop, listBottom);
        b.visible = vis && y + b.getHeight() > listTop && y < listBottom;
        b.active = b.visible;
    }

    private WaypointStorage.Waypoint wpForSlot(int slot) {
        if (slot < 0 || slot >= rows.size()) return null;
        return rows.get(slot).wp;
    }

    private void editRowSlot(int slot) {
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null || this.minecraft == null) return;
        if (w.globalId == null) this.minecraft.gui.setScreen(new WaypointEditScreen(this, w.name, cloneWp(w)));
        else {
            var point = GLOBAL.point(w.globalId);
            if (GLOBAL.canChange(point, org.lmnx.gwp.Wire.EDIT))
                this.minecraft.gui.setScreen(new WaypointEditScreen(this, null, cloneWp(w), point, true));
        }
    }

    private void deleteSlot(int slot) {
        Minecraft mc = Minecraft.getInstance();
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null) return;
        var original = w.globalId == null ? null : GLOBAL.point(w.globalId);
        var epoch = GLOBAL.epoch();
        mc.gui.setScreen(new ConfirmScreen(confirmed -> {
            mc.gui.setScreen(this);
            if (!confirmed) return;
            if (w.globalId == null) WaypointStorage.remove(mc, w.name);
            else if (!java.util.Objects.equals(epoch, GLOBAL.epoch())) GlobalWaypointsClient.feedback("reloaded");
            else GLOBAL.mutate(org.lmnx.gwp.Wire.Type.DELETE, original, null, error -> {
                if (error != null) GlobalWaypointsClient.feedback(error);
            });
            refreshAndLayout();
        }, Component.translatable("screen.waypointmod.delete_title", w.name),
                Component.translatable("screen.waypointmod.delete_message"),
                Component.translatable("screen.waypointmod.delete"),
                Component.translatable("screen.waypointmod.cancel")));
    }

    private void toggleHiddenSlot(int slot) {
        Minecraft mc = Minecraft.getInstance();
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null) return;
        if (w.globalId == null) WaypointStorage.toggleHidden(mc, w.name);
        else GLOBAL.preference(w, !w.hidden, w.favorite);
        refreshAndLayout();
    }

    private void toggleFavoriteSlot(int slot) {
        Minecraft mc = Minecraft.getInstance();
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null) return;
        if (w.globalId == null) WaypointStorage.toggleFavorite(mc, w.name);
        else GLOBAL.preference(w, w.hidden, !w.favorite);
        refreshAndLayout();
    }

    private void togglePrioritySlot(int slot) {
        WaypointStorage.Waypoint waypoint = wpForSlot(slot);
        if (waypoint == null) return;
        if (waypoint.globalId != null) {
            editRowSlot(slot);
            return;
        }
        WaypointStorage.setPriority(Minecraft.getInstance(), waypoint.name, !waypoint.priority);
        refreshAndLayout();
    }

    private void sendSlotToChat(int slot) {
        Minecraft mc = Minecraft.getInstance();
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null) return;

        if (w.globalId != null) {
            var point = GLOBAL.point(w.globalId);
            if (point != null && mc.player != null) mc.player.sendSystemMessage(globalDetails(w, point));
            return;
        }
        String name = (w.name == null || w.name.isBlank()) ? "wp" : w.name;
        name = name.replaceAll("\\s+", "_");

        String msg = "WP|" + name + "|" + w.x + "|" + w.y + "|" + w.z;
        mc.gui.setScreen(new ChatScreen(msg, false));
    }

    private void addHere() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        int x = Mth.floor(mc.player.getX());
        int y = Mth.floor(mc.player.getY());
        int z = Mth.floor(mc.player.getZ());

        WaypointStorage.Waypoint draft = new WaypointStorage.Waypoint(
                "",
                WaypointStorage.currentWorldId(mc),
                WaypointStorage.currentDimId(mc),
                x, y, z,
                0x55FF55);
        draft.kind = "normal";
        draft.createdAt = System.currentTimeMillis();
        draft.hidden = false;
        draft.favorite = false;

        if (this.minecraft != null) this.minecraft.gui.setScreen(new WaypointEditScreen(this, null, draft, null, tab == Tab.GLOBAL));
    }

    private boolean handleScroll(double mouseX, double mouseY, double amount) {
        if (mouseX < listLeft || mouseX >= listRight || mouseY < listTop || mouseY >= listBottom) return false;

        return scrollBy(-(int) Math.round(amount * 18));
    }

    private boolean scrollBy(int amount) {
        int old = scrollY;
        scrollY = Mth.clamp(scrollY + amount, 0, maxScroll);
        if (scrollY != old) {
            layoutRows();
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int page = Math.max(ROW_H, listBottom - listTop - ROW_H);
        if (event.key() == InputConstants.KEY_PAGEUP && scrollBy(-page)) return true;
        if (event.key() == InputConstants.KEY_PAGEDOWN && scrollBy(page)) return true;
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (handleScroll(mouseX, mouseY, vertical)) return true;
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public void tick() {
        if (globalGeneration != GLOBAL.generation()) {
            globalGeneration = GLOBAL.generation();
            refreshAndLayout();
        }
    }

    private static boolean sameWorld(WaypointStorage.Waypoint point) {
        return point.globalId == null || point.world.equals(GLOBAL.currentWorld());
    }

    private Component globalDetails(WaypointStorage.Waypoint waypoint, org.lmnx.gwp.Wire.Point point) {
        var details = Component.translatable("gwp.details", waypoint.displayName(), waypoint.world,
                waypoint.x, waypoint.y, waypoint.z, Component.translatable(point.data().enabled() ? "gwp.enabled" : "gwp.disabled"),
                point.data().description());
        if (sameWorld(waypoint)) details.append(" / ").append(Component.literal(
                distanceLabel((int) Math.round(Math.sqrt(distSq(Minecraft.getInstance(), waypoint))))));
        return details;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, this.width, this.height, WaypointUi.SCRIM);

        g.text(font, title, listLeft, 10, WaypointUi.TEXT, false);
        WaypointUi.frame(g, listLeft, listTop - 1, listWidth, listBottom - listTop + 2,
                WaypointUi.PANEL, WaypointUi.BORDER);
        g.enableScissor(listLeft, listTop, listRight, listBottom);
        if (filtered.isEmpty()) {
            String key = !search.getValue().isBlank() ? "search" : switch (tab) {
                case DEATH -> "death";
                case FAV -> "favorites";
                default -> "waypoints";
            };
            String message = tab == Tab.GLOBAL ? Component.translatable(GLOBAL.statusKey()).getString() + " / "
                    + Component.translatable("gwp.empty").getString()
                    : Component.translatable("screen.waypointmod.empty." + key).getString();
            g.textWithWordWrap(font, Component.literal(message), listLeft + 8, listTop + 12,
                    listWidth - 16, WaypointUi.MUTED, false);
        }
        for (Row r : rows) {
            if (!r.visible) continue;

            int rowY = r.main.getY();
            g.fill(listLeft + 1, rowY + ROW_H, listRight - 1, rowY + ROW_H + 1, WaypointUi.DIVIDER);
            r.main.extractRenderState(g, mouseX, mouseY, partialTick);
            int centerY = rowY + ROW_H / 2;
            int textY = centerY - 4;
            WaypointUi.diamond(g, listLeft + 12, centerY, 5, WaypointUi.FOCUS);
            WaypointUi.diamond(g, listLeft + 12, centerY, 4, 0xFF000000 | r.wp.color);

            int textX = listLeft + 24;
            int textRight = listLeft + r.main.getWidth() - 6;
            int dist = (int) Math.round(Math.sqrt(distSq(Minecraft.getInstance(), r.wp)));
            String distance = sameWorld(r.wp) ? distanceLabel(dist)
                    : WaypointUi.fit(font, r.wp.world, Math.max(40, font.width(distanceLabel(999))));
            int distanceWidth = font.width(distance);
            int distanceX = textRight - distanceWidth;
            int coordinateRight = textRight - Math.max(distanceWidth, font.width(distanceLabel(999))) - 8;
            int contentWidth = coordinateRight - textX;
            int cellWidth = Math.min(coordinateCellWidth, (contentWidth - Math.max(24, contentWidth / 4)) / 3);
            int coordinateX = coordinateRight - cellWidth * 3;

            var globalPoint = r.wp.globalId == null ? null : GLOBAL.point(r.wp.globalId);
            if (globalPoint != null) {
                textY -= 5;
                String world = globalPoint.data().world();
                if (!globalPoint.data().enabled()) world += " / " + Component.translatable("gwp.disabled").getString();
                g.text(font, WaypointUi.fit(font, world, textRight - textX), textX, textY + 12, WaypointUi.MUTED, false);
            }
            String name = r.wp.name == null ? Component.translatable("screen.waypointmod.unnamed").getString() : r.wp.displayName();
            g.text(font, WaypointUi.fit(font, name, coordinateX - textX - 8), textX, textY,
                    r.wp.hidden ? WaypointUi.MUTED : WaypointUi.TEXT, false);
            g.text(font, distance, distanceX, textY, WaypointUi.MUTED, false);
            drawCoordinates(g, r.wp, coordinateX, textY + 4 - COORDINATE_CELL_H / 2, cellWidth);
            r.hide.extractRenderState(g, mouseX, mouseY, partialTick);
            r.fav.extractRenderState(g, mouseX, mouseY, partialTick);
            r.priority.extractRenderState(g, mouseX, mouseY, partialTick);
            r.send.extractRenderState(g, mouseX, mouseY, partialTick);
            r.del.extractRenderState(g, mouseX, mouseY, partialTick);

        }
        g.disableScissor();

        // render non-list widgets (avoid double-render of rows)
        WaypointUi.field(g, listLeft, search.getY() - 6, listWidth, SEARCH_H, search.isFocused());
        int sx = listLeft + 11;
        int sy = search.getY() + 2;
        g.outline(sx - 3, sy - 3, 7, 7, WaypointUi.MUTED);
        g.fill(sx + 2, sy + 2, sx + 4, sy + 4, WaypointUi.MUTED);
        g.fill(sx + 4, sy + 4, sx + 5, sy + 5, WaypointUi.MUTED);
        if (search.isFocused() && search.getValue().isEmpty()) {
            g.text(font, search.getMessage(), search.getX() + 8, search.getY(), WaypointUi.MUTED, false);
        }
        search.extractRenderState(g, mouseX, mouseY, partialTick);
        tabAllBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        tabDeathBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        tabFavBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        tabGlobalBtn.extractRenderState(g, mouseX, mouseY, partialTick);

        addBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        settingsBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        doneBtn.extractRenderState(g, mouseX, mouseY, partialTick);

        if (tab == Tab.GLOBAL) {
            String status = WaypointUi.fit(font, Component.translatable(GLOBAL.statusKey()).getString(), listWidth * 2 / 3);
            g.text(font, status, listRight - font.width(status), 8, WaypointUi.MUTED, false);
        }
        drawScrollbar(g);
    }

    private String distanceLabel(int meters) {
        String key = listWidth < 360 ? "screen.waypointmod.distance_label.short" : "screen.waypointmod.distance_label";
        return Component.translatable(key,
                Component.translatable("screen.waypointmod.distance_m", meters)).getString();
    }

    private static String[] coordinateLabels(WaypointStorage.Waypoint waypoint) {
        return new String[]{"X: " + waypoint.x, "Y: " + waypoint.y, "Z: " + waypoint.z};
    }

    private void drawCoordinates(GuiGraphicsExtractor g, WaypointStorage.Waypoint waypoint, int x, int y, int cellWidth) {
        String[] coordinates = coordinateLabels(waypoint);
        WaypointUi.frame(g, x, y, cellWidth * coordinates.length, COORDINATE_CELL_H,
                WaypointUi.CARD, WaypointUi.DIVIDER);
        for (int i = 0; i < coordinates.length; i++) {
            int left = x + i * cellWidth;
            if (i > 0) {
                g.fill(left, y + 1, left + 1, y + COORDINATE_CELL_H - 1, WaypointUi.DIVIDER);
            }
            String label = WaypointUi.fit(font, coordinates[i], cellWidth - 2 * COORDINATE_PADDING);
            g.text(font, label, left + (cellWidth - font.width(label)) / 2, y + (COORDINATE_CELL_H - 8) / 2, WaypointUi.MUTED, false);
        }
    }

    private void drawScrollbar(GuiGraphicsExtractor g) {
        int viewportH = Math.max(1, listBottom - listTop);
        if (contentH <= viewportH) return;

        int x1 = listRight + 4;
        int x2 = x1 + 4;
        int y1 = listTop;
        int y2 = listBottom;

        g.fill(x1, y1, x2, y2, WaypointUi.DIVIDER);

        float ratio = viewportH / (float) contentH;
        int thumbH = Mth.clamp((int) (viewportH * ratio), 16, viewportH);
        int maxMove = viewportH - thumbH;

        int thumbY = y1 + (maxScroll == 0 ? 0 : (int) (maxMove * (scrollY / (float) maxScroll)));
        g.fill(x1, thumbY, x2, thumbY + thumbH, WaypointUi.BORDER);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) this.minecraft.gui.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static double distSq(Minecraft mc, WaypointStorage.Waypoint w) {
        if (!sameWorld(w)) return Double.POSITIVE_INFINITY;
        if (mc.player == null) return 0;
        double dx = (w.x + 0.5) - mc.player.getX();
        double dy = (w.y + 0.0) - mc.player.getY();
        double dz = (w.z + 0.5) - mc.player.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    private static WaypointStorage.Waypoint cloneWp(WaypointStorage.Waypoint src) {
        WaypointStorage.Waypoint w = new WaypointStorage.Waypoint(
                src.name, src.world, src.dimension, src.x, src.y, src.z, src.color);
        w.kind = src.kind;
        w.createdAt = src.createdAt;
        w.hidden = src.hidden;
        w.favorite = src.favorite;
        w.priority = src.priority;
        return w;
    }

    public void forceRefreshAfterChild() {
        refreshAndLayout();
    }

    private void setTab(Tab t) {
        if (t == Tab.GLOBAL) GLOBAL.openGlobalTab();
        if (this.tab == t) return;
        this.tab = t;
        this.scrollY = 0;
        refreshAndLayout();
    }

    private void updateTabButtons() {
        if (tabAllBtn != null)   tabAllBtn.selected = (tab == Tab.ALL);
        if (tabDeathBtn != null) tabDeathBtn.selected = (tab == Tab.DEATH);
        if (tabFavBtn != null)   tabFavBtn.selected = (tab == Tab.FAV);
        tabGlobalBtn.selected = tab == Tab.GLOBAL;
        addBtn.visible = tab != Tab.GLOBAL || GLOBAL.canCreate();
        addBtn.active = addBtn.visible;
        addBtn.describe(Component.translatable(tab == Tab.GLOBAL ? "gwp.add" : "screen.waypointmod.add"));
    }

}
