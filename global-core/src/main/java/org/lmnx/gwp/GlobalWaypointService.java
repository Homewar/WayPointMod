package org.lmnx.gwp;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import static org.lmnx.gwp.Wire.*;

/** Trusted server API. Call mutations on the game thread. Completion and change events run on that thread. */
public interface GlobalWaypointService {
    enum Operation { CREATE, UPDATE, DELETE }
    record Change(Operation operation, Point before, Point after) {}
    record Result(Point point, String error) {
        public boolean ok() { return error == null; }
    }

    List<Point> waypoints();
    CompletableFuture<Result> mutate(Operation operation, UUID id, long revision, Draft draft, UUID author);
    Runnable subscribe(Consumer<Change> listener);
}
