package com.example.waypoint;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.storage.LevelResource;
import org.lmnx.gwp.GlobalWaypointService;
import org.lmnx.gwp.Server;
import org.lmnx.gwp.Wire;

public final class FabricGlobalWaypoints {
    private static final Map<MinecraftServer, Server> BACKENDS = new IdentityHashMap<>();
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("GlobalWaypoints");

    private FabricGlobalWaypoints() {}

    /** Use on the server thread. Empty for integrated servers with global waypoints disabled. */
    public static Optional<GlobalWaypointService> service(MinecraftServer server) {
        return Optional.ofNullable(BACKENDS.get(server));
    }

    static void init() {
        PayloadTypeRegistry.serverboundPlay().register(GlobalPayload.TYPE, GlobalPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(GlobalPayload.TYPE, GlobalPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (!server.isDedicatedServer() && !Boolean.getBoolean("waypointmod.integratedGlobal")) return;
            var directory = server.getWorldPath(LevelResource.ROOT).resolve("globalwaypoints");
            BACKENDS.put(server, new Server(directory, new Server.Platform() {
                @Override public void execute(Runnable task) { server.execute(task); }
                @Override public void warn(String message) { LOG.warn(message); }
                @Override public boolean validPosition(Wire.Draft draft) {
                    for (var level : server.getAllLevels()) {
                        if (level.dimension().identifier().toString().equals(draft.world())) {
                            var position = new BlockPos(draft.x(), draft.y(), draft.z());
                            return !level.isOutsideBuildHeight(position) && level.getWorldBorder().isWithinBounds(position);
                        }
                    }
                    return false;
                }
            }));
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var backend = BACKENDS.remove(server);
            if (backend != null) backend.close();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var backend = BACKENDS.get(server);
            if (backend != null && server.getTickCount() % 10 == 0) backend.refresh();
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            var backend = BACKENDS.get(server);
            if (backend != null) backend.disconnect(handler.player.getUUID());
        });
        ServerPlayConnectionEvents.INIT.register((handler, server) -> {
            var backend = BACKENDS.get(server);
            if (backend != null) {
                ServerPlayNetworking.registerReceiver(handler, GlobalPayload.TYPE, (payload, context) ->
                        backend.receive(peer(context.player().createCommandSourceStack(), context.player()), payload.bytes()));
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
                dispatcher.register(Commands.literal("gwp")
                        .executes(context -> command(context.getSource(), ""))
                        .then(Commands.argument("arguments", StringArgumentType.greedyString())
                                .suggests((context, builder) -> {
                                    var source = context.getSource();
                                    var backend = BACKENDS.get(source.getServer());
                                    if (backend != null) {
                                        String prefix = builder.getRemaining();
                                        int split = prefix.indexOf(' ');
                                        var out = split < 0 ? builder : builder.createOffset(builder.getStart() + split + 1);
                                        new org.lmnx.gwp.Commands(backend).suggest(peer(source, source.getPlayer()), prefix)
                                                .forEach(out::suggest);
                                        return out.buildFuture();
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(context -> command(context.getSource(), StringArgumentType.getString(context, "arguments"))))));
    }

    private static int command(CommandSourceStack source, String input) {
        var backend = BACKENDS.get(source.getServer());
        if (backend == null) {
            source.sendFailure(Component.literal("Global waypoints are disabled"));
            return 0;
        }
        var position = BlockPos.containing(source.getPosition());
        new org.lmnx.gwp.Commands(backend).run(peer(source, source.getPlayer()), input,
                position.getX(), position.getY(), position.getZ(),
                message -> source.sendSuccess(() -> Component.literal(message), false));
        return 1;
    }

    private static Server.Peer peer(CommandSourceStack source, ServerPlayer player) {
        UUID playerId = player == null ? null : player.getUUID();
        return new Server.Peer() {
            private ServerPlayer connected() {
                return playerId == null ? null : source.getServer().getPlayerList().getPlayer(playerId);
            }
            @Override public UUID id() { return playerId == null ? Server.CONSOLE : playerId; }
            @Override public String world() {
                var current = connected();
                return current == null ? null : current.level().dimension().identifier().toString();
            }
            @Override public int rights() {
                var connected = connected();
                if (playerId != null && connected == null) return 0;
                var current = connected == null ? source : connected.createCommandSourceStack();
                boolean operator = current.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
                int rights = 0;
                for (int i = 0; i < Wire.NODES.length; i++) {
                    if (current.checkPermission(Identifier.fromNamespaceAndPath("globalwaypoint", Wire.NODES[i]), i == 0 || operator))
                        rights |= 1 << i;
                }
                return rights;
            }
            @Override public boolean available() {
                var current = connected();
                return current != null && ServerPlayNetworking.canSend(current, GlobalPayload.TYPE);
            }
            @Override public void send(byte[] payload) {
                var current = connected();
                if (current != null) ServerPlayNetworking.send(current, new GlobalPayload(payload));
            }
        };
    }
}
