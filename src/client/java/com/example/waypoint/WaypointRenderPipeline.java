package com.example.waypoint;

import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.util.OptionalDouble;
import java.util.Optional;

public final class WaypointRenderPipeline implements AutoCloseable {
    static final double MARKER_RANGE = 24.0;
    private static final WaypointRenderPipeline INSTANCE = new WaypointRenderPipeline();
    private WaypointRenderPipeline() {}

    public static WaypointRenderPipeline getInstance() {
        return INSTANCE;
    }

    private static final Identifier BANNER_TEXTURE = Identifier.fromNamespaceAndPath(
            WaypointMod.MOD_ID, "textures/entity/waypoint_banner.png");
    // Reserve a white tile in the atlas for the solid-colored lines of the ground ring.
    private static final float SOLID_U = 122f / 128f;
    private static final float SOLID_V = 58f / 128f;

    // Depth-tested geometry stays anchored to the target block.
    private static final RenderPipeline BLOCK_POINTER = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath(WaypointMod.MOD_ID, "pipeline/block_pointer"))
                    .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER2)
                    .withVertexShader(Identifier.fromNamespaceAndPath(WaypointMod.MOD_ID, "core/waypoint_banner"))
                    .withFragmentShader(Identifier.fromNamespaceAndPath(WaypointMod.MOD_ID, "core/waypoint_banner"))
                    .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP)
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
    private double phase;

    public static void init() {
        LevelRenderEvents.COLLECT_SUBMITS.register(INSTANCE::submitNames);
        // The classic transparency pass is still open during AFTER_TRANSLUCENT_FEATURES.
        LevelRenderEvents.END_MAIN.register(INSTANCE::extractAndDraw);
    }

    private void submitNames(LevelRenderContext context) {
        phase = (System.nanoTime() % 6_000_000_000L) / 6_000_000_000.0 * Math.TAU;
        Minecraft mc = Minecraft.getInstance();
        if (!WaypointStorage.isEnabled() || mc.player == null || mc.level == null || mc.gui.hud.isHidden()) return;

        var camera = mc.gameRenderer.mainCamera();
        var position = camera.position();
        var pose = context.poseStack();
        for (var waypoint : WaypointStorage.listForCurrent(mc)) {
            double x = waypoint.x + 0.5;
            double z = waypoint.z + 0.5;
            float fade = distanceFade(mc, x, waypoint.y, z);
            if (fade <= 0 || waypoint.name == null || waypoint.name.isBlank()) continue;

            var name = Component.literal(waypoint.name);
            pose.pushPose();
            pose.translate(x - position.x, waypoint.y + 2.46 + 0.045 * Math.sin(phase * 2) - position.y, z - position.z);
            pose.rotate(camera.rotation());
            pose.scale(0.015f, -0.015f, 0.015f);
            context.submitNodeCollector().submitText(pose, -mc.font.width(name) / 2f, -9,
                    name.getVisualOrderText(), true, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT,
                    ARGB.color(fade, 0xFFFFFF), ARGB.color(0.42f * fade, 0), 0);
            pose.popPose();
        }
    }

    private static float distanceFade(Minecraft mc, double x, int y, double z) {
        double distance = mc.player.position().distanceTo(new Vec3(x, y, z));
        return (float) Math.clamp((MARKER_RANGE - distance) / 8.0, 0.0, 1.0);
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
                float fade = distanceFade(mc, x, waypoint.y, z);
                if (fade <= 0) continue;
                if (buffer == null) {
                    buffer = new BufferBuilder(ALLOCATOR, BLOCK_POINTER.getPrimitiveTopology(),
                            BLOCK_POINTER.getVertexFormatBinding(0));
                }
                double baseY = waypoint.y + 1.035;
                double facing = Math.atan2(camera.z - z, camera.x - x);
                int lowerLight = LightCoordsUtil.getLightCoords(mc.level, BlockPos.containing(x, baseY + 0.55, z));
                int upperLight = LightCoordsUtil.getLightCoords(mc.level, BlockPos.containing(x, baseY + 1.40, z));
                WaypointBannerModel.draw(buffer, matrix, x, baseY, z, facing, phase, waypoint.color, fade,
                        lowerLight, upperLight);

                BlockPos pos = new BlockPos(waypoint.x, waypoint.y, waypoint.z);
                var shape = mc.level.getBlockState(pos).getCollisionShape(mc.level, pos);
                if (!shape.isEmpty()) {
                    double surfaceY = waypoint.y + shape.max(Direction.Axis.Y) + 0.035;
                    drawRing(matrix, x, surfaceY, z, waypoint.color, fade);
                }
            }
        } finally {
            poseStack.popPose();
        }
    }

    private void drawRing(Matrix4f matrix, double x, double y, double z, int color, float fade) {
        // Gaps in the outer ring leave a clear center and form four cardinal marks.
        int segments = 32;
        int rim = ARGB.srgbLerp(0.25f, color, 0xFFFFE6B5);
        int etching = ARGB.srgbLerp(0.38f, color, 0xFFA8D9FF);
        for (int i = 0; i < segments; i++) {
            double from = i * Math.TAU / segments;
            double to = (i + 1) * Math.TAU / segments;
            if (i % 8 != 3 && i % 8 != 4) {
                arc(matrix, x, y, z, from, to, 0.36, 0.40, rim, 0.80f * fade);
            }
            arc(matrix, x, y + 0.006, z, from, to, 0.25, 0.266, etching, 0.52f * fade);
        }

        for (int i = 0; i < 4; i++) {
            double angle = i * Math.PI / 2;
            arc(matrix, x, y + 0.012, z, angle - 0.05, angle + 0.05, 0.32, 0.48,
                    rim, fade);
        }
    }

    private void arc(Matrix4f matrix, double x, double y, double z, double from, double to,
                     double inner, double outer, int color, float fade) {
        double ax = Math.cos(from);
        double az = Math.sin(from);
        double bx = Math.cos(to);
        double bz = Math.sin(to);
        vertex(matrix, x + ax * inner, y, z + az * inner, color, 0.9f, fade);
        vertex(matrix, x + ax * outer, y, z + az * outer, color, 0.7f, fade);
        vertex(matrix, x + bx * outer, y, z + bz * outer, color, 0.7f, fade);
        vertex(matrix, x + bx * inner, y, z + bz * inner, color, 0.9f, fade);
    }

    private void vertex(Matrix4f matrix, double x, double y, double z, int color, float shade, float fade) {
        buffer.addVertex(matrix, (float) x, (float) y, (float) z).setUv(SOLID_U, SOLID_V).setLight(LightCoordsUtil.FULL_BRIGHT).setColor(
                (int) (ARGB.red(color) * shade),
                (int) (ARGB.green(color) * shade),
                (int) (ARGB.blue(color) * shade), (int) (255 * fade));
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
        var texture = client.getTextureManager().getTexture(BANNER_TEXTURE);

        try (RenderPass pass = RenderSystem.getDevice()
                .createCommandEncoder()
                .createRenderPass(
                        () -> WaypointMod.MOD_ID + " waypoint render",
                        client.gameRenderer.mainRenderTarget().getColorTextureView(),
                        Optional.empty(),
                        client.gameRenderer.mainRenderTarget().getDepthTextureView(),
                        OptionalDouble.empty()
                )) {

            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.setUniform("Sampler0", texture.getTextureView(), texture.getSampler());
            pass.setUniform("Sampler2", client.gameRenderer.levelLightmap(), texture.getSampler());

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
