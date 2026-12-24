package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Gate;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;

import java.util.List;
import java.util.function.Supplier;

import static net.kyori.adventure.text.Component.text;

/**
 * 保留杂交架的方块身份。空架在下方育种田指定杂交点，架内植株仍由田地持有。
 * 旧版本的田间记录按原实例识别，交给迁移器处理。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
@Component
final class CropRack implements IFoliaBlockDefinition {
    private final FoliaBlockService blocks;
    private final CropField fields;
    private final LegacyCropRacks legacy;
    private final CropVisuals visuals;
    private final FoliaExecutionService execution;
    private final BreedingField field;

    CropRack(FoliaBlockService blocks, CropField fields, LegacyCropRacks legacy, CropVisuals visuals,
             FoliaExecutionService execution, BreedingField field) {
        this.blocks = blocks;
        this.fields = fields;
        this.legacy = legacy;
        this.visuals = visuals;
        this.execution = execution;
        this.field = field;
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
            return "请把杂交架搭在空育种田上。";
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var instance = fieldBelow(soil);
        if (instance == null) {
            return "请把杂交架搭在空育种田上。";
        }
        if (!fields.canCover(soil, instance)) {
            return "这格育种田已被占用，请先查看田间状态。";
        }
        return null;
    }

    /** 复核下方空田后搭架，满足供粉条件时从放置时刻开始计时。 */
    @Override
    public void onPlaced(Block block, FoliaBlockInstance instance, @Nullable ItemStack sourceItem) {
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target == null) {
            throw new IllegalStateException("杂交架下方缺少育种田。");
        }
        long now = System.currentTimeMillis();
        var plot = fields.current(soil, target, now);
        if (plot.plant() != null || plot.supported()) {
            throw new IllegalStateException("杂交架下方的育种田已被占用。");
        }
        boolean rotated = secureGate(block);
        var mounted = CropFieldState.rack(now);
        fields.change(soil, target, plot, mounted, new FoliaInventoryChanges(), now);
        visuals.rack(block, instance, rotated);
    }

    /** 旧架首次恢复时迁入土壤，新架先恢复载体再发布外观。 */
    @Override
    public void onLoaded(Block block, FoliaBlockInstance instance) {
        if (legacy.contains(block, instance)) {
            legacy.migrate(block, instance);
            return;
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        var plot = target == null ? null : fields.read(soil, target);
        if (plot == null || !plot.supported()) {
            throw new IllegalStateException("杂交架没有配套的育种田或旧版记录：" + instance.instanceId());
        }
        visuals.rack(block, instance, secureGate(block));
    }

    /** 仅在已确认配套育种田和杂交架身份后固定载体，关闭外观时同样保持碰撞和朝向。 */
    private static boolean secureGate(Block block) {
        if (!(block.getBlockData() instanceof Gate gate)) {
            throw new IllegalStateException("杂交架载体必须是栅栏门。");
        }
        if (gate.isOpen() || gate.isInWall()) {
            gate.setOpen(false);
            gate.setInWall(false);
            block.setBlockData(gate, false);
        }
        return gate.getFacing() == BlockFace.EAST || gate.getFacing() == BlockFace.WEST;
    }

    /** 田面和架子共用交互，不让门载体自行开关。 */
    @Override
    public boolean onInteract(Block block, FoliaBlockInstance instance, FoliaBlockInteraction interaction) {
        if (legacy.contains(block, instance)) {
            execution.visitOwnedPlayer(interaction.player(), (reference, player) ->
                    player.sendActionBar(text("旧架等待迁移，请联系管理员。", NamedTextColor.YELLOW)));
            return true;
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target != null) {
            field.onInteract(soil, target, interaction);
        }
        return true;
    }

    /** 只返还新搭的一副杂交架。未完成迁移的旧架不能兑换为新器具。 */
    @Override
    public List<ItemStack> drops(Block block, FoliaBlockInstance instance, Supplier<ItemStack> defaultItem) {
        if (legacy.contains(block, instance)) {
            throw new IllegalStateException("旧架仍有待迁移的田间数据。");
        }
        return List.of(defaultItem.get());
    }

    /** 拆架结束等待，保留下方田内的植株和杂草。 */
    @Override
    public void onRemoved(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
        visuals.remove(block, instance);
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
