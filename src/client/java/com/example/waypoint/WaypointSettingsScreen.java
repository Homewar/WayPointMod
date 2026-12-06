package com.example.waypoint;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

public class WaypointSettingsScreen extends Screen {

    // "как Game Rules" — фиксированная ширина списка
    private static final int LIST_W = 310;
    private static final int ROW_H = 24;

    // кнопка ON/OFF справа
    private static final int TOGGLE_W = 60;
    private static final int TOGGLE_H = 20;

    private static final int SCROLL_STEP = 18;

    private final Screen parent;

    // bottom buttons
    private WaypointButton doneBtn;
    private Button cancelBtn;

    // list state
    private int listLeft, listRight, listTop, listBottom;
    private int scrollY, maxScroll;
    private int contentH;

    // entries
    private final List<Entry> entries = new ArrayList<>();
    private final List<WaypointButton> rowButtons = new ArrayList<>();

    // snapshot for Cancel
    private boolean snapshotCaptured;
    private boolean snapEnabled;
    private boolean snapHudEnabled;
    private boolean snapLocatorHudEnabled;
    private boolean snapWaypointHudEnabled;
    private boolean snapAutoPointsEnabled;

    private boolean snapLocatorShowTicks;
    private boolean snapLocatorUseFlatBar;
    private boolean snapLocatorShowDirections;
    private boolean snapLocatorShowMarkers;

    public WaypointSettingsScreen(Screen parent) {
        super(Component.translatable("screen.waypointmod.settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        if (!snapshotCaptured) {
            captureSnapshot();
            snapshotCaptured = true;
        }

        entries.clear();
        rowButtons.clear();
        this.clearWidgets();

        // centered list box
        int cx = this.width / 2;
        int listWidth = Math.min(LIST_W, width - 18);
        listLeft = cx - listWidth / 2;
        listRight = listLeft + listWidth;

        listTop = 32;
        listBottom = this.height - 40; // место под Done/Cancel

        buildEntries();
        buildRowButtons();

        // scroll limits
        contentH = entries.size() * ROW_H;
        int viewportH = Math.max(0, listBottom - listTop);
        maxScroll = Math.max(0, contentH - viewportH);
        scrollY = Mth.clamp(scrollY, 0, maxScroll);
        layoutRowButtons();

        // bottom buttons like Game Rules: Done / Cancel
        int btnW = (listWidth - 8) / 2;
        int btnY = this.height - 28;
        doneBtn = addRenderableWidget(new WaypointButton(listLeft, btnY, btnW, 20,
                "screen.waypointmod.done", b -> onDone()));
        doneBtn.primary = true;
        cancelBtn = addRenderableWidget(new WaypointButton(listRight - btnW, btnY, btnW, 20,
                "screen.waypointmod.cancel", b -> onCancel()));
    }

    private void buildEntries() {
        // Section: Master
        entries.add(Entry.header("screen.waypointmod.settings.master"));
        entries.add(Entry.toggle("screen.waypointmod.settings.waypoints", () -> WaypointStorage.isEnabled(), () -> WaypointStorage.toggle()));
        entries.add(Entry.toggle("screen.waypointmod.settings.hud_master", () -> WaypointStorage.isHudEnabled(), () -> WaypointStorage.toggleHudEnabled()));
        entries.add(Entry.toggle("screen.waypointmod.settings.locator_hud", () -> WaypointStorage.isLocatorHudEnabled(), () -> WaypointStorage.toggleLocatorHudEnabled()));
        entries.add(Entry.toggle("screen.waypointmod.settings.waypoint_hud_list", () -> WaypointStorage.isWaypointHudEnabled(), () -> WaypointStorage.toggleWaypointHudEnabled()));
        entries.add(Entry.toggle("screen.waypointmod.settings.auto_points", () -> WaypointStorage.isAutoPointsEnabled(), () -> WaypointStorage.toggleAutoPoints()));

        // Section: Locator
        entries.add(Entry.header("screen.waypointmod.settings.locator"));

        entries.add(Entry.toggle("screen.waypointmod.settings.locator_ticks",
                () -> WaypointStorage.isLocatorShowTicks(),
                () -> {
                    WaypointStorage.toggleLocatorShowTicks();
                    // если включили риски — отключаем flat bar
                    if (WaypointStorage.isLocatorShowTicks() && WaypointStorage.isLocatorUseFlatBar()) {
                        WaypointStorage.toggleLocatorUseFlatBar();
                    }
                }
        ));

        entries.add(Entry.toggle("screen.waypointmod.settings.flat_bar",
                () -> WaypointStorage.isLocatorUseFlatBar(),
                () -> {
                    WaypointStorage.toggleLocatorUseFlatBar();
                    // если включили flat bar — отключаем риски
                    if (WaypointStorage.isLocatorUseFlatBar() && WaypointStorage.isLocatorShowTicks()) {
                        WaypointStorage.toggleLocatorShowTicks();
                    }
                }
        ));

        entries.add(Entry.toggle("screen.waypointmod.settings.compass_labels",
                () -> WaypointStorage.isLocatorShowDirections(),
                () -> WaypointStorage.toggleLocatorShowDirections()
        ));

        entries.add(Entry.toggle("screen.waypointmod.settings.waypoint_markers",
                () -> WaypointStorage.isLocatorShowMarkers(),
                () -> WaypointStorage.toggleLocatorShowMarkers()
        ));
    }

    private void buildRowButtons() {
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (!e.isToggle) continue;

            WaypointButton btn = new WaypointButton(0, 0, TOGGLE_W, TOGGLE_H, Component.empty(), null, b -> {
                e.toggle.run();
                syncButtonLabels();
            });

            rowButtons.add(btn);
            addRenderableWidget(btn);
        }

        syncButtonLabels();
    }

    private void syncButtonLabels() {
        int bi = 0;
        for (Entry e : entries) {
            if (!e.isToggle) continue;
            updateButtonLabel(rowButtons.get(bi++), e);
        }
    }

    private void updateButtonLabel(WaypointButton btn, Entry e) {
        btn.selected = e.getState.getAsBoolean();
        Component state = Component.translatable(btn.selected ? "screen.waypointmod.on" : "screen.waypointmod.off");
        btn.setMessage(state);
        btn.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(e.labelKey)
                .append(" / ").append(state)));
    }

    private void layoutRowButtons() {
        int bi = 0;
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (!e.isToggle) continue;

            int rowY = listTop + i * ROW_H - scrollY;
            int btnX = listRight - 6 - TOGGLE_W;
            int btnY = rowY + (ROW_H - TOGGLE_H) / 2;

            WaypointButton b = rowButtons.get(bi++);
            b.clipVertically(listTop, listBottom);
            b.setX(btnX);
            b.setY(btnY);

            boolean visible = btnY + TOGGLE_H > listTop && btnY < listBottom;
            b.visible = visible;
            b.active = visible; // вне окна не кликается
        }
    }

    private void captureSnapshot() {
        snapEnabled = WaypointStorage.isEnabled();
        snapHudEnabled = WaypointStorage.isHudEnabled();
        snapLocatorHudEnabled = WaypointStorage.isLocatorHudEnabled();
        snapWaypointHudEnabled = WaypointStorage.isWaypointHudEnabled();
        snapAutoPointsEnabled = WaypointStorage.isAutoPointsEnabled();

        snapLocatorShowTicks = WaypointStorage.isLocatorShowTicks();
        snapLocatorUseFlatBar = WaypointStorage.isLocatorUseFlatBar();
        snapLocatorShowDirections = WaypointStorage.isLocatorShowDirections();
        snapLocatorShowMarkers = WaypointStorage.isLocatorShowMarkers();
    }

    private void restoreSnapshot() {
        setIfDifferent(() -> WaypointStorage.isEnabled(), snapEnabled, WaypointStorage::toggle);
        setIfDifferent(() -> WaypointStorage.isHudEnabled(), snapHudEnabled, WaypointStorage::toggleHudEnabled);
        setIfDifferent(() -> WaypointStorage.isLocatorHudEnabled(), snapLocatorHudEnabled, WaypointStorage::toggleLocatorHudEnabled);
        setIfDifferent(() -> WaypointStorage.isWaypointHudEnabled(), snapWaypointHudEnabled, WaypointStorage::toggleWaypointHudEnabled);
        setIfDifferent(() -> WaypointStorage.isAutoPointsEnabled(), snapAutoPointsEnabled, WaypointStorage::toggleAutoPoints);

        setIfDifferent(() -> WaypointStorage.isLocatorShowTicks(), snapLocatorShowTicks, WaypointStorage::toggleLocatorShowTicks);
        setIfDifferent(() -> WaypointStorage.isLocatorUseFlatBar(), snapLocatorUseFlatBar, WaypointStorage::toggleLocatorUseFlatBar);
        setIfDifferent(() -> WaypointStorage.isLocatorShowDirections(), snapLocatorShowDirections, WaypointStorage::toggleLocatorShowDirections);
        setIfDifferent(() -> WaypointStorage.isLocatorShowMarkers(), snapLocatorShowMarkers, WaypointStorage::toggleLocatorShowMarkers);
    }

    private void setIfDifferent(BoolSupplier getter, boolean desired, Runnable toggler) {
        if (getter.getAsBoolean() != desired) toggler.run();
    }

    private void onDone() {
        onClose();
    }

    private void onCancel() {
        restoreSnapshot();
        onClose();
    }

    @Override
    public void onClose() {
        Minecraft mc = this.minecraft;
        if (mc != null) mc.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private boolean inList(double mx, double my) {
        return mx >= listLeft && mx < listRight && my >= listTop && my < listBottom;
    }

    private boolean handleScroll(double mouseX, double mouseY, double amount) {
        if (!inList(mouseX, mouseY)) return false;

        return scrollBy(-(int) Math.round(amount * SCROLL_STEP));
    }

    private boolean scrollBy(int amount) {
        int old = scrollY;
        scrollY = Mth.clamp(scrollY + amount, 0, maxScroll);
        if (scrollY != old) {
            layoutRowButtons();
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
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, this.width, this.height, WaypointUi.SCRIM);
        g.text(font, WaypointUi.fit(font, title.getString(), listRight - listLeft), listLeft, 12, WaypointUi.TEXT, false);
        WaypointUi.frame(g, listLeft - 3, listTop - 3, listRight - listLeft + 6, listBottom - listTop + 6,
                WaypointUi.PANEL, WaypointUi.BORDER);
        g.enableScissor(listLeft, listTop, listRight, listBottom);

        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);

            int rowY = listTop + i * ROW_H - scrollY;
            if ((rowY + ROW_H) <= listTop || rowY >= listBottom) continue;

            int textX = listLeft + 6;
            int textY = rowY + (ROW_H - 8) / 2;

            if (e.isHeader) {
                g.text(font, WaypointUi.fit(font, Component.translatable(e.labelKey).getString(), listRight - textX - 6),
                        textX, textY, WaypointUi.MUTED, false);
                g.fill(listLeft, rowY + ROW_H - 2, listRight, rowY + ROW_H - 1, WaypointUi.DIVIDER);
            } else {
                String label = Component.translatable(e.labelKey).getString();
                int labelWidth = listRight - TOGGLE_W - 12 - textX;
                g.text(font, WaypointUi.fit(font, label, labelWidth), textX, textY, WaypointUi.TEXT, false);
            }
        }

        for (Button b : rowButtons) {
            if (b.visible) b.extractRenderState(g, mouseX, mouseY, partialTick);
        }

        g.disableScissor();

        drawScrollbar(g);

        doneBtn.extractRenderState(g, mouseX, mouseY, partialTick);
        cancelBtn.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    private void drawScrollbar(GuiGraphicsExtractor g) {
        int viewportH = Math.max(1, listBottom - listTop);
        if (contentH <= viewportH) return;

        int barX1 = listRight + 4;
        int barX2 = barX1 + 4;
        int barY1 = listTop;
        int barY2 = listBottom;

        // track
        g.fill(barX1, barY1, barX2, barY2, WaypointUi.DIVIDER);

        // thumb size & pos
        float ratio = viewportH / (float) contentH;
        int thumbH = Mth.clamp((int) (viewportH * ratio), 16, viewportH);
        int maxThumbMove = viewportH - thumbH;

        int thumbY = barY1 + (maxScroll == 0 ? 0 : (int) (maxThumbMove * (scrollY / (float) maxScroll)));
        g.fill(barX1, thumbY, barX2, thumbY + thumbH, WaypointUi.BORDER);
    }

    // --- small helpers & entry model ---
    private interface BoolSupplier { boolean getAsBoolean(); }

    private static final class Entry {
        final boolean isHeader;
        final boolean isToggle;

        final String labelKey;
        final BoolSupplier getState;
        final Runnable toggle;

        private Entry(boolean isHeader, boolean isToggle, String labelKey, BoolSupplier getState, Runnable toggle) {
            this.isHeader = isHeader;
            this.isToggle = isToggle;
            this.labelKey = labelKey;
            this.getState = getState;
            this.toggle = toggle;
        }

        static Entry header(String labelKey) {
            return new Entry(true, false, labelKey, null, null);
        }

        static Entry toggle(String labelKey, BoolSupplier getState, Runnable toggle) {
            return new Entry(false, true, labelKey, getState, toggle);
        }
    }
}
