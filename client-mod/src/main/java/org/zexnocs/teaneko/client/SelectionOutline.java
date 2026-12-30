package org.zexnocs.teaneko.client;

import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/**
 * 一轮外观订阅的农业选取和模型描边。每台机器的机身和状态部件共用一个外框，盆内植株按真实可见面独立选取。
 * 只为当前准星保留选中层，不跨订阅保存世界或实体。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
public final class SelectionOutline {
    private static final String MACHINES = "teaneko:machines/";
    private static final String PLANTER_PLANTS = MACHINES + "planter/plants/";
    private static final Set<Identifier> STARTERS = readStarters();

    private final ViewState state;
    private final IntFunction<VoxelShape> models;
    private FieldSight.@Nullable Layer correction;
    private @Nullable BlockHitResult correctedHit;
    private @Nullable CustomData lastData;
    private boolean hasIdentity;
    private int lastBox = -1;
    private int lastHeight;
    private VoxelShape box = Shapes.empty();
    private @Nullable VoxelShape lastBody;
    private @Nullable VoxelShape lastPart;
    private VoxelShape machineBox = Shapes.empty();

    SelectionOutline(ViewState state, IntFunction<VoxelShape> models) {
        this.state = state;
        this.models = models;
    }

    /** 仅加载随本版 Mod 生成的播种物标识。清单缺失或不完整时，保留原版准星和独立选框。 */
    private static Set<Identifier> readStarters() {
        try (var source = SelectionOutline.class.getResourceAsStream("/teaneko-starters.txt")) {
            if (source == null) {
                throw new IOException("缺少播种物清单。");
            }
            var result = new HashSet<Identifier>();
            for (var line : new String(source.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                var id = Identifier.tryParse(line);
                if (id == null || !line.startsWith("minecraft:") || !result.add(id)) {
                    throw new IOException("播种物清单存在无效或重复的标识。");
                }
            }
            if (result.isEmpty()) {
                throw new IOException("播种物清单为空。");
            }
            return Set.copyOf(result);
        } catch (IOException failure) {
            LoggerFactory.getLogger("TeaNeko Render").warn("无法读取播种物清单，保留原版准星。", failure);
            return Set.of();
        }
    }

    /**
     * 与服务端普通建材分流一致。仅用同步的物品数据选择准星，不代替服务端物品或权限校验。
     * 原版自定义数据为不可变组件，只有更换组件时才读取一次副本。
     *
     * @param hand 玩家主手物品
     * @return 是否保留放置操作的原版目标
     */
    public boolean keepPlacement(ItemStack hand) {
        if (STARTERS.isEmpty()) {
            return true;
        }
        if (hand.isEmpty()) {
            return false;
        }
        var id = BuiltInRegistries.ITEM.getKey(hand.getItem());
        if (!BuiltInRegistries.BLOCK.containsKey(id) || STARTERS.contains(id)) {
            return false;
        }
        var data = hand.get(DataComponents.CUSTOM_DATA);
        if (data == null || data.isEmpty()) {
            return true;
        }
        if (data != lastData) {
            var values = data.copyTag().getCompound("PublicBukkitValues");
            hasIdentity = values.isPresent() && (values.get().contains("teanekomc:item/type")
                    || values.get().contains("teanekomc:item/version"));
            lastData = data;
        }
        return !hasIdentity;
    }

    /**
     * 在原版已命中方块的视线内找更近的植株或架子，再由原版复核其下方的田面。
     * 两次命中都受原视距和原命中距离限制，最终直接返回原版复核的结果。
     *
     * @param original 经过原版实体竞争和交互距离检查的方块命中
     * @param eye 本次选取使用的插值视点
     * @param reach 当前玩家的方块交互距离
     * @param level 原版方块查询
     * @param context 本次选取的实体碰撞上下文
     * @param available 区块已加载且坐标在世界边界内
     * @param blocked 从同一视点到复核点之间有可选实体
     * @return 复核通过的真实田面命中，否则保留原结果
     */
    public BlockHitResult pick(BlockHitResult original, Vec3 eye, double reach, BlockGetter level,
                               CollisionContext context, Predicate<BlockPos> available, Predicate<Vec3> blocked) {
        correction = null;
        correctedHit = null;
        var pos = original.getBlockPos();
        if (!state.canPick(pos) || original.getType() != HitResult.Type.BLOCK || original.isInside()
                || original.isWorldBorderHit() || !available.test(pos)) {
            return original;
        }
        var cell = state.cell(pos);
        if (cell != null) {
            if (FieldSight.isRack(state.model(cell.base()).key().form())) {
                if (!level.getBlockState(pos).is(Blocks.LIGHT)) {
                    return original;
                }
                pos = pos.below();
                cell = state.cell(pos);
            }
            // 未登记的普通地形可作为背景；已订阅的机器或失配的实物不能被改选。
            if (cell == null || !FieldSight.FIELD.equals(state.model(cell.base()).key().form())
                    || !level.getBlockState(pos).is(Blocks.FARMLAND)) {
                return original;
            }
        }
        var end = original.getLocation();
        double limit = eye.distanceToSqr(end);
        if (!(reach > 0 && limit > 0 && limit <= reach * reach)) {
            return original;
        }
        var sight = new FieldSight(state, models, eye, end, p -> {
            var support = level.getBlockState(p);
            return support.is(Blocks.LIGHT) && support.getShape(level, p, context).isEmpty();
        });
        // 原目标优先，等距交点不会改格。植株从田顶到正上方一格，逐格步进无需枚举周边田地。
        if (cell != null) {
            sight.visit(pos, cell);
        }
        var anchor = pos;
        boolean loaded = BlockGetter.traverseBlocks(eye, end, sight, (ray, step) -> {
            if (!state.canPick(step) || !available.test(step)) {
                return false;
            }
            visitField(ray, step, anchor, level);
            visitField(ray, step.below(), anchor, level);
            return null;
        }, _ -> true);
        var layer = sight.selected();
        if (!loaded || layer == null || layer.pos().equals(anchor) || layer.model() == layer.cell().base()
                || eye.distanceToSqr(layer.point()) >= limit) {
            return original;
        }
        var soil = layer.pos();
        var top = level.getBlockState(soil).getShape(level, soil, context);
        if (top.isEmpty()) {
            return original;
        }
        var probe = new Vec3(layer.point().x, soil.getY() + top.max(Direction.Axis.Y) - 1e-5, layer.point().z);
        var actual = level.clip(new ClipContext(eye, probe, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, context));
        if (actual.getType() != HitResult.Type.BLOCK || !soil.equals(actual.getBlockPos())
                || actual.getDirection() != Direction.UP || actual.isWorldBorderHit() || actual.isInside()
                || eye.distanceToSqr(actual.getLocation()) > limit || blocked.test(actual.getLocation())) {
            return original;
        }
        correction = layer;
        correctedHit = actual;
        return actual;
    }

    /** 只读取视线经过且仍是耕地的订阅格。 */
    private void visitField(FieldSight sight, BlockPos pos, BlockPos anchor, BlockGetter level) {
        if (anchor.equals(pos)) {
            return;
        }
        var cell = state.cell(pos);
        if (cell != null && FieldSight.FIELD.equals(state.model(cell.base()).key().form())
                && level.getBlockState(pos).is(Blocks.FARMLAND)) {
            sight.visit(pos, cell);
        }
    }

    /** @return 当前纠正所依赖的不可变田块快照，供连续操作检测换株、收获与卸载 */
    public @Nullable ViewCell correctedCell(@Nullable HitResult hit) {
        var layer = correction;
        if (layer == null || hit != correctedHit || !layer.current(state)) {
            return null;
        }
        return layer.cell();
    }

    /**
     * 主手已经把复核后的田面发给服务端。按原朝向再发一次空气用物会重新命中后田。
     *
     * @param hand 原版正在处理的手
     * @param hit 本次方块使用的真实目标
     * @param result 原版对方块使用物品的结果
     * @return 是否应结束本轮回落，不替换返回值或发送额外请求
     */
    public boolean stopUseFallback(InteractionHand hand, BlockHitResult hit, InteractionResult result) {
        return hand == InteractionHand.MAIN_HAND && hit == correctedHit && result == InteractionResult.PASS;
    }

    /**
     * 原版判定实物命中后才在同一条视线内区分田面、植株和架子。独立堆叠的实心机器不参与下层选择。
     *
     * @param original 原版选框，含高对比度及调试形状
     * @param eye 原视线起点
     * @param target 原版方块命中点
     * @param passThrough 上方载体是否允许视线穿过
     * @return 未订阅时原样返回，否则仅替换绘制形状
     */
    public BlockOutlineRenderState select(BlockOutlineRenderState original, Vec3 eye, Vec3 target,
                                          Predicate<BlockPos> passThrough) {
        var pos = original.pos();
        var cell = state.cell(pos);
        if (cell == null) {
            return original;
        }
        var base = models.apply(cell.base());
        if (base.isEmpty()) {
            return original;
        }
        var form = state.model(cell.base()).key().form();
        VoxelShape selected;
        if (FieldSight.FIELD.equals(form) || FieldSight.isRack(form)) {
            FieldSight.Layer layer;
            if (correctedHit != null && target == correctedHit.getLocation() && correction != null) {
                // 二次探测瞄准的是土面，不能用那条斜率不同的射线重新选择可见层。
                layer = correction;
                if (!pos.equals(layer.pos()) || !layer.current(state)) {
                    return original;
                }
            } else {
                var sight = new FieldSight(state, models, eye, target, passThrough);
                sight.visit(pos, cell);
                layer = sight.selected();
            }
            if (layer == null) {
                return original;
            }
            selected = box(layer.model(), layer.height());
        } else {
            boolean machine = form.startsWith(MACHINES);
            var part = cell.detail() < 0 ? null : state.model(cell.detail());
            boolean selectable = part != null && part.role() == ViewCatalog.Role.NORMAL;
            var detail = selectable ? models.apply(cell.detail()) : Shapes.empty();
            boolean plant = selectable && part.key().form().startsWith(PLANTER_PLANTS);
            selected = machine ? machineBox(base, plant ? Shapes.empty() : detail) : base;
            if (!detail.isEmpty() && (!machine || plant)) {
                // 不可见的整格载体会先于内缩的盆口命中。仍用真实机身遮挡盆内植株。
                var end = farEdge(eye, target, pos);
                if (distance(detail, eye, end, pos) < distance(base, eye, end, pos)) {
                    selected = plant ? box(cell.detail(), 0) : detail;
                }
            }
        }
        if (selected.isEmpty() || selected == original.shape()) {
            return original;
        }
        return new BlockOutlineRenderState(pos, original.isTranslucent(), original.highContrast(), selected,
                original.collisionShape(), original.occlusionShape(), original.interactionShape());
    }

    /** @return 同一段视线上最近可见面的距离平方，穿过透明像素或架缝时返回正无穷 */
    private static double distance(VoxelShape shape, Vec3 start, Vec3 end, BlockPos pos) {
        var hit = shape.clip(start, end, pos);
        return hit == null ? Double.POSITIVE_INFINITY : start.distanceToSqr(hit.getLocation());
    }

    /**
     * 机身与当前展示的部件共享一个外框。烘焙后的可见面已含朝向、偏移和抬升，直接取最小外接长方体。
     * 同一轮订阅中模型形状不可变，只缓存最近一次组合。
     *
     * @param body 机身的可见几何
     * @param part 当前状态部件的可见几何，无部件时为空形状
     * @return 仅用于描边的局部外框
     */
    private VoxelShape machineBox(VoxelShape body, VoxelShape part) {
        if (lastBody != body || lastPart != part) {
            var bounds = body.bounds();
            if (!part.isEmpty()) {
                bounds = bounds.minmax(part.bounds());
            }
            machineBox = Shapes.box(bounds.minX, bounds.minY, bounds.minZ, bounds.maxX, bounds.maxY, bounds.maxZ);
            lastBody = body;
            lastPart = part;
        }
        return machineBox;
    }

    /**
     * 只为最终选中的模型画一个框。几何已含阶段及模型抬升，上格架子只补一次格高。
     * 横向边界限定在所属田内，保留植株超过一格的真实高度。缓存不参与下一次视线比较。
     */
    private VoxelShape box(int index, int height) {
        if (lastBox != index || lastHeight != height) {
            var bounds = models.apply(index).bounds();
            box = Shapes.box(Math.max(0, bounds.minX), bounds.minY + height, Math.max(0, bounds.minZ),
                    Math.min(1, bounds.maxX), bounds.maxY + height, Math.min(1, bounds.maxZ));
            lastBox = index;
            lastHeight = height;
        }
        return box;
    }

    /** 沿原视线找到离开本格的第一个平面，不能误选伸到相邻格内的部件。 */
    private static Vec3 farEdge(Vec3 eye, Vec3 target, BlockPos pos) {
        var ray = target.subtract(eye);
        double t = Math.min(exit(target.x - pos.getX(), ray.x),
                Math.min(exit(target.y - pos.getY(), ray.y), exit(target.z - pos.getZ(), ray.z)));
        return t > 0 && Double.isFinite(t) ? target.add(ray.scale(t)) : target;
    }

    /** 平行时不限制其他轴的可见区间。 */
    private static double exit(double local, double direction) {
        if (direction == 0) {
            return Double.POSITIVE_INFINITY;
        }
        return ((direction > 0 ? 1 : 0) - local) / direction;
    }
}
