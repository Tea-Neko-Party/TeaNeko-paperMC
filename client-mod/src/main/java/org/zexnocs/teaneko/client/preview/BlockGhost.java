package org.zexnocs.teaneko.client.preview;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Scene;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 已烘焙的方块虚影。使用客户端当前方块图集、原版随机变体和着色，顶点交给游戏的透明深度通道。
 * 收集阶段只提交值数据，延后执行的顶点回调不持有世界、玩家、渲染上下文或自有显存。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
record BlockGhost(BlockPos pos, BlockState original, Vec3 origin, List<Face> faces, VoxelShape marker) {
    private static final int ALPHA = 0x66000000;
    private static final int EDGE_COLOR = 0xD080EDFF;

    /**
     * 原版图集坐标及带透明度的方块颜色。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Face(BakedQuad quad, int color) {
    }

    /**
     * 先核对整批位置，再按原版剔除相邻虚影之间的内部面。墙上火把、门的上下半等
     * 不保证和副手物品同名，合并台阶也允许目标格已有方块。拟放状态只取服务端本帧数据。
     */
    static List<BlockGhost> bake(Minecraft client, ClientLevel level, Scene scene) {
        var states = new HashMap<String, Optional<BlockState>>();
        var targets = new LinkedHashMap<BlockPos, Optional<BlockState>>();
        for (var cell : scene.targets()) {
            var pos = new BlockPos(cell.pos().x(), cell.pos().y(), cell.pos().z());
            if (!level.isInWorldBounds(pos) || !level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)
                    || !level.getWorldBorder().isWithinBounds(pos)) {
                return List.of();
            }
            var state = states.computeIfAbsent(cell.state(), BlockGhost::parse);
            if (state.orElse(null) == level.getBlockState(pos)) {
                // 方块更新先于旧帧到达时，不能把已经放好的实物再画成预览。
                return List.of();
            }
            targets.put(pos, state);
        }
        return bake(client, level, targets);
    }

    /** 本地计划直接使用原版状态，旧服消息才需要解析字符串。仅旧版未知状态保留位置标记。 */
    static List<BlockGhost> bake(Minecraft client, ClientLevel level, Map<BlockPos, Optional<BlockState>> targets) {
        var models = client.getModelManager().getBlockStateModelSet();
        var result = new ArrayList<BlockGhost>(targets.size());
        var parts = new ArrayList<BlockStateModelPart>();
        var random = RandomSource.create();
        for (var entry : targets.entrySet()) {
            var pos = entry.getKey();
            var state = entry.getValue().orElse(null);
            var original = level.getBlockState(pos);
            var origin = Vec3.atLowerCornerOf(pos);
            var model = state != null && state.getRenderShape() == RenderShape.MODEL ? models.get(state) : null;
            parts.clear();
            if (state != null && model != null && model != models.missingModel()) {
                random.setSeed(state.getSeed(pos));
                model.collectParts(random, parts);
            }
            if (state == null || parts.isEmpty()) {
                result.add(marker(pos, original, state, level));
                continue;
            }
            var faces = new ArrayList<Face>();
            boolean geometry = false;
            for (var part : parts) {
                for (var side : Direction.values()) {
                    var quads = part.getQuads(side);
                    if (quads.isEmpty()) {
                        continue;
                    }
                    geometry = true;
                    var neighbour = targets.getOrDefault(pos.relative(side), Optional.empty()).orElse(null);
                    if (neighbour == null || Block.shouldRenderFace(state, neighbour, side)) {
                        addFaces(client, level, pos, state, quads, faces);
                    }
                }
                var quads = part.getQuads(null);
                geometry |= !quads.isEmpty();
                addFaces(client, level, pos, state, quads, faces);
            }
            if (!geometry || faces.stream().anyMatch(face -> MissingTextureAtlasSprite.getLocation()
                    .equals(face.quad.materialInfo().sprite().contents().name()))) {
                result.add(marker(pos, original, state, level));
            } else {
                result.add(new BlockGhost(pos, original, origin.add(state.getOffset(pos)), List.copyOf(faces), Shapes.empty()));
            }
        }
        return List.copyOf(result);
    }

    /** 旧客户端可能没有新版方块或属性。保留明确的位置标记，不猜测实际方块。 */
    private static Optional<BlockState> parse(String text) {
        try {
            var input = new StringReader(text);
            var result = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, input, false);
            return input.canRead() ? Optional.empty() : Optional.of(result.blockState());
        } catch (CommandSyntaxException unsupported) {
            return Optional.empty();
        }
    }

    /** 箱子、旗帜等需要专用渲染时只描出拟放形状。没有轮廓时标出格界，不构造方块实体。 */
    private static BlockGhost marker(BlockPos pos, BlockState original, @Nullable BlockState state, ClientLevel level) {
        var shape = state == null ? Shapes.empty() : state.getShape(level, pos);
        return new BlockGhost(pos, original, Vec3.atLowerCornerOf(pos), List.of(),
                shape.isEmpty() ? Shapes.block() : shape);
    }

    /** 着色器只负责光照，草色等环境颜色取自当前方块的指定着色层。 */
    private static void addFaces(Minecraft client, ClientLevel level, BlockPos pos, BlockState state,
                                 List<BakedQuad> quads, List<Face> faces) {
        for (var quad : quads) {
            int color = 0xFFFFFF;
            if (quad.materialInfo().isTinted()) {
                var source = client.getBlockColors().getTintSource(state, quad.materialInfo().tintIndex());
                if (source != null) {
                    color = source.colorInWorld(state, level, pos);
                }
            }
            faces.add(new Face(quad, ALPHA | (color & 0xFFFFFF)));
        }
    }

    /** 在转为浮点数之前减去相机位置，保持远坐标处的虚影与真实方块对齐。 */
    void submit(LevelRenderContext context, ClientLevel level) {
        if (faces.isEmpty() && marker.isEmpty()) {
            return;
        }
        var camera = context.levelState().cameraRenderState.pos;
        var stack = context.poseStack();
        stack.pushPose();
        try {
            stack.translate(origin.x - camera.x, origin.y - camera.y, origin.z - camera.z);
            var collector = context.submitNodeCollector();
            if (!marker.isEmpty()) {
                collector.submitCustomGeometry(stack, RenderTypes.linesTranslucent(), this::edges);
            } else {
                int light = LightCoordsUtil.getLightCoords(level, pos);
                var atlas = faces.getFirst().quad.materialInfo().sprite().atlasLocation();
                var type = RenderTypes.entityTranslucent(atlas, false);
                collector.submitCustomGeometry(stack, type, (pose, vertices) -> draw(pose, vertices, light));
            }
        } finally {
            stack.popPose();
        }
    }

    /** 原版深度线段不会穿墙，也不写入原版的方块选框状态。 */
    private void edges(PoseStack.Pose pose, VertexConsumer vertices) {
        marker.forAllEdges((x0, y0, z0, x1, y1, z1) -> {
            float x = (float) Math.signum(x1 - x0);
            float y = (float) Math.signum(y1 - y0);
            float z = (float) Math.signum(z1 - z0);
            vertices.addVertex(pose, (float) x0, (float) y0, (float) z0)
                    .setColor(EDGE_COLOR).setNormal(pose, x, y, z).setLineWidth(1.5f);
            vertices.addVertex(pose, (float) x1, (float) y1, (float) z1)
                    .setColor(EDGE_COLOR).setNormal(pose, x, y, z).setLineWidth(1.5f);
        });
    }

    /** 按当前管线编码顶点，透明度只作用于本次提交，原版模型仍由资源管理器共享。 */
    private void draw(PoseStack.Pose pose, VertexConsumer vertices, int light) {
        var instance = new QuadInstance();
        instance.setLightCoords(light);
        instance.setOverlayCoords(OverlayTexture.NO_OVERLAY);
        for (var face : faces) {
            instance.setColor(face.color);
            vertices.putBakedQuad(pose, face.quad, instance);
        }
    }
}
