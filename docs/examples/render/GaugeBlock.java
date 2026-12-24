package org.zexnocs.teaneko.mc.feature.example;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataType;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockViewProvider;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;

/**
 * 用现有田面和小麦模型展示三档读数。实物只保存档位，右键后两类客户端读取同一份快照。
 * 上层是本方块的一部分，沿用方块实例，不创建植株、计时或掉落。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
@Component
public final class GaugeBlock implements IFoliaBlockDefinition, IFoliaBlockViewProvider {
    private static final NamespacedKey BASE = new NamespacedKey("teaneko", "crops/breeding_field");
    private static final NamespacedKey TOP = new NamespacedKey("teaneko", "crops/wheat_seedling");

    private final FoliaBlockService blocks;
    private final FoliaBlockState<Integer> level;

    /** @param blocks 所属实例的登记与刷新服务 */
    public GaugeBlock(FoliaBlockService blocks) {
        this.blocks = blocks;
        level = new FoliaBlockState<>(blocks, new NamespacedKey("example", "level"), PersistentDataType.INTEGER);
    }

    /** @return 实物标识，独立于所复用的模型 */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("example", "gauge");
    }

    /** @return 用于登记的现有方块 */
    @Override
    public Material carrier() {
        return Material.GRASS_BLOCK;
    }

    /** @return 只接受程序登记，无需定义物品 */
    @Override
    public boolean programmaticOnly() {
        return true;
    }

    /** 在所属 Region 先提交读数，再通知一次刷新。未写入读数时只有底座。 */
    @Override
    public boolean onInteract(Block block, FoliaBlockInstance instance, FoliaBlockInteraction interaction) {
        switch (level.read(block, instance).orElse(null)) {
            case null -> level.write(block, instance, 1);
            case 1 -> level.write(block, instance, 7);
            case 7 -> level.remove(block, instance);
            default -> throw new IllegalStateException("未知的示例读数。");
        }
        blocks.refreshView(block, instance);
        return true;
    }

    /** @return 登记、恢复和主动刷新均从已提交的读数生成同一份外观 */
    @Override
    public FoliaBlockView view(Block block, FoliaBlockInstance instance) {
        var top = level.read(block, instance)
                .map(stage -> new FoliaBlockView.Detail(instance.instanceId(), TOP, stage, FoliaViewRotation.NONE))
                .orElse(null);
        return new FoliaBlockView(instance.instanceId(), BASE, FoliaViewRotation.NONE, top);
    }

    /** 仅清理旧实例自己的字段，平台负责撤下外观。 */
    @Override
    public void onRemoved(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
        level.remove(block, instance);
    }
}
