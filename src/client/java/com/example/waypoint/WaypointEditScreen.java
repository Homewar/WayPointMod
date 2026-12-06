package com.example.waypoint;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.Random;

public class WaypointEditScreen extends Screen {
    private static final int PANEL_WIDTH = 392;
    private static final int PANEL_HEIGHT = 224;
    private static final int HUE_W = 10;
    private static final int DRAW_STEP = 2;
    private static final Identifier PREVIEW_BACKGROUND =
            Identifier.withDefaultNamespace("textures/gui/title/background/panorama_0.png");
    private static final int[] PRESETS = {
            0x9C20D8, 0xF137AC, 0xED405D, 0xFA7C12,
            0xF5CE24, 0x69D62C, 0x22D1E4, 0x346EF4
    };

    private final Screen parent;
    private final String originalNameOrNull;
    private final WaypointStorage.Waypoint draft;

    private EditBox name;
    private EditBox xField, yField, zField;
    private EditBox hexField;
    private final WaypointButton[] presetButtons = new WaypointButton[PRESETS.length];

    private WaypointButton saveButton;
    private int panelX, panelY, panelWidth, panelHeight;
    private int pickerSize;
    private int colorCardX, cardY, colorCardWidth, cardHeight, previewX, previewWidth;
    private int controlsX;
    private boolean syncingHex;

    // HSV state
    private float hue; // 0..1
    private float sat; // 0..1
    private float val; // 0..1
    private int selectedColor; // 0xRRGGBB

    // drag state
    private boolean draggingSV = false;
    private boolean draggingHue = false;

    private int pickerX, pickerY, hueX;
    private static final GlobalWaypointsClient GLOBAL = GlobalWaypointsClient.INSTANCE;
    private org.lmnx.gwp.Wire.Point serverPoint;
    private java.util.UUID serverEpoch;
    private boolean globalMode, saving;
    private String serverError;
    private WaypointButton modeButton;

    public WaypointEditScreen(Screen parent, String originalNameOrNull, WaypointStorage.Waypoint draft) {
        this(parent, originalNameOrNull, draft, null, false);
    }

    WaypointEditScreen(Screen parent, String originalNameOrNull, WaypointStorage.Waypoint draft,
                       org.lmnx.gwp.Wire.Point serverPoint, boolean globalMode) {
        super(Component.translatable(originalNameOrNull == null
                ? (serverPoint == null ? "screen.waypointmod.create_title" : "gwp.edit") : "screen.waypointmod.edit_title"));
        this.parent = parent;
        this.originalNameOrNull = originalNameOrNull;
        this.draft = draft;
        this.serverPoint = serverPoint;
        this.serverEpoch = GLOBAL.epoch();
        this.globalMode = globalMode;

        selectColor(draft.color);
    }

    @Override
    protected void init() {
        String previousName = name == null ? (draft.name == null ? "" : draft.name) : name.getValue();
        String previousX = xField == null ? Integer.toString(draft.x) : xField.getValue();
        String previousY = yField == null ? Integer.toString(draft.y) : yField.getValue();
        String previousZ = zField == null ? Integer.toString(draft.z) : zField.getValue();
        clearWidgets();
        panelWidth = Math.min(PANEL_WIDTH, width - 12);
        panelHeight = Math.min(PANEL_HEIGHT, height - 8);
        panelX = (width - panelWidth) / 2;
        panelY = (height - panelHeight) / 2;
        int left = panelX + 12;
        int inner = panelWidth - 24;
        int positionWidth = Math.min(115, inner / 3);
        int coordWidth = (inner - positionWidth - 18) / 3;
        int modeWidth = Math.min(108, inner / 2);
        modeButton = addRenderableWidget(new WaypointButton(left + inner - modeWidth, panelY + 4, modeWidth, 16,
                "gwp.mode.local", button -> {
                    if (serverPoint != null) {
                        var latest = GLOBAL.point(serverPoint.id());
                        if (GLOBAL.canChange(latest, org.lmnx.gwp.Wire.EDIT)) {
                            serverPoint = latest;
                            serverEpoch = GLOBAL.epoch();
                            serverError = null;
                        }
                    } else if (originalNameOrNull == null && (globalMode || GLOBAL.canCreate())) {
                        globalMode = !globalMode;
                        serverError = null;
                    } else {
                        var original = WaypointStorage.listForCurrentAll(Minecraft.getInstance()).stream()
                                .filter(w -> originalNameOrNull.equalsIgnoreCase(w.name)).findFirst().orElse(null);
                        if (original != null) GLOBAL.publish(original);
                    }
                    updateMode();
                }));

        name = input(left, panelY + 36, inner, "screen.waypointmod.name", previousName);
        name.setMaxLength(Math.max(64, previousName.length()));
        name.setValue(previousName);
        xField = input(left + 15, panelY + 65, coordWidth - 15, "X", previousX);
        yField = input(left + coordWidth + 6 + 15, panelY + 65, coordWidth - 15, "Y", previousY);
        zField = input(left + (coordWidth + 6) * 2 + 15, panelY + 65, coordWidth - 15, "Z", previousZ);
        var positionButton = addRenderableWidget(new WaypointButton(left + inner - positionWidth, panelY + 65,
                positionWidth, 17, "screen.waypointmod.current_position", b -> useCurrentPosition()));
        positionButton.describe(positionButton.getMessage());
        if (serverPoint != null && !serverPoint.data().world().equals(GLOBAL.currentWorld())) {
            positionButton.visible = false;
            positionButton.active = false;
        }
        positionButton.setGlyph(Component.translatable("screen.waypointmod.current_position.short").getString());

        int footer = panelY + panelHeight - 24;
        int half = (inner - 6) / 2;
        colorCardX = left;
        cardY = panelY + 89;
        colorCardWidth = Math.min(inner - 58, Math.max(inner * 61 / 100, inner - 124));
        cardHeight = footer - cardY - 12;
        previewX = left + colorCardWidth + 6;
        previewWidth = inner - colorCardWidth - 6;
        pickerX = left + 8;
        pickerY = cardY + 22;
        pickerSize = Math.max(2, Math.min(76, Math.min(cardHeight - 27, colorCardWidth - 112)));
        hueX = pickerX + pickerSize + 6;
        controlsX = hueX + HUE_W + 8;
        int controlsWidth = left + colorCardWidth - 8 - controlsX;
        int controlsY = Math.min(pickerY, footer - 88);
        draggingSV = false;
        draggingHue = false;

        hexField = input(controlsX + 17, controlsY + 10, controlsWidth - 17, "screen.waypointmod.hex",
                String.format("#%06X", selectedColor));
        hexField.setMaxLength(7);
        hexField.setResponder(this::readHex);
        int swatchWidth = (controlsWidth - 3 * 3) / 4;
        for (int i = 0; i < PRESETS.length; i++) {
            int color = PRESETS[i];
            var swatch = new WaypointButton(controlsX + (i % 4) * (swatchWidth + 3),
                    controlsY + 39 + (i / 4) * 13, swatchWidth, 11,
                    Component.empty(), "", b -> selectColor(color));
            swatch.swatch = color;
            swatch.describe(Component.literal(String.format("#%06X", color)));
            presetButtons[i] = addRenderableWidget(swatch);
        }
        int actionY = controlsY + 64;
        int actionWidth = (controlsWidth - 3) / 2;
        var randomButton = addRenderableWidget(new WaypointButton(controlsX, actionY, actionWidth, 14,
                "screen.waypointmod.color.random", b -> selectColor(new Random().nextInt(0x1000000))));
        var resetButton = addRenderableWidget(new WaypointButton(controlsX + actionWidth + 3, actionY,
                controlsWidth - actionWidth - 3, 14, "screen.waypointmod.color.reset", b -> selectColor(draft.color)));
        randomButton.describe(randomButton.getMessage());
        resetButton.describe(resetButton.getMessage());

        addRenderableWidget(new WaypointButton(left, footer, half, 17,
                "screen.waypointmod.cancel", b -> onClose()));
        saveButton = addRenderableWidget(new WaypointButton(left + half + 6, footer, inner - half - 6, 17,
                "screen.waypointmod.save", b -> save()));
        saveButton.primary = true;
        xField.setResponder(value -> validateCoordinates());
        yField.setResponder(value -> validateCoordinates());
        zField.setResponder(value -> validateCoordinates());
        updateMode();
        updateSwatches();
        setInitialFocus(name);
    }

    private EditBox input(int x, int y, int width, String label, String value) {
        EditBox field = new EditBox(font, x + 5, y + 4, width - 10, 13, Component.translatable(label));
        field.setBordered(false);
        field.setTextColor(WaypointUi.TEXT);
        field.setValue(value);
        return addRenderableWidget(field);
    }

    @Override public void tick() { updateMode(); }

    private boolean maySave() {
        return !globalMode || (serverPoint == null ? GLOBAL.canCreate() : GLOBAL.canChange(serverPoint, org.lmnx.gwp.Wire.EDIT));
    }

    private void updateMode() {
        if (modeButton == null || saveButton == null) return;
        if (serverPoint != null && !java.util.Objects.equals(serverEpoch, GLOBAL.epoch())) serverError = "conflict";
        boolean visible = serverPoint == null ? GLOBAL.canCreate() || originalNameOrNull == null && globalMode
                : "conflict".equals(serverError)
                && GLOBAL.canChange(serverPoint, org.lmnx.gwp.Wire.EDIT);
        String label = serverPoint != null ? "gwp.use_revision" : originalNameOrNull != null ? "gwp.make_global"
                : globalMode ? "gwp.mode.global" : "gwp.mode.local";
        Component message = Component.translatable(label);
        if (!message.equals(modeButton.getMessage())) modeButton.describe(message);
        modeButton.visible = visible;
        modeButton.active = visible && !saving;
        validateCoordinates();
    }

    private void validateCoordinates() {
        saveButton.active = !saving && maySave() && !"conflict".equals(serverError) && parseInt(xField.getValue()) != null && parseInt(yField.getValue()) != null
                && parseInt(zField.getValue()) != null && isValidHex(hexField.getValue());
    }

    private void useCurrentPosition() {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        var pos = player.blockPosition();
        xField.setValue(Integer.toString(pos.getX()));
        yField.setValue(Integer.toString(pos.getY()));
        zField.setValue(Integer.toString(pos.getZ()));
    }

    private static boolean isValidHex(String value) {
        return value.matches("#?[0-9a-fA-F]{6}");
    }

    private void readHex(String value) {
        if (syncingHex) return;
        if (isValidHex(value)) {
            applyRgb(Integer.parseInt(value.startsWith("#") ? value.substring(1) : value, 16));
            updateSwatches();
        }
        validateCoordinates();
    }

    private void selectColor(int rgb) {
        applyRgb(rgb);
        if (hexField != null) syncColorControls();
    }

    private void applyRgb(int rgb) {
        selectedColor = rgb & 0xFFFFFF;
        float[] hsv = rgbToHsv(selectedColor);
        hue = hsv[0];
        sat = hsv[1];
        val = hsv[2];
    }

    private void syncColorControls() {
        syncingHex = true;
        hexField.setValue(String.format("#%06X", selectedColor));
        syncingHex = false;
        updateSwatches();
        validateCoordinates();
    }

    private void updateSwatches() {
        for (var swatch : presetButtons) {
            swatch.selected = swatch.swatch == selectedColor;
        }
    }

    private void save() {
        Minecraft mc = Minecraft.getInstance();

        Integer x = parseInt(xField.getValue());
        Integer y = parseInt(yField.getValue());
        Integer z = parseInt(zField.getValue());
        if (x == null || y == null || z == null) return;

        String newName = name.getValue().trim();
        if (newName.isEmpty()) newName = (originalNameOrNull != null ? originalNameOrNull : Component.translatable("screen.waypointmod.new").getString());

        if (globalMode) {
            if (saving || !maySave() || "conflict".equals(serverError)) return;
            var previous = serverPoint == null ? null : serverPoint.data();
            var value = new org.lmnx.gwp.Wire.Draft(newName, previous == null ? GLOBAL.currentWorld() : previous.world(),
                    x, y, z, selectedColor, previous == null ? "default" : previous.icon(),
                    previous == null ? "" : previous.description(),
                    previous == null ? org.lmnx.gwp.Wire.Visibility.PUBLIC : previous.visibility(),
                    previous == null || previous.enabled());
            saving = true;
            serverError = null;
            updateMode();
            GLOBAL.mutate(serverPoint == null ? org.lmnx.gwp.Wire.Type.CREATE : org.lmnx.gwp.Wire.Type.UPDATE,
                    serverPoint, value, error -> {
                        saving = false;
                        serverError = error;
                        if (error == null && mc.gui.screen() == this) onClose();
                        else updateMode();
                    });
            return;
        }

        if (originalNameOrNull != null && !originalNameOrNull.equalsIgnoreCase(newName)) {
            WaypointStorage.remove(mc, originalNameOrNull);
        }

        WaypointStorage.set(mc, newName, x, y, z, selectedColor);

        WaypointStorage.setHidden(mc, newName, draft.hidden);
        WaypointStorage.setFavorite(mc, newName, draft.favorite);
        if (draft.priority) WaypointStorage.setPriority(mc, newName, true);

        onClose();
    }

    private Integer parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) this.minecraft.gui.setScreen(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, WaypointUi.SCRIM);
        WaypointUi.frame(g, panelX, panelY, panelWidth, panelHeight, WaypointUi.PANEL, WaypointUi.BORDER);
        int titleWidth = panelWidth - 24 - (modeButton.visible ? modeButton.getWidth() + 6 : 0);
        g.text(font, WaypointUi.fit(font, title.getString(), titleWidth),
                panelX + 12, panelY + 8, WaypointUi.TEXT, false);
        g.fill(panelX + 12, panelY + 21, panelX + panelWidth - 12, panelY + 22, WaypointUi.DIVIDER);

        drawField(g, name, Component.translatable("screen.waypointmod.name"));
        g.text(font, Component.translatable("screen.waypointmod.coordinates"), panelX + 12, panelY + 54,
                WaypointUi.MUTED, false);
        drawAxis(g, xField, "X");
        drawAxis(g, yField, "Y");
        drawAxis(g, zField, "Z");

        g.fill(colorCardX, cardY, colorCardX + colorCardWidth, cardY + 1, WaypointUi.DIVIDER);
        g.text(font, Component.translatable("screen.waypointmod.color_panel"),
                colorCardX + 8, cardY + 8, WaypointUi.TEXT, false);
        drawSVSquare(g, pickerX, pickerY);
        drawHueBar(g, hueX, pickerY, pickerSize);
        drawSVMarker(g, pickerX, pickerY);
        drawHueMarker(g, hueX, pickerY, pickerSize);
        WaypointUi.frame(g, controlsX, hexField.getY() - 4, 14, 17, 0xFF000000 | selectedColor, WaypointUi.FOCUS);
        drawField(g, hexField, Component.translatable("screen.waypointmod.hex"));
        g.text(font, Component.translatable("screen.waypointmod.presets"),
                controlsX, hexField.getY() + 15, WaypointUi.MUTED, false);
        drawPreview(g);
        if (!saveButton.active || serverError != null) {
            String key = isValidHex(hexField.getValue())
                    ? "screen.waypointmod.invalid_coordinates" : "screen.waypointmod.invalid_hex";
            String error = saving ? Component.translatable("gwp.saving").getString()
                    : !maySave() ? GlobalWaypointsClient.message("denied").getString()
                    : serverError != null ? GlobalWaypointsClient.message(serverError).getString()
                    : Component.translatable(key).getString();
            g.text(font, WaypointUi.fit(font, error, panelWidth - 24), panelX + 12, saveButton.getY() - 10,
                    WaypointUi.DANGER, false);
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    private void drawAxis(GuiGraphicsExtractor graphics, EditBox field, String axis) {
        int x = field.getX() - 20;
        int y = field.getY() - 4;
        WaypointUi.field(graphics, x, y, field.getWidth() + 25, 17, field.isFocused());
        graphics.fill(x + 2, y + 2, x + 15, y + 15, WaypointUi.CARD);
        graphics.centeredText(font, axis, x + 8, y + 5, WaypointUi.TEXT);
    }

    private void drawPreview(GuiGraphicsExtractor graphics) {
        graphics.fill(previewX, cardY, previewX + previewWidth, cardY + 1, WaypointUi.DIVIDER);
        graphics.text(font, WaypointUi.fit(font, Component.translatable("screen.waypointmod.preview").getString(), previewWidth - 10),
                previewX + 8, cardY + 8, WaypointUi.TEXT, false);
        int x = previewX + 6;
        int y = cardY + 21;
        int w = previewWidth - 12;
        int h = cardHeight - 27;
        graphics.enableScissor(x, y, x + w, y + h);
        graphics.blit(RenderPipelines.GUI_TEXTURED, PREVIEW_BACKGROUND, x, y, 0f, 104f,
                w, h, 256, 150, 256, 256);
        graphics.fill(x, y, x + w, y + h, 0x45090909);

        int center = x + w / 2;
        int flagY = y + h / 2 - 4;
        int cloth = 0xFF000000 | selectedColor;
        String label = name.getValue().isBlank() ? title.getString() : name.getValue();
        String visible = font.plainSubstrByWidth(label, w - 20);
        int tag = font.width(visible) + 10;
        WaypointUi.frame(graphics, center - tag / 2, flagY - 20, tag, 15, WaypointUi.PANEL, WaypointUi.BORDER);
        graphics.centeredText(font, visible, center, flagY - 16, WaypointUi.TEXT);
        graphics.fill(center - 12, flagY, center + 12, flagY + 3, 0xFFBE9251);
        graphics.fill(center - 9, flagY + 3, center + 9, flagY + 23, cloth);
        for (int dx = -9; dx < 9; dx++) {
            int bottom = flagY + 24 + Math.abs(dx) / 3;
            graphics.fill(center + dx, flagY + 23, center + dx + 1, bottom, cloth);
            graphics.fill(center + dx, bottom - 1, center + dx + 1, bottom, 0xFFE7BE77);
        }
        graphics.fill(center - 9, flagY + 3, center - 8, flagY + 25, 0xFFE7BE77);
        graphics.fill(center + 8, flagY + 3, center + 9, flagY + 25, 0xFFE7BE77);
        WaypointUi.diamond(graphics, center, flagY + 13, 5, 0xFFFFE7C3);
        WaypointUi.diamond(graphics, center, flagY + 13, 3, cloth);
        WaypointUi.diamond(graphics, center, flagY + 13, 1, 0xFFFFE7C3);
        graphics.disableScissor();
    }

    private void drawField(GuiGraphicsExtractor graphics, EditBox field, Component label) {
        int x = field.getX() - 5;
        int y = field.getY() - 4;
        int right = field.getX() + field.getWidth() + 5;
        graphics.text(font, label, x, y - 10, WaypointUi.MUTED, false);
        WaypointUi.field(graphics, x, y, right - x, 17, field.isFocused());
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();

        if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            if (inside(mouseX, mouseY, pickerX, pickerY, pickerSize, pickerSize)) {
                draggingSV = true;
                updateSV(mouseX, mouseY);
                return true;
            }
            if (inside(mouseX, mouseY, hueX, pickerY, HUE_W, pickerSize)) {
                draggingHue = true;
                updateHue(mouseX, mouseY);
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();

        if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            if (draggingSV) {
                updateSV(mouseX, mouseY);
                return true;
            }
            if (draggingHue) {
                updateHue(mouseX, mouseY);
                return true;
            }
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && (draggingSV || draggingHue)) {
            if (draggingSV) {
                updateSV(event.x(), event.y());
            } else {
                updateHue(event.x(), event.y());
            }
            draggingSV = false;
            draggingHue = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    // ----------- picker drawing -----------

    private void drawSVSquare(GuiGraphicsExtractor g, int x, int y) {
        for (int yy = 0; yy < pickerSize; yy += DRAW_STEP) {
            float v = 1f - (yy / (float) (pickerSize - 1));
            for (int xx = 0; xx < pickerSize; xx += DRAW_STEP) {
                float s = (xx / (float) (pickerSize - 1));
                int rgb = hsvToRgb(hue, s, v);
                g.fill(x + xx, y + yy,
                        x + Math.min(xx + DRAW_STEP, pickerSize),
                        y + Math.min(yy + DRAW_STEP, pickerSize),
                        0xFF000000 | rgb);
            }
        }

        // border
        g.fill(x - 1, y - 1, x + pickerSize + 1, y, 0xFF000000);
        g.fill(x - 1, y + pickerSize, x + pickerSize + 1, y + pickerSize + 1, 0xFF000000);
        g.fill(x - 1, y - 1, x, y + pickerSize + 1, 0xFF000000);
        g.fill(x + pickerSize, y - 1, x + pickerSize + 1, y + pickerSize + 1, 0xFF000000);
    }

    private void drawHueBar(GuiGraphicsExtractor g, int x, int y, int svH) {
        for (int yy = 0; yy < svH; yy += DRAW_STEP) {
            float h = 1f - (yy / (float) (svH - 1));
            int rgb = hsvToRgb(h, 1f, 1f);
            g.fill(x, y + yy, x + HUE_W, y + Math.min(yy + DRAW_STEP, svH), 0xFF000000 | rgb);
        }

        // border
        g.fill(x - 1, y - 1, x + HUE_W + 1, y, 0xFF000000);
        g.fill(x - 1, y + svH, x + HUE_W + 1, y + svH + 1, 0xFF000000);
        g.fill(x - 1, y - 1, x, y + svH + 1, 0xFF000000);
        g.fill(x + HUE_W, y - 1, x + HUE_W + 1, y + svH + 1, 0xFF000000);
    }

    private void drawSVMarker(GuiGraphicsExtractor g, int svX, int svY) {
        int mx = svX + Math.round(sat * (pickerSize - 1));
        int my = svY + Math.round((1f - val) * (pickerSize - 1));

        int c = 0xFFFFFFFF;
        g.fill(mx - 4, my, mx + 5, my + 1, c);
        g.fill(mx, my - 4, mx + 1, my + 5, c);

        int o = 0xFF000000;
        g.fill(mx - 4, my - 1, mx + 5, my, o);
        g.fill(mx - 4, my + 1, mx + 5, my + 2, o);
        g.fill(mx - 1, my - 4, mx, my + 5, o);
        g.fill(mx + 1, my - 4, mx + 2, my + 5, o);
    }

    private void drawHueMarker(GuiGraphicsExtractor g, int hueX, int hueY, int svH) {
        int my = hueY + Math.round((1f - hue) * (svH - 1));
        int c = 0xFFFFFFFF;

        g.fill(hueX - 2, my - 1, hueX + HUE_W + 2, my, c);
        g.fill(hueX - 2, my, hueX + HUE_W + 2, my + 1, c);
        g.fill(hueX - 2, my + 1, hueX + HUE_W + 2, my + 2, c);

        int o = 0xFF000000;
        g.fill(hueX - 2, my - 2, hueX + HUE_W + 2, my - 1, o);
        g.fill(hueX - 2, my + 2, hueX + HUE_W + 2, my + 3, o);
    }

    // ----------- picker updates (use current rect) -----------

    private void updateSV(double mouseX, double mouseY) {
        float sx = (float) (mouseX - pickerX);
        float sy = (float) (mouseY - pickerY);

        sat = Mth.clamp(sx / (pickerSize - 1f), 0f, 1f);
        val = Mth.clamp(1f - (sy / (pickerSize - 1f)), 0f, 1f);

        selectedColor = hsvToRgb(hue, sat, val);
        syncColorControls();
    }

    private void updateHue(double mouseX, double mouseY) {
        float sy = (float) (mouseY - pickerY);
        hue = Mth.clamp(1f - (sy / (pickerSize - 1f)), 0f, 1f);

        selectedColor = hsvToRgb(hue, sat, val);
        syncColorControls();
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    // ----------- color conversions -----------

    private static int hsvToRgb(float h, float s, float v) {
        h = h - (float) Math.floor(h);
        s = Mth.clamp(s, 0f, 1f);
        v = Mth.clamp(v, 0f, 1f);

        float r, g, b;

        if (s <= 0.00001f) {
            r = g = b = v;
        } else {
            float hh = h * 6f;
            int i = (int) Math.floor(hh);
            float f = hh - i;
            float p = v * (1f - s);
            float q = v * (1f - s * f);
            float t = v * (1f - s * (1f - f));

            switch (i % 6) {
                case 0 -> { r = v; g = t; b = p; }
                case 1 -> { r = q; g = v; b = p; }
                case 2 -> { r = p; g = v; b = t; }
                case 3 -> { r = p; g = q; b = v; }
                case 4 -> { r = t; g = p; b = v; }
                default -> { r = v; g = p; b = q; }
            }
        }

        int ri = Mth.clamp((int) (r * 255f + 0.5f), 0, 255);
        int gi = Mth.clamp((int) (g * 255f + 0.5f), 0, 255);
        int bi = Mth.clamp((int) (b * 255f + 0.5f), 0, 255);
        return (ri << 16) | (gi << 8) | bi;
    }

    private static float[] rgbToHsv(int rgb) {
        float r = ((rgb >> 16) & 255) / 255f;
        float g = ((rgb >> 8) & 255) / 255f;
        float b = (rgb & 255) / 255f;

        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float d = max - min;

        float h;
        if (d <= 0.00001f) {
            h = 0f;
        } else if (max == r) {
            h = ((g - b) / d) % 6f;
        } else if (max == g) {
            h = ((b - r) / d) + 2f;
        } else {
            h = ((r - g) / d) + 4f;
        }
        h /= 6f;
        if (h < 0f) h += 1f;

        float s = (max <= 0.00001f) ? 0f : (d / max);
        float v = max;

        return new float[]{h, s, v};
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
