package org.zexnocs.teaneko.mc.feature.workshop.planter;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Rack;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Socket;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;

import java.util.ArrayList;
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
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Component
final class PlanterRecords implements IWorkshopRecords {

    /** {@inheritDoc} */
    @Override
    public Set<NamespacedKey> machines() {
        return PlanterTier.keys();
    }

    /** 空盆也在首次登记时持久化生产快照，缺失时无法证明原有库存为空。 */
    @Override
    public Map<String, Field<?>> fields(NamespacedKey type) {
        return PlanterTier.isPlanter(type)
                ? Map.of(GROWTH, Field.inventory(State.class, () -> State.empty(type), State::removable)) : Map.of();
    }

    @Override
    public void validate(NamespacedKey type, String key, Object value) {
        if (((State) value).rack().slots().size() != Objects.requireNonNull(PlanterTier.find(type)).slots()) {
            throw new IllegalStateException("栽培盆槽数与实物档位不符：" + type);
        }
    }

    /** 固定玩家确认的修订、原槽与取一意图。盆内可取量和背包可装量仅用于试算。 */
    static WorkshopRequest request(UUID clickId, Action action, long revision, long rounds, String click,
                                   int slot, int expectedCount, @Nullable StackSample sample) {
        return WorkshopRequest.of(clickId, "planter." + action.name(),
                Long.toString(revision), Long.toString(rounds), click, Integer.toString(slot),
                Integer.toString(expectedCount), sample == null ? "" : Integer.toString(sample.format()),
                sample == null ? "" : sample.encoded(), sample == null ? "" : Integer.toString(sample.maxStackSize()));
    }

    /** 旧票只涉及首槽。新槽号独立追加，原背包槽、按键与样品的顺序不变。 */
    static WorkshopRequest request(UUID clickId, Action action, long revision, long rounds, String click,
                                   int slot, int expectedCount, @Nullable StackSample sample, int socket) {
        var request = request(clickId, action, revision, rounds, click, slot, expectedCount, sample);
        if (socket == 0) {
            return request;
        }
        var args = new ArrayList<>(request.arguments());
        args.add(Integer.toString(socket));
        return new WorkshopRequest(clickId, request.action(), args);
    }

    private static int socket(WorkshopRequest request) {
        var args = request.arguments();
        if (args.size() == 8) {
            return 0;
        }
        if (args.size() != 9 || "logistics.container".equals(request.action())) {
            return -1;
        }
        return switch (args.getLast()) {
            case "1" -> 1;
            case "2" -> 2;
            default -> -1;
        };
    }

    /** 手工操作要求页面原修订。自动收集以生产推进后的实时报价为准，只固定供货盆。 */
    @Override
    public boolean matchesSource(UUID entry, UUID source, long revision, WorkshopRequest request) {
        var args = request.arguments();
        return entry.equals(source) && socket(request) >= 0 && args.getFirst().equals(
                "logistics.container".equals(request.action()) ? source.toString() : Long.toString(revision));
    }

    /** 自动收集只能向指定箱桶交付产品。玩家扣槽按原整叠核验，右键至多交付一件。 */
    private static boolean confirmed(WorkshopRequest request, Action action, State current, Transfer.Plan plan) {
        var args = request.arguments();
        if (socket(request) < 0) {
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
        var target = current.rack().slots().get(socket(request));
        // 新旧菜单均按补入前的空位报价，立即用掉的肥药不增加本次可补数量。
        if (action == Action.PUT_SUPPLY && plan.amount() != Math.min(one ? 1 : slot.beforeCount(),
                sample.maxStackSize() - target.count())) {
            return false;
        }
        // 补入已有用料时，实体域按原版同品验真，改槽计划沿用原库存编码。
        return action == Action.PUT_SUPPLY && target.supply() != null || args.get(6).equals(sample.encoded());
    }

    /** 自动收集只改产品。手工只允许改指定原槽，其余槽位和批次设置须逐项守恒。 */
    @Override
    public boolean matchesTransfer(String key, @Nullable Object before, Object after, Transfer.Plan plan,
                                   WorkshopRequest request) {
        if (!GROWTH.equals(key) || !(before instanceof State current) || !(after instanceof State next)
                || next.at() < current.at() || next.at() >= current.nextAt() || current.version() != next.version()) {
            return false;
        }
        int index = socket(request);
        var rack = current.rack();
        if (index < 0 || index >= rack.slots().size() || next.rack().slots().size() != rack.slots().size()) {
            return false;
        }
        var slot = plan.slots().getFirst();
        boolean deposit = slot.beforeCount() > slot.afterCount();
        var sample = Objects.requireNonNull(deposit ? slot.before() : slot.after());
        boolean sameMother = Objects.equals(current.mother(), next.mother());
        boolean sameStock = current.productCount() == next.productCount()
                && Objects.equals(current.product(), next.product());
        boolean sameProgress = current.rounds() == next.rounds() && current.random() == next.random();
        boolean sameSettings = current.batch() == next.batch() && current.target() == next.target()
                && current.waitFertilizer() == next.waitFertilizer();
        boolean sameControl = current.remaining() == next.remaining() && current.stopAfterRound() == next.stopAfterRound();
        var old = rack.slots().get(index);
        var updated = next.rack().slots().get(index);
        if (!Objects.equals(old.plugin(), updated.plugin())) {
            var action = deposit ? Action.PUT_PLUGIN : Action.TAKE_PLUGIN;
            if (!confirmed(request, action, current, plan) || !current.stopped() || !sameProgress
                    || !sameStock || !sameMother || plan.amount() != 1 || next.stopAfterRound()) {
                return false;
            }
            if (deposit) {
                return sameSettings && sameControl && current.status() == next.status()
                        && old.plugin() == null && !rack.has(updated.module())
                        && updated.supply() == null && sample.equals(updated.plugin())
                        && rack.replace(index, updated).equals(next.rack());
            }
            if (!(current.version() == 1 ? rack.removable(index) : current.canRemovePlugin(index))
                    || !sample.equals(old.plugin())
                    || !rack.replace(index, Socket.EMPTY).equals(next.rack())) {
                return false;
            }
            // 历史单槽回执允许定量完成后卸下计数件；新面板要求先取回母种。
            boolean counter = old.module() == Module.COUNTER;
            return next.status() == (counter && current.status() == COMPLETED ? IDLE : current.status())
                    && next.waitFertilizer() == (old.module() != Module.FERTILIZER && current.waitFertilizer())
                    && next.batch() == (!counter && current.batch())
                    && next.target() == (counter ? 1 : current.target())
                    && next.remaining() == (counter ? 0 : current.remaining());
        }
        if (!sameSettings) {
            return false;
        }
        if (!sameMother) {
            if (index != 0 || !sameStock || plan.amount() != 1 || next.stopAfterRound()) {
                return false;
            }
            if (deposit) {
                if (!current.stopped() || current.mother() != null || next.mother() == null
                        || next.mother().changed() || !sample.equals(next.mother().original())) {
                    return false;
                }
                if (confirmed(request, Action.PUT_SEED_AUTO, current, plan)) {
                    if (next.remaining() != (current.batch() ? current.target() : 0)) {
                        return false;
                    }
                    if (current.product() != null && current.productCount() == current.product().maxStackSize()) {
                        return next.status() == FULL && sameProgress && rack.equals(next.rack());
                    }
                    return opensRound(current, next, rack);
                }
                return confirmed(request, Action.PUT_SEED, current, plan) && sameControl && sameProgress
                        && next.status() == current.status() && rack.equals(next.rack());
            }
            // 退化后按当时的真实品系还原母种，不能再要求旧说明与本次交付字节相同。
            var mother = current.mother();
            var action = current.status() == RUNNING ? Action.ABORT_SEED : Action.TAKE_SEED;
            return mother != null && next.mother() == null && current.status() != WAIT_HERBICIDE
                    && next.status() == IDLE && next.remaining() == 0 && sameProgress && rack.equals(next.rack())
                    && confirmed(request, action, current, plan) && (mother.changed() || sample.equals(mother.original()));
        }
        if (!sameControl) {
            return false;
        }
        if (!sameStock) {
            if (index != 0 || deposit || !confirmed(request, Action.TAKE_PRODUCT, current, plan)
                    || current.productCount() - next.productCount() != plan.amount()
                    || !sample.equals(current.product()) || next.product() != null && !sample.equals(next.product())) {
                return false;
            }
            return current.status() == FULL ? opensRound(current, next, rack)
                    : sameRound(current, next) && rack.equals(next.rack());
        }
        var action = deposit ? Action.PUT_SUPPLY : Action.TAKE_SUPPLY;
        if (!confirmed(request, action, current, plan) || old.supply() != null && !old.supply().equals(sample)) {
            return false;
        }
        if (!deposit) {
            return old.count() >= plan.amount() && sameRound(current, next)
                    && rack.replace(index, old.subtract(plan.amount())).equals(next.rack());
        }
        var purpose = rack.purpose(index);
        if (purpose == null) {
            purpose = next.rack().reserveFor();
        }
        if (purpose != Module.FERTILIZER && purpose != Module.WEEDER || !rack.has(purpose)) {
            return false;
        }
        var supplied = rack.refill(index, purpose, sample, plan.amount());
        if (current.status() == WAIT_FERTILIZER && purpose == Module.FERTILIZER) {
            return opensRound(current, next, supplied);
        }
        if (current.status() == WAIT_HERBICIDE && purpose == Module.WEEDER
                && supplied.available(purpose) >= current.weedLevel()) {
            return next.status() == RUNNING && sameProgress && current.round().resumedAt(next.at()).equals(next.round())
                    && supplied.consume(purpose, current.weedLevel()).equals(next.rack());
        }
        return sameRound(current, next) && supplied.equals(next.rack());
    }

    private static boolean sameRound(State current, State next) {
        return current.status() == next.status() && current.rounds() == next.rounds()
                && current.random() == next.random() && Objects.equals(current.round(), next.round());
    }

    /** 只核销开轮所需的一份现肥。核验随机序列的下一项，不重抽已封存的产量或草害。 */
    private static boolean opensRound(State current, State next, Rack rack) {
        boolean fertilized = rack.available(Module.FERTILIZER) > 0;
        if (current.waitFertilizer() && !fertilized) {
            return next.status() == WAIT_FERTILIZER && current.rounds() == next.rounds()
                    && current.random() == next.random() && rack.equals(next.rack());
        }
        return next.status() == RUNNING && next.rounds() == current.rounds() + 1
                && next.random() == new SplittableRandom(current.random()).nextLong()
                && next.round().start() == next.at() && next.round().fertilized() == fertilized
                && (fertilized ? rack.consume(Module.FERTILIZER, 1) : rack).equals(next.rack());
    }
}
