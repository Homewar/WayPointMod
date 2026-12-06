package org.lmnx.gwp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

public final class Wire {
    public static final String CHANNEL = "globalwaypoint:main";
    public static final int VERSION = 1, MAX_BYTES = 16_384, MAX_POINTS = 1024, PAGE = 8;
    public static final int VIEW = 1, CREATE = 2, EDIT = 4, DELETE = 8, MANAGE = 16, RELOAD = 32;
    public static final int CAPABILITIES = 7; // revision checks, snapshot pages, restricted visibility
    public static final String[] NODES = {"view", "create", "edit", "delete", "manage", "reload"};
    static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    private Wire() {}

    public enum Type {
        HELLO, SERVER_INFO, PERMISSIONS, SYNC_REQUEST, FULL_SYNC, CREATE, UPDATE, DELETE,
        WAYPOINT_ADDED, WAYPOINT_UPDATED, WAYPOINT_REMOVED, RESULT, ERROR
    }

    public record Draft(String name, String world, int x, int y, int z, int color, String icon,
                        String description, Visibility visibility, boolean enabled) {}
    public enum Visibility { PUBLIC, MANAGERS }
    public record Point(UUID id, Draft data, UUID createdBy, String createdAt, String updatedAt, long revision) {}
    public record Packet(int version, Type type, UUID session, UUID request, UUID server, int rights,
                         int capabilities, String world, long sequence, int part, int parts,
                         UUID id, long revision, Draft draft, List<Point> points, String error) {
        public static Packet client(Type type, UUID session, UUID request, UUID id, long revision, Draft draft) {
            return new Packet(VERSION, type, session, request, null, 0, CAPABILITIES, null, 0,
                    0, 0, id, revision, draft, null, null);
        }
    }

    public static byte[] encode(Packet packet) {
        byte[] bytes = JSON.toJson(packet).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Packet too large");
        return bytes;
    }

    public static Packet decode(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IOException("Invalid packet size");
        try {
            var json = JSON.fromJson(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), JsonObject.class);
            var packet = JSON.fromJson(json, Packet.class);
            if (packet == null || packet.type == null) throw new IOException("Missing packet type");
            if (packet.type == Type.CREATE || packet.type == Type.UPDATE) {
                var draft = json.getAsJsonObject("draft");
                if (draft == null) throw new IOException("Missing waypoint data");
                for (String field : List.of("x", "y", "z", "color")) {
                    var value = draft.getAsJsonPrimitive(field);
                    if (value == null || !value.isNumber() || !value.getAsString().matches("-?[0-9]{1,10}"))
                        throw new IOException("Invalid waypoint number");
                    Integer.parseInt(value.getAsString());
                }
                var enabled = draft.getAsJsonPrimitive("enabled");
                if (enabled == null || !enabled.isBoolean()) throw new IOException("Invalid enabled field");
            }
            return packet;
        } catch (RuntimeException e) {
            throw new IOException("Malformed packet", e);
        }
    }

    public static void validate(Draft draft) {
        if (draft == null || !validText(draft.name(), 64) || draft.name().isBlank()
                || !validText(draft.description(), 256) || draft.world() == null
                || draft.world().length() > 128 || !draft.world().matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
                || Math.abs((long) draft.x()) > 29_999_984 || Math.abs((long) draft.z()) > 29_999_984
                || draft.y() < -4096 || draft.y() >= 4096 || draft.color() < 0 || draft.color() > 0xffffff
                || !"default".equals(draft.icon()) || draft.visibility() == null) {
            throw new IllegalArgumentException("invalid_waypoint");
        }
    }

    private static boolean validText(String value, int limit) {
        return value != null && value.length() <= limit && value.codePoints().noneMatch(c ->
                Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                        || Character.getType(c) == Character.SURROGATE || c == 167 || c == 0x2028 || c == 0x2029);
    }
}
