package org.zexnocs.teaneko.client.preview;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.GameMasterBlockItem;
import net.minecraft.world.item.HangingSignItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PlaceOnWaterBlockItem;
import net.minecraft.world.item.ScaffoldingBlockItem;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ConcretePowderBlock;
import net.minecraft.world.level.block.CoralBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.MossyCarpetBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;
import org.zexnocs.teaneko.view.PlaneSelection;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 当前连接授予的选面规则。仅在收集本帧画面时借用玩家和世界，不调用物品使用或写入世界的入口。
 * 保护区、事件取消和实际扣料始终由服务端裁定。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class LocalPlacement {
    private static final String TYPE = "teanekomc:item/type";
    private static final String VERSION = "teanekomc:item/version";
    private final ILocalPreviewPacket.Rules rules;
    private final Item tool;
    private final CompoundTag identity = new CompoundTag();
    private final Map<String, ILocalPreviewPacket.Item> allowed;
    private @Nullable BlockHitResult aim;
    private int tick;
    private int slot;
    private ItemStack main = ItemStack.EMPTY;
    private ItemStack offhand = ItemStack.EMPTY;
    private Map<BlockPos, Optional<BlockState>> previous = Map.of();
    private List<BlockGhost> ghosts = List.of();

    LocalPlacement(ILocalPreviewPacket.Rules rules) {
        this.rules = rules;
        tool = BuiltInRegistries.ITEM.getValue(Identifier.parse(rules.tool().material()));
        if (tool == Items.AIR) {
            throw new IllegalArgumentException("客户端无法识别预览工具材料。");
        }
        var tag = new CompoundTag();
        tag.putString(TYPE, rules.tool().key());
        tag.putInt(VERSION, rules.tool().version());
        identity.put("PublicBukkitValues", tag);
        allowed = rules.allowed().stream().collect(Collectors.toUnmodifiableMap(ILocalPreviewPacket.Item::key, item -> item));
    }

    /** 任一身份字段存在就必须完整核验。未获准的机器不能用它的原版玻璃载体参与推演。 */
    @Nullable BlockItem material(ItemStack main, ItemStack offhand) {
        if (!main.is(tool) || offhand.isEmpty() || !(offhand.getItem() instanceof BlockItem item)
                || item instanceof PlaceOnWaterBlockItem) {
            return null;
        }
        var data = main.get(DataComponents.CUSTOM_DATA);
        if (data == null || !data.matchedBy(identity)) {
            return null;
        }
        var id = BuiltInRegistries.ITEM.getKey(item);
        if (!id.getNamespace().equals("minecraft")) {
            return null;
        }
        var custom = offhand.get(DataComponents.CUSTOM_DATA);
        if (custom != null) {
            var root = custom.copyTag();
            if (root.contains("PublicBukkitValues") && !(root.get("PublicBukkitValues") instanceof CompoundTag)) {
                return null;
            }
            var tag = root.getCompoundOrEmpty("PublicBukkitValues");
            if (tag.contains(TYPE) || tag.contains(VERSION)) {
                var definition = allowed.get(tag.getStringOr(TYPE, ""));
                if (definition == null || !(tag.get(VERSION) instanceof IntTag version)
                        || version.value() != definition.version() || !definition.material().equals(id.toString())) {
                    return null;
                }
            }
        }
        return item;
    }

    /** 断开瞄准或重载资源时释放整批状态，不能复用上一个世界或图集的模型。 */
    void clear() {
        aim = null;
        main = ItemStack.EMPTY;
        offhand = ItemStack.EMPTY;
        previous = Map.of();
        ghosts = List.of();
    }

    /** 换格、换面或换手在本帧响应。稳定瞄准每刻重探周围实体与支撑，落点状态相同时复用烘焙。 */
    void submit(LevelRenderContext context, Minecraft client, ClientLevel level, LocalPlayer player,
                BlockHitResult hit, BlockItem item) {
        var held = player.getMainHandItem();
        var sample = player.getOffhandItem();
        int selected = player.getInventory().getSelectedSlot();
        boolean changed = selected != slot || !ItemStack.matches(main, held) || !ItemStack.matches(offhand, sample);
        if (changed || aim == null || tick != player.tickCount || !aim.getBlockPos().equals(hit.getBlockPos())
                || aim.getDirection() != hit.getDirection()) {
            if (changed) {
                main = held.copy();
                offhand = sample.copy();
                slot = selected;
            }
            aim = hit;
            tick = player.tickCount;
            var next = targets(level, player, hit, item);
            if (!next.equals(previous) || ghosts.stream().anyMatch(ghost ->
                    level.getBlockState(ghost.pos()) != ghost.original())) {
                ghosts = next.isEmpty() ? List.of() : BlockGhost.bake(client, level, next);
                previous = next;
            }
        }
        for (var ghost : ghosts) {
            ghost.submit(context, level);
        }
    }

    /** 先冻结件数，再排除主附格重叠。外观未知的候选仍占预算，不越过它向远处补画。 */
    private Map<BlockPos, Optional<BlockState>> targets(ClientLevel level, LocalPlayer player, BlockHitResult hit,
                                                       BlockItem item) {
        var anchor = hit.getBlockPos();
        var mode = player.gameMode();
        var stack = player.getOffhandItem();
        var features = level.enabledFeatures();
        if (mode != GameType.CREATIVE && mode != GameType.SURVIVAL || !player.mayBuild() || player.isUsingItem()
                || player.isSleeping() || !player.isWithinBlockInteractionRange(anchor, 0)
                || item instanceof GameMasterBlockItem && !player.canUseGameMasterBlocks()
                || !stack.isItemEnabled(features) || !item.getBlock().isEnabled(features)
                || player.getCooldowns().isOnCooldown(stack) || player.getCooldowns().isOnCooldown(player.getMainHandItem())
                || !accessible(level, anchor) || level.getBlockState(anchor).isAir()
                || level.getBlockState(anchor).is(Blocks.BARRIER)) {
            return Map.of();
        }
        var origin = level.getBlockState(anchor).getBlock();
        var face = hit.getDirection();
        var point = hit.getLocation().subtract(Vec3.atLowerCornerOf(anchor));
        int available = mode == GameType.CREATIVE ? rules.limit() : stack.getCount();
        boolean sign = stack.is(ItemTags.SIGNS) || stack.is(ItemTags.HANGING_SIGNS);
        var collision = CollisionContext.placementContext(player);
        var plan = PlaneSelection.collect(PlaneSelection.Face.valueOf(face.name()), sign ? 1 : rules.limit(),
                available, offset -> {
                    var base = anchor.offset(offset.dx(), offset.dy(), offset.dz());
                    if (!accessible(level, base) || !level.getBlockState(base).is(origin)) {
                        return null;
                    }
                    var result = new BlockHitResult(Vec3.atLowerCornerOf(base).add(point), face, base, false);
                    return probe(level, player, item, result, collision);
                });
        var occupied = new HashSet<BlockPos>();
        var targets = new LinkedHashMap<BlockPos, Optional<BlockState>>();
        for (var cell : plan.cells()) {
            if (occupied.contains(cell.pos) || cell.extra != null && occupied.contains(cell.extra)) {
                continue;
            }
            occupied.add(cell.pos);
            if (cell.state != null && level.getBlockState(cell.pos) != cell.state) {
                targets.put(cell.pos, Optional.of(cell.state));
            }
            if (cell.extra != null) {
                occupied.add(cell.extra);
                if (cell.extraState != null && level.getBlockState(cell.extra) != cell.extraState) {
                    targets.put(cell.extra, Optional.of(cell.extraState));
                }
            }
        }
        return targets;
    }

    /** 预判只读取已接收区块，缺少邻格数据时不能把默认空气当作空位。 */
    private static boolean accessible(ClientLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** 按原版上下文判断原格替换、附着方向、状态组件和实体碰撞，不执行放置或触发随机更新。 */
    private static @Nullable Cell probe(ClientLevel level, LocalPlayer player, BlockItem item, BlockHitResult hit,
                                        CollisionContext collision) {
        var stack = player.getOffhandItem();
        var context = new BlockPlaceContext(player, InteractionHand.OFF_HAND, stack, hit);
        var target = context.getClickedPos();
        int x = target.getX();
        int z = target.getZ();
        if (!accessible(level, target)
                || !context.canPlace() || !player.mayUseItemAt(target, hit.getDirection(), stack)) {
            return null;
        }
        for (int chunkX = (x - 2) >> 4; chunkX <= (x + 2) >> 4; chunkX++) {
            for (int chunkZ = (z - 2) >> 4; chunkZ <= (z + 2) >> 4; chunkZ++) {
                if (!level.hasChunk(chunkX, chunkZ)) {
                    return null;
                }
            }
        }
        var block = item.getBlock();
        if (item instanceof ScaffoldingBlockItem) {
            if (level.getBlockState(target).is(block) || ScaffoldingBlock.getDistance(level, target) == 7) {
                return null;
            }
        } else {
            context = item.updatePlacementContext(context);
            if (context == null || !target.equals(context.getClickedPos())) {
                return null;
            }
        }
        // 粉末成型、植株年龄、土径推挤和珊瑚调度都不能通过试放获取。
        boolean uncertain = block instanceof ConcretePowderBlock || block instanceof GrowingPlantBlock
                || block == Blocks.DIRT_PATH;
        BlockState state;
        if (uncertain || block instanceof CoralBlock) {
            state = block.defaultBlockState();
        } else if (item instanceof StandingAndWallBlockItem dual) {
            state = attachedState(dual, context);
        } else {
            state = block.getStateForPlacement(context);
        }
        if (state == null || !uncertain && !state.canSurvive(level, target)) {
            return null;
        }
        state = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY).apply(state);
        if (!level.isUnobstructed(state, target, collision)) {
            return null;
        }
        BlockPos extra = null;
        BlockState extraState = null;
        // 两版的床类层次不同，床头属性和水平朝向共用。
        if (state.hasProperty(BlockStateProperties.BED_PART)) {
            extra = target.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
            extraState = state.setValue(BlockStateProperties.BED_PART, BedPart.HEAD);
        } else if (block instanceof DoorBlock
                || block instanceof DoublePlantBlock && !(block instanceof PitcherCropBlock)) {
            extra = target.above();
            extraState = state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
            extraState = DoublePlantBlock.copyWaterloggedFrom(level, extra, extraState);
        } else if (block instanceof MossyCarpetBlock && level.getBlockState(target.above()).canBeReplaced()) {
            extra = target.above();
        }
        if (extra != null && (extra.equals(hit.getBlockPos()) || !accessible(level, extra)
                || !level.getBlockState(extra).canBeReplaced(context)
                || extraState != null && !level.isUnobstructed(extraState, extra, collision))) {
            return null;
        }
        return new Cell(target, uncertain ? null : state, extra, extraState);
    }

    /** 按真实视线和物品登记的双形态挑选落地、挂顶或墙面状态。 */
    private static @Nullable BlockState attachedState(StandingAndWallBlockItem item, BlockPlaceContext context) {
        var forms = new IdentityHashMap<Block, Item>();
        item.registerBlocks(forms, item);
        forms.remove(item.getBlock());
        var wall = forms.keySet().iterator().next().getStateForPlacement(context);
        var vertical = item instanceof HangingSignItem ? Direction.UP : Direction.DOWN;
        var level = context.getLevel();
        var target = context.getClickedPos();
        for (var side : context.getNearestLookingDirections()) {
            if (side == vertical.getOpposite()) {
                continue;
            }
            var candidate = side == vertical ? item.getBlock().getStateForPlacement(context) : wall;
            if (candidate != null && candidate.canSurvive(level, target)
                    && (!(candidate.getBlock() instanceof WallHangingSignBlock sign)
                    || sign.canPlace(candidate, level, target))) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * 一件材料占用的格子，状态为空表示该格外观无法安全预测。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Cell(BlockPos pos, @Nullable BlockState state, @Nullable BlockPos extra,
                        @Nullable BlockState extraState) {
    }
}
