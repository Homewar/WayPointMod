package org.lmnx.gwp;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import static org.lmnx.gwp.Wire.*;

final class JsonRepository {
    record State(int schema, UUID server, long revision, List<Point> points) {}
    private final Path file;
    private final Path backup;

    JsonRepository(Path directory) {
        file = directory.resolve("waypoints.json");
        backup = directory.resolve("waypoints.json.bak");
    }

    State load() throws IOException {
        if (!Files.exists(file) && !Files.exists(backup)) {
            State state = new State(1, UUID.randomUUID(), 0, List.of());
            save(state);
            return state;
        }
        try {
            return read(file);
        } catch (IOException primary) {
            try {
                State state = read(backup);
                write(file, Files.readString(backup));
                return state;
            } catch (IOException fallback) {
                primary.addSuppressed(fallback);
                throw primary;
            }
        }
    }

    private State read(Path path) throws IOException {
        if (Files.size(path) > 4_000_000) throw new IOException("Waypoint storage exceeds limit");
        try {
            State state = JSON.fromJson(Files.readString(path), State.class);
            if (state.schema != 1 || state.server == null || state.revision < 0 || state.points.size() > MAX_POINTS)
                throw new IllegalArgumentException();
            var ids = new HashSet<UUID>();
            for (Point point : state.points) {
                validate(point.data());
                if (point.id() == null || !ids.add(point.id()) || point.revision() < 1
                        || point.createdBy() == null || point.createdAt() == null || point.updatedAt() == null)
                    throw new IllegalArgumentException();
            }
            return new State(1, state.server, state.revision, List.copyOf(state.points));
        } catch (RuntimeException e) {
            throw new IOException("Invalid waypoint storage " + path.getFileName(), e);
        }
    }

    void save(State state) throws IOException {
        if (Files.exists(file)) {
            read(file);
            write(backup, Files.readString(file));
        }
        write(file, JSON.toJson(state));
    }

    private static void write(Path target, String contents) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), "waypoints-", ".tmp");
        try {
            Files.writeString(temp, contents);
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
