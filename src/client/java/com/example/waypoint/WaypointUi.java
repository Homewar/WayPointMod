package com.example.waypoint;

import net.minecraft.client.gui.GuiGraphicsExtractor;

final class WaypointUi {
    static final int SCRIM = 0x8A000000;
    static final int TEXT = 0xFFF3F3F3;
    static final int MUTED = 0xFFB8B8B8;
    static final int PANEL = 0xE0191919;
    static final int CARD = 0xDD242424;
    static final int BORDER = 0xFF606060;
    static final int FOCUS = 0xFFE0E0E0;
    static final int SELECTED = 0xFF414141;

    private WaypointUi() {}

    static void frame(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int fill, int stroke) {
        int right = x + width;
        int bottom = y + height;
        graphics.fill(x + 1, y + 2, right - 1, bottom - 2, fill);
        graphics.fill(x + 2, y + 1, right - 2, y + 2, fill);
        graphics.fill(x + 2, bottom - 2, right - 2, bottom - 1, fill);
        graphics.fill(x + 2, y, right - 2, y + 1, stroke);
        graphics.fill(x + 2, bottom - 1, right - 2, bottom, stroke);
        graphics.fill(x, y + 2, x + 1, bottom - 2, stroke);
        graphics.fill(right - 1, y + 2, right, bottom - 2, stroke);
        graphics.fill(x + 1, y + 1, x + 2, y + 2, stroke);
        graphics.fill(right - 2, y + 1, right - 1, y + 2, stroke);
        graphics.fill(x + 1, bottom - 2, x + 2, bottom - 1, stroke);
        graphics.fill(right - 2, bottom - 2, right - 1, bottom - 1, stroke);
    }

    static void field(GuiGraphicsExtractor graphics, int x, int y, int width, int height, boolean focused) {
        frame(graphics, x, y, width, height, 0xE0151515, focused ? FOCUS : BORDER);
    }
    static void diamond(GuiGraphicsExtractor graphics, int x, int y, int radius, int color) {
        for (int dy = -radius; dy <= radius; dy++) {
            int half = radius - Math.abs(dy);
            graphics.fill(x - half, y + dy, x + half + 1, y + dy + 1, color);
        }
    }

}
