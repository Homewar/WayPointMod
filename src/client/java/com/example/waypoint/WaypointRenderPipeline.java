package com.example.waypoint;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.util.OptionalDouble;
import java.util.Optional;

public final class WaypointRenderPipeline implements AutoCloseable {
    private static final WaypointRenderPipeline INSTANCE = new WaypointRenderPipeline();
    private WaypointRenderPipeline() {}

    public static WaypointRenderPipeline getInstance() {
        return INSTANCE;
    }

    // Small depth-tested pointers; the locator handles long-distance navigation.
    private static final RenderPipeline BLOCK_POINTER = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath(WaypointMod.MOD_ID, "pipeline/block_pointer"))
                    .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .withCull(false)
                    .build()
    );

    private static final ByteBufferBuilder ALLOCATOR = new ByteBufferBuilder(RenderType.SMALL_BUFFER_SIZE);
    private static final Vector4f COLOR_MODULATOR = new Vector4f(1f, 1f, 1f, 1f);
    private static final Matrix4f IDENTITY_TEX = new Matrix4f(); // identity

    private BufferBuilder buffer;
    private MappableRingBuffer vertexBuffer;
    private MappableRingBuffer indexBuffer;

    public static void init() {
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(INSTANCE::extractAndDraw);
    }

    private void extractAndDraw(LevelRenderContext context) {
        renderWaypoints(context);

        if (buffer != null) {
            drawPointer(Minecraft.getInstance(), BLOCK_POINTER);
        }
    }

    private void renderWaypoints(LevelRenderContext context) {
        Minecraft mc = Minecraft.getInstance();
        if (!WaypointStorage.isEnabled() || mc.player == null || mc.level == null
                || mc.gui.hud.isHidden()) return;

        PoseStack poseStack = context.poseStack();
        if (poseStack == null) return;
        Vec3 camera = mc.gameRenderer.mainCamera().position();
        poseStack.pushPose();
        try {
            poseStack.translate(-camera.x, -camera.y, -camera.z);
            Matrix4f matrix = poseStack.last().pose();
            for (var waypoint : WaypointStorage.listForCurrent(mc)) {
                double x = waypoint.x + 0.5;
                double z = waypoint.z + 0.5;
                double distance = mc.player.position().distanceTo(new Vec3(x, waypoint.y, z));
                if (distance >= 24.0) continue;
                float fade = (float) Math.min(1.0, (24.0 - distance) / 8.0);
                if (buffer == null) {
                    buffer = new BufferBuilder(ALLOCATOR, BLOCK_POINTER.getPrimitiveTopology(),
                            BLOCK_POINTER.getVertexFormatBinding(0));
                }
                // The tip stays fixed over the saved block, so adjacent blocks remain unambiguous.
                double tipY = waypoint.y + 1.08;
                double topY = tipY + 0.22;
                double radius = 0.14;
                int red = (waypoint.color >> 16) & 255;
                int green = (waypoint.color >> 8) & 255;
                int blue = waypoint.color & 255;
                // Four shaded faces form a tiny downward pointer, without particles or a beam.
                for (int face = 0; face < 4; face++) {
                    double angle = face * Math.PI / 2;
                    double nextAngle = angle + Math.PI / 2;
                    float shade = 0.65f + face * 0.10f;
                    vertex(matrix, x + Math.cos(angle) * radius, topY, z + Math.sin(angle) * radius,
                            red, green, blue, shade, fade);
                    vertex(matrix, x + Math.cos(nextAngle) * radius, topY, z + Math.sin(nextAngle) * radius,
                            red, green, blue, shade, fade);
                    vertex(matrix, x, tipY, z, red, green, blue, shade, fade);
                    vertex(matrix, x, tipY, z, red, green, blue, shade, fade);
                }
                for (int corner = 3; corner >= 0; corner--) {
                    double angle = corner * Math.PI / 2;
                    vertex(matrix, x + Math.cos(angle) * radius, topY, z + Math.sin(angle) * radius,
                            red, green, blue, 1.0f, fade);
                }
            }
        } finally {
            poseStack.popPose();
        }
    }

    private void vertex(Matrix4f matrix, double x, double y, double z,
                        int red, int green, int blue, float shade, float fade) {
        // A small neutral lift keeps very dark saved colors visible.
        buffer.addVertex(matrix, (float) x, (float) y, (float) z).setColor(
                (int) ((red * 0.8f + 40) * shade),
                (int) ((green * 0.8f + 40) * shade),
                (int) ((blue * 0.8f + 40) * shade), (int) (230 * fade));
    }
    // ---------- upload + draw ----------

    private void drawPointer(Minecraft client, RenderPipeline pipeline) {
        MeshData mesh = buffer.buildOrThrow();
        MeshData.DrawState drawState = mesh.drawState();
        VertexFormat format = drawState.format();

        GpuBuffer vertices = upload(drawState, format, mesh);
        draw(client, pipeline, mesh, drawState, vertices);

        vertexBuffer.rotate();
        indexBuffer.rotate();
        buffer = null;
    }

    private GpuBuffer upload(MeshData.DrawState drawState, VertexFormat format, MeshData mesh) {
        int bytes = drawState.vertexCount() * format.getVertexSize();

        if (vertexBuffer == null || vertexBuffer.size() < bytes) {
            if (vertexBuffer != null) vertexBuffer.close();
            vertexBuffer = new MappableRingBuffer(
                    () -> WaypointMod.MOD_ID + " waypoint pipeline",
                    GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_MAP_WRITE,
                    bytes
            );
        }

        try (GpuBufferSlice.MappedView mapped = vertexBuffer.currentBuffer()
                .slice(0, mesh.vertexBuffer().remaining()).map(false, true)) {
            MemoryUtil.memCopy(mesh.vertexBuffer(), mapped.data());
        }

        return vertexBuffer.currentBuffer();
    }

    private void draw(
            Minecraft client,
            RenderPipeline pipeline,
            MeshData mesh,
            MeshData.DrawState drawState,
            GpuBuffer vertices
    ) {
        mesh.sortQuads(ALLOCATOR, RenderSystem.getProjectionType().vertexSorting());
        int indexBytes = mesh.indexBuffer().remaining();
        if (indexBuffer == null || indexBuffer.size() < indexBytes) {
            if (indexBuffer != null) indexBuffer.close();
            indexBuffer = new MappableRingBuffer(
                    () -> WaypointMod.MOD_ID + " waypoint indices",
                    GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_MAP_WRITE,
                    indexBytes);
        }
        try (GpuBufferSlice.MappedView mapped = indexBuffer.currentBuffer()
                .slice(0, indexBytes).map(false, true)) {
            MemoryUtil.memCopy(mesh.indexBuffer(), mapped.data());
        }

        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
                .writeTransform(RenderSystem.getModelViewMatrixCopy(), COLOR_MODULATOR, new Vector3f(), IDENTITY_TEX);

        try (RenderPass pass = RenderSystem.getDevice()
                .createCommandEncoder()
                .createRenderPass(
                        () -> WaypointMod.MOD_ID + " waypoint render",
                        client.gameRenderer.mainRenderTarget().getColorTextureView(),
                        Optional.empty(),
                        client.gameRenderer.mainRenderTarget().getDepthTextureView(),
                        OptionalDouble.empty()
                )) {

            pass.setPipeline(pipeline);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);

            pass.setVertexBuffer(0, vertices.slice());
            pass.setIndexBuffer(indexBuffer.currentBuffer(), drawState.indexType());
            pass.drawIndexed(drawState.indexCount(), 1, 0, 0, 0);
        }

        mesh.close();
    }

    @Override
    public void close() {
        ALLOCATOR.close();
        if (indexBuffer != null) {
            indexBuffer.close();
            indexBuffer = null;
        }
        if (vertexBuffer != null) {
            vertexBuffer.close();
            vertexBuffer = null;
        }
    }
}
