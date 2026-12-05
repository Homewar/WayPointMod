package com.example.waypoint;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class WaypointScreen extends Screen {

    private static final int LIST_W = 380;
    private static final int SEARCH_H = 20;

    private static final int ROW_H = 30;
    private static final int ROW_GAP = 4;

    // row layout
    private static final int BTN_W = 20;
    private static final int BTN_GAP = 2;
    private static final int BTN_COUNT = 5;

    private EditBox search;

    private Button addBtn;
    private Button doneBtn;
    private Button settingsBtn;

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
        search.setHint(Component.translatable("screen.waypointmod.search"));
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
        tabGlobalBtn.active = false;

        y += tabH + 10;

        // list viewport
        listTop = y;
        listBottom = this.height - 52;
        if (listBottom < listTop + 30) listBottom = listTop + 30;

        // bottom buttons
        int btnY = this.height - 28;

        addBtn = addRenderableWidget(new WaypointButton(listLeft, btnY, 70, 20,
                "screen.waypointmod.add", b -> addHere()));
        ((WaypointButton) addBtn).selected = true;
        settingsBtn = addRenderableWidget(new WaypointButton(listLeft + 76, btnY, listWidth - 152, 20,
                "screen.waypointmod.settings", b -> {
                    if (this.minecraft != null) this.minecraft.gui.setScreen(new WaypointSettingsScreen(this));
                }));
        doneBtn = addRenderableWidget(new WaypointButton(listRight - 70, btnY, 70, 20,
                "screen.waypointmod.done", b -> onClose()));

        // create row slots once for current viewport
        createRowWidgets();

        // fill data
        refreshAndLayout();
        this.setInitialFocus(search);
    }

    private void createRowWidgets() {
        int viewportH = Math.max(1, listBottom - listTop);
        rowSlots = Math.max(1, viewportH / (ROW_H + ROW_GAP)) + 2;

        int rightBtnAreaW = BTN_COUNT * BTN_W + (BTN_COUNT - 1) * BTN_GAP;
        int mainW = listWidth - rightBtnAreaW - 10;

        for (int i = 0; i < rowSlots; i++) {
            final int slot = i;
            Row r = new Row();

            r.main = new WaypointButton(listLeft, 0, mainW, ROW_H, Component.empty(),
                    null, b -> editRowSlot(slot));

            r.main.cardSurface = true;
            int bx = listLeft + mainW + 6;
            int step = BTN_W + BTN_GAP;
            r.hide = new WaypointButton(bx, 0, BTN_W, 20, Component.empty(), "◉",
                    b -> toggleHiddenSlot(slot));
            r.fav = new WaypointButton(bx + step, 0, BTN_W, 20, Component.empty(), "★",
                    b -> toggleFavoriteSlot(slot));
            r.priority = new WaypointButton(bx + step * 2, 0, BTN_W, 20, Component.empty(), "◆",
                    b -> togglePrioritySlot(slot));
            r.send = new WaypointButton(bx + step * 3, 0, BTN_W, 20, Component.empty(), "✉",
                    b -> sendSlotToChat(slot));
            r.del = new WaypointButton(bx + step * 4, 0, BTN_W, 20, Component.empty(), "×",
                    b -> deleteSlot(slot));
            r.send.describe(Component.translatable("screen.waypointmod.action.share"));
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

        List<WaypointStorage.Waypoint> all = WaypointStorage.listForCurrentAll(mc);

        String q = search.getValue().trim().toLowerCase(Locale.ROOT);
        ArrayList<WaypointStorage.Waypoint> tmp = new ArrayList<>();

        for (var w : all) {
            boolean isDeath = "death".equalsIgnoreCase(w.kind);

            if (tab == Tab.DEATH && !isDeath) continue;
            if (tab == Tab.FAV && !w.favorite) continue;
            if (tab == Tab.ALL && isDeath) continue;    // "Метки" без смертей
            if (tab == Tab.GLOBAL) continue;            // future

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

            setRowWidget(r.main, y, vis);
            setRowWidget(r.hide, y + 5, vis);
            setRowWidget(r.fav,  y + 5, vis);
            setRowWidget(r.priority, y + 5, vis);
            setRowWidget(r.send, y + 5, vis);
            setRowWidget(r.del,  y + 5, vis);

            if (!vis || w == null) continue;

            String name = (w.name == null ? Component.translatable("screen.waypointmod.unnamed").getString() : w.name);
            int dist = (mc.player == null) ? 0 : (int) Math.round(Math.sqrt(distSq(mc, w)));

            String flags = "";
            if (w.hidden) flags += " [H]";
            boolean isDeath = "death".equalsIgnoreCase(w.kind);
            if (isDeath) flags += " [D]";

            String star = w.favorite ? "★ " : "";

            r.main.setMessage(Component.empty()
                    .append(Component.literal(star + name + flags + "  ("))
                    .append(Component.translatable("screen.waypointmod.distance_m", dist))
                    .append(Component.literal(")")));

            r.main.selected = w.priority;
            r.hide.selected = !w.hidden;
            r.fav.selected = w.favorite;
            r.priority.selected = w.priority;
            r.hide.describe(Component.translatable(w.hidden
                    ? "screen.waypointmod.action.show" : "screen.waypointmod.action.hide"));
            r.fav.describe(Component.translatable(w.favorite
                    ? "screen.waypointmod.action.unfavorite" : "screen.waypointmod.action.favorite"));
            r.priority.describe(Component.translatable(w.priority
                    ? "screen.waypointmod.action.clear_priority" : "screen.waypointmod.action.priority"));
        }
    }

    private void setRowWidget(Button b, int y, boolean vis) {
        b.setY(y);
        b.visible = vis;
        b.active = vis;
    }

    private WaypointStorage.Waypoint wpForSlot(int slot) {
        if (slot < 0 || slot >= rows.size()) return null;
        return rows.get(slot).wp;
    }

    private void editRowSlot(int slot) {
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null || this.minecraft == null) return;
        this.minecraft.gui.setScreen(new WaypointEditScreen(this, w.name, cloneWp(w)));
    }

    private void deleteSlot(int slot) {
        Minecraft mc = Minecraft.getInstance();
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null) return;
        WaypointStorage.remove(mc, w.name);
        refreshAndLayout();
    }

    private void toggleHiddenSlot(int slot) {
        Minecraft mc = Minecraft.getInstance();
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null) return;
        WaypointStorage.toggleHidden(mc, w.name);
        refreshAndLayout();
    }

    private void toggleFavoriteSlot(int slot) {
        Minecraft mc = Minecraft.getInstance();
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null) return;
        WaypointStorage.toggleFavorite(mc, w.name);
        refreshAndLayout();
    }

    private void togglePrioritySlot(int slot) {
        WaypointStorage.Waypoint waypoint = wpForSlot(slot);
        if (waypoint == null) return;
        WaypointStorage.setPriority(Minecraft.getInstance(), waypoint.name, !waypoint.priority);
        refreshAndLayout();
    }

    private void sendSlotToChat(int slot) {
        Minecraft mc = Minecraft.getInstance();
        WaypointStorage.Waypoint w = wpForSlot(slot);
        if (w == null) return;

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

        if (this.minecraft != null) this.minecraft.gui.setScreen(new WaypointEditScreen(this, null, draft));
    }

    private boolean handleScroll(double mouseX, double mouseY, double amount) {
        if (mouseX < listLeft || mouseX >= listRight || mouseY < listTop || mouseY >= listBottom) return false;

        int old = scrollY;
        scrollY = Mth.clamp(scrollY - (int) Math.round(amount * 18), 0, maxScroll);
        if (scrollY != old) {
            layoutRows();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (handleScroll(mouseX, mouseY, vertical)) return true;
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, this.width, this.height, WaypointUi.SCRIM);

        g.centeredText(this.font, this.title, this.width / 2, 10, WaypointUi.TEXT);
        int titleEdge = font.width(title) / 2 + 13;
        WaypointUi.diamond(g, width / 2 - titleEdge, 14, 4, WaypointUi.FOCUS);
        g.fill(listLeft, 14, width / 2 - titleEdge - 7, 15, 0x808C8C8C);
        g.fill(width / 2 + titleEdge, 14, listRight, 15, 0x808C8C8C);

        // scissor for list
        WaypointUi.frame(g, listLeft - 3, listTop - 4, listWidth + 6,
                listBottom - listTop + 8, 0xB4131313, WaypointUi.BORDER);
        g.enableScissor(listLeft, listTop, listRight, listBottom);
        for (Row r : rows) {
            if (!r.visible) continue;

            int rowY = r.main.getY();
            int color = 0xFF000000 | r.wp.color;
            WaypointUi.frame(g, listLeft, rowY, listWidth, ROW_H, WaypointUi.CARD,
                    r.wp.priority ? WaypointUi.FOCUS : 0xFF414141);
            g.fill(listLeft + 2, rowY + 4, listLeft + 4, rowY + ROW_H - 4, color);
            WaypointUi.diamond(g, listLeft + 17, rowY + 15, 7, 0xFF444444);
            WaypointUi.diamond(g, listLeft + 17, rowY + 15, 5, color);
            WaypointUi.diamond(g, listLeft + 17, rowY + 15, 2, 0xFFF8F8F8);
            r.main.extractRenderState(g, mouseX, mouseY, partialTick);
            int textWidth = r.main.getWidth() - 34;
            g.text(font, font.plainSubstrByWidth(r.main.getMessage().getString(), textWidth),
                    listLeft + 31, rowY + 6, WaypointUi.TEXT, false);
            String coordinates = "X: " + r.wp.x + "   Y: " + r.wp.y + "   Z: " + r.wp.z;
            g.text(font, font.plainSubstrByWidth(coordinates, textWidth),
                    listLeft + 31, rowY + 17, WaypointUi.MUTED, false);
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
        WaypointUi.frame(g, sx - 3, sy - 3, 7, 7, 0, WaypointUi.MUTED);
        g.fill(sx + 2, sy + 2, sx + 4, sy + 4, WaypointUi.MUTED);
        g.fill(sx + 4, sy + 4, sx + 5, sy + 5, WaypointUi.MUTED);
        search.extractRenderState(g, mouseX, mouseY, partialTick);
        tabAllBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        tabDeathBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        tabFavBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        tabGlobalBtn.extractRenderState(g, mouseX, mouseY, partialTick);

        addBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        settingsBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        doneBtn.extractRenderState(g, mouseX, mouseY, partialTick);

        drawScrollbar(g);
    }

    private void drawScrollbar(GuiGraphicsExtractor g) {
        int viewportH = Math.max(1, listBottom - listTop);
        if (contentH <= viewportH) return;

        int x1 = listRight + 4;
        int x2 = x1 + 4;
        int y1 = listTop;
        int y2 = listBottom;

        g.fill(x1, y1, x2, y2, 0x21FFFFFF);

        float ratio = viewportH / (float) contentH;
        int thumbH = Mth.clamp((int) (viewportH * ratio), 16, viewportH);
        int maxMove = viewportH - thumbH;

        int thumbY = y1 + (maxScroll == 0 ? 0 : (int) (maxMove * (scrollY / (float) maxScroll)));
        g.fill(x1, thumbY, x2, thumbY + thumbH, 0x80FFFFFF);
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
        if (this.tab == t) return;
        this.tab = t;
        this.scrollY = 0;
        refreshAndLayout();
    }

    private void updateTabButtons() {
        if (tabAllBtn != null)   tabAllBtn.selected = (tab == Tab.ALL);
        if (tabDeathBtn != null) tabDeathBtn.selected = (tab == Tab.DEATH);
        if (tabFavBtn != null)   tabFavBtn.selected = (tab == Tab.FAV);
        if (tabGlobalBtn != null) tabGlobalBtn.active = false;
    }

    @Override
    public void resize(int width, int height) {
        super.resize(width, height);
        init();
    }
}
