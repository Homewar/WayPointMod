package com.example.waypoint;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.client.input.MouseButtonEvent;

final class WaypointButton extends Button {
    boolean selected;
    boolean primary;
    boolean destructive;
    boolean cardSurface;
    int swatch = -1;
    private int clipTop = Integer.MIN_VALUE;
    private int clipBottom = Integer.MAX_VALUE;
    private String glyph;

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

    void setGlyph(String glyph) {
        this.glyph = glyph;
    }

    void clipVertically(int top, int bottom) {
        clipTop = top;
        clipBottom = bottom;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return event.y() >= clipTop && event.y() < clipBottom && super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean isMouseOver(double x, double y) {
        return y >= clipTop && y < clipBottom && super.isMouseOver(x, y);
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean focused = active && isFocused();
        boolean hovered = active && isHovered();
        if (cardSurface) {
            if (hovered) graphics.fill(x, y, x + w, y + h, WaypointUi.CARD);
            if (focused) graphics.outline(x, y, w, h, WaypointUi.FOCUS);
            return;
        }
        int ink = !active ? WaypointUi.DISABLED
                : destructive ? WaypointUi.DANGER : selected ? WaypointUi.ACCENT : WaypointUi.TEXT;
        int stroke = !active ? WaypointUi.DIVIDER : focused ? WaypointUi.FOCUS
                : destructive ? WaypointUi.DANGER : primary || selected ? WaypointUi.ACCENT : WaypointUi.BORDER;
        int fill = swatch >= 0 ? 0xFF000000 | swatch
                : hovered ? WaypointUi.HOVER : primary && active || selected ? WaypointUi.SELECTED : WaypointUi.CARD;
        WaypointUi.frame(graphics, x, y, w, h, fill, stroke);
        if (active && selected) {
            graphics.fill(x + 2, y + h - 3, x + w - 2, y + h - 1, WaypointUi.ACCENT);
        }
        if (focused) {
            graphics.outline(x + 1, y + 1, w - 2, h - 2, WaypointUi.FOCUS);
        }
        if (swatch >= 0) return;
        var font = Minecraft.getInstance().font;
        String text = glyph == null ? getMessage().getString() : glyph;
        String visible = WaypointUi.fit(font, text, w - 6);
        graphics.centeredText(font, visible, x + w / 2, y + (h - 8) / 2, ink);
    }
}
