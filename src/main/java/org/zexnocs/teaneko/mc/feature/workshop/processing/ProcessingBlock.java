package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModels;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;

import java.util.List;
import java.util.concurrent.CancellationException;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation.BACK;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.FIELD;

/**
 * 实物和物品共用机型身份。结算预约属于区块中的放置实例，独立于面板及玩家在线状态。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.11.0
 */
abstract sealed class ProcessingBlock extends WorkshopMachine implements IFoliaItemDefinition, IWorkshopObserver {
    private static final String GRINDER_BODY = "teaneko:machines/grinder/block";
    private static final String EXTRACTOR_BODY = "teaneko:machines/extractor/block";
    private static final String WORKING = "teaneko:machines/extractor/working";
    private final Assembly services;
    private final NamespacedKey body;
    private final @Nullable NamespacedKey detail;

    /**
     * 实物共同使用的已装配服务，不持有玩家、世界或方块。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @Component
    record Assembly(IWorkshop workshop, ProcessingPanel panel, ProcessingContent content,
                    FoliaExecutionService execution, FoliaBlockService blocks, ILogger logger) {
    }

    /**
     * 碾磨机只显示机身，工作进度见面板。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @Component
    @FoliaItemModel(value = "teaneko:machines/grinder", variants = GRINDER_BODY,
            category = "neko_tech", recipeCategory = "machines", menuFallback = Material.GRINDSTONE)
    @FoliaViewModel(value = GRINDER_BODY, rotations = BACK)
    static final class Grinder extends ProcessingBlock {
        Grinder(Assembly services) {
            super(services, GRINDER, GRINDER_BODY, null);
        }
    }

    /**
     * 提取机的同位工作部件仅在加工时显示。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @Component
    @FoliaItemModel(value = "teaneko:machines/extractor", variants = {EXTRACTOR_BODY, WORKING},
            category = "neko_tech", recipeCategory = "machines", menuFallback = Material.BREWING_STAND)
    @FoliaViewModels({
            @FoliaViewModel(value = EXTRACTOR_BODY, rotations = BACK),
            @FoliaViewModel(value = WORKING, rotations = BACK, detail = true)
    })
    static final class Extractor extends ProcessingBlock {
        Extractor(Assembly services) {
            super(services, EXTRACTOR, EXTRACTOR_BODY, WORKING);
        }
    }

    private ProcessingBlock(Assembly services, NamespacedKey key, String model, @Nullable String working) {
        super(services.workshop, key);
        this.services = services;
        body = FoliaItemModelUtils.parse(model, key.asString());
        detail = working == null ? null : FoliaItemModelUtils.parse(working, key.asString());
    }

    /** {@inheritDoc} */
    @Override
    public final ItemStack createStack() {
        var stack = ItemStack.of(carrier());
        var labels = services.content.messages;
        String prefix = "item.teaneko." + key().getKey();
        if (!stack.editMeta(meta -> {
            meta.itemName(text(labels.text(prefix + ".name"), GOLD));
            meta.lore(List.of(text(labels.text(prefix + ".story"), GRAY).decoration(ITALIC, false),
                    text(labels.text(prefix + ".use"), WHITE).decoration(ITALIC, false)));
        })) {
            throw new IllegalStateException("无法写入加工机物品说明：" + key());
        }
        return stack;
    }

    /** {@inheritDoc} */
    @Override
    public final void open(MachineRef ref, FoliaOnlinePlayerRef player, boolean sneaking) {
        services.panel.open(ref, player);
    }

    /** 逐份加工堵塞时没有锁料，拆机仍须等原料和成品全部取空。 */
    @Override
    public final boolean removable(MachineRef ref) {
        return workshop.read(ref, FIELD, ProcessingStock.class, ProcessingStock.EMPTY).removable();
    }

    /** 未决、待取和空闲均撤下工作部件。 */
    @Override
    public final FoliaBlockView view(Block block, FoliaBlockInstance instance) {
        FoliaBlockView.Detail part = null;
        if (detail != null) {
            var ref = workshop.find(instance.instanceId());
            if (ref != null && workshop.online(ref) && !workshop.pending(ref)
                    && workshop.read(ref, FIELD, ProcessingStock.class, ProcessingStock.EMPTY).nextAt() != Long.MAX_VALUE) {
                part = new FoliaBlockView.Detail(instance.instanceId(), detail, null, BACK);
            }
        }
        return new FoliaBlockView(instance.instanceId(), body, BACK, part, true);
    }

    /** 异步提交后在当前区域重新核验放置实例，再按最新库存安排结算。 */
    @Override
    public final void changed(MachineRef ref, Change change) {
        if (!ref.type().equals(key()) || change != Change.LOADED && change != Change.UPDATED) {
            return;
        }
        services.execution.runAtBlock(ref.position(), block -> {
            var instance = services.blocks.find(block).orElse(null);
            if (instance != null && instance.instanceId().equals(ref.instanceId()) && block.getType() == carrier()) {
                onWake(block, instance);
            }
        }).exceptionally(error -> {
            report(ref, error);
            return null;
        });
    }

    /** 仅排下一份截止，旧预约唤醒也重新检查时间；停机、满仓与卸载不轮询。 */
    @Override
    public final void onWake(Block block, FoliaBlockInstance instance) {
        var ref = workshop.find(instance.instanceId());
        long next = ref != null && workshop.online(ref) && !workshop.pending(ref)
                ? workshop.read(ref, FIELD, ProcessingStock.class, ProcessingStock.EMPTY).nextAt() : Long.MAX_VALUE;
        long delay = next - System.currentTimeMillis();
        if (ref == null || next == Long.MAX_VALUE) {
            services.blocks.cancelWake(block, instance);
        } else if (delay <= 0) {
            workshop.advance(ref);
        } else {
            services.blocks.wakeAfter(block, instance, Math.ceilDiv(delay, 50L)).exceptionally(error -> {
                report(ref, error);
                return null;
            });
        }
    }

    /** 区块卸载与预约替换属于正常撤销。 */
    private void report(MachineRef ref, Throwable error) {
        var cause = TaskFuture.unwrapException(error);
        if (!(cause instanceof CancellationException)) {
            services.logger.error("猫猫工坊", "预约加工机结算失败：" + ref, cause);
        }
    }
}
