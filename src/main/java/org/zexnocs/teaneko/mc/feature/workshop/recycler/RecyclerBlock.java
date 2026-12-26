package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;

import java.util.List;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation.BACK;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.MACHINE;

/**
 * 二阶回收机的放置物和静态机身。库存与余数由工坊记录统一验空，交互只打开本机面板。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Component
@FoliaItemModel(value = "teaneko:machines/recycler", variants = RecyclerBlock.BODY,
        category = "neko_tech", recipeCategory = "machines", menuFallback = Material.COMPOSTER)
@FoliaViewModel(value = RecyclerBlock.BODY, rotations = BACK)
final class RecyclerBlock extends WorkshopMachine implements IFoliaItemDefinition {
    static final String BODY = "teaneko:machines/recycler/block";
    private final NamespacedKey body = FoliaItemModelUtils.parse(BODY, MACHINE.asString());
    private final RecyclerPanel panel;
    private final FoliaMessages messages;

    RecyclerBlock(IWorkshop workshop, RecyclerPanel panel, RecyclerContent content) {
        super(workshop, MACHINE);
        this.panel = panel;
        messages = content.messages;
    }

    /** {@inheritDoc} */
    @Override
    public ItemStack createStack() {
        var stack = ItemStack.of(carrier());
        if (!stack.editMeta(meta -> {
            meta.itemName(text(messages.text("item.teaneko.recycler.name"), GOLD));
            meta.lore(List.of(text(messages.text("item.teaneko.recycler.story"), GRAY).decoration(ITALIC, false),
                    text(messages.text("item.teaneko.recycler.use"), WHITE).decoration(ITALIC, false)));
        })) {
            throw new IllegalStateException("无法写入回收机物品说明。");
        }
        return stack;
    }

    /** {@inheritDoc} */
    @Override
    public void open(MachineRef ref, FoliaOnlinePlayerRef player, boolean sneaking) {
        panel.open(ref, player);
    }

    /** 无独立生产批次或绑定关系，拆机只取决于公共库存验空。 */
    @Override
    public boolean removable(MachineRef ref) {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public FoliaBlockView view(Block block, FoliaBlockInstance instance) {
        return new FoliaBlockView(instance.instanceId(), body, BACK, null, true);
    }
}
