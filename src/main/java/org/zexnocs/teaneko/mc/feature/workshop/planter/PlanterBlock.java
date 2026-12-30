package org.zexnocs.teaneko.mc.feature.workshop.planter;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModels;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;

import java.util.UUID;
import java.util.concurrent.CancellationException;

import static org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation.BACK;
import static org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation.NONE;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.GROWTH;

/**
 * 栽培盆实物只报告玩家动作、生命周期与截止时间。模型从已确认的母种和当前轮次重建，
 * 阶段切换不改存档，经过半程或成熟点才请求生产结算。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@FoliaViewModels({
        @FoliaViewModel(value = PlanterContent.PLANTER_MODEL, rotations = BACK),
        @FoliaViewModel(value = PlanterContent.POWERED_MODEL, rotations = BACK),
        @FoliaViewModel(value = PlanterContent.AUTO_MODEL, rotations = BACK),
        @FoliaViewModel(stageSource = PlanterBlock.SOURCE, stageTarget = PlanterBlock.TARGET,
                stageScale = 0.86, detail = true, lift = 9f / 16)
})
final class PlanterBlock extends WorkshopMachine implements IWorkshopObserver {
    static final String SOURCE = "teaneko:crops";
    static final String TARGET = "teaneko:machines/planter/plants";
    private static final NamespacedKey CROPS = NamespacedKey.fromString(SOURCE);
    private static final NamespacedKey PLANTS = NamespacedKey.fromString(TARGET);
    private static final int STAGES = 8;
    private final NamespacedKey body;
    private final Assembly services;

    /**
     * 三档实物共用面板、植株和区块调度服务，各自仅处理本机型的事件。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    @Component
    record Assembly(IWorkshop workshop, PlanterPanel panel, PlanterCycle cycle, CropBreeding breeding,
                    FoliaExecutionService execution, FoliaBlockService blocks, ILogger logger) {
    }

    PlanterBlock(Assembly services, NamespacedKey key, String model) {
        super(services.workshop, key);
        this.services = services;
        body = FoliaItemModelUtils.parse(model, key.asString());
    }

    /** {@inheritDoc} */
    @Override
    public void open(MachineRef ref, FoliaOnlinePlayerRef player, boolean sneaking) {
        services.panel.open(ref, player);
    }

    /** 所有插件与用料都必须先从对应槽取回。 */
    @Override
    public boolean removable(MachineRef ref) {
        return key().equals(ref.type()) && workshop.read(ref, GROWTH, PlanterCycle.State.class,
                PlanterCycle.State.empty(ref.type())).removable();
    }

    /** 空盆、未核实或已失效的机器只显示机身，不把世界展示当作母种的来源。 */
    @Override
    public FoliaBlockView view(Block block, FoliaBlockInstance instance) {
        var ref = workshop.find(instance.instanceId());
        FoliaBlockView.Detail plant = null;
        if (ref != null && key().equals(ref.type()) && workshop.online(ref) && !workshop.pending(ref)) {
            var state = workshop.read(ref, GROWTH, PlanterCycle.State.class, PlanterCycle.State.empty(ref.type()));
            var strain = services.cycle.strain(state);
            if (strain != null) {
                var form = services.breeding.species(strain.species()).model(strain);
                var key = FoliaItemModelUtils.derived(form, CROPS, PLANTS);
                var id = new UUID(instance.instanceId().getMostSignificantBits() ^ state.random(),
                        instance.instanceId().getLeastSignificantBits() ^ state.rounds());
                plant = new FoliaBlockView.Detail(id, key, stage(state, System.currentTimeMillis()), NONE);
            }
        }
        return new FoliaBlockView(instance.instanceId(), body, BACK, plant, true);
    }

    /** 待救草时保留半程外观，满仓或已完成时保留成熟阶段。 */
    private static int stage(PlanterCycle.State state, long now) {
        var round = state.round();
        if (round == null) {
            return state.status() == PlanterCycle.Status.COMPLETED || state.status() == PlanterCycle.Status.FULL
                    ? STAGES - 1 : 0;
        }
        if (state.status() == PlanterCycle.Status.WAIT_HERBICIDE) {
            return STAGES / 2;
        }
        long elapsed = Math.clamp(now - round.start(), 0L, round.duration());
        return (int) Math.min(STAGES - 1, elapsed * STAGES / round.duration());
    }

    /** 异步变化只安排最近一次可见变化或生产截止。区块卸载和重放均由平台撤销旧唤醒。 */
    @Override
    public void changed(MachineRef ref, Change change) {
        if (!ref.type().equals(key()) || change != Change.LOADED && change != Change.UPDATED
                || !workshop.online(ref)) {
            return;
        }
        services.execution.runAtBlock(ref.position(), block -> {
            var instance = services.blocks.find(block).orElse(null);
            if (instance != null && key().equals(instance.type()) && instance.instanceId().equals(ref.instanceId())
                    && block.getType() == carrier()) {
                schedule(block, instance, ref, false);
            }
        }).exceptionally(error -> {
            report(error, ref);
            return null;
        });
    }

    /** 旧预约只允许唤醒仍为同档、同一实例的盆。 */
    @Override
    public void onWake(Block block, FoliaBlockInstance instance) {
        var ref = workshop.find(instance.instanceId());
        if (ref != null && key().equals(ref.type())) {
            schedule(block, instance, ref, true);
        }
    }

    /** 到期数据必须由同主队列推进，停机或等药期间完全无定时任务。 */
    private void schedule(Block block, FoliaBlockInstance instance, MachineRef ref, boolean refresh) {
        var blocks = services.blocks;
        if (!workshop.online(ref) || workshop.pending(ref)) {
            blocks.cancelWake(block, instance);
            return;
        }
        var state = workshop.read(ref, GROWTH, PlanterCycle.State.class, PlanterCycle.State.empty(ref.type()));
        var round = state.round();
        if (round == null || state.nextAt() == Long.MAX_VALUE) {
            blocks.cancelWake(block, instance);
            return;
        }
        long now = System.currentTimeMillis();
        if (now >= state.nextAt()) {
            workshop.advance(ref);
            return;
        }
        if (refresh) {
            blocks.refreshView(block, instance);
        }
        long nextStage = round.start() + Math.ceilDiv(round.duration() * (stage(state, now) + 1), STAGES);
        long next = Math.min(state.nextAt(), nextStage);
        blocks.wakeAfter(block, instance, Math.max(1, Math.ceilDiv(next - now, 50L))).exceptionally(error -> {
            report(error, ref);
            return null;
        });
    }

    /** 区块卸载或停服导致的正常撤销无需告警。 */
    private void report(Throwable error, MachineRef ref) {
        if (!(error instanceof CancellationException) && !(error.getCause() instanceof CancellationException)) {
            services.logger.error("猫猫工坊", "更新盆内植株阶段失败：" + ref, error);
        }
    }
}
