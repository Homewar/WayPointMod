package org.lmnx.gwp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.lmnx.gwp.Wire.*;
import org.lmnx.gwp.GlobalWaypointService.Operation;

public final class CoreTest {
    private static final String WORLD = "minecraft:overworld";
    private static final Draft PUBLIC = new Draft("Central Market", WORLD, 12, 64, -3, 0xabcdef, "default",
            "Market", Visibility.PUBLIC, true);
    private static final Draft PRIVATE = new Draft("Staff", WORLD, 42, 64, 42, 0xffffff, "default",
            "", Visibility.MANAGERS, true);

    public static void main(String[] args) throws Exception {
        codec();
        storage();
        server();
        System.out.println("Global waypoint codec, storage and synchronization tests passed");
    }

    private static void codec() throws Exception {
        UUID id = UUID.fromString("12345678-0000-0000-0000-000000000001");
        var hello = Packet.client(Type.HELLO, null, id, null, 0, null);
        byte[] golden;
        try (var resource = Objects.requireNonNull(CoreTest.class.getResourceAsStream("/hello.json"))) {
            golden = new String(resource.readAllBytes(), StandardCharsets.UTF_8).strip().getBytes(StandardCharsets.UTF_8);
        }
        check(Arrays.equals(encode(hello), golden), "golden HELLO bytes");
        check(decode(golden).equals(hello), "decode golden HELLO");
        var create = Packet.client(Type.CREATE, id, UUID.randomUUID(), null, 0, PUBLIC);
        check(decode(encode(create)).equals(create), "create UTF-8 round trip");
        rejected(() -> decode(new byte[MAX_BYTES + 1]));
        rejected(() -> decode(new byte[]{(byte) 0xc3, 0x28}));
        rejected(() -> decode("{\"type\":\"unknown\"}".getBytes(StandardCharsets.UTF_8)));
        rejected(() -> decode("{\"type\":\"CREATE\",\"draft\":{\"x\":0.5}}".getBytes(StandardCharsets.UTF_8)));
        rejected(() -> validate(new Draft("bad\n", WORLD, 0, 0, 0, 0, "default", "", Visibility.PUBLIC, true)));
        rejected(() -> validate(new Draft("x".repeat(65), WORLD, 0, 0, 0, 0, "default", "", Visibility.PUBLIC, true)));
        rejected(() -> validate(new Draft("x", WORLD, Integer.MIN_VALUE, 0, 0, 0, "default", "", Visibility.PUBLIC, true)));
        rejected(() -> validate(new Draft("x", WORLD, 0, 0, 0, 0x1000000, "default", "", Visibility.PUBLIC, true)));
    }

    private static void storage() throws Exception {
        Path directory = Files.createTempDirectory("gwp-repository-");
        try {
            var repository = new JsonRepository(directory);
            var saved = repository.load();
            var point = new Point(UUID.randomUUID(), PUBLIC, UUID.randomUUID(), "a", "b", 1);
            repository.save(new JsonRepository.State(1, saved.server(), 1, List.of(point)));
            repository.save(new JsonRepository.State(1, saved.server(), 2, List.of(point)));
            Path file = directory.resolve("waypoints.json");
            Files.writeString(file, "bad");
            var recovered = repository.load();
            check(recovered.server().equals(saved.server()) && recovered.points().equals(List.of(point)), "backup recovery");
            Files.writeString(file, "bad");
            Files.writeString(directory.resolve("waypoints.json.bak"), "bad");
            rejected(repository::load);
            check(Files.readString(file).equals("bad"), "preserve doubly corrupt storage");
        } finally { cleanup(directory); }
    }

    private static void server() throws Exception {
        Path directory = Files.createTempDirectory("gwp-service-");
        var platform = new TestPlatform();
        try (var backend = new Server(directory, platform)) {
            var admin = new Peer(VIEW | Wire.CREATE | EDIT | Wire.DELETE | MANAGE | RELOAD);
            var viewer = new Peer(VIEW);
            var changes = new ArrayList<GlobalWaypointService.Change>();
            Runnable unsubscribe = backend.subscribe(changes::add);
            var firstWrite = backend.mutate(Operation.CREATE, null, 0, PUBLIC, admin.id);
            var visible = platform.await(firstWrite).point();
            for (int i = 0; i < PAGE; i++) platform.await(backend.mutate(Operation.CREATE, null, 0, PUBLIC, admin.id));
            var secret = platform.await(backend.mutate(Operation.CREATE, null, 0, PRIVATE, admin.id)).point();
            UUID adminSession = handshake(backend, admin);
            UUID viewerSession = handshake(backend, viewer);
            backend.receive(viewer, encode(Packet.client(Type.SYNC_REQUEST, viewerSession, null, null, 0, null)));
            var pages = viewer.inbox.stream().filter(p -> p.type() == Type.FULL_SYNC).toList();
            check(pages.size() == 2 && pages.getFirst().part() == 0 && pages.getLast().part() == 1, "fragmented snapshot");
            check(pages.stream().flatMap(p -> p.points().stream()).noneMatch(p -> p.id().equals(secret.id())), "restricted snapshot");
            backend.receive(admin, encode(Packet.client(Type.SYNC_REQUEST, adminSession, null, null, 0, null)));
            UUID request = UUID.randomUUID();
            var create = Packet.client(Type.CREATE, adminSession, request, null, 0, PUBLIC);
            backend.receive(admin, encode(create));
            backend.receive(admin, encode(create));
            platform.until(() -> admin.inbox.stream().anyMatch(p -> request.equals(p.request()) && p.type() == Type.RESULT));
            backend.receive(admin, encode(create));
            check(backend.waypoints().size() == PAGE + 3, "idempotent request");
            check(viewer.inbox.stream().anyMatch(p -> p.type() == Type.WAYPOINT_ADDED && p.sequence() == 1), "delta sequence");
            var invalid = Packet.client(Type.DELETE, viewerSession, UUID.randomUUID(), visible.id(), 1, null);
            backend.receive(viewer, encode(invalid));
            check(viewer.inbox.getLast().error().equals("denied"), "direct forbidden mutation");
            var updated = platform.await(backend.mutate(Operation.UPDATE, visible.id(), 1, PRIVATE, admin.id));
            check(updated.ok() && updated.point().revision() == 2, "committed revision");
            check(viewer.inbox.getLast().type() == Type.WAYPOINT_REMOVED, "visibility revocation delta");
            check(platform.await(backend.mutate(Operation.UPDATE, visible.id(), 1, PUBLIC, admin.id)).error().equals("conflict"), "stale revision");
            viewer.rights = 0;
            backend.refresh();
            check(viewer.inbox.getLast().type() == Type.FULL_SYNC && viewer.inbox.getLast().points().isEmpty(), "view revocation");
            var incompatible = new Peer(VIEW);
            backend.receive(incompatible, encode(new Packet(99, Type.HELLO, null, UUID.randomUUID(),
                    null, 0, 0, null, 0, 0, 0, null, 0, null, null, null)));
            check("incompatible".equals(incompatible.inbox.getLast().error()), "incompatible protocol");
            for (int i = 0; i < 50; i++) backend.receive(incompatible,
                    encode(Packet.client(Type.HELLO, null, UUID.randomUUID(), null, 0, null)));
            check(incompatible.inbox.size() <= 10, "rate limiting");
            check(backend.waypoints().stream().map(Point::id).distinct().count() == backend.waypoints().size(),
                    "same names have independent UUIDs");
            check(platform.await(backend.mutate(Operation.DELETE, secret.id(), 1, null, admin.id)).ok(), "trusted delete");
            check(changes.getFirst().operation() == Operation.CREATE
                    && changes.stream().anyMatch(change -> change.operation() == Operation.UPDATE)
                    && changes.getLast().operation() == Operation.DELETE, "trusted change listeners");
            unsubscribe.run();
            var commands = new Commands(backend);
            command(platform, commands, admin, "add \"Command Point\" 12 64 -3", "create OK");
            var commandPoint = backend.waypoints().stream()
                    .filter(point -> "Command Point".equals(point.data().name())).findFirst().orElseThrow();
            check(commands.suggest(admin, "info Command").contains("\"Command Point\""), "quoted name completion");
            command(platform, commands, admin, "move " + commandPoint.id() + " 17 70 21", "update OK");
            command(platform, commands, admin, "color " + commandPoint.id() + " #E5B966", "update OK");
            command(platform, commands, admin, "info " + commandPoint.id(), "17 70 21 #E5B966");
            command(platform, commands, admin, "remove " + commandPoint.id(), "delete OK");
            var reloaded = platform.await(backend.reload(admin));
            check(reloaded.ok(), "reload");
            Files.writeString(directory.resolve("waypoints.json"), "unexpected corruption");
            var failed = platform.await(backend.mutate(Operation.DELETE, visible.id(), 2, null, admin.id));
            check(!failed.ok() && backend.waypoints().contains(updated.point()), "failed write leaves authoritative state intact");
        } finally { cleanup(directory); }
    }

    private static void command(TestPlatform platform, Commands commands, Peer peer, String line, String expected) throws Exception {
        var response = new CompletableFuture<String>();
        commands.run(peer, line, 0, 64, 0, response::complete);
        check(platform.await(response).contains(expected), "command " + line);
    }

    private static UUID handshake(Server backend, Peer peer) {
        UUID nonce = UUID.randomUUID();
        backend.receive(peer, encode(Packet.client(Type.HELLO, null, nonce, null, 0, null)));
        Packet info = peer.inbox.getLast();
        check(info.type() == Type.SERVER_INFO && info.request().equals(nonce), "handshake");
        return info.session();
    }

    private static final class TestPlatform implements Server.Platform {
        final BlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable task) { main.add(task); }
        @Override public boolean validPosition(Draft draft) { return WORLD.equals(draft.world()); }
        @Override public void warn(String message) { System.out.println(message); }
        <T> T await(CompletableFuture<T> result) throws Exception {
            until(result::isDone);
            return result.get();
        }
        void until(java.util.function.BooleanSupplier ready) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!ready.getAsBoolean()) {
                Runnable task = main.poll(50, TimeUnit.MILLISECONDS);
                if (task != null) task.run();
                if (System.nanoTime() > deadline) throw new AssertionError("Server operation did not settle");
            }
        }
    }

    private static final class Peer implements Server.Peer {
        final UUID id = UUID.randomUUID();
        final List<Packet> inbox = new ArrayList<>();
        int rights;
        Peer(int rights) { this.rights = rights; }
        @Override public UUID id() { return id; }
        @Override public int rights() { return rights; }
        @Override public String world() { return WORLD; }
        @Override public boolean available() { return true; }
        @Override public void send(byte[] payload) {
            try { inbox.add(decode(payload)); } catch (IOException e) { throw new AssertionError(e); }
        }
    }

    private static void cleanup(Path directory) throws IOException {
        try (var entries = Files.walk(directory)) {
            for (Path entry : entries.sorted(Comparator.reverseOrder()).toList()) Files.delete(entry);
        }
    }
    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
    private static void rejected(Checked operation) throws Exception {
        try { operation.run(); } catch (IOException | IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid input accepted");
    }
    private interface Checked { void run() throws Exception; }
}
