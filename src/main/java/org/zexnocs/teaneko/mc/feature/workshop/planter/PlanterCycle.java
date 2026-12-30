package org.zexnocs.teaneko.mc.feature.workshop.planter;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.breeding.CropLabels;
import org.zexnocs.teaneko.mc.feature.breeding.CropRisk;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 三档栽培盆共用单粒母种与一组实存产品。每次仅在本地副本完成整段结算，调用方按机器修订提交最终快照。
 * 装入物品与还原母种需要物品所属域。时间推进、控制和实际取货只依赖持久值及只读育种声明。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Component
public final class PlanterCycle implements IWorkshopProduction<PlanterCycle.State> {
    static final String GROWTH = "growth";
    private static final int BASIC = 1;
    private static final int MULTI = 2;
    private final IFoliaItemRegistry items;
    private final CropBreeding breeding;
    private final CropLabels labels;

    PlanterCycle(IFoliaItemRegistry items, CropBreeding breeding, CropLabels labels) {
        this.items = items;
        this.breeding = breeding;
        this.labels = labels;
    }

    @Override
    public NamespacedKey machine() {
        return PlanterContent.PLANTER;
    }

    @Override
    public Set<NamespacedKey> machines() {
        return PlanterTier.keys();
    }

    @Override
    public String field() {
        return GROWTH;
    }

    @Override
    public Class<State> type() {
        return State.class;
    }

    /**
     * 生产状态独立于外部收集器是否阻塞。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public enum Status {
        IDLE, RUNNING, FULL, WAIT_FERTILIZER, WAIT_HERBICIDE, DEGRADED, COMPLETED;

        private boolean stopped() {
            return this == IDLE || this == DEGRADED || this == COMPLETED;
        }
    }

    /**
     * 插件登记身份与对应主料，补给格的种类由玩家选定。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    public enum Module {
        NONE(null), FERTILIZER("teaneko:nitrophosphate"), GLEANER(null),
        WEEDER(PlanterContent.HERBICIDE.asString()), COUNTER(null), JOINT(null), RESERVE(null);

        static final Map<NamespacedKey, Module> PLUGINS = Map.of(
                PlanterContent.FERTILIZER, FERTILIZER, PlanterContent.GLEANER, GLEANER,
                PlanterContent.WEEDER, WEEDER, PlanterContent.COUNTER, COUNTER,
                PlanterContent.JOINT, JOINT, PlanterContent.RESERVE, RESERVE);
        private final @Nullable String material;

        Module(@Nullable String material) {
            this.material = material;
        }

        int grade() {
            return this == JOINT || this == RESERVE ? 2 : 1;
        }
    }

    /**
     * 同一槽位绑定插件原件和独立用料。补给槽的用料种类由整盆的绑定决定。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    public record Socket(Module module, @Nullable StackSample plugin, @Nullable StackSample supply, int count) {
        static final Socket EMPTY = new Socket(Module.NONE, null, null, 0);

        public Socket {
            Objects.requireNonNull(module);
            if ((module == Module.NONE) != (plugin == null)
                    || (supply == null ? count != 0 : count < 1 || count > supply.maxStackSize()
                    || module.material == null && module != Module.RESERVE)) {
                throw new IllegalArgumentException("栽培盆插件原件或用料数量无效。");
            }
        }

        Socket subtract(int amount) {
            return new Socket(module, plugin, count == amount ? null : supply, count - amount);
        }
    }

    /**
     * 有序槽位。功能唯一，肥药共用各自唯一的设置，备用格只补绑定用途的差额。
     * 槽位与数量变换只读封存样品，生产与离线交付核对使用同一套扣料顺序。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    public record Rack(List<Socket> slots, @Nullable Module reserveFor) {
        public Rack {
            slots = List.copyOf(slots);
            if (slots.isEmpty() || slots.size() > 3) {
                throw new IllegalArgumentException("栽培盆槽数超出机型范围。");
            }
            var seen = EnumSet.noneOf(Module.class);
            for (var slot : slots) {
                var module = slot.module();
                if (module != Module.NONE && (!seen.add(module) || module.grade() > slots.size())
                        || module == Module.RESERVE && slot.supply() != null && reserveFor == null) {
                    throw new IllegalArgumentException("栽培盆插件重复、越级或备用格未绑定。");
                }
            }
            if (reserveFor != null && (reserveFor.material == null || !seen.contains(reserveFor)
                    || !seen.contains(Module.RESERVE))) {
                throw new IllegalArgumentException("备用格只能绑定已安装的耗材插件。");
            }
        }

        int index(Module module) {
            for (int i = 0; i < slots.size(); i++) {
                if (slots.get(i).module() == module) {
                    return i;
                }
            }
            return -1;
        }

        boolean has(Module module) {
            return index(module) >= 0;
        }

        @Nullable Module purpose(int index) {
            var module = slots.get(index).module();
            return module == Module.RESERVE ? reserveFor : module;
        }

        int available(Module kind) {
            int main = index(kind);
            return main < 0 ? 0 : slots.get(main).count()
                    + (reserveFor == kind ? slots.get(index(Module.RESERVE)).count() : 0);
        }

        /** 停机拆件不能使另一槽的已存料失去用途。空备用格随对应主件自动解绑。 */
        boolean removable(int index) {
            var slot = slots.get(index);
            return slot.plugin() != null && slot.supply() == null
                    && (reserveFor != slot.module() || slots.get(index(Module.RESERVE)).supply() == null);
        }

        Rack replace(int index, Socket slot) {
            var next = new ArrayList<>(slots);
            var old = next.set(index, slot);
            boolean unbind = slot.module() == Module.NONE
                    && (old.module() == Module.RESERVE || old.module() == reserveFor);
            return new Rack(next, unbind ? null : reserveFor);
        }

        /** 玩家投向备用格时才确定其用途，主格存满不会将余量改投到其他槽。 */
        Rack refill(int index, Module kind, StackSample sample, int amount) {
            var slot = slots.get(index);
            var bound = slot.module == Module.RESERVE && reserveFor == null ? new Rack(slots, kind) : this;
            if (kind.material == null || bound.purpose(index) != kind) {
                throw new IllegalArgumentException("用料不属于指定的插件槽。");
            }
            return bound.replace(index, new Socket(slot.module, slot.plugin,
                    slot.supply == null ? sample : slot.supply, slot.count + amount));
        }

        /** 开轮与面板试算按同一有效品系和当前可用空间计算。 */
        int shares(CropStrain active, int room) {
            int limit = has(Module.JOINT) ? Math.min(4, 1 + Math.min(active.growth(), active.yield()) / 15) : 1;
            return Math.min(limit, room);
        }

        /** 在所有用料齐备后一次完成主、备用格扣减，期间不发布中间状态。 */
        Rack consume(Module kind, int amount) {
            if (amount == 0) {
                return this;
            }
            if (amount < 0 || available(kind) < amount) {
                throw new IllegalArgumentException("栽培盆材料不足，不能部分扣料。");
            }
            int main = index(kind);
            var first = slots.get(main);
            int taken = Math.min(first.count(), amount);
            var next = replace(main, first.subtract(taken));
            if (taken == amount) {
                return next;
            }
            int reserve = index(Module.RESERVE);
            return next.replace(reserve, slots.get(reserve).subtract(amount - taken));
        }
    }

    /**
     * PUT_SEED 保留旧凭据和装种试算语义。实投使用 PUT_SEED_AUTO，原袋续养另行确认。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    public enum Action {
        PUT_SEED, PUT_SEED_AUTO, PUT_PLUGIN, PUT_SUPPLY, TAKE_SEED, ABORT_SEED, TAKE_PLUGIN, TAKE_SUPPLY, TAKE_PRODUCT,
        RESUME, STOP, ABANDON, TOGGLE_FERTILIZER, TOGGLE_BATCH, PLUS_ONE, MINUS_ONE, PLUS_EIGHT, MINUS_EIGHT,
        UNBIND
    }

    /**
     * 原物保留额外组件，当前品系是退化后唯一生效的数据。产品样品在装种时一次生成。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Mother(StackSample original, String species, String data, boolean changed, StackSample product) {
        /** 离线核账只读结构，原物身份与产品在本次登记就绪后核验。 */
        public Mother {
            Objects.requireNonNull(original);
            Objects.requireNonNull(product);
            if (NamespacedKey.fromString(species) == null || data.isBlank()) {
                throw new IllegalArgumentException("栽培盆母种物种或品系缺失。");
            }
        }

        /**
         * 装种和恢复都从原物的登记身份读取品系。只有新装种才调用产物工厂，旧盆沿用封存的完整组件。
         * 存货可能来自先前一粒母种，仍须能与当前产品合堆。
         */
        private static Mother admit(IFoliaItemRegistry items, CropBreeding breeding, StackSample original,
                                    @Nullable Mother saved, @Nullable StackSample stock) {
            var item = PlanterProduct.restore(original);
            var key = items.keyOf(item).orElseThrow(() -> new IllegalArgumentException("栽培盆母种缺少登记身份。"));
            var expected = PlanterProduct.SEEDS.get(key);
            if (expected == null) {
                throw new IllegalArgumentException("该物种未开放栽培盆生产：" + key);
            }
            var strain = ICropSeedItem.read(item, key, breeding);
            if (saved != null) {
                var current = saved.decode(breeding);
                if (!key.asString().equals(saved.species) || !saved.changed && !current.equals(strain)) {
                    throw new IllegalArgumentException("栽培盆母种与原物品系不符。");
                }
                if (saved.changed) {
                    checkDamage(strain, current);
                }
            }
            var output = saved == null ? breeding.species(key).product().factory().apply(items, 1)
                    : PlanterProduct.restore(saved.product);
            if (PlanterProduct.identify(items, output) != expected) {
                throw new IllegalArgumentException("栽培盆产品与母种不符。");
            }
            if (stock != null) {
                var stored = PlanterProduct.restore(stock);
                if (PlanterProduct.identify(items, stored) != expected
                        || stored.getMaxStackSize() != output.getMaxStackSize() || !stored.isSimilar(output)) {
                    throw new IllegalArgumentException("栽培盆已有库存与当前产品不能合堆。");
                }
            }
            return saved != null ? saved
                    : new Mother(original, key.asString(), ICropSeedItem.encode(strain), false, StackSample.of(output));
        }

        /** 可能已多次退化。保留原有基础时长和未丢失的特性，不按当前版本重算旧草害。 */
        private static void checkDamage(CropStrain previous, CropStrain damaged) {
            if (damaged.baseSeconds() != previous.baseSeconds() || damaged.potential() > previous.potential()
                    || damaged.growth() > previous.growth() || damaged.yield() > previous.yield()
                    || damaged.resistance() > previous.resistance()
                    || !previous.traits().entrySet().containsAll(damaged.traits().entrySet())) {
                throw new IllegalArgumentException("栽培盆退化品系与原品系不符。");
            }
        }

        /** 按当前育种声明解析持久品系，保留退化后的有效数据。 */
        private CropStrain decode(CropBreeding breeding) {
            return ICropSeedItem.decode(data, NamespacedKey.fromString(species), breeding);
        }
    }

    /**
     * 开轮锁定所有随机结果。救治等待从起点中扣除，半程通过后不会再扣药。
     * 草级、可能的退化品系与收成只供结算，面板从状态读取已公开的草级。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    public record Round(long start, long duration, boolean fertilized, double extraYield, int harvest,
                        int risk, @Nullable String damage, boolean checked,
                        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer portions) {
        public Round {
            int shares = portions == null ? 1 : portions;
            if (shares < 1 || shares > 4 || start < 0 || duration < 2 || start > Long.MAX_VALUE - duration
                    || !Double.isFinite(extraYield) || extraYield < 0 || extraYield > 1
                    || harvest < shares || harvest > 2 * shares || risk < 0 || risk > 3 || (risk == 0) != (damage == null)) {
                throw new IllegalArgumentException("栽培盆轮次数据无效。");
            }
        }

        /** @return 本轮开工时锁定的份数，旧轮次固定一份 */
        int shares() {
            return portions == null ? 1 : portions;
        }

        /** 田间用时已经舍入到毫秒，盆内速度与用肥倍率计算后再舍入一次。 */
        private static long growthMillis(CropStrain active, boolean fertilized) {
            double speed = 0.30 + 0.004 * Math.min(active.growth(), 100);
            return Math.round(active.growthMillis() / speed * (fertilized ? 0.80 : 1.0));
        }

        /** 预览和开轮共用未计入精收插件的多收率。 */
        private static double chance(CropStrain active) {
            return active.extraYield() * (0.25 + 0.005 * Math.min(active.yield(), 100));
        }

        /** 用首个达到一半的整数毫秒处理奇数时长。 */
        private long halfAt() {
            return start + Math.ceilDiv(duration, 2);
        }

        /** 补药只改变后半轮的起算时刻。实时扣料和冷读核对沿用同一份原轮次参数。 */
        Round resumedAt(long at) {
            return new Round(at - Math.ceilDiv(duration, 2), duration, fertilized, extraYield, harvest, risk,
                    damage, true, portions);
        }
    }

    /**
     * 可重启的生产快照。仅实际开轮推进随机序列，时间回拨不能跨过已经处理的事件。
     *
     * @param at 最近一次已结算事件或实际操作时刻
     * @param random 下轮随机输入，独立于墙钟和访问次数
     * @param remaining 未完成的定量轮数，零表示尚未开始或已经完成
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    public record State(int version, long at, long random, long rounds, Status status, @Nullable Mother mother,
                        @Nullable Round round, boolean stopAfterRound, Module module, @Nullable StackSample plugin,
                        boolean waitFertilizer, boolean batch, int target, int remaining,
                        @Nullable StackSample supply, int supplyCount, @Nullable StackSample product, int productCount,
                        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Rack installed)
            implements IWorkshopProduction.IState {
        /** 恢复时拒绝未知格式、悬空轮次和数量不一致的库存。 */
        public State {
            Objects.requireNonNull(module);
            Objects.requireNonNull(status);
            if (at < 0 || rounds < 0 || (version == BASIC ? installed != null : version != MULTI
                    || installed == null || installed.slots().size() < 2 || module != Module.NONE || plugin != null
                    || supply != null || supplyCount != 0)) {
                throw new IllegalArgumentException("栽培盆版本、时刻或轮次无效。");
            }
            if (product == null ? productCount != 0 : productCount < 1 || productCount > product.maxStackSize()) {
                throw new IllegalArgumentException("栽培盆品样与数量不一致。");
            }
            var rack = installed == null ? new Rack(List.of(new Socket(module, plugin, supply, supplyCount)), null)
                    : installed;
            if (waitFertilizer && !rack.has(Module.FERTILIZER) || batch && !rack.has(Module.COUNTER)
                    || round != null && ((round.portions() != null) != (version == MULTI)
                    || round.shares() > 1 && !rack.has(Module.JOINT)
                    || round.shares() > motherCapacity(mother, productCount))) {
                throw new IllegalArgumentException("栽培盆插件与轮次或设置不一致。");
            }
            if (target < 1 || target > 64 || remaining < 0 || remaining > target
                    || remaining > 0 && (!batch || mother == null) || batch && !status.stopped() && remaining == 0
                    || status == Status.COMPLETED && (!batch || remaining != 0)) {
                throw new IllegalArgumentException("栽培盆定量目标与余轮不一致。");
            }
            if (mother == null && status != Status.IDLE || stopAfterRound && round == null
                    || (round != null) != (status == Status.RUNNING || status == Status.WAIT_HERBICIDE)) {
                throw new IllegalArgumentException("栽培盆母种与生产阶段不一致。");
            }
            boolean full = product != null && productCount == product.maxStackSize();
            if (status == Status.FULL && !full || status == Status.WAIT_FERTILIZER && (!waitFertilizer || rack.available(Module.FERTILIZER) != 0)
                    || status == Status.WAIT_HERBICIDE && (!rack.has(Module.WEEDER) || round.checked
                    || rack.available(Module.WEEDER) >= round.risk || at < round.halfAt())) {
                throw new IllegalArgumentException("栽培盆等待原因与库存不一致。");
            }
            if (round != null && (full || at < round.start || round.fertilized && !rack.has(Module.FERTILIZER)
                    || status == Status.RUNNING && (round.checked != (at >= round.halfAt())
                    || at >= round.start + round.duration))) {
                throw new IllegalArgumentException("栽培盆轮次进度与结算状态不一致。");
            }
        }

        /** 保留基础盆的单槽格式，写出时不新增多槽字段。 */
        public State(int version, long at, long random, long rounds, Status status, @Nullable Mother mother,
                     @Nullable Round round, boolean stopAfterRound, Module module, @Nullable StackSample plugin,
                     boolean waitFertilizer, boolean batch, int target, int remaining, @Nullable StackSample supply,
                     int supplyCount, @Nullable StackSample product, int productCount) {
            this(version, at, random, rounds, status, mother, round, stopAfterRound, module, plugin,
                    waitFertilizer, batch, target, remaining, supply, supplyCount, product, productCount, null);
        }

        private static int motherCapacity(@Nullable Mother mother, int productCount) {
            return mother == null ? 0 : mother.product().maxStackSize() - productCount;
        }

        /** @return 基础盆沿用旧字段，其他机型只读有序槽表 */
        Rack rack() {
            return installed != null ? installed : new Rack(List.of(new Socket(module, plugin, supply, supplyCount)), null);
        }

        /** @return 新实物独有的空盆快照 */
        public static State empty() {
            return new State(BASIC, 0, ThreadLocalRandom.current().nextLong(), 0, Status.IDLE, null, null, false,
                    Module.NONE, null, false, false, 1, 0, null, 0, null, 0);
        }

        /** @return 按实物类型建立空机。高级槽不附送原料、插件或生产进度。 */
        static State empty(NamespacedKey type) {
            int slots = Objects.requireNonNull(PlanterTier.find(type)).slots();
            return slots == 1 ? empty() : new State(MULTI, 0, ThreadLocalRandom.current().nextLong(), 0,
                    Status.IDLE, null, null, false, Module.NONE, null, false, false, 1, 0, null, 0, null, 0,
                    new Rack(Collections.nCopies(slots, Socket.EMPTY), null));
        }

        /** @return 是否已停机，定量完成或退化后需要取种重投 */
        public boolean stopped() {
            return status.stopped();
        }

        /** 定量完成只锁住本轮的定量件。其他停机槽可以按各自的实存独立装拆。 */
        boolean canRemovePlugin(int index) {
            var current = rack();
            return stopped() && current.removable(index)
                    && (status != Status.COMPLETED || current.slots().get(index).module() != Module.COUNTER);
        }

        /** @return 机内是否已清空，外部仍须核对所有权和未决交付 */
        public boolean removable() {
            return stopped() && mother == null && rack().slots().stream().allMatch(s -> s.plugin() == null)
                    && product == null;
        }

        /** @return 下一半程或成熟时刻，无定时任务时为最大长整数 */
        @Override
        public long nextAt() {
            if (status != Status.RUNNING) {
                return Long.MAX_VALUE;
            }
            return round.checked ? round.start + round.duration : round.halfAt();
        }

        /** @return 实际待救治的草级，未到半程时始终为零 */
        public int weedLevel() {
            return status == Status.WAIT_HERBICIDE ? round.risk : 0;
        }

        /** @return 本轮已完成百分比，等待救治时固定在半程 */
        public int percent(long now) {
            if (round == null) {
                return 0;
            }
            return status == Status.WAIT_HERBICIDE ? 50 : (int) (100 * (round.duration - left(now)) / round.duration);
        }

        /** @return 按正常生长估算的剩余秒数，向上取整 */
        public long secondsLeft(long now) {
            return round == null ? 0 : Math.ceilDiv(left(now), 1000);
        }

        private long left(long now) {
            long time = status == Status.WAIT_HERBICIDE ? round.halfAt() : Math.max(at, now);
            return Math.max(0, round.start + round.duration - time);
        }
    }

    /**
     * 操作即使未能执行，也保留此前已经到期的草害与收成。
     *
     * @param state 最终快照
     * @param amount 存取实际件数，控制操作成功为一，拒绝为零
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Result(State state, int amount) {
    }

    /**
     * 在实物所属区域、开放生产和取货之前核对旧库存。空盆可能仍有插件、耗材或收成，均须独立验真。
     *
     * @param state 待上线的原始快照
     * @throws InvalidStateException 盆内实物、插件用料或锁定的退化品系与本次登记不符
     */
    @Override
    public void validateLoad(State state) {
        try {
            var rack = state.rack();
            for (int i = 0; i < rack.slots.size(); i++) {
                var slot = rack.slots.get(i);
                if (slot.plugin != null && items.keyOf(PlanterProduct.restore(slot.plugin))
                        .map(Module.PLUGINS::get).orElse(null) != slot.module) {
                    throw new IllegalArgumentException("栽培盆已装插件与登记的功能不符。");
                }
                if (slot.supply != null) {
                    var expected = Objects.requireNonNull(rack.purpose(i)).material;
                    if (items.keyOf(PlanterProduct.restore(slot.supply))
                            .filter(key -> key.asString().equals(expected)).isEmpty()) {
                        throw new IllegalArgumentException("栽培盆耗材与已装插件不符。");
                    }
                }
            }
            var mother = state.mother;
            if (mother == null) {
                if (state.product != null) {
                    PlanterProduct.identify(items, state.product);
                }
                return;
            }
            Mother.admit(items, breeding, mother.original, mother, state.product);
            if (state.round != null && state.round.damage != null) {
                var current = mother.decode(breeding);
                Mother.checkDamage(current, ICropSeedItem.decode(state.round.damage, current.species(), breeding));
            }
        } catch (IllegalArgumentException invalid) {
            throw new InvalidStateException("栽培盆实物或轮次与登记信息不符", invalid);
        }
    }

    /**
     * @param state 盆内快照
     * @return 当前母种的完整品系，空盆返回空值
     * @throws IllegalArgumentException 品系损坏或不属于该物种
     */
    public @Nullable CropStrain strain(State state) {
        return state.mother == null ? null : state.mother.decode(breeding);
    }

    /**
     * 在物品所属域还原母种。正常取回原样品，发生过退化时只更新品系、说明和模型。
     *
     * @param state 已推进到交付时刻的盆内快照
     * @return 仅一粒的真实种子样品，空盆返回空值
     */
    public @Nullable StackSample seed(State state) {
        var mother = state.mother;
        if (mother == null || !mother.changed) {
            return mother == null ? null : mother.original;
        }
        var strain = mother.decode(breeding);
        var species = breeding.species(strain.species());
        return StackSample.of(ICropSeedItem.replace(mother.original.item(1), species, strain, labels));
    }

    /**
     * @param state 已装母种的盆
     * @return 下一轮开工后的生长时长，单位为毫秒。等肥不计等待时间，必须补齐后才开工。
     */
    public long duration(State state) {
        return Round.growthMillis(active(state.mother),
                state.waitFertilizer || state.rack().available(Module.FERTILIZER) > 0);
    }

    /**
     * @param state 已装母种的盆
     * @return 下一轮正常成熟且有两格余量时的多收率
     */
    public double extraYield(State state) {
        double chance = Round.chance(active(state.mother));
        return state.rack().has(Module.GLEANER) ? chance + 0.10 * (1 - chance) : chance;
    }

    /** @return 本轮锁定份数，未开轮时按实际剩余空间试算 */
    int shares(State state) {
        if (state.round != null) {
            return state.round.shares();
        }
        return state.mother == null ? 0
                : state.rack().shares(active(state.mother), state.mother.product.maxStackSize() - state.productCount);
    }

    private CropStrain active(@Nullable Mother mother) {
        var raw = Objects.requireNonNull(mother, "栽培盆尚未装种。").decode(breeding);
        return breeding.species(raw.species()).traits().effective(raw);
    }

    /**
     * 一轮从头开工的读数，不含随机多收。满仓时各项均为零。
     *
     * @param shares 成品格可容纳的基础份数
     * @param duration 整轮毫秒数，等肥时只计补足后的生长时间
     * @param missing 必须先补足的肥料数
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Preview(int shares, long duration, int missing) {
    }

    /**
     * 按成品取空比较两粒种子。袋名随本次核验取得，候选保留袋面原值，轮次仍按实际特性计算。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Comparison(Preview current, Preview candidate, boolean incompatible,
                      String currentName, String candidateName, CropStrain candidateStrain) {
    }

    /**
     * @param state 空盆试装成功后的快照
     * @return 按实存收成和剩余肥料计算的开轮条件
     */
    Preview preview(State state) {
        return preview(state, Objects.requireNonNull(state.mother, "栽培盆尚未装种。"), state.productCount);
    }

    /**
     * 在物品所属域核验背包种袋。只读盆中有效品系和封存产品，不沿用本轮锁定份数或已付肥料。
     *
     * @param state 已装母种的真实快照
     * @param candidate 选中的一粒种袋样品
     * @return 取空收成时的两组读数及现实库存是否冲突
     * @throws IllegalArgumentException 母种缺失、等待救治或品系无法核实
     */
    Comparison compare(State state, StackSample candidate) {
        if (state.mother == null || state.status == Status.WAIT_HERBICIDE) {
            throw new IllegalArgumentException("栽培盆缺少母种或尚待救治。");
        }
        var selected = Mother.admit(items, breeding, candidate, null, null);
        var strain = selected.decode(breeding);
        return new Comparison(preview(state, state.mother, 0), preview(state, selected, 0),
                state.product != null && !state.product.similar(selected.product),
                breeding.species(NamespacedKey.fromString(state.mother.species)).seedName(),
                breeding.species(strain.species()).seedName(), strain);
    }

    /**
     * 空盆拒收时先独立验种，避免把无效种袋误报为库存冲突。
     *
     * @param product 盆内实存收成的样品
     * @param candidate 在物品所属域选中的种袋
     * @return 旧货和候选产品无法合堆时为真
     * @throws IllegalArgumentException 候选母种或产品无法核实
     */
    boolean incompatible(StackSample product, StackSample candidate) {
        var selected = Mother.admit(items, breeding, candidate, null, null);
        return !product.similar(selected.product);
    }

    /** 与开轮顺序一致，先看产品位，再按剩余用料和不足策略确定速度。 */
    private Preview preview(State state, Mother mother, int stored) {
        int room = mother.product.maxStackSize() - stored;
        if (room == 0) {
            return new Preview(0, 0, 0);
        }
        var rack = state.rack();
        var strain = active(mother);
        boolean supplied = rack.available(Module.FERTILIZER) > 0;
        return new Preview(rack.shares(strain, room), Round.growthMillis(strain, supplied || state.waitFertilizer),
                !supplied && state.waitFertilizer ? 1 : 0);
    }

    /**
     * 离线恢复只结算盆内已有资源。每次成功至少占一个产品位，最多推进一组便会受阻。
     *
     * @param state 上次提交的快照
     * @param now 当前毫秒时间
     * @return 结算到当前或首个阻塞点的快照
     */
    @Override
    public State advanceTo(State state, long now) {
        if (state.status != Status.RUNNING || now < state.nextAt()) {
            return state;
        }
        var work = new Work(state, items, breeding);
        while (work.status == Status.RUNNING) {
            var round = work.round;
            long due = round.checked ? round.start + round.duration : round.halfAt();
            if (due > now) {
                break;
            }
            work.at = due;
            if (round.checked) {
                work.harvest();
            } else if (round.risk > 0 && !work.rack.has(Module.WEEDER)) {
                work.degrade();
            } else if (round.risk > work.rack.available(Module.WEEDER)) {
                work.status = Status.WAIT_HERBICIDE;
            } else {
                work.resume();
            }
        }
        return work.snapshot();
    }

    /**
     * 物流按已锁定的相同品样和实际交付数精确扣减。满组的盆只在此刻起重开。
     *
     * @param state 已核对修订与产品报价的来源
     * @param amount 实际交付数量
     * @param now 实际腾位时刻
     * @return 扣减完成的来源快照
     * @throws IllegalArgumentException 非正数或实存不足
     */
    @Override
    public State takeProduct(State state, int amount, long now) {
        var result = apply(state, Action.TAKE_PRODUCT, null, amount, now);
        if (amount <= 0 || result.amount != amount) {
            throw new IllegalArgumentException("交付数量必须为正且不能超过栽培盆实存。");
        }
        return result.state;
    }

    /**
     * 所有动作先结算到操作时刻。放入时在物品所属域验真，取出时上层按背包实收量提交。
     *
     * @param state 当前快照
     * @param action 待执行动作
     * @param input 放入物品的单件样品，其他动作传空值
     * @param amount 存取上限，控制动作传一
     * @param now 本次操作的毫秒时间
     * @return 动作结果，数量为零表示不能执行
     */
    public Result apply(State state, Action action, @Nullable StackSample input, int amount, long now) {
        return apply(state, action, input, amount, now, 0);
    }

    /** 按窗口确认的原槽号操作。母种、产品、模式和启停不指向其他槽。 */
    Result apply(State state, Action action, @Nullable StackSample input, int amount, long now, int socket) {
        var settled = advanceTo(state, now);
        if (amount <= 0 || socket < 0 || socket >= settled.rack().slots.size()
                || action == Action.TAKE_PLUGIN && !settled.canRemovePlugin(socket)) {
            return new Result(settled, 0);
        }
        var work = new Work(settled, items, breeding);
        work.at = Math.max(settled.at, now);
        int actual = switch (action) {
            case PUT_SEED, PUT_SEED_AUTO, PUT_PLUGIN, PUT_SUPPLY -> input == null ? 0 : work.put(action, input, amount, socket);
            case TAKE_SEED, ABORT_SEED, TAKE_PLUGIN, TAKE_SUPPLY, TAKE_PRODUCT -> work.take(action, amount, socket);
            default -> work.control(action) ? 1 : 0;
        };
        return new Result(actual == 0 ? settled : work.snapshot(), actual);
    }

    /**
     * 单次操作的私有工作副本，只在完成整段状态转换后发布新的不可变快照。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    private static final class Work {
        private final IFoliaItemRegistry items;
        private final CropBreeding breeding;
        private long at;
        private long random;
        private long rounds;
        private Status status;
        private @Nullable Mother mother;
        private @Nullable Round round;
        private boolean stopAfterRound;
        private Rack rack;
        private boolean waitFertilizer;
        private boolean batch;
        private int target;
        private int remaining;
        private @Nullable StackSample product;
        private int productCount;

        private Work(State state, IFoliaItemRegistry items, CropBreeding breeding) {
            this.items = items;
            this.breeding = breeding;
            at = state.at;
            random = state.random;
            rounds = state.rounds;
            status = state.status;
            mother = state.mother;
            round = state.round;
            stopAfterRound = state.stopAfterRound;
            rack = state.rack();
            waitFertilizer = state.waitFertilizer;
            batch = state.batch;
            target = state.target;
            remaining = state.remaining;
            product = state.product;
            productCount = state.productCount;
        }

        private State snapshot() {
            if (rack.slots.size() == 1) {
                var single = rack.slots.getFirst();
                return new State(BASIC, at, random, rounds, status, mother, round, stopAfterRound, single.module,
                        single.plugin, waitFertilizer, batch, target, remaining, single.supply, single.count,
                        product, productCount);
            }
            return new State(MULTI, at, random, rounds, status, mother, round, stopAfterRound, Module.NONE, null,
                    waitFertilizer, batch, target, remaining, null, 0, product, productCount, rack);
        }

        /** 只在实际开轮时扣料和推进随机序列。开轮结果与之后的卸载、取货和时钟无关。 */
        private void start() {
            if (product != null && productCount == product.maxStackSize()) {
                status = Status.FULL;
                return;
            }
            boolean fertilized = rack.available(Module.FERTILIZER) > 0;
            if (waitFertilizer && !fertilized) {
                status = Status.WAIT_FERTILIZER;
                return;
            }
            if (fertilized) {
                rack = rack.consume(Module.FERTILIZER, 1);
            }
            var raw = mother.decode(breeding);
            var species = breeding.species(raw.species());
            var active = species.traits().effective(raw);
            var draws = new SplittableRandom(random);
            random = draws.nextLong();
            int risk = CropRisk.roll(species, active, draws.nextLong());
            String damage = risk == 0 ? null
                    : ICropSeedItem.encode(CropRisk.degraded(raw, active, risk, draws.nextLong()));
            int shares = rack.shares(active, mother.product.maxStackSize() - productCount);
            double extra = Round.chance(active);
            boolean glean = rack.has(Module.GLEANER);
            int harvest = shares;
            for (int i = 0; i < shares; i++) {
                if (draws.nextDouble() < extra || glean && draws.nextDouble() < 0.10) {
                    harvest++;
                }
            }
            if (glean) {
                extra += 0.10 * (1 - extra);
            }
            round = new Round(at, Round.growthMillis(active, fertilized), fertilized, extra, harvest,
                    risk, damage, false, rack.slots.size() == 1 ? null : shares);
            rounds++;
            status = Status.RUNNING;
        }

        /** 药足时一次扣清。当场通过和等待补药都从实际通过时刻走完另外半轮。 */
        private void resume() {
            rack = rack.consume(Module.WEEDER, round.risk);
            round = round.resumedAt(at);
            status = Status.RUNNING;
        }

        /** 保留原种实物和批量余轮，仅改写同一粒的当前品系。 */
        private void degrade() {
            mother = new Mother(mother.original, mother.species, Objects.requireNonNull(round.damage), true,
                    mother.product);
            round = null;
            stopAfterRound = false;
            status = Status.DEGRADED;
        }

        /** 实存只接受能装下的部分。双份和只剩一个空位时均算一次成功。 */
        private void harvest() {
            if (product == null) {
                product = mother.product;
            }
            productCount = Math.min(product.maxStackSize(), productCount + round.harvest);
            round = null;
            if (batch) {
                remaining--;
            }
            if (batch && remaining == 0) {
                status = Status.COMPLETED;
            } else if (stopAfterRound) {
                status = Status.IDLE;
            } else {
                start();
            }
            stopAfterRound = false;
        }

        /** 只接受注册身份。原版入口材料不经过田间起始种转换，损坏的输入仍留在原槽。 */
        private int put(Action action, StackSample input, int amount, int index) {
            if (action == Action.PUT_SEED || action == Action.PUT_SEED_AUTO) {
                if (mother != null || !status.stopped()) {
                    return 0;
                }
                try {
                    mother = Mother.admit(items, breeding, input, null, product);
                } catch (IllegalArgumentException rejected) {
                    return 0;
                }
                if (action == Action.PUT_SEED_AUTO) {
                    remaining = batch ? target : 0;
                    start();
                }
                return 1;
            }
            var item = input.item(1);
            NamespacedKey key;
            try {
                key = items.keyOf(item).orElse(null);
            } catch (IllegalArgumentException damaged) {
                return 0;
            }
            if (key == null) {
                return 0;
            }
            var slot = rack.slots.get(index);
            if (action == Action.PUT_SUPPLY) {
                var kind = rack.purpose(index);
                if (kind == null) {
                    kind = key.equals(PlanterContent.HERBICIDE) ? Module.WEEDER : Module.FERTILIZER;
                }
                if (!rack.has(kind) || !key.asString().equals(kind.material)
                        || slot.supply != null && !slot.supply.similar(input)) {
                    return 0;
                }
                int accepted = Math.min(amount, input.maxStackSize() - slot.count);
                if (accepted <= 0) {
                    return 0;
                }
                rack = rack.refill(index, kind, input, accepted);
                if (status == Status.WAIT_FERTILIZER && kind == Module.FERTILIZER) {
                    start();
                } else if (status == Status.WAIT_HERBICIDE && kind == Module.WEEDER
                        && rack.available(kind) >= round.risk) {
                    resume();
                }
                return accepted;
            }
            var installed = Module.PLUGINS.get(key);
            if (!status.stopped() || installed == null || slot.plugin != null || rack.has(installed)
                    || installed.grade() > rack.slots.size()) {
                return 0;
            }
            rack = rack.replace(index, new Socket(installed, input, null, 0));
            return 1;
        }

        /** 母种、插件、未用料和产品各自独立。只有确实腾出了满组产品位才会恢复连续生产。 */
        private int take(Action action, int amount, int index) {
            switch (action) {
                case TAKE_PRODUCT -> {
                    int taken = Math.min(amount, productCount);
                    productCount -= taken;
                    if (productCount == 0) {
                        product = null;
                    }
                    if (status == Status.FULL && taken > 0) {
                        start();
                    }
                    return taken;
                }
                case TAKE_SUPPLY -> {
                    var slot = rack.slots.get(index);
                    int taken = Math.min(amount, slot.count);
                    rack = rack.replace(index, slot.subtract(taken));
                    return taken;
                }
                case TAKE_PLUGIN -> {
                    var removed = rack.slots.get(index).module;
                    rack = rack.replace(index, Socket.EMPTY);
                    if (removed == Module.FERTILIZER) {
                        waitFertilizer = false;
                    }
                    if (removed == Module.COUNTER) {
                        batch = false;
                        target = 1;
                        remaining = 0;
                    }
                }
                case TAKE_SEED, ABORT_SEED -> {
                    if (mother == null || status == Status.WAIT_HERBICIDE
                            || (action == Action.ABORT_SEED) != (status == Status.RUNNING)) {
                        return 0;
                    }
                    mother = null;
                    round = null;
                    remaining = 0;
                    stopAfterRound = false;
                    status = Status.IDLE;
                }
                default -> throw new IllegalArgumentException("未知的栽培盆取物动作。");
            }
            return 1;
        }

        /** 等待下一轮时可立即停机。正在生长时只预约停机，除非已明确确认放弃救治。 */
        private boolean control(Action action) {
            switch (action) {
                case RESUME -> {
                    if (status != Status.IDLE || mother == null) {
                        return false;
                    }
                    if (batch && remaining == 0) {
                        remaining = target;
                    }
                    start();
                }
                case STOP -> {
                    if (status.stopped() || stopAfterRound || status == Status.WAIT_HERBICIDE) {
                        return false;
                    }
                    if (round != null) {
                        stopAfterRound = true;
                    } else {
                        status = Status.IDLE;
                    }
                }
                case ABANDON -> {
                    if (status != Status.WAIT_HERBICIDE) {
                        return false;
                    }
                    degrade();
                }
                case UNBIND -> {
                    int reserve = rack.index(Module.RESERVE);
                    if (reserve < 0 || rack.slots.get(reserve).count > 0 || rack.reserveFor == null) {
                        return false;
                    }
                    rack = new Rack(rack.slots, null);
                }
                case TOGGLE_FERTILIZER -> {
                    if (!status.stopped() || !rack.has(Module.FERTILIZER)) {
                        return false;
                    }
                    waitFertilizer = !waitFertilizer;
                }
                default -> {
                    if (!status.stopped() || status == Status.COMPLETED || !rack.has(Module.COUNTER)) {
                        return false;
                    }
                    if (action == Action.TOGGLE_BATCH) {
                        batch = !batch;
                    } else {
                        int delta = switch (action) {
                            case PLUS_ONE -> 1;
                            case MINUS_ONE -> -1;
                            case PLUS_EIGHT -> 8;
                            case MINUS_EIGHT -> -8;
                            default -> throw new IllegalArgumentException("未知的栽培盆定量动作。");
                        };
                        int adjusted = Math.clamp(target + delta, 1, 64);
                        if (!batch || target == adjusted) {
                            return false;
                        }
                        target = adjusted;
                    }
                    remaining = 0;
                }
            }
            return true;
        }
    }
}
