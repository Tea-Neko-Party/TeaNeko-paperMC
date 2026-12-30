package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Light;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaPaidPlacement;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;

import java.util.List;
import java.util.function.Supplier;

import static net.kyori.adventure.text.Component.text;

/**
 * 保留杂交架的方块身份。空架在下方育种田指定杂交点，架内植株仍由田地持有。
 * 旧版本的田间记录按原实例识别，交给迁移器处理。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
@Component
@FoliaViewModel(value = NekoCrops.SINGLE_MODEL, connected = NekoCrops.SINGLE_MODEL,
        lift = -1f / 16, carrier = Material.OAK_FENCE_GATE)
final class CropRack implements IFoliaPaidPlacement {
    private final FoliaBlockService blocks;
    private final CropField fields;
    private final LegacyCropRacks legacy;
    private final FoliaExecutionService execution;
    private final BreedingField field;
    private final CropLabels labels;

    CropRack(FoliaBlockService blocks, CropField fields, LegacyCropRacks legacy, FoliaExecutionService execution,
             BreedingField field, CropLabels labels) {
        this.blocks = blocks;
        this.fields = fields;
        this.legacy = legacy;
        this.execution = execution;
        this.field = field;
        this.labels = labels;
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return NekoCrops.RACK;
    }

    /** {@inheritDoc} */
    @Override
    public Material carrier() {
        return Material.OAK_FENCE_GATE;
    }

    /** 从其他面放置时也要检查正下方的真实田块，不能覆盖已经到期的子代。 */
    @Override
    public @Nullable String placementProblem(Block block) {
        if (block.getY() <= block.getWorld().getMinHeight()) {
            return labels.field("guide.needsField");
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var instance = fieldBelow(soil);
        if (instance == null) {
            return labels.field("guide.needsField");
        }
        if (!fields.canCover(soil, instance)) {
            return labels.field("guide.occupied");
        }
        return null;
    }

    /**
     * 栅栏门只用来走原版放置检查。零亮度光源块没有行走碰撞，普通物品瞄准时会穿过它选中田面。
     * 带有更早田间记录的旧门必须保持原样，由原迁移器核对并归档。
     */
    @Override
    public @Nullable Light installedData(Block block, @Nullable FoliaBlockInstance previous) {
        if (previous != null) {
            if (legacy.contains(block, previous)) {
                return null;
            }
            requireMountedField(block, previous);
        }
        var anchor = (Light) Bukkit.createBlockData(Material.LIGHT);
        anchor.setLevel(0);
        return anchor;
    }

    /** {@inheritDoc} */
    @Override
    public @Nullable String paymentProblem() {
        return field.racks.ready() ? null : labels.field("guide.unsafe");
    }

    /** 原生放置批准后先保留两格，不提前开启接粉时钟。 */
    @Override
    public void reserve(BlockPlaceEvent event, FoliaBlockInstance instance, int slot, ItemStack stack) {
        var soil = event.getBlockPlaced().getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target == null || !fields.canCover(soil, target)) {
            throw new IllegalStateException("杂交架下方不再是空育种田。");
        }
        field.racks.place(event, soil, target, instance, slot, stack);
    }

    /** 免扣放置复核下方空田后直接搭架。 */
    @Override
    public void onPlaced(Block block, FoliaBlockInstance instance, @Nullable ItemStack sourceItem) {
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target == null) {
            throw new IllegalStateException("作物架下方缺少育种田。");
        }
        long now = System.currentTimeMillis();
        var plot = fields.current(soil, target, now);
        if (plot.element() != null || plot.plant() != null || plot.supported()) {
            throw new IllegalStateException("作物架下方的育种田已被占用。");
        }
        var mounted = CropFieldState.rack(now);
        fields.change(soil, target, plot, mounted, new FoliaInventoryChanges(), now);
    }

    /** 旧架首次恢复时迁入土壤，现有作物架只核验田面，不重置接粉窗口。 */
    @Override
    public void onLoaded(Block block, FoliaBlockInstance instance) {
        if (legacy.contains(block, instance)) {
            legacy.migrate(block, instance);
            return;
        }
        requireMountedField(block, instance);
    }

    /** 更换旧载体前和载入现有架子时都要核对田架配对，避免孤立旧门被改写。 */
    private void requireMountedField(Block block, FoliaBlockInstance instance) {
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target != null && CropRackTicket.pending(soil)) {
            CropRackTransfers.verifyUpper(soil, target, instance);
            return;
        }
        var plot = target == null ? null : fields.read(soil, target);
        if (plot == null || !plot.supported()) {
            throw new IllegalStateException("作物架没有配套的育种田或旧版记录：" + instance.instanceId());
        }
    }

    /** 田面和架子共用交互，阻止修改占位光源的亮度。 */
    @Override
    public boolean onInteract(Block block, FoliaBlockInstance instance, FoliaBlockInteraction interaction) {
        if (legacy.contains(block, instance)) {
            execution.visitOwnedPlayer(interaction.player(), (reference, player) ->
                    player.sendActionBar(text(labels.field("guide.legacy"), NamedTextColor.YELLOW)));
            return true;
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target != null) {
            field.interact(block, soil, target, interaction);
        }
        return true;
    }

    /** 正常取回一律经田面板提交，独立掉落实体没有同号交付证明。 */
    @Override
    public List<ItemStack> drops(Block block, FoliaBlockInstance instance, Supplier<ItemStack> defaultItem) {
        if (legacy.contains(block, instance)) {
            throw new IllegalStateException("旧架仍有待迁移的田间数据。");
        }
        throw new IllegalStateException("请从育种田面板取回杂交架。");
    }

    /** 拆架结束等待，保留下方田内的植株和杂草。 */
    @Override
    public void onRemoved(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
        if (legacy.contains(block, instance)) {
            return;
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target != null) {
            fields.dismount(soil, target, System.currentTimeMillis());
        }
    }

    private @Nullable FoliaBlockInstance fieldBelow(Block soil) {
        return soil.getType() == Material.FARMLAND
                ? blocks.find(soil).filter(value -> value.type().equals(NekoCrops.FIELD)).orElse(null) : null;
    }
}
