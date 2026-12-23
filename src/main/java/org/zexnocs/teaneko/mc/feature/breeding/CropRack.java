package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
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
 * 保留作物架的方块身份。新架只在空育种田上提供支撑，既不接粉也不能叠架。
 * 旧版本的田间记录按原实例识别，交给迁移器处理。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
@Component
final class CropRack implements IFoliaBlockDefinition {
    private final FoliaBlockService blocks;
    private final CropField fields;
    private final LegacyCropRacks legacy;
    private final CropVisuals visuals;
    private final FoliaExecutionService execution;

    CropRack(FoliaBlockService blocks, CropField fields, LegacyCropRacks legacy, CropVisuals visuals,
             FoliaExecutionService execution) {
        this.blocks = blocks;
        this.fields = fields;
        this.legacy = legacy;
        this.visuals = visuals;
        this.execution = execution;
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
            return "请把作物架搭在空育种田上。";
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var instance = fieldBelow(soil);
        if (instance == null) {
            return "请把作物架搭在空育种田上。";
        }
        if (!fields.canCover(soil, instance, System.currentTimeMillis())) {
            return "这格育种田已被占用，请先查看田间状态。";
        }
        return null;
    }

    /** 登记支撑前复核空田，终止本轮授粉。 */
    @Override
    public void onPlaced(Block block, FoliaBlockInstance instance, @Nullable ItemStack sourceItem) {
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target == null) {
            throw new IllegalStateException("作物架下方缺少育种田。");
        }
        long now = System.currentTimeMillis();
        var plot = fields.current(soil, target, now);
        if (plot.plant() != null || plot.supported()) {
            throw new IllegalStateException("作物架下方的育种田已被占用。");
        }
        var mounted = new CropFieldState(true, now, -1, null);
        fields.change(soil, target, plot, mounted, new FoliaInventoryChanges(), now);
        visuals.render(block, instance, mounted, now, false);
    }

    /** 旧架首次恢复时迁入土壤，新架只恢复展示。 */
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
            throw new IllegalStateException("作物架没有配套的育种田或旧版记录：" + instance.instanceId());
        }
        visuals.render(block, instance, plot, System.currentTimeMillis(), false);
    }

    /** 阻止栅栏门开关和再次叠架，在玩家直接点到支撑架时说明如何恢复接粉。 */
    @Override
    public boolean onInteract(Block block, FoliaBlockInstance instance, FoliaBlockInteraction interaction) {
        String message = legacy.contains(block, instance) ? "旧作物架等待迁移，请联系管理员。"
                : "空架不接粉，拆下作物架后可以播种或等待花粉。";
        execution.visitOwnedPlayer(interaction.player(),
                (reference, player) -> player.sendActionBar(text(message, NamedTextColor.YELLOW)));
        return true;
    }

    /** 只返还新搭的一副支撑架。未完成迁移的旧架不能兑换为新器具。 */
    @Override
    public List<ItemStack> drops(Block block, FoliaBlockInstance instance, Supplier<ItemStack> defaultItem) {
        if (legacy.contains(block, instance)) {
            throw new IllegalStateException("旧架仍有待迁移的田间数据。");
        }
        return List.of(defaultItem.get());
    }

    /** 拆架后由下方的育种田从当前时刻重新等待花粉。 */
    @Override
    public void onRemoved(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
        visuals.remove(block, instance);
        if (legacy.contains(block, instance)) {
            return;
        }
        var soil = block.getRelative(BlockFace.DOWN);
        var target = fieldBelow(soil);
        if (target != null) {
            var plot = fields.read(soil, target);
            if (plot.supported()) {
                fields.uncover(soil, target, System.currentTimeMillis());
            }
        }
    }

    private @Nullable FoliaBlockInstance fieldBelow(Block soil) {
        return soil.getType() == Material.FARMLAND
                ? blocks.find(soil).filter(value -> value.type().equals(NekoCrops.FIELD)).orElse(null) : null;
    }
}
