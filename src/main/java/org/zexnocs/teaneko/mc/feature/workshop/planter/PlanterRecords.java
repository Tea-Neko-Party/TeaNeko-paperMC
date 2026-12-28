package org.zexnocs.teaneko.mc.feature.workshop.planter;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.GROWTH;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status.*;

/**
 * 核对栽培盆生产存档与外部实际交付。只比较封存的两个时刻，不在恢复时推进生产或重抽收成。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
@Component
final class PlanterRecords implements IWorkshopRecords {

    /** {@inheritDoc} */
    @Override
    public Set<NamespacedKey> machines() {
        return Set.of(PlanterContent.PLANTER);
    }

    /** 空盆也在首次登记时持久化生产快照，缺失时无法证明原有库存为空。 */
    @Override
    public Map<String, Field<?>> fields(NamespacedKey type) {
        return PlanterContent.PLANTER.equals(type)
                ? Map.of(GROWTH, Field.inventory(State.class, State::empty, State::removable)) : Map.of();
    }

    /** 固定玩家确认的修订、原槽与取一意图。盆内可取量和背包可装量仅用于试算。 */
    static WorkshopRequest request(UUID clickId, Action action, long revision, long rounds, String click,
                                   int slot, int expectedCount, @Nullable StackSample sample) {
        return WorkshopRequest.of(clickId, "planter." + action.name(),
                Long.toString(revision), Long.toString(rounds), click, Integer.toString(slot),
                Integer.toString(expectedCount), sample == null ? "" : Integer.toString(sample.format()),
                sample == null ? "" : sample.encoded(), sample == null ? "" : Integer.toString(sample.maxStackSize()));
    }

    /** 手工操作要求页面原修订。自动收集以生产推进后的实时报价为准，只固定供货盆。 */
    @Override
    public boolean matchesSource(UUID entry, UUID source, long revision, WorkshopRequest request) {
        var args = request.arguments();
        return entry.equals(source) && args.size() == 8 && args.getFirst().equals(
                "logistics.container".equals(request.action()) ? source.toString() : Long.toString(revision));
    }

    /** 自动收集只能向指定箱桶交付产品。玩家扣槽按原整叠核验，右键至多交付一件。 */
    private static boolean confirmed(WorkshopRequest request, Action action, State current, Transfer.Plan plan) {
        var args = request.arguments();
        if (args.size() != 8) {
            return false;
        }
        if (!plan.endpoint().startsWith("player:")) {
            return action == Action.TAKE_PRODUCT && "logistics.container".equals(request.action())
                    && plan.endpoint().equals("container:" + args.get(2));
        }
        var slot = plan.slots().getFirst();
        boolean deposit = slot.beforeCount() > slot.afterCount();
        var sample = Objects.requireNonNull(deposit ? slot.before() : slot.after());
        boolean one = "RIGHT".equals(args.get(2));
        if (!request.action().equals("planter." + action.name()) || !args.get(1).equals(Long.toString(current.rounds()))
                || !one && !"LEFT".equals(args.get(2)) || plan.amount() > (one ? 1 : sample.maxStackSize())
                || !args.get(3).equals(deposit ? Integer.toString(slot.index()) : "-1")
                || !args.get(4).equals(deposit ? Integer.toString(slot.beforeCount()) : "0")
                || !args.get(5).equals(Integer.toString(sample.format())) || args.get(6).isBlank()
                || !args.get(7).equals(Integer.toString(sample.maxStackSize()))) {
            return false;
        }
        // 新旧菜单均按补入前的空位报价，立即用掉的肥药不增加本次可补数量。
        if (action == Action.PUT_SUPPLY && plan.amount() != Math.min(one ? 1 : slot.beforeCount(),
                sample.maxStackSize() - current.supplyCount())) {
            return false;
        }
        // 补入已有用料时，实体域按原版同品验真，改槽计划沿用原库存编码。
        return action == Action.PUT_SUPPLY && current.supply() != null || args.get(6).equals(sample.encoded());
    }

    /** 一次只能转移一个槽的同品实物。箱桶只收产品，母种、插件和用料仅允许本人背包操作。 */
    @Override
    public boolean matchesTransfer(String key, @Nullable Object before, Object after, Transfer.Plan plan,
                                   WorkshopRequest request) {
        if (!GROWTH.equals(key) || !(before instanceof State current) || !(after instanceof State next)
                || next.at() < current.at() || next.at() >= current.nextAt()) {
            return false;
        }
        var slot = plan.slots().getFirst();
        boolean deposit = slot.beforeCount() > slot.afterCount();
        var sample = Objects.requireNonNull(deposit ? slot.before() : slot.after());
        boolean sameMother = Objects.equals(current.mother(), next.mother());
        boolean samePlugin = current.module() == next.module() && Objects.equals(current.plugin(), next.plugin());
        boolean sameSupply = current.supplyCount() == next.supplyCount()
                && Objects.equals(current.supply(), next.supply());
        // 拆下插件才会重置控制参数。取出母种可以终止在途轮次，其余交付不能改定量目标、余轮或停机意图。
        boolean removePlugin = !samePlugin && !deposit;
        if (removePlugin ? next.batch() || next.target() != 1 || next.waitFertilizer()
                : current.batch() != next.batch() || current.target() != next.target()
                || current.waitFertilizer() != next.waitFertilizer()) {
            return false;
        }
        boolean sameProgress = current.rounds() == next.rounds() && current.random() == next.random();
        boolean sameStock = current.productCount() == next.productCount()
                && Objects.equals(current.product(), next.product());
        // 实投同笔开轮。旧 PUT_SEED 只能对应原样停机，不能把未开工的凭据解释为已扣肥。
        if (deposit && !sameMother && confirmed(request, Action.PUT_SEED_AUTO, current, plan)) {
            if (!samePlugin || !sameStock || plan.amount() != 1 || current.mother() != null
                    || next.mother() == null || next.mother().changed() || !sample.equals(next.mother().original())
                    || next.stopAfterRound() || next.remaining() != (current.batch() ? current.target() : 0)) {
                return false;
            }
            if (current.product() != null && current.productCount() == current.product().maxStackSize()) {
                return next.status() == FULL && sameProgress && sameSupply;
            }
            return opensRound(current, next, sameProgress, sameSupply);
        }
        if (removePlugin || !sameMother && !deposit) {
            if (next.remaining() != 0 || next.stopAfterRound()) {
                return false;
            }
        } else if (current.remaining() != next.remaining() || current.stopAfterRound() != next.stopAfterRound()) {
            return false;
        }
        if (!sameStock) {
            if (deposit || !sameMother || !samePlugin || !confirmed(request, Action.TAKE_PRODUCT, current, plan)
                    || current.productCount() - next.productCount() != plan.amount()
                    || !sample.equals(current.product()) || next.product() != null && !sample.equals(next.product())) {
                return false;
            }
            if (current.status() != FULL) {
                return sameSupply && sameProgress && current.status() == next.status()
                        && Objects.equals(current.round(), next.round());
            }
            return opensRound(current, next, sameProgress, sameSupply);
        }
        if (!sameMother) {
            if (!samePlugin || !sameSupply || !sameProgress || plan.amount() != 1) {
                return false;
            }
            if (deposit) {
                return confirmed(request, Action.PUT_SEED, current, plan)
                        && current.stopped() && next.status() == current.status()
                        && current.mother() == null && next.mother() != null
                        && !next.mother().changed() && sample.equals(next.mother().original());
            }
            // 退化后的品系、模型和说明由实体域按原母种重建，不能把旧组件当作交付样品。
            var mother = current.mother();
            if (mother == null || next.mother() != null
                    || current.status() == WAIT_HERBICIDE || next.status() != IDLE) {
                return false;
            }
            var action = current.status() == RUNNING ? Action.ABORT_SEED : Action.TAKE_SEED;
            return confirmed(request, action, current, plan) && (mother.changed() || sample.equals(mother.original()));
        }
        if (!samePlugin) {
            var action = deposit ? Action.PUT_PLUGIN : Action.TAKE_PLUGIN;
            var expected = removePlugin && current.status() == COMPLETED ? IDLE : current.status();
            return confirmed(request, action, current, plan) && current.stopped() && next.status() == expected
                    && sameProgress && sameSupply && current.supply() == null && plan.amount() == 1 && (deposit
                    ? current.plugin() == null && sample.equals(next.plugin())
                    : next.plugin() == null && sample.equals(current.plugin()));
        }
        var action = deposit ? Action.PUT_SUPPLY : Action.TAKE_SUPPLY;
        return confirmed(request, action, current, plan)
                && matchesSupply(current, next, sample, deposit ? plan.amount() : -plan.amount());
    }

    /** 投种或腾位后都先等肥，只有确实开轮才核销一份现肥。 */
    private static boolean opensRound(State current, State next, boolean sameProgress, boolean sameSupply) {
        if (current.waitFertilizer() && current.supplyCount() == 0) {
            return sameSupply && sameProgress && next.status() == WAIT_FERTILIZER;
        }
        boolean fertilized = current.module() == Module.FERTILIZER && current.supplyCount() > 0;
        return started(current, next, fertilized) && (fertilized
                ? current.supplyCount() - next.supplyCount() == 1
                && (next.supply() == null || next.supply().equals(current.supply()))
                : sameSupply);
    }

    /** 等肥补一件可立即开轮；等药补齐后须一次扣足整剂，实存可能不增反减。 */
    private static boolean matchesSupply(State current, State next, StackSample sample, int delta) {
        long count = (long) current.supplyCount() + delta;
        if (count < 0 || count > sample.maxStackSize()
                || current.supply() != null && !sample.equals(current.supply())
                || next.supply() != null && !sample.equals(next.supply())) {
            return false;
        }
        if (current.status() == WAIT_FERTILIZER) {
            return started(current, next, true) && next.supplyCount() == count - 1;
        }
        if (current.status() == WAIT_HERBICIDE && count >= current.weedLevel()) {
            var resumed = current.round().resumedAt(next.at());
            return next.status() == RUNNING && resumed.equals(next.round()) && next.rounds() == current.rounds()
                    && current.random() == next.random() && next.supplyCount() == count - current.weedLevel();
        }
        return current.status() == next.status() && current.rounds() == next.rounds()
                && current.random() == next.random() && Objects.equals(current.round(), next.round())
                && next.supplyCount() == count;
    }

    /** 本笔只能从操作时刻新开一轮。校验序列的下一项，不重抽已封存的草害和产量。 */
    private static boolean started(State current, State next, boolean fertilized) {
        return next.status() == RUNNING && next.rounds() == current.rounds() + 1
                && next.random() == new SplittableRandom(current.random()).nextLong()
                && next.round().start() == next.at() && next.round().fertilized() == fertilized;
    }
}
