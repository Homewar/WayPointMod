package com.example.waypoint;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class WaypointBannerModel {
    private static final String RESOURCE = "/assets/waypointmod/waypoint_banner.json";
    private static final double BLOCKBENCH_UNIT = 1.0 / 16.0;
    private static final List<Face> FACES = load();

    private WaypointBannerModel() {}

    static void draw(VertexConsumer consumer, Matrix4f matrix, double x, double y, double z,
                     double facing, double phase, int waypointColor, float fade, int lowerLight, int upperLight) {
        double normalX = Math.cos(facing);
        double normalZ = Math.sin(facing);
        double anchorY = y + 1.22 + 0.045 * Math.sin(phase * 2);
        int alpha = (int) (255 * fade);
        int clothColor = ARGB.srgbLerp(0.10f, waypointColor, 0xFFE5D3EB);
        for (var face : FACES) {
            int color = face.cloth ? clothColor : 0xFFFFFF;
            for (var vertex : face.vertices) {
                Vec3 point = vertex.position;
                double depth = point.z;
                if (face.cloth) {
                    double drop = Math.max(0, -point.y - 0.04);
                    depth += drop * (0.068 * Math.sin(phase * 3 + point.x * 17 - drop * 5)
                            + 0.029 * Math.sin(phase * 2 + drop * 10));
                }
                consumer.addVertex(matrix,
                        (float) (x + point.x * normalZ + depth * normalX),
                        (float) (anchorY + point.y),
                        (float) (z - point.x * normalX + depth * normalZ))
                        .setUv(vertex.u, vertex.v)
                        .setLight(point.y < -0.22 ? lowerLight : upperLight)
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setNormal((float) (face.normal.x * normalZ + face.normal.z * normalX), (float) face.normal.y,
                                (float) (-face.normal.x * normalX + face.normal.z * normalZ))
                        .setColor(ARGB.red(color), ARGB.green(color), ARGB.blue(color), alpha);
            }
        }
    }

    private static List<Face> load() {
        var stream = WaypointBannerModel.class.getResourceAsStream(RESOURCE);
        if (stream == null) throw new IllegalStateException("Missing banner model " + RESOURCE);
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            var model = JsonParser.parseReader(reader).getAsJsonObject();
            var resolution = model.getAsJsonObject("resolution");
            float width = resolution.get("width").getAsFloat();
            float height = resolution.get("height").getAsFloat();

            var faces = new ArrayList<Face>();
            for (var entry : model.getAsJsonArray("elements")) {
                var mesh = entry.getAsJsonObject();
                String name = mesh.get("name").getAsString();
                if (name.equals("Cloth back")) continue; // Only the front is needed for a camera-facing banner.
                boolean cloth = name.equals("Cloth front");
                var origin = point(mesh.getAsJsonArray("origin"));
                var positions = mesh.getAsJsonObject("vertices");
                for (var value : mesh.getAsJsonObject("faces").asMap().values()) {
                    var face = value.getAsJsonObject();
                    var ids = face.getAsJsonArray("vertices");
                    var coordinates = face.getAsJsonObject("uv");
                    var vertices = new Vertex[4];
                    for (int i = 0; i < vertices.length; i++) {
                        String id = ids.get(Math.min(i, ids.size() - 1)).getAsString();
                        var uv = coordinates.getAsJsonArray(id);
                        vertices[i] = new Vertex(point(positions.getAsJsonArray(id)).add(origin),
                                uv.get(0).getAsFloat() / width, uv.get(1).getAsFloat() / height);
                    }
                    Vec3 corner = vertices[0].position;
                    Vec3 normal = vertices[1].position.subtract(corner).cross(vertices[2].position.subtract(corner)).normalize();
                    faces.add(new Face(vertices, cloth, normal));
                }
            }
            return List.copyOf(faces);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not read " + RESOURCE, ex);
        }
    }

    private static Vec3 point(JsonArray coordinates) {
        return new Vec3(coordinates.get(0).getAsDouble(), coordinates.get(1).getAsDouble(),
                coordinates.get(2).getAsDouble()).scale(BLOCKBENCH_UNIT);
    }

    private record Face(Vertex[] vertices, boolean cloth, Vec3 normal) {}

    private record Vertex(Vec3 position, float u, float v) {}
}
