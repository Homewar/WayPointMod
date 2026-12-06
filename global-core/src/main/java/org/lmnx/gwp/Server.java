package org.lmnx.gwp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.lmnx.gwp.Wire.*;

public final class Server implements GlobalWaypointService, AutoCloseable {
    public static final UUID CONSOLE = new UUID(0, 0);
    public interface Peer {
        UUID id();
        int rights();
        String world();
        boolean available();
        void send(byte[] payload);
    }
    public interface Platform {
        void execute(Runnable task);
        boolean validPosition(Draft draft);
        void warn(String message);
    }
    private final Platform platform;
    private final JsonRepository repository;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Bucket> rates = new HashMap<>();
    private final Set<Consumer<Change>> listeners = new LinkedHashSet<>();
    private final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
    private volatile JsonRepository.State state;
    private boolean busy;
    private boolean closed;

    private static final class Bucket {
        long start = System.nanoTime();
        int requests;
        boolean allow() {
            long now = System.nanoTime();
            if (now - start >= 1_000_000_000L) { start = now; requests = 0; }
            if (requests >= 10) return false;
            requests++;
            return true;
        }
    }

    private static final class Session {
        final UUID id = UUID.randomUUID();
        final Peer peer;
        final Map<UUID, Result> results = new LinkedHashMap<>();
        final Set<UUID> pending = new HashSet<>();
        long sequence;
        int rights;
        String world;
        boolean subscribed;
        final Map<UUID, Point> visible = new HashMap<>();

        Session(Peer peer) {
            this.peer = peer;
            rights = peer.rights();
            world = peer.world();
        }
    }

    public Server(Path directory, Platform platform) {
        this.platform = platform;
        repository = new JsonRepository(directory);
        busy = true;
        io.execute(() -> {
            try {
                var loaded = repository.load();
                platform.execute(() -> { if (!closed) state = loaded; next(); });
            } catch (IOException e) {
                platform.warn("Global waypoint storage unavailable: " + e.getMessage());
                platform.execute(this::next);
            }
        });
    }

    @Override public List<Point> waypoints() {
        var current = state;
        return current == null ? List.of() : current.points();
    }

    public static boolean visible(Point point, UUID viewer, int rights) {
        return (rights & VIEW) != 0 && (point.data().visibility() == Visibility.PUBLIC
                || (rights & MANAGE) != 0 || point.createdBy().equals(viewer));
    }

    public static boolean canChange(Point point, UUID actor, int rights, int ownPermission) {
        return (rights & VIEW) != 0 && ((rights & MANAGE) != 0
                || (rights & ownPermission) != 0 && point.createdBy().equals(actor));
    }

    public void receive(Peer peer, byte[] payload) {
        if (closed || !peer.available() || !rates.computeIfAbsent(peer.id(), ignored -> new Bucket()).allow()) return;
        Packet packet;
        try { packet = decode(payload); } catch (IOException ignored) { return; }
        if (packet.type() == Type.HELLO) {
            if (state == null) return;
            Session session = sessions.get(peer.id());
            if (session == null) {
                session = new Session(peer);
                sessions.put(peer.id(), session);
            }
            send(session, Type.SERVER_INFO, packet.request(), null, 0, 0, null,
                    packet.version() == VERSION ? null : "incompatible");
            return;
        }
        Session session = sessions.get(peer.id());
        if (session == null || !session.id.equals(packet.session()) || packet.version() != VERSION) return;
        updateContext(session);
        switch (packet.type()) {
            case SYNC_REQUEST -> snapshot(session);
            case CREATE, UPDATE, DELETE -> mutation(session, packet);
            default -> send(session, Type.ERROR, packet.request(), null, 0, 0, null, "unexpected_packet");
        }
    }

    public void disconnect(UUID player) { sessions.remove(player); rates.remove(player); }

    public void refresh() {
        for (var session : List.copyOf(sessions.values())) {
            if (session.peer.available()) updateContext(session);
        }
    }

    private void updateContext(Session session) {
        int rights = session.peer.rights();
        String world = session.peer.world();
        if (rights == session.rights && Objects.equals(world, session.world)) return;
        boolean changedRights = rights != session.rights;
        session.rights = rights;
        session.world = world;
        send(session, Type.PERMISSIONS, null, null, 0, 0, null, null);
        if (session.subscribed && changedRights) snapshot(session);
    }

    private void snapshot(Session session) {
        session.subscribed = true;
        session.visible.clear();
        var points = waypoints().stream().filter(p -> visible(p, session.peer.id(), session.rights)).toList();
        points.forEach(p -> session.visible.put(p.id(), p));
        UUID snapshot = UUID.randomUUID();
        int pages = Math.max(1, (points.size() + PAGE - 1) / PAGE);
        for (int page = 0; page < pages; page++) {
            int from = page * PAGE;
            send(session, Type.FULL_SYNC, snapshot, null, page, pages,
                    points.subList(from, Math.min(points.size(), from + PAGE)), null);
        }
    }

    private void mutation(Session session, Packet packet) {
        UUID request = packet.request();
        if (request == null || session.pending.contains(request)) return;
        Result prior = session.results.get(request);
        if (prior != null) {
            result(session, request, prior);
            return;
        }
        // Never evict successful request IDs during a session and permit a replay to mutate twice.
        if (session.results.size() + session.pending.size() >= 8192) {
            result(session, request, new Result(null, "session_limit"));
            return;
        }
        session.pending.add(request);
        Operation operation = Operation.valueOf(packet.type().name());
        enqueue(() -> {
            if (sessions.get(session.peer.id()) != session || !session.peer.available()) return new Result(null, "disconnected");
            Point original = find(packet.id());
            if (!allowed(operation, original, session.peer.id(), session.peer.rights())) return new Result(null, "denied");
            if (operation != Operation.DELETE && (packet.draft() == null || !Objects.equals(packet.draft().world(),
                    operation == Operation.CREATE ? session.peer.world() : original.data().world())))
                return new Result(null, "invalid_world_or_position");
            return apply(operation, packet.id(), packet.revision(), packet.draft(), session.peer.id());
        }).thenAccept(result -> {
            session.pending.remove(request);
            session.results.put(request, result);
            if (sessions.get(session.peer.id()) == session && session.peer.available()) result(session, request, result);
        });
    }

    private void result(Session session, UUID request, Result result) {
        Point point = result.point() == null ? null : find(result.point().id());
        var points = point != null && visible(point, session.peer.id(), session.peer.rights())
                ? List.of(point) : null;
        send(session, Type.RESULT, request, null, 0, 0, points, result.error());
    }

    private void send(Session session, Type type, UUID request, UUID id, int part, int parts,
                      List<Point> points, String error) {
        if (!session.peer.available()) return;
        try {
            session.peer.send(encode(new Packet(VERSION, type, session.id, request, state.server(),
                    session.rights, CAPABILITIES, session.world, session.sequence, part, parts,
                    id, state.revision(), null, points, error)));
        } catch (RuntimeException e) {
            platform.warn("Could not send global waypoint packet: " + e.getMessage());
        }
    }

    private Point find(UUID id) {
        if (id == null) return null;
        return waypoints().stream().filter(p -> id.equals(p.id())).findFirst().orElse(null);
    }

    private static boolean allowed(Operation operation, Point point, UUID actor, int rights) {
        if (operation == Operation.CREATE) return (rights & VIEW) != 0 && (rights & (CREATE | MANAGE)) != 0;
        return point != null && canChange(point, actor, rights, operation == Operation.DELETE ? DELETE : EDIT);
    }

    public CompletableFuture<Result> mutateAs(Peer peer, Operation operation, UUID id, long revision, Draft draft) {
        return enqueue(() -> allowed(operation, find(id), peer.id(), peer.rights())
                ? apply(operation, id, revision, draft, peer.id()) : new Result(null, "denied"));
    }

    @Override public CompletableFuture<Result> mutate(Operation operation, UUID id, long revision, Draft draft, UUID author) {
        return enqueue(() -> apply(operation, id, revision, draft, author == null ? CONSOLE : author));
    }

    @Override public Runnable subscribe(Consumer<Change> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    private record Write(JsonRepository.State state, Change change, Result result) {}

    private Object apply(Operation operation, UUID id, long revision, Draft draft, UUID author) {
        Point before = find(id);
        if (operation != Operation.CREATE && before == null) return new Result(null, "not_found");
        if (before != null && before.revision() != revision) return new Result(before, "conflict");
        if (operation != Operation.DELETE) {
            try { validate(draft); } catch (IllegalArgumentException e) { return new Result(null, e.getMessage()); }
            if (!platform.validPosition(draft)) return new Result(null, "invalid_world_or_position");
        }
        var records = new ArrayList<>(waypoints());
        if (operation == Operation.CREATE && records.size() >= MAX_POINTS) return new Result(null, "limit");
        String now = Instant.now().toString();
        Point after = switch (operation) {
            case CREATE -> new Point(UUID.randomUUID(), draft, author, now, now, 1);
            case UPDATE -> new Point(id, draft, before.createdBy(), before.createdAt(), now, before.revision() + 1);
            case DELETE -> null;
        };
        if (before != null) records.remove(before);
        if (after != null) records.add(after);
        return new Write(new JsonRepository.State(1, state.server(), state.revision() + 1, List.copyOf(records)),
                new Change(operation, before, after), new Result(after, null));
    }

    private CompletableFuture<Result> enqueue(Supplier<Object> prepare) {
        var future = new CompletableFuture<Result>();
        if (closed || jobs.size() >= 128) return CompletableFuture.completedFuture(new Result(null, "busy"));
        jobs.add(() -> {
            if (state == null) { future.complete(new Result(null, "storage_unavailable")); next(); return; }
            Object prepared;
            try { prepared = prepare.get(); }
            catch (RuntimeException e) {
                platform.warn("Global waypoint operation failed: " + e.getMessage());
                future.complete(new Result(null, "internal_error")); next(); return;
            }
            if (prepared instanceof Result result) { future.complete(result); next(); return; }
            Write write = (Write) prepared;
            io.execute(() -> {
                try {
                    repository.save(write.state);
                    platform.execute(() -> {
                        if (closed) return;
                        state = write.state;
                        publish(write.change);
                        future.complete(write.result);
                        next();
                    });
                } catch (IOException e) {
                    platform.warn("Global waypoint save failed: " + e.getMessage());
                    platform.execute(() -> { future.complete(new Result(null, "storage_error")); next(); });
                }
            });
        });
        if (!busy) next();
        return future;
    }

    private void publish(Change change) {
        Point before = change.before(), after = change.after();
        UUID id = after == null ? before.id() : after.id();
        for (var session : List.copyOf(sessions.values())) {
            updateContext(session);
            if (!session.subscribed) continue;
            Point previous = session.visible.get(id);
            Point current = after != null && visible(after, session.peer.id(), session.rights) ? after : null;
            if (Objects.equals(previous, current)) continue;
            session.sequence++;
            if (current == null) {
                session.visible.remove(id);
                send(session, Type.WAYPOINT_REMOVED, null, id, 0, 0, null, null);
            } else {
                session.visible.put(id, current);
                send(session, previous == null ? Type.WAYPOINT_ADDED : Type.WAYPOINT_UPDATED,
                        null, id, 0, 0, List.of(current), null);
            }
        }
        for (var listener : List.copyOf(listeners)) {
            try { listener.accept(change); }
            catch (RuntimeException e) { platform.warn("Waypoint listener failed: " + e.getMessage()); }
        }
    }

    public CompletableFuture<Result> reload(Peer peer) {
        var future = new CompletableFuture<Result>();
        if (closed || jobs.size() >= 128) return CompletableFuture.completedFuture(new Result(null, "busy"));
        jobs.add(() -> {
            if ((peer.rights() & RELOAD) == 0) { future.complete(new Result(null, "denied")); next(); return; }
            io.execute(() -> {
                try {
                    var loaded = repository.load();
                    platform.execute(() -> {
                        if (closed) return;
                        state = loaded;
                        for (var previous : List.copyOf(sessions.values())) {
                            var replacement = new Session(previous.peer);
                            sessions.put(previous.peer.id(), replacement);
                            send(replacement, Type.SERVER_INFO, previous.id, null, 0, 0, null, null);
                        }
                        future.complete(new Result(null, null));
                        next();
                    });
                } catch (IOException e) {
                    platform.warn("Waypoint reload failed: " + e.getMessage());
                    platform.execute(() -> { future.complete(new Result(null, "storage_error")); next(); });
                }
            });
        });
        if (!busy) next();
        return future;
    }

    private void next() {
        Runnable job = closed ? null : jobs.poll();
        busy = job != null;
        if (job != null) job.run();
    }

    @Override public void close() {
        closed = true;
        sessions.clear();
        jobs.clear();
        io.shutdown();
        try { if (!io.awaitTermination(15, TimeUnit.SECONDS)) platform.warn("Waypoint I/O still running at shutdown"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
