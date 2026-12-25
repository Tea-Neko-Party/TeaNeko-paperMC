package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockGuard;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockViewProvider;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.UUID;

/**
 * 单格机器共同的实物准入。各机只提供交互、外观和能否拆除的业务条件。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public abstract class WorkshopMachine implements IFoliaBlockDefinition, IFoliaBlockViewProvider, IFoliaBlockGuard {
    protected final IWorkshop workshop;
    private final NamespacedKey key;

    protected WorkshopMachine(IWorkshop workshop, NamespacedKey key) {
        this.workshop = workshop;
        this.key = key;
    }

    @Override
    public final NamespacedKey key() {
        return key;
    }

    @Override
    public final Material carrier() {
        return Material.GLASS;
    }

    @Override
    public final boolean beginPlacement(Block block, Player actor, UUID ticket) {
        return workshop.sites().reserve(block, actor, key, ticket);
    }

    @Override
    public final void abortPlacement(FoliaBlockPosition position, UUID ticket, boolean uncertain) {
        workshop.sites().abort(position, ticket, uncertain);
    }

    @Override
    public final void onPlaced(Block block, FoliaBlockInstance instance, @Nullable ItemStack sourceItem) {
        workshop.sites().placed(block, instance);
    }

    @Override
    public final void onLoaded(Block block, FoliaBlockInstance instance) {
        workshop.sites().loaded(block, instance);
    }

    @Override
    public final void onUnloaded(FoliaBlockPosition position, FoliaBlockInstance instance) {
        workshop.sites().unloaded(position, instance);
    }

    @Override
    public final boolean beginBreak(Block block, FoliaBlockInstance instance, Player actor) {
        return workshop.sites().beginBreak(block, instance, actor, this::removable);
    }

    @Override
    public final void abortBreak(FoliaBlockPosition position, FoliaBlockInstance instance) {
        workshop.sites().abortBreak(instance);
    }

    @Override
    public final void onRemoved(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
        workshop.sites().removed(block, instance, reason);
    }

    /** 已识别机器的点击即使失权也不交给原版放置。 */
    @Override
    public final boolean onInteract(Block block, FoliaBlockInstance instance, FoliaBlockInteraction input) {
        var ref = workshop.at(FoliaBlockPosition.capture(block));
        if (ref != null && ref.instanceId().equals(instance.instanceId())) {
            var actor = workshop.sites().actor(ref, input.player());
            if (actor != null) {
                open(ref, actor, input.sneaking());
            }
        }
        return true;
    }

    /**
     * 公共层先按持久记录核对每个库存字段。机型还须明确生产与关系是否允许拆除。
     *
     * @param ref 同一修订和放置人的机器
     * @return 所有机型特有条件均满足时为真
     */
    public abstract boolean removable(MachineRef ref);

    /**
     * @param ref 已授权的机器
     * @param player 含登录代次的操作者
     * @param sneaking 是否潜行操作
     */
    public abstract void open(MachineRef ref, FoliaOnlinePlayerRef player, boolean sneaking);
}
