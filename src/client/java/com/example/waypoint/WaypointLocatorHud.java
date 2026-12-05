package com.example.waypoint;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WaypointLocatorHud {
    private static final int WIDTH = 182;
    private static final int SCALE_Y = 15;
    private static final int MARKER_Y = 22;
    private static final float HALF_VIEW = 90.0f;
    private static final Map<String, Float> POSITIONS = new HashMap<>();
    private static long lastFrame;
    private static String focusedKey;

    private WaypointLocatorHud() {}

    public static void init() {
        HudElementRegistry.attachElementAfter(VanillaHudElements.INFO_BAR,
                Identifier.fromNamespaceAndPath(WaypointMod.MOD_ID, "waypoint_locator_hud"),
                WaypointLocatorHud::render);
    }

    private record Marker(WaypointStorage.Waypoint waypoint, String key, float x,
                          double distance, float angle, int height) {}

    private static final class Group {
        final Marker lead;
        final List<Marker> members = new ArrayList<>();

        Group(Marker lead) {
            this.lead = lead;
            members.add(lead);
        }
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (!WaypointStorage.isEnabled() || !WaypointStorage.isHudEnabled()
                || !WaypointStorage.isLocatorHudEnabled() || mc.player == null || mc.level == null
                || mc.gui.hud.isHidden()) {
            POSITIONS.clear();
            focusedKey = null;
            lastFrame = 0;
            return;
        }
        int width = Math.min(WIDTH, mc.getWindow().getGuiScaledWidth() - 24);
        if (width < 40) return;
        int center = mc.getWindow().getGuiScaledWidth() / 2;
        int left = center - width / 2;
        float yaw = mc.player.getYRot();
        drawScale(graphics, mc, left, center, width, yaw);
        if (!WaypointStorage.isLocatorShowMarkers()) {
            POSITIONS.clear();
            focusedKey = null;
            return;
        }

        long now = System.nanoTime();
        float smoothing = lastFrame == 0 ? 1.0f
                : (float) (1.0 - Math.exp(-18.0 * Math.min(0.25, (now - lastFrame) / 1.0e9)));
        lastFrame = now;
        String worldKey = WaypointStorage.currentWorldId(mc) + "|" + WaypointStorage.currentDimId(mc);
        List<Marker> markers = new ArrayList<>();
        Set<String> active = new HashSet<>();
        for (var waypoint : WaypointStorage.listForLocator(mc)) {
            double dx = waypoint.x + 0.5 - mc.player.getX();
            double dy = waypoint.y - mc.player.getY();
            double dz = waypoint.z + 0.5 - mc.player.getZ();
            float targetYaw = dx == 0 && dz == 0 ? yaw
                    : (float) Math.toDegrees(Math.atan2(dz, dx)) - 90;
            float angle = Mth.wrapDegrees(targetYaw - yaw);
            float targetX = center + Mth.clamp(angle / HALF_VIEW, -1, 1) * (width / 2f - 3);
            String key = worldKey + "|" + waypoint.name + "|" + waypoint.x + "," + waypoint.y + "," + waypoint.z;
            float previous = POSITIONS.getOrDefault(key, targetX);
            // Crossing directly behind the player must not sweep a marker across the center.
            float x = Math.abs(targetX - previous) > width * 0.65f ? targetX
                    : Mth.lerp(smoothing, previous, targetX);
            POSITIONS.put(key, x);
            active.add(key);
            markers.add(new Marker(waypoint, key, x, Math.sqrt(dx * dx + dy * dy + dz * dz),
                    angle, (int) Math.round(dy)));
        }
        POSITIONS.keySet().retainAll(active);
        markers.sort(Comparator.<Marker, Boolean>comparing(m -> !m.waypoint.favorite)
                .thenComparingDouble(Marker::distance));
        List<Group> groups = new ArrayList<>();
        for (Marker marker : markers) {
            Group match = null;
            for (Group group : groups) {
                if (Math.abs(group.lead.x - marker.x) < 7) {
                    match = group;
                    break;
                }
            }
            if (match == null) groups.add(new Group(marker));
            else match.members.add(marker);
        }
        Group focus = null;
        float best = 7;
        for (Group group : groups) {
            Marker marker = group.lead;
            float offset = Math.abs(marker.x - center);
            boolean locked = group.members.stream().anyMatch(m -> m.key.equals(focusedKey));
            if (Math.abs(marker.angle) < HALF_VIEW && offset <= (locked ? 9 : 5)
                    && (focus == null || offset < best)) {
                focus = group;
                best = offset;
            }
        }
        focusedKey = focus == null ? null : focus.lead.key;
        for (Group group : groups) {
            Marker marker = group.lead;
            int x = Math.round(marker.x);
            boolean edge = Math.abs(marker.angle) >= HALF_VIEW;
            int color = color(marker.waypoint.color, edge ? 120 : group == focus ? 255 : 205);
            if (edge) {
                // Small edge chevrons retain direction for destinations behind the player.
                int sign = marker.angle < 0 ? -1 : 1;
                graphics.fill(x, MARKER_Y, x + 1, MARKER_Y + 1, color);
                graphics.fill(x - sign, MARKER_Y - 1, x - sign + 1, MARKER_Y, color);
                graphics.fill(x - sign, MARKER_Y + 1, x - sign + 1, MARKER_Y + 2, color);
            } else {
                diamond(graphics, x + 1, MARKER_Y + 1, 3, 0x70000000);
                diamond(graphics, x, MARKER_Y, 2, color);
                if (group == focus) graphics.fill(x, MARKER_Y, x + 1, MARKER_Y + 1, 0xFFF0EDE5);
                // Height only matters when the destination is on another level.
                if (group == focus && Math.abs(marker.height) >= 4) {
                    int y = MARKER_Y + (marker.height > 0 ? -4 : 4);
                    graphics.fill(x, y, x + 1, y + 1, 0xBBD8D5CC);
                }
                if (group.members.size() > 1) graphics.fill(x + 4, MARKER_Y, x + 5, MARKER_Y + 1, color);
            }
        }
        if (focus != null) drawLabel(graphics, mc, focus, center, width);
    }

    private static void drawScale(GuiGraphicsExtractor g, Minecraft mc, int left, int center, int width, float yaw) {
        boolean flat = WaypointStorage.isLocatorUseFlatBar();
        boolean ticks = WaypointStorage.isLocatorShowTicks() && !flat;
        boolean directions = WaypointStorage.isLocatorShowDirections();
        boolean markers = WaypointStorage.isLocatorShowMarkers();
        if (!flat && !ticks && !directions && !markers) return;

        int right = left + width;
        int bottom = markers ? MARKER_Y + 5 : SCALE_Y + 3;
        for (int x = left; x < right; x++) {
            float fade = Math.min(1, Math.min(x - left, right - 1 - x) / 14f);
            g.fill(x, 1, x + 1, bottom, (int) (fade * 154) << 24);
            if (flat || ticks) {
                g.fill(x, SCALE_Y, x + 1, SCALE_Y + 1, ((int) (fade * 108) << 24) | 0xDEDEDE);
            }
        }

        for (int degrees = -180; degrees < 180; degrees += 15) {
            float angle = Mth.wrapDegrees(degrees - yaw);
            if (Math.abs(angle) >= HALF_VIEW) continue;
            int x = Math.round(center + angle / HALF_VIEW * (width / 2f - 3));
            float fade = Math.min(1, (HALF_VIEW - Math.abs(angle)) / 20);
            boolean cardinal = degrees % 90 == 0;
            boolean major = degrees % 30 == 0;
            if (ticks) {
                int height = cardinal || major ? 5 : 3;
                int alpha = (int) (fade * (cardinal ? 255 : major ? 220 : 160));
                g.fill(x, SCALE_Y - height, x + (cardinal ? 2 : 1), SCALE_Y,
                        (alpha << 24) | 0xEEEEEE);
            }
            if (directions && cardinal) {
                String label = switch (degrees) {
                    case -180 -> "N";
                    case -90 -> "E";
                    case 0 -> "S";
                    default -> "W";
                };
                g.text(mc.font, label, x - mc.font.width(label) / 2, 1,
                        ((int) (fade * 233) << 24) | 0xFFFFFF, true);
            }
        }
        if (flat || ticks) {
            g.fill(center - 1, SCALE_Y + 1, center + 2, SCALE_Y + 3, 0xFFE4E4E4);
        }
    }

    private static void drawLabel(GuiGraphicsExtractor g, Minecraft mc, Group group, int center, int width) {
        boolean expanded = mc.options.keyShift.isDown();
        Marker lead = group.lead;
        if (!expanded && !lead.waypoint.hidden && lead.distance < WaypointRenderPipeline.MARKER_RANGE) {
            String distance = Component.translatable("hud.waypointmod.distance_brackets",
                    Math.round(lead.distance)).getString().strip();
            int x = center + 13;
            if (mc.font.width(distance) < width / 2 - 16) {
                g.text(mc.font, distance, x, MARKER_Y - 4, 0xFFE8E8E8, true);
                return;
            }
        }
        int count = expanded ? Math.min(4, group.members.size()) : 1;
        for (int i = 0; i < count; i++) {
            Marker marker = group.members.get(i);
            String name = marker.waypoint.name;
            if (name == null || name.isBlank()) name = Component.translatable("screen.waypointmod.unnamed").getString();
            String suffix = Component.translatable("hud.waypointmod.distance_brackets",
                    Math.round(marker.distance)).getString();
            if (i == count - 1 && group.members.size() > count) suffix += " +" + (group.members.size() - count);
            int available = Math.max(8, width - mc.font.width(suffix));
            if (mc.font.width(name) > available) name = mc.font.plainSubstrByWidth(name,
                    Math.max(0, available - mc.font.width("…"))) + "…";
            String text = name + suffix;
            g.text(mc.font, text, center - mc.font.width(text) / 2, MARKER_Y + 11 + i * 11,
                    0xEEE8E8E8, true);
        }
    }

    private static int color(int rgb, int alpha) {
        int r = (int) (((rgb >> 16) & 255) * 0.8f + 40);
        int g = (int) (((rgb >> 8) & 255) * 0.8f + 40);
        int b = (int) ((rgb & 255) * 0.8f + 40);
        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    private static void diamond(GuiGraphicsExtractor g, int x, int y, int radius, int color) {
        for (int row = -radius; row <= radius; row++) {
            int half = radius - Math.abs(row);
            g.fill(x - half, y + row, x + half + 1, y + row + 1, color);
        }
    }
}
