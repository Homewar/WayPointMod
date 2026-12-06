package com.example.waypoint;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import org.lmnx.gwp.Wire;

public final class WaypointClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        String servers = System.getenv("GWP_TEST_PORTS");
        if (servers != null && !servers.isBlank()) {
            for (String endpoint : servers.split(",")) testBackend(context, endpoint.strip());
        }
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
            context.getInput().pressKey(InputConstants.KEY_F1);
            context.waitFor(client -> client.gui.hud.isHidden());
            context.takeScreenshot("waypoint-banner-hidden-hud");
            context.getInput().pressKey(InputConstants.KEY_F1);
            context.waitFor(client -> !client.gui.hud.isHidden());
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
            if (Boolean.getBoolean("waypointmod.integratedGlobal")) {
                context.waitFor(client -> GlobalWaypointsClient.INSTANCE.currentWorld() != null, 300);
            } else {
                context.waitFor(client -> GlobalWaypointsClient.INSTANCE.statusKey().equals("gwp.status.unsupported"), 300);
            }
        }
    }

    private static void testBackend(ClientGameTestContext context, String endpoint) {
        String[] parts = endpoint.split("/");
        var clientState = GlobalWaypointsClient.INSTANCE;
        context.runOnClient(client -> {
            client.options.chatVisibility().set(net.minecraft.world.entity.player.ChatVisiblity.FULL);
            String address = "127.0.0.1:" + Integer.parseInt(parts[0]);
            ConnectScreen.startConnecting(new TitleScreen(), client, ServerAddress.parseString(address),
                    new ServerData("Waypoint integration", address, ServerData.Type.OTHER), false, null);
        });
        context.waitFor(client -> client.player != null && client.level != null, 600);
        if (parts.length > 1 && parts[1].equals("unsupported")) {
            context.waitFor(client -> clientState.statusKey().equals("gwp.status.unsupported"), 300);
            context.runOnClient(Minecraft::disconnectWithSavingScreen);
            context.waitFor(client -> client.level == null, 300);
            return;
        }
        context.waitFor(client -> clientState.currentWorld() != null, 300);
        if (parts.length > 1 && parts[1].equals("viewer")) {
            verifyDeniedPublish(context);
            context.runOnClient(Minecraft::disconnectWithSavingScreen);
            context.waitFor(client -> client.level == null, 300);
            return;
        }
        context.waitFor(client -> clientState.canCreate(), 200);
        if ("true".equals(System.getenv("GWP_TEST_CONSOLE"))
                && !context.computeOnClient(client -> "minecraft:overworld".equals(clientState.currentWorld()))) {
            serverControl(context, parts[0], "execute in minecraft:overworld run tp Player0 0 70 0");
            context.waitFor(client -> "minecraft:overworld".equals(clientState.currentWorld()), 300);
        }
        String name = "Integration " + java.util.UUID.randomUUID().toString().substring(0, 8);
        context.setScreen(WaypointScreen::new);
        context.waitForScreen(WaypointScreen.class);
        context.clickScreenButton("screen.waypointmod.tab.global");
        context.clickScreenButton("gwp.add");
        context.waitForScreen(WaypointEditScreen.class);
        context.runOnClient(client -> {
            var fields = client.gui.screen().children().stream().filter(EditBox.class::isInstance)
                    .map(EditBox.class::cast).toList();
            fields.get(0).setValue(name);
            fields.get(1).setValue("0");
            fields.get(2).setValue("70");
            fields.get(3).setValue("0");
        });
        context.clickScreenButton("screen.waypointmod.save");
        context.waitForScreen(WaypointScreen.class);
        context.waitFor(client -> clientState.list(false).stream().anyMatch(w -> name.equals(w.name)), 200);
        context.takeScreenshot("global-waypoints-" + parts[0]);
        var original = context.computeOnClient(client -> clientState.list(false).stream()
                .filter(w -> name.equals(w.name)).map(w -> clientState.point(w.globalId)).findFirst().orElseThrow());
        if (java.util.List.of(parts).contains("world") && original.data().world().equals("minecraft:overworld")) {
            context.setScreen(() -> null);
            context.waitTicks(30);
            serverControl(context, parts[0], "execute in minecraft:the_nether run tp Player0 0 100 0");
            try {
                context.waitFor(client -> clientState.currentWorld() != null
                        && !original.data().world().equals(clientState.currentWorld()), 300);
            } catch (AssertionError timeout) {
                throw new AssertionError(context.computeOnClient(client ->
                        "World transition missing: server context=" + clientState.currentWorld() + ", client dimension="
                                + client.level.dimension().identifier() + ", status=" + clientState.statusKey()), timeout);
            }
            if (context.computeOnClient(client -> clientState.list(true).stream().anyMatch(w -> original.id().equals(w.globalId))))
                throw new AssertionError("Cross-world marker reached the HUD");
            serverControl(context, parts[0], "execute in minecraft:overworld run tp Player0 0 -59 0");
            context.waitFor(client -> "minecraft:overworld".equals(clientState.currentWorld()), 300);
            context.setScreen(WaypointScreen::new);
            context.waitForScreen(WaypointScreen.class);
            context.clickScreenButton("screen.waypointmod.tab.global");
        }
        serverControl(context, parts[0], "gwp rename " + original.id() + " \"" + name + " edited\"");
        context.waitFor(client -> clientState.point(original.id()).revision() == 2, 200);
        int beforeReload = context.computeOnClient(client -> clientState.generation());
        serverControl(context, parts[0], "gwp reload");
        context.waitFor(client -> clientState.generation() > beforeReload && clientState.point(original.id()) != null, 200);
        var conflict = new java.util.concurrent.atomic.AtomicReference<String>();
        context.runOnClient(client -> clientState.mutate(Wire.Type.UPDATE, original, original.data(),
                error -> conflict.set(error == null ? "unexpected_success" : error)));
        context.waitFor(client -> "conflict".equals(conflict.get()), 200);
        context.runOnClient(client -> client.gui.screen().children().stream()
                .filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow().setValue(name));
        context.clickScreenButton("gwp.edit");
        context.waitForScreen(WaypointEditScreen.class);
        context.runOnClient(client -> client.gui.screen().children().stream()
                .filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow().setValue(name + " GUI"));
        context.clickScreenButton("screen.waypointmod.save");
        context.waitForScreen(WaypointScreen.class);
        context.waitFor(client -> clientState.point(original.id()).revision() == 3, 200);
        context.clickScreenButton("screen.waypointmod.action.delete");
        context.waitForScreen(ConfirmScreen.class);
        context.clickScreenButton("screen.waypointmod.delete");
        context.waitFor(client -> clientState.point(original.id()) == null, 200);

        String localName = name + " local";
        context.setScreen(() -> null);
        context.runOnClient(client -> {
            var position = original.data();
            WaypointStorage.set(client, localName, position.x(), position.y(), position.z(), 0xabcdef);
            client.getConnection().sendCommand("wp publish " + localName);
        });
        context.waitForScreen(ConfirmScreen.class);
        context.runOnClient(client -> {
            if (!hasWaypoint(client, localName)) throw new AssertionError("Publish removed local original before confirmation");
        });
        context.clickScreenButton("screen.waypointmod.cancel");
        context.waitFor(client -> !(client.gui.screen() instanceof ConfirmScreen), 100);
        var published = context.computeOnClient(client -> clientState.list(false).stream()
                .filter(w -> localName.equals(w.name)).findFirst().orElseThrow());
        serverControl(context, parts[0], "gwp remove " + published.globalId);
        context.waitFor(client -> clientState.point(published.globalId) == null, 200);
        context.runOnClient(client -> {
            if (!hasWaypoint(client, localName)) throw new AssertionError("Publish cancellation removed local original");
            WaypointStorage.remove(client, localName);
        });
        if (parts.length > 1 && parts[1].equals("revoke")) {
            context.setScreen(WaypointScreen::new);
            context.waitForScreen(WaypointScreen.class);
            context.clickScreenButton("screen.waypointmod.tab.global");
            context.clickScreenButton("gwp.add");
            context.waitForScreen(WaypointEditScreen.class);
            context.runOnClient(client -> {
                client.gui.screen().children().stream().filter(EditBox.class::isInstance)
                        .map(EditBox.class::cast).findFirst().orElseThrow().setValue("Unsubmitted draft");
            });
            serverControl(context, parts[0], "deop Player0");
            context.waitFor(client -> !clientState.canCreate(), 200);
            context.waitTicks(1);
            context.runOnClient(client -> {
                var widgets = client.gui.screen().children();
                boolean saveActive = widgets.stream().anyMatch(widget -> widget instanceof WaypointButton button
                        && button.getMessage().equals(net.minecraft.network.chat.Component.translatable("screen.waypointmod.save"))
                        && button.active);
                boolean draftPreserved = widgets.stream().anyMatch(widget -> widget instanceof EditBox field
                        && "Unsubmitted draft".equals(field.getValue()));
                if (saveActive || !draftPreserved) throw new AssertionError("Permission loss mishandled the open editor");
            });
            context.setScreen(() -> null);
            verifyDeniedPublish(context);
        }
        context.runOnClient(Minecraft::disconnectWithSavingScreen);
        context.waitFor(client -> client.level == null && clientState.list(false).isEmpty(), 300);
    }

    private static void serverControl(ClientGameTestContext context, String port, String command) {
        if ("true".equals(System.getenv("GWP_TEST_CONSOLE"))) {
            System.out.println("GWP_CONSOLE " + port + " " + command);
        } else {
            context.runOnClient(client -> client.getConnection().send(new ServerboundChatCommandPacket(command)));
        }
    }

    private static void verifyDeniedPublish(ClientGameTestContext context) {
        var state = GlobalWaypointsClient.INSTANCE;
        if (context.computeOnClient(client -> state.canCreate())) throw new AssertionError("Viewer received create permission");
        String name = "Denied integration publish";
        context.runOnClient(client -> {
            var pos = client.player.blockPosition();
            WaypointStorage.set(client, name, pos.getX(), pos.getY(), pos.getZ(), 0xabcdef);
            client.getConnection().sendCommand("wp publish " + name);
        });
        context.waitTicks(10);
        context.runOnClient(client -> {
            if (!hasWaypoint(client, name) || state.list(false).stream().anyMatch(w -> w.name.equals(name)))
                throw new AssertionError("Denied publication changed local or server state");
            WaypointStorage.remove(client, name);
        });
    }

    private static boolean hasWaypoint(Minecraft client, String name) {
        return WaypointStorage.listForCurrentAll(client).stream().anyMatch(waypoint -> name.equals(waypoint.name));
    }
}
