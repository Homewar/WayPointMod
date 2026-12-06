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
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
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
    // Iris composites its own render targets, so submit compatible geometry through the level collector.
    private static final boolean USE_LEVEL_COLLECTOR = FabricLoader.getInstance().isModLoaded("iris");
    // Reserve a white tile in the atlas for the solid-colored lines of the ground ring.
    private static final float SOLID_U = 122f / 128f;
    private static final float SOLID_V = 58f / 128f;

    // Keep a banner-specific layout so shader mods do not extend it as a vanilla mesh.
    // Attribute order matches the input locations in waypoint_banner.vsh.
    private static final VertexFormat BANNER_VERTEX_FORMAT = VertexFormat.builder(0)
            .addAttribute("Position", DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP.getElement("Position").format())
            .addAttribute("UV0", DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP.getElement("UV0").format())
            .addAttribute("Color", DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP.getElement("Color").format())
            .addAttribute("UV2", DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP.getElement("UV2").format())
            .build();

    // Depth-tested geometry stays anchored to the target block.
    private static final RenderPipeline BLOCK_POINTER = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.fromNamespaceAndPath(WaypointMod.MOD_ID, "pipeline/block_pointer"))
                    .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER2)
                    .withVertexShader(Identifier.fromNamespaceAndPath(WaypointMod.MOD_ID, "core/waypoint_banner"))
                    .withFragmentShader(Identifier.fromNamespaceAndPath(WaypointMod.MOD_ID, "core/waypoint_banner"))
                    .withVertexBinding(0, BANNER_VERTEX_FORMAT)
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

        if (USE_LEVEL_COLLECTOR) renderWaypoints(context, true);

        var camera = mc.gameRenderer.mainCamera();
        var position = camera.position();
        var pose = context.poseStack();
        for (var waypoint : WaypointStorage.listForWorldRender(mc)) {
            double x = waypoint.x + 0.5;
            double z = waypoint.z + 0.5;
            float fade = distanceFade(mc, x, waypoint.y, z);
            if (fade <= 0 || waypoint.name == null || waypoint.name.isBlank()) continue;

            var name = Component.literal(waypoint.displayName());
            pose.pushPose();
            pose.translate(x - position.x, waypoint.y + 2.46 + 0.045 * Math.sin(phase * 2) - position.y, z - position.z);
            pose.mulPose(camera.rotation());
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
        if (USE_LEVEL_COLLECTOR) return;
        renderWaypoints(context, false);

        if (buffer != null) {
            drawPointer(Minecraft.getInstance(), BLOCK_POINTER);
        }
    }

    private void renderWaypoints(LevelRenderContext context, boolean submit) {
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
            for (var waypoint : WaypointStorage.listForWorldRender(mc)) {
                double x = waypoint.x + 0.5;
                double z = waypoint.z + 0.5;
                float fade = distanceFade(mc, x, waypoint.y, z);
                if (fade <= 0) continue;
                double baseY = waypoint.y + 1.035;
                double facing = Math.atan2(camera.z - z, camera.x - x);
                int lowerLight = LightCoordsUtil.getLightCoords(mc.level, BlockPos.containing(x, baseY + 0.55, z));
                int upperLight = LightCoordsUtil.getLightCoords(mc.level, BlockPos.containing(x, baseY + 1.40, z));
                BlockPos pos = new BlockPos(waypoint.x, waypoint.y, waypoint.z);
                var shape = mc.level.getBlockState(pos).getCollisionShape(mc.level, pos);
                double surfaceY = shape.isEmpty() ? Double.NaN : waypoint.y + shape.max(Direction.Axis.Y) + 0.035;
                double animationPhase = phase;
                int color = waypoint.color;
                if (submit) {
                    context.submitNodeCollector().submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(BANNER_TEXTURE),
                            (pose, consumer) -> drawMarker(consumer, pose.pose(), x, baseY, z, facing, animationPhase,
                                    color, fade, lowerLight, upperLight, surfaceY));
                } else {
                    if (buffer == null) buffer = new BufferBuilder(ALLOCATOR, PrimitiveTopology.QUADS, BANNER_VERTEX_FORMAT);
                    drawMarker(buffer, matrix, x, baseY, z, facing, animationPhase, color, fade, lowerLight, upperLight, surfaceY);
                }
            }
        } finally {
            poseStack.popPose();
        }
    }

    private void drawMarker(VertexConsumer consumer, Matrix4f matrix, double x, double y, double z, double facing,
                            double animationPhase, int color, float fade, int lowerLight, int upperLight, double surfaceY) {
        WaypointBannerModel.draw(consumer, matrix, x, y, z, facing, animationPhase, color, fade, lowerLight, upperLight);
        if (!Double.isNaN(surfaceY)) drawRing(consumer, matrix, x, surfaceY, z, color, fade);
    }

    private void drawRing(VertexConsumer consumer, Matrix4f matrix, double x, double y, double z, int color, float fade) {
        // Gaps in the outer ring leave a clear center and form four cardinal marks.
        int segments = 32;
        int rim = ARGB.srgbLerp(0.25f, color, 0xFFFFE6B5);
        int etching = ARGB.srgbLerp(0.38f, color, 0xFFA8D9FF);
        for (int i = 0; i < segments; i++) {
            double from = i * Math.TAU / segments;
            double to = (i + 1) * Math.TAU / segments;
            if (i % 8 != 3 && i % 8 != 4) {
                arc(consumer, matrix, x, y, z, from, to, 0.36, 0.40, rim, 0.80f * fade);
            }
            arc(consumer, matrix, x, y + 0.006, z, from, to, 0.25, 0.266, etching, 0.52f * fade);
        }

        for (int i = 0; i < 4; i++) {
            double angle = i * Math.PI / 2;
            arc(consumer, matrix, x, y + 0.012, z, angle - 0.05, angle + 0.05, 0.32, 0.48,
                    rim, fade);
        }
    }

    private void arc(VertexConsumer consumer, Matrix4f matrix, double x, double y, double z, double from, double to,
                     double inner, double outer, int color, float fade) {
        double ax = Math.cos(from);
        double az = Math.sin(from);
        double bx = Math.cos(to);
        double bz = Math.sin(to);
        ringVertex(consumer, matrix, x + ax * inner, y, z + az * inner, color, 0.9f, fade);
        ringVertex(consumer, matrix, x + ax * outer, y, z + az * outer, color, 0.7f, fade);
        ringVertex(consumer, matrix, x + bx * outer, y, z + bz * outer, color, 0.7f, fade);
        ringVertex(consumer, matrix, x + bx * inner, y, z + bz * inner, color, 0.9f, fade);
    }

    private void ringVertex(VertexConsumer consumer, Matrix4f matrix, double x, double y, double z, int color, float shade, float fade) {
        consumer.addVertex(matrix, (float) x, (float) y, (float) z).setUv(SOLID_U, SOLID_V)
                .setLight(LightCoordsUtil.FULL_BRIGHT).setOverlay(OverlayTexture.NO_OVERLAY).setNormal(0, 1, 0).setColor(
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

            pass.setPipeline(pipeline);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.bindTexture("Sampler0", texture.getTextureView(), texture.getSampler());
            pass.bindTexture("Sampler2", client.gameRenderer.levelLightmap(), texture.getSampler());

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
