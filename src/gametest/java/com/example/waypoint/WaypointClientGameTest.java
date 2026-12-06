package com.example.waypoint;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;

public final class WaypointClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> hasWaypoint(client, "FirstJoin") && hasWaypoint(client, "WorldSpawn"));
            world.getServer().runCommand("advancement grant @a only minecraft:story/follow_ender_eye");
            context.waitFor(client -> hasWaypoint(client, "Stronghold"));
            context.runOnClient(client -> client.getConnection().sendCommand("wp set CommandTest 2 -60 3"));
            context.waitFor(client -> hasWaypoint(client, "CommandTest"));

            context.runOnClient(client -> {
                var pos = client.player.blockPosition();
                WaypointStorage.set(client, "PortTest", pos.getX(), pos.getY(), pos.getZ() + 2, 0x517EF3);
                WaypointStorage.setFavorite(client, "PortTest", true);
                var legacyWaypoint = WaypointStorage.listForCurrentAll(client).stream()
                        .filter(waypoint -> waypoint.name.equals("PortTest"))
                        .findFirst().orElseThrow();
                String worldKey = WaypointStorage.currentWorldId(client);
                legacyWaypoint.world = worldKey.substring(0, worldKey.lastIndexOf("#seed="));
                WaypointStorage.save();
                WaypointStorage.load();
                boolean persisted = WaypointStorage.listForCurrentAll(client).stream().anyMatch(waypoint ->
                        waypoint.name.equals("PortTest") && waypoint.favorite && waypoint.color == 0x517EF3
                                && waypoint.x == pos.getX() && waypoint.y == pos.getY() && waypoint.z == pos.getZ() + 2);
                if (!persisted) {
                    throw new AssertionError("Waypoint coordinates, color or favorite flag were lost after reload");
                }
            });
            world.getServer().runCommand("setblock 2 -60 3 minecraft:grass_block");
            context.waitFor(client -> client.level.getBlockState(new net.minecraft.core.BlockPos(2, -60, 3))
                    .is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK));
            context.runOnClient(client -> client.gui.toastManager().clear());
            context.waitTicks(10);
            context.runOnClient(client -> {
                for (String name : new String[]{"FirstJoin", "WorldSpawn", "Stronghold"}) {
                    WaypointStorage.setHidden(client, name, true);
                }
            });
            context.takeScreenshot("waypoint-world");
            int previousFov = context.computeOnClient(client -> client.options.fov().get());
            context.runOnClient(client -> client.options.fov().set(48));
            context.waitTicks(8);
            context.takeScreenshot("waypoint-banner-close");
            context.waitTicks(7);
            context.takeScreenshot("waypoint-banner-wave");
            world.getServer().runCommand("time set midnight");
            context.waitTicks(25);
            context.takeScreenshot("waypoint-banner-night");
            world.getServer().runCommand("setblock 0 -60 2 minecraft:torch");
            context.waitFor(client -> client.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,
                    new net.minecraft.core.BlockPos(0, -59, 2)) >= 12);
            context.waitTicks(5);
            context.takeScreenshot("waypoint-banner-torch");
            world.getServer().runCommand("time set day");
            context.runOnClient(client -> client.options.fov().set(previousFov));

            context.getInput().pressKey(InputConstants.KEY_M);
            context.waitForScreen(WaypointScreen.class);
            context.clickScreenButton("screen.waypointmod.action.priority");
            context.runOnClient(client -> {
                WaypointStorage.load();
                var markers = WaypointStorage.listForLocator(client);
                if (markers.size() != 1 || !markers.getFirst().name.equals("PortTest")) {
                    throw new AssertionError("Expected only the saved priority waypoint on the locator");
                }
            });
            context.takeScreenshot("waypoint-list");
            context.clickScreenButton("screen.waypointmod.action.clear_priority");
            context.waitFor(client -> WaypointStorage.listForLocator(client).size() > 1);
            context.clickScreenButton("screen.waypointmod.settings");
            context.waitForScreen(WaypointSettingsScreen.class);
            context.takeScreenshot("waypoint-settings");
            context.clickScreenButton("screen.waypointmod.on");
            context.waitFor(client -> !WaypointStorage.isEnabled());
            context.clickScreenButton("screen.waypointmod.cancel");
            context.waitForScreen(WaypointScreen.class);
            context.waitFor(client -> WaypointStorage.isEnabled());
            context.setScreen(() -> null);

            context.getInput().pressKey(InputConstants.KEY_B);
            context.waitForScreen(WaypointEditScreen.class);
            context.getInput().typeChars(" RPG");
            var window = context.computeOnClient(Minecraft::getWindow);
            int scale = window.getGuiScale();
            int centerX = window.getGuiScaledWidth() / 2;
            int centerY = window.getGuiScaledHeight() / 2;
            // Choose red at the top of the hue strip, then drag from inside the square to full saturation and value.
            context.getInput().setCursorPos((centerX - 95) * scale, (centerY - 1) * scale);
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            context.getInput().setCursorPos((centerX - 141) * scale, (centerY + 30) * scale);
            context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
            context.waitTick();
            context.getInput().setCursorPos((centerX - 104) * scale, (centerY - 5) * scale);
            context.waitTick();
            context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
            context.runOnClient(client -> {
                boolean redSelected = client.gui.screen().children().stream()
                        .anyMatch(child -> child instanceof net.minecraft.client.gui.components.EditBox field
                                && field.getValue().equals("#FF0000"));
                if (!redSelected) throw new AssertionError("Mouse input did not update the HEX field");
            });
            context.clickScreenButton("#9C20D8");
            context.takeScreenshot("waypoint-editor");
            context.clickScreenButton("screen.waypointmod.current_position");
            context.clickScreenButton("screen.waypointmod.save");
            context.runOnClient(client -> {
                var waypoint = WaypointStorage.listForCurrentAll(client).stream()
                        .filter(point -> point.name.contains("RPG")).findFirst().orElseThrow();
                if (waypoint.color != 0x9C20D8) {
                    throw new AssertionError("Expected the selected purple preset, got #%06X"
                            .formatted(waypoint.color));
                }
            });

            context.setScreen(WaypointScreen::new);
            context.waitForScreen(WaypointScreen.class);
            context.clickScreenButton("screen.waypointmod.action.delete");
            context.waitForScreen(ConfirmScreen.class);
            context.clickScreenButton("screen.waypointmod.cancel");
            context.waitForScreen(WaypointScreen.class);
            context.waitFor(client -> hasWaypoint(client, "PortTest"));
            context.clickScreenButton("screen.waypointmod.action.delete");
            context.waitForScreen(ConfirmScreen.class);
            context.clickScreenButton("screen.waypointmod.delete");
            context.waitForScreen(WaypointScreen.class);
            context.waitFor(client -> !hasWaypoint(client, "PortTest"));
            context.setScreen(() -> null);

            context.runOnClient(client -> client.options.improvedTransparency().set(true));
            context.waitTicks(10);
            context.takeScreenshot("waypoint-improved-transparency");

            world.getServer().runCommand("tp @a 0.5 -60 0.5 0 0");
            context.runOnClient(client -> {
                WaypointStorage.set(client, "Village", 0, -60, 480, 0xE2B653);
                WaypointStorage.set(client, "Harbor", 3, -60, 560, 0x55C6C9);
                WaypointStorage.set(client, "Mine", -4, -72, 620, 0xA7A7A7);
                WaypointStorage.set(client, "Ridge", -220, 32, 400, 0xFFC665);
                WaypointStorage.set(client, "Tunnel", 90, -63, 400, 0x54C9EC);
            });
            context.waitTicks(12);
            context.takeScreenshot("locator-cluster");
            context.getInput().holdKey(InputConstants.KEY_LSHIFT);
            context.waitTicks(3);
            context.takeScreenshot("locator-cluster-expanded");
            context.getInput().releaseKey(InputConstants.KEY_LSHIFT);

            world.getServer().runCommand("execute in minecraft:the_nether run tp @a 0 90 0");
            context.waitFor(client -> hasWaypoint(client, "Entered_the_nether"));
            world.getServer().runCommand("kill @a");
            context.waitFor(client -> hasWaypoint(client, "LastDeath"));
        }
    }

    private static boolean hasWaypoint(Minecraft client, String name) {
        return WaypointStorage.listForCurrentAll(client).stream().anyMatch(waypoint -> name.equals(waypoint.name));
    }
}
