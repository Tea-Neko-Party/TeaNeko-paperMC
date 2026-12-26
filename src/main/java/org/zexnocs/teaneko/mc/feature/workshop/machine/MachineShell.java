package org.zexnocs.teaneko.mc.feature.workshop.machine;

import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;

import java.util.List;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 尚未投产的工坊实物。物品与方块共用身份，归属、重载和回收均经过工坊的正式生命周期。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
abstract class MachineShell extends WorkshopMachine implements IFoliaItemDefinition {
    private final FoliaExecutionService execution;
    private final NamespacedKey body;
    private final Component name;
    private final List<Component> lore;
    private final Component unavailable;

    MachineShell(Assembly assembly, String body) {
        super(assembly.workshop(), assembly.key());
        execution = assembly.execution();
        this.body = FoliaItemModelUtils.parse(body, key().asString());
        var messages = assembly.messages();
        var prefix = "item.teaneko." + key().getKey();
        name = text(messages.text(prefix + ".name"), GOLD);
        lore = List.of(text(messages.text(prefix + ".story"), GRAY).decoration(ITALIC, false),
                text(messages.text("item.teaneko.machine.unavailable"), WHITE).decoration(ITALIC, false));
        unavailable = text(messages.text("workshop.teaneko.machine.unavailable"));
    }

    /** 每次领取或正常拆回只生成一件，身份和物品模型由物品注册表写入。 */
    @Override
    public final ItemStack createStack() {
        var stack = ItemStack.of(carrier());
        if (!stack.editMeta(meta -> {
            meta.itemName(name);
            meta.lore(lore);
        })) {
            throw new IllegalStateException("无法写入工坊机器的物品说明：" + key());
        }
        return stack;
    }

    /** 待机只展示机身。原稿正面与静态栽培盆一致，不挂接生产部件。 */
    @Override
    public final FoliaBlockView view(Block block, FoliaBlockInstance instance) {
        return new FoliaBlockView(instance.instanceId(), body, FoliaViewRotation.BACK, null, true);
    }

    /** 公共层已校验归属、库存、在线状态和修订，本机没有生产或连接关系需要额外解除。 */
    @Override
    public final boolean removable(MachineRef ref) {
        return key().equals(ref.type());
    }

    /** 只向已授权且仍由本区持有的原连接提示，不经手背包或开设投料入口。 */
    @Override
    public final void open(MachineRef ref, FoliaOnlinePlayerRef player, boolean sneaking) {
        execution.visitOwnedPlayer(player, (connection, online) -> online.sendMessage(unavailable));
    }

    /**
     * 内容装配阶段一次性提供的实物标识、平台服务与本地语言快照。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Assembly(NamespacedKey key, IWorkshop workshop, FoliaExecutionService execution, FoliaMessages messages) {
    }
}
