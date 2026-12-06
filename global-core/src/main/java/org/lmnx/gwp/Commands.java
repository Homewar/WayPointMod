package org.lmnx.gwp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import static org.lmnx.gwp.Wire.*;
import static org.lmnx.gwp.GlobalWaypointService.Operation;

public final class Commands {
    private static final Pattern ARG = Pattern.compile("\"((?:[^\"\\\\]|\\\\[\"\\\\])*)\"|([^\\s\"]+)");
    private final Server server;

    public Commands(Server server) { this.server = server; }

    public void run(Server.Peer peer, String line, int x, int y, int z, Consumer<String> message) {
        try {
            List<String> args = parse(line);
            if (args.isEmpty()) throw new IllegalArgumentException("Use /gwp add|remove|rename|move|color|list|info|reload");
            String action = args.getFirst().toLowerCase(Locale.ROOT);
            if (action.equals("reload")) {
                require(args, 1, "/gwp reload");
                server.reload(peer).thenAccept(result -> message.accept(result.ok() ? "Waypoints reloaded" : result.error()));
                return;
            }
            if ((peer.rights() & VIEW) == 0) throw new IllegalArgumentException("denied");
            var points = visible(peer);
            if (action.equals("list")) {
                require(args, 1, "/gwp list");
                message.accept(points.isEmpty() ? "No global waypoints" : points.stream().limit(50)
                        .map(p -> p.data().name() + " [" + p.id() + "]").collect(java.util.stream.Collectors.joining("\n"))
                        + (points.size() > 50 ? "\n+" + (points.size() - 50) : ""));
                return;
            }
            if (action.equals("add")) {
                String world = peer.world();
                int offset = 2;
                if (world == null) {
                    require(args, 6, "/gwp add <name> <world> <x> <y> <z>");
                    world = args.get(2);
                    offset = 3;
                } else if (args.size() != 2) require(args, 5, "/gwp add <name> [<x> <y> <z>]");
                var draft = new Draft(args.get(1), world,
                        args.size() == 2 ? x : coordinate(args, offset),
                        args.size() == 2 ? y : coordinate(args, offset + 1),
                        args.size() == 2 ? z : coordinate(args, offset + 2),
                        0xe5b966, "default", "", Visibility.PUBLIC, true);
                submit(peer, Operation.CREATE, null, draft, message);
                return;
            }
            if (args.size() < 2) throw new IllegalArgumentException("Specify a waypoint name or UUID");
            Point point = lookup(points, args.get(1));
            Draft d = point.data();
            if (action.equals("info")) {
                require(args, 2, "/gwp info <name-or-id>");
                message.accept("%s [%s] %s %d %d %d #%06X r%d %s %s %s".formatted(d.name(), point.id(), d.world(),
                        d.x(), d.y(), d.z(), d.color(), point.revision(), d.visibility(), d.enabled() ? "enabled" : "disabled",
                        d.description()));
                return;
            }
            if (action.equals("remove")) {
                require(args, 2, "/gwp remove <name-or-id>");
                submit(peer, Operation.DELETE, point, null, message);
                return;
            }
            Draft changed;
            switch (action) {
                case "rename" -> {
                    require(args, 3, "/gwp rename <name-or-id> <new-name>");
                    changed = new Draft(args.get(2), d.world(), d.x(), d.y(), d.z(), d.color(), d.icon(), d.description(), d.visibility(), d.enabled());
                }
                case "move" -> {
                    require(args, 5, "/gwp move <name-or-id> <x> <y> <z>");
                    changed = new Draft(d.name(), d.world(), coordinate(args, 2), coordinate(args, 3), coordinate(args, 4),
                            d.color(), d.icon(), d.description(), d.visibility(), d.enabled());
                }
                case "color" -> {
                    require(args, 3, "/gwp color <name-or-id> <hex>");
                    if (!args.get(2).matches("#?[0-9a-fA-F]{6}")) throw new IllegalArgumentException("Expected six HEX digits");
                    changed = new Draft(d.name(), d.world(), d.x(), d.y(), d.z(),
                            Integer.parseInt(args.get(2).replace("#", ""), 16), d.icon(), d.description(), d.visibility(), d.enabled());
                }
                default -> throw new IllegalArgumentException("Unknown /gwp subcommand");
            }
            submit(peer, Operation.UPDATE, point, changed, message);
        } catch (IllegalArgumentException e) {
            message.accept(e.getMessage());
        }
    }

    public List<String> suggest(Server.Peer peer, String input) {
        int split = input.indexOf(' ');
        if (split < 0) {
            var commands = new ArrayList<String>();
            int rights = peer.rights();
            if ((rights & VIEW) != 0) {
                commands.addAll(List.of("list", "info"));
                if ((rights & (CREATE | MANAGE)) != 0) commands.add("add");
                if ((rights & (DELETE | MANAGE)) != 0) commands.add("remove");
                if ((rights & (EDIT | MANAGE)) != 0) commands.addAll(List.of("rename", "move", "color"));
            }
            if ((rights & RELOAD) != 0) commands.add("reload");
            return commands.stream().filter(s -> s.startsWith(input)).toList();
        }
        String action = input.substring(0, split);
        int permission = switch (action) {
            case "info" -> VIEW;
            case "remove" -> DELETE;
            case "rename", "move", "color" -> EDIT;
            default -> 0;
        };
        if (permission == 0) return List.of();
        String prefix = input.substring(split + 1).toLowerCase(Locale.ROOT);
        String namePrefix = prefix.startsWith("\"") ? prefix.substring(1) : prefix;
        return visible(peer).stream().filter(p -> permission == VIEW || Server.canChange(p, peer.id(), peer.rights(), permission))
                .flatMap(p -> {
                    var matches = new ArrayList<String>(2);
                    if (p.id().toString().startsWith(prefix)) matches.add(p.id().toString());
                    if (p.data().name().toLowerCase(Locale.ROOT).startsWith(namePrefix)) matches.add(quote(p.data().name()));
                    return matches.stream();
                }).distinct().limit(100).toList();
    }

    private List<Point> visible(Server.Peer peer) {
        int rights = peer.rights();
        return server.waypoints().stream().filter(p -> Server.visible(p, peer.id(), rights)).toList();
    }

    private void submit(Server.Peer peer, Operation operation, Point point, Draft draft, Consumer<String> message) {
        server.mutateAs(peer, operation, point == null ? null : point.id(), point == null ? 0 : point.revision(), draft)
                .thenAccept(result -> message.accept(result.ok() ? "Waypoint " + operation.name().toLowerCase(Locale.ROOT)
                        + " OK" + (result.point() == null ? "" : " [" + result.point().id() + "]") : result.error()));
    }

    private static Point lookup(List<Point> points, String key) {
        for (Point point : points) if (point.id().toString().equalsIgnoreCase(key)) return point;
        var matches = points.stream().filter(p -> p.data().name().equalsIgnoreCase(key)).toList();
        if (matches.size() != 1) throw new IllegalArgumentException(matches.isEmpty() ? "Waypoint not found"
                : "Ambiguous waypoint. Use UUID: " + matches.stream().map(p -> p.id().toString()).toList());
        return matches.getFirst();
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static List<String> parse(String line) {
        var matcher = ARG.matcher(line);
        var args = new ArrayList<String>();
        int end = 0;
        while (matcher.find()) {
            if (!line.substring(end, matcher.start()).isBlank() || (end != 0 && end == matcher.start()))
                throw new IllegalArgumentException("Invalid quoting");
            args.add(matcher.group(1) == null ? matcher.group(2) : matcher.group(1).replaceAll("\\\\([\"\\\\])", "$1"));
            end = matcher.end();
        }
        if (!line.substring(end).isBlank()) throw new IllegalArgumentException("Unclosed quotation");
        return args;
    }

    private static int coordinate(List<String> args, int index) { return Integer.parseInt(args.get(index)); }
    private static void require(List<String> args, int count, String usage) {
        if (args.size() != count) throw new IllegalArgumentException(usage);
    }
}
