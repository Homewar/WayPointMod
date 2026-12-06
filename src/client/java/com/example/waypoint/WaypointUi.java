package com.example.waypoint;

import net.minecraft.client.gui.GuiGraphicsExtractor;

final class WaypointUi {
    static final int SCRIM = 0xA0000000;
    static final int TEXT = 0xFFF2F0E7;
    static final int MUTED = 0xFFC1C6BA;
    static final int DISABLED = 0xFF91988E;
    static final int PANEL = 0xFF191E1B;
    static final int CARD = 0xFF292F2B;
    static final int BORDER = 0xFF747E73;
    static final int DIVIDER = 0xFF39423C;
    static final int FOCUS = 0xFFF2F0E7;
    static final int ACCENT = 0xFFF1CB7C;
    static final int SELECTED = 0xFF51432A;
    static final int HOVER = 0xFF383F39;
    static final int DANGER = 0xFFFFA59A;

    private WaypointUi() {}

    static void frame(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int fill, int stroke) {
        graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, fill);
        graphics.outline(x, y, width, height, stroke);
    }

    static String fit(net.minecraft.client.gui.Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        int remaining = width - font.width("…");
        return remaining < 0 ? "" : font.plainSubstrByWidth(text, remaining) + "…";
    }

    static void field(GuiGraphicsExtractor graphics, int x, int y, int width, int height, boolean focused) {
        frame(graphics, x, y, width, height, PANEL, focused ? FOCUS : BORDER);
    }
    static void diamond(GuiGraphicsExtractor graphics, int x, int y, int radius, int color) {
        for (int dy = -radius; dy <= radius; dy++) {
            int half = radius - Math.abs(dy);
            graphics.fill(x - half, y + dy, x + half + 1, y + dy + 1, color);
        }
    }

}
