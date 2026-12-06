package com.example.waypoint;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.ConfirmScreen;
import org.lmnx.gwp.Server;
import static org.lmnx.gwp.Wire.*;

final class GlobalWaypointsClient {
    static final GlobalWaypointsClient INSTANCE = new GlobalWaypointsClient();
    enum Status { CONNECTING, CONNECTED, UNSUPPORTED, INCOMPATIBLE, ERROR }
    private record Preference(boolean hidden, boolean favorite) {}
    private record Pending(Packet packet, int retry, int deadline, Consumer<String> callback) {}
    private record Snapshot(UUID id, int pages, int next, long sequence, int deadline, Map<UUID, Point> points) {}
    private static final Gson JSON = new Gson();
    private final Map<String, Preference> preferences = new HashMap<>();
    private final Map<UUID, Point> points = new LinkedHashMap<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final java.util.concurrent.ExecutorService disk = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "global-waypoint-preferences");
        thread.setDaemon(true);
        return thread;
    });
    private final Path file = FabricLoader.getInstance().getConfigDir().resolve("global-waypoint-preferences.json");
    private Status status = Status.UNSUPPORTED;
    private Snapshot snapshot;
    private UUID session, server, hello;
    private ClientLevel contextLevel;
    private String world;
    private int rights, elapsed, attempts, lastSync, syncAttempts, generation;
    private long sequence;
    private boolean joined, synced;
    private int projectedGeneration = -1;
    private List<WaypointStorage.Waypoint> listProjection = List.of();
    private List<WaypointStorage.Waypoint> worldProjection = List.of();

    private GlobalWaypointsClient() {}

    void init() {
        disk.execute(() -> {
            try {
                if (!Files.isRegularFile(file) || Files.size(file) > 2_000_000) return;
                Map<String, Preference> loaded = JSON.fromJson(Files.readString(file), new TypeToken<Map<String, Preference>>() {});
                if (loaded != null) Minecraft.getInstance().execute(() -> {
                    loaded.forEach((key, preference) -> {
                        if (preference != null) preferences.putIfAbsent(key, preference);
                    });
                    generation++;
                });
            } catch (IOException | RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger("GlobalWaypoints").warn("Could not read waypoint preferences", e);
            }
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            reset();
            joined = true;
            status = Status.CONNECTING;
            generation++;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
        ClientPlayNetworking.registerGlobalReceiver(GlobalPayload.TYPE, (payload, context) -> receive(payload.bytes()));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void reset() {
        joined = synced = false;
        snapshot = null;
        session = server = hello = null;
        contextLevel = null;
        world = null;
        rights = elapsed = attempts = lastSync = syncAttempts = 0;
        sequence = 0;
        status = Status.UNSUPPORTED;
        points.clear();
        listProjection = worldProjection = List.of();
        var outstanding = List.copyOf(pending.values());
        pending.clear();
        outstanding.forEach(request -> request.callback().accept("disconnected"));
        generation++;
    }

    private boolean canSend() { return joined && ClientPlayNetworking.canSend(GlobalPayload.TYPE); }

    private boolean send(Packet packet) {
        if (!canSend()) return false;
        ClientPlayNetworking.send(new GlobalPayload(encode(packet)));
        return true;
    }

    private void tick(Minecraft client) {
        if (!joined) return;
        if (session != null && !canSend()) {
            reset();
            joined = true;
            status = Status.CONNECTING;
        }
        elapsed++;
        if (session == null && status != Status.INCOMPATIBLE) {
            if (canSend() && attempts < 3 && elapsed % 40 == 1) {
                if (hello == null) hello = UUID.randomUUID();
                send(Packet.client(Type.HELLO, null, hello, null, 0, null));
                attempts++;
                status = Status.CONNECTING;
                generation++;
            } else if (elapsed == 140) {
                status = attempts == 0 ? Status.UNSUPPORTED : Status.ERROR;
                generation++;
            }
        }
        if (session != null && status != Status.INCOMPATIBLE) {
            if (contextLevel != client.level) {
                contextLevel = client.level;
                world = null;
                synced = false;
                syncAttempts = 0;
                generation++;
                requestSync();
            }
            if (snapshot != null && elapsed > snapshot.deadline()) {
                snapshot = null;
                synced = false;
            }
            if (!synced && snapshot == null && elapsed - lastSync >= 40 && syncAttempts < 4) requestSync();
        }
        for (var entry : List.copyOf(pending.entrySet())) {
            Pending request = entry.getValue();
            if (elapsed >= request.deadline()) {
                pending.remove(entry.getKey());
                generation++;
                request.callback().accept("timeout");
            } else if (elapsed == request.retry()) send(request.packet());
        }
    }

    private void requestSync() {
        if (session != null && send(Packet.client(Type.SYNC_REQUEST, session, UUID.randomUUID(), null, 0, null))) {
            lastSync = elapsed;
            syncAttempts++;
            generation++;
        }
    }

    private void receive(byte[] bytes) {
        if (!joined) return;
        Packet packet;
        try { packet = decode(bytes); } catch (IOException ignored) { return; }
        if (packet.type() == Type.SERVER_INFO) {
            if (packet.session() == null || packet.server() == null) return;
            boolean newEpoch = session != null && !session.equals(packet.session());
            if (session == null ? hello == null || !hello.equals(packet.request())
                    : newEpoch && !session.equals(packet.request())) return;
            if (packet.version() != VERSION || packet.error() != null || (packet.capabilities() & CAPABILITIES) != CAPABILITIES) {
                status = Status.INCOMPATIBLE;
                points.clear();
                listProjection = worldProjection = List.of();
                snapshot = null;
                synced = false;
                rights = 0;
                generation++;
                return;
            }
            if (newEpoch || !Objects.equals(server, packet.server())) {
                points.clear();
                listProjection = worldProjection = List.of();
                snapshot = null;
                synced = false;
                sequence = 0;
                var previous = List.copyOf(pending.values());
                pending.clear();
                previous.forEach(request -> request.callback().accept("reloaded"));
            }
            session = packet.session();
            server = packet.server();
            rights = packet.rights();
            world = packet.world();
            contextLevel = Minecraft.getInstance().level;
            status = Status.CONNECTED;
            syncAttempts = 0;
            generation++;
            requestSync();
            return;
        }
        if (status != Status.CONNECTED || !Objects.equals(session, packet.session())
                || !Objects.equals(server, packet.server()) || packet.version() != VERSION) return;
        switch (packet.type()) {
            case PERMISSIONS -> {
                if (rights != packet.rights()) {
                    points.clear();
                    listProjection = worldProjection = List.of();
                    snapshot = null;
                    synced = false;
                    syncAttempts = 0;
                }
                rights = packet.rights();
                if (!Objects.equals(world, packet.world())) {
                    world = null;
                    synced = false;
                    syncAttempts = 0;
                    requestSync();
                }
                generation++;
            }
            case FULL_SYNC -> snapshot(packet);
            case WAYPOINT_ADDED, WAYPOINT_UPDATED, WAYPOINT_REMOVED -> delta(packet);
            case RESULT, ERROR -> {
                Pending request = pending.remove(packet.request());
                if (request != null) {
                    if ("conflict".equals(packet.error())) requestSync();
                    generation++;
                    request.callback().accept(packet.error());
                }
            }
            default -> { }
        }
    }

    private void snapshot(Packet packet) {
        if (packet.request() == null || packet.parts() < 1 || packet.parts() > (MAX_POINTS + PAGE - 1) / PAGE
                || packet.points() == null || packet.points().size() > PAGE || packet.sequence() < sequence) return;
        if (packet.part() == 0) {
            snapshot = new Snapshot(packet.request(), packet.parts(), 0, packet.sequence(), elapsed + 100, new LinkedHashMap<>());
        }
        if (snapshot == null || !snapshot.id().equals(packet.request()) || snapshot.pages() != packet.parts()
                || snapshot.sequence() != packet.sequence() || snapshot.next() != packet.part()) return;
        for (Point point : packet.points()) {
            if (!valid(point) || snapshot.points().putIfAbsent(point.id(), point) != null) {
                snapshot = null;
                synced = false;
                return;
            }
        }
        if (packet.part() + 1 == packet.parts()) {
            points.clear();
            if (has(VIEW)) points.putAll(snapshot.points());
            sequence = packet.sequence();
            world = packet.world();
            contextLevel = Minecraft.getInstance().level;
            snapshot = null;
            synced = true;
            syncAttempts = 0;
            generation++;
        } else snapshot = new Snapshot(snapshot.id(), snapshot.pages(), snapshot.next() + 1,
                snapshot.sequence(), snapshot.deadline(), snapshot.points());
    }

    private void delta(Packet packet) {
        if (!has(VIEW) || packet.sequence() <= sequence) return;
        if (!synced || packet.sequence() != sequence + 1 || packet.id() == null) {
            if (synced) {
                synced = false;
                syncAttempts = 0;
                requestSync();
            }
            return;
        }
        if (packet.type() == Type.WAYPOINT_REMOVED) points.remove(packet.id());
        else {
            if (packet.points() == null || packet.points().size() != 1 || !valid(packet.points().getFirst())
                    || !packet.id().equals(packet.points().getFirst().id())
                    || points.size() >= MAX_POINTS && !points.containsKey(packet.id())) {
                synced = false;
                requestSync();
                return;
            }
            points.put(packet.id(), packet.points().getFirst());
        }
        sequence = packet.sequence();
        generation++;
    }

    private boolean valid(Point point) {
        if (point == null || point.id() == null || point.createdBy() == null || point.revision() < 1) return false;
        try { validate(point.data()); return true; } catch (IllegalArgumentException ex) { return false; }
    }

    String statusKey() {
        Status display = status == Status.CONNECTED && !synced
                ? (syncAttempts >= 4 ? Status.ERROR : Status.CONNECTING) : status;
        return "gwp.status." + display.name().toLowerCase(Locale.ROOT);
    }

    void openGlobalTab() {
        if (joined && canSend() && (status == Status.ERROR
                || status == Status.CONNECTED && !synced && syncAttempts >= 4)) {
            reset();
            joined = true;
            status = Status.CONNECTING;
        }
    }
    int generation() { return generation; }
    UUID epoch() { return session; }
    boolean has(int permission) { return (rights & permission) != 0; }
    boolean canCreate() { return currentWorld() != null && has(VIEW) && (has(CREATE) || has(MANAGE)); }
    String currentWorld() { return synced && contextLevel == Minecraft.getInstance().level ? world : null; }
    Point point(UUID id) { return points.get(id); }

    boolean canChange(Point point, int permission) {
        var player = Minecraft.getInstance().player;
        return point != null && player != null && points.containsKey(point.id())
                && Server.canChange(point, player.getUUID(), rights, permission);
    }

    List<WaypointStorage.Waypoint> list(boolean currentOnly) {
        if (!synced || !has(VIEW)) return List.of();
        if (projectedGeneration != generation) {
            listProjection = points.values().stream().map(p -> {
                var d = p.data();
                var w = new WaypointStorage.Waypoint(d.name(), d.world(), d.world(), d.x(), d.y(), d.z(), d.color());
                w.globalId = p.id();
                var preference = preferences.get(server + "/" + p.id());
                w.hidden = preference != null && preference.hidden();
                w.favorite = preference != null && preference.favorite();
                return w;
            }).toList();
            worldProjection = listProjection.stream().filter(w -> w.world.equals(world) && points.get(w.globalId).data().enabled())
                    .toList();
            projectedGeneration = generation;
        }
        return currentOnly ? currentWorld() == null ? List.of() : worldProjection : listProjection;
    }

    void preference(WaypointStorage.Waypoint waypoint, boolean hidden, boolean favorite) {
        if (server == null || !points.containsKey(waypoint.globalId)) return;
        String key = server + "/" + waypoint.globalId;
        if (hidden || favorite) preferences.put(key, new Preference(hidden, favorite));
        else preferences.remove(key);
        Map<String, Preference> copy = Map.copyOf(preferences);
        disk.execute(() -> {
            Path temp = null;
            try {
                Files.createDirectories(file.getParent());
                temp = Files.createTempFile(file.getParent(), "gwp-preferences-", ".tmp");
                Files.writeString(temp, JSON.toJson(copy));
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                org.slf4j.LoggerFactory.getLogger("GlobalWaypoints").warn("Could not save waypoint preferences", e);
            } finally {
                if (temp != null) try { Files.deleteIfExists(temp); } catch (IOException ignored) {}
            }
        });
        generation++;
    }

    boolean pending(UUID waypoint) {
        return pending.values().stream().anyMatch(request -> waypoint.equals(request.packet().id()));
    }

    void mutate(Type type, Point original, Draft draft, Consumer<String> callback) {
        if (original != null && pending(original.id())) { callback.accept("busy"); return; }
        if (status != Status.CONNECTED || pending.size() >= 16) { callback.accept("unavailable"); return; }
        if (type == Type.CREATE ? !canCreate() : !canChange(original, type == Type.DELETE ? DELETE : EDIT)) {
            callback.accept("denied");
            return;
        }
        if (draft != null) {
            try { validate(draft); } catch (IllegalArgumentException e) { callback.accept(e.getMessage()); return; }
        }
        UUID id = UUID.randomUUID();
        Packet packet = Packet.client(type, session, id, original == null ? null : original.id(),
                original == null ? 0 : original.revision(), draft);
        if (!send(packet)) { callback.accept("unavailable"); return; }
        pending.put(id, new Pending(packet, elapsed + 60, elapsed + 160, callback));
        generation++;
    }

    void publish(WaypointStorage.Waypoint waypoint) {
        var client = Minecraft.getInstance();
        if (!canCreate()) { feedback("denied"); return; }
        if (pending.values().stream().anyMatch(request -> request.packet().type() == Type.CREATE
                && request.packet().draft().name().equals(waypoint.name))) { feedback("busy"); return; }
        var originalWorld = WaypointStorage.currentWorldId(client);
        var originalDimension = WaypointStorage.currentDimId(client);
        var originalScreen = client.gui.screen();
        var originalSession = session;
        var draft = new Draft(waypoint.name, currentWorld(), waypoint.x, waypoint.y, waypoint.z, waypoint.color,
                "default", "", Visibility.PUBLIC, true);
        mutate(Type.CREATE, null, draft, error -> {
            if (error != null) { feedback(error); return; }
            feedback(null);
            if (!Objects.equals(originalSession, session) || client.gui.screen() != originalScreen) return;
            client.gui.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed && Objects.equals(originalSession, session) && client.level != null
                        && worldMatches(originalWorld, originalDimension, client)
                        && WaypointStorage.listForCurrentAll(client).stream().anyMatch(w -> w == waypoint
                            && w.name.equals(draft.name()) && w.x == draft.x() && w.y == draft.y()
                            && w.z == draft.z() && w.color == draft.color()))
                    WaypointStorage.remove(client, waypoint.name);
                client.gui.setScreen(originalScreen);
            }, Component.translatable("gwp.published"), Component.translatable("gwp.remove_original"),
                    Component.translatable("screen.waypointmod.delete"), Component.translatable("screen.waypointmod.cancel")));
        });
    }

    private boolean worldMatches(String world, String dimension, Minecraft client) {
        return world.equals(WaypointStorage.currentWorldId(client)) && dimension.equals(WaypointStorage.currentDimId(client));
    }

    static void feedback(String error) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(message(error));
    }

    static Component message(String error) {
        return error == null ? Component.translatable("gwp.published")
                : Component.translatableWithFallback("gwp.error." + error, "Global waypoint: " + error);
    }
}
