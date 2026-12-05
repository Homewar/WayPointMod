package com.example.waypoint;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

final class WaypointButton extends Button {
    boolean selected;
    boolean cardSurface;
    int swatch = -1;
    private final String glyph;

    WaypointButton(int x, int y, int width, int height, Component label, String glyph, OnPress onPress) {
        super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
        this.glyph = glyph;
    }

    WaypointButton(int x, int y, int width, int height, String labelKey, OnPress onPress) {
        this(x, y, width, height, Component.translatable(labelKey), null, onPress);
    }

    void describe(Component label) {
        setMessage(label);
        setTooltip(Tooltip.create(label));
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean highlight = active && (isHovered() || isFocused());
        if (cardSurface) {
            if (highlight) WaypointUi.frame(graphics, x, y, w, h, 0x13FFFFFF, WaypointUi.FOCUS);
            return;
        }
        int stroke = !active ? 0xFF484848
                : highlight || selected ? WaypointUi.FOCUS : WaypointUi.BORDER;
        int fill = swatch >= 0 ? 0xFF000000 | swatch
                : selected ? WaypointUi.SELECTED : highlight ? 0xFF353535 : WaypointUi.CARD;
        WaypointUi.frame(graphics, x, y, w, h, fill, stroke);
        if (active && selected && swatch < 0) {
            graphics.fill(x + 4, y + h - 2, x + w - 4, y + h - 1, WaypointUi.FOCUS);
        }
        if (swatch >= 0) return;
        var font = Minecraft.getInstance().font;
        String text = glyph == null ? getMessage().getString() : glyph;
        String visible = font.plainSubstrByWidth(text, w - 8);
        if (!visible.equals(text)) visible = font.plainSubstrByWidth(text, w - 14) + "…";
        graphics.centeredText(font, visible, x + w / 2, y + (h - 8) / 2, active ? WaypointUi.TEXT : WaypointUi.MUTED);
    }
}
