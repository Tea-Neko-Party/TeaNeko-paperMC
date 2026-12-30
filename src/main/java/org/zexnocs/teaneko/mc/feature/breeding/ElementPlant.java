package org.zexnocs.teaneko.mc.feature.breeding;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * 噬元种的单株快照。出生事实、实际库存和经历随株，阶段和段首环境随本轮保存。
 *
 * @param origin 唯一出生记录
 * @param revision 种取和借粉复核用的修订
 * @param stock 六散项、复合实存与留量
 * @param completed 本轮已入账段数，四段后成熟
 * @param durationMillis 本轮每段固定时长
 * @param absorbMask 下一段要收的项，最低位为风
 * @param pauseAfter 已约本段末暂停，或已停在预约点
 * @param running 已冻结的段，携带、暂停、等候采样和成熟时为空
 * @param history 本轮净收、休养状态和本人跨轮实传经历
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementPlant(ElementOrigin origin, long revision, ElementStock stock, int completed,
                    long durationMillis, int absorbMask, boolean pauseAfter, @Nullable Segment running,
                    ElementHistory history) {
    static final int ALL = 0b111111;
    static final BigDecimal CAPACITY = BigDecimal.valueOf(60);
    static final BigDecimal WIND_COST = ElementStock.WIND;

    ElementPlant {
        if (revision < 0 || completed < 0 || completed > 4 || (absorbMask & ~ALL) != 0
                || !origin.seed().acceptsDuration(durationMillis) || durationMillis <= 0
                || history.receipts().size() > completed || completed == 4 && (running != null || pauseAfter
                || history.resting() || history.trial())
                || running != null && (running.endsAt() - running.startedAt() != durationMillis
                || (running.environment().soil() == null) != (history.owner() == null)
                || running.shift() != null && (completed == 0 || history.trial()))) {
            throw new IllegalArgumentException("噬元种修订、阶段、吸收选择或段长无效。");
        }
        if (!stock.fits(origin.capacity())
                || stock.compounds().keySet().stream().anyMatch(id -> ElementStock.tier(id) > origin.tier())) {
            throw new IllegalArgumentException("噬元种实存超过容量、动用了风位或超过本株种阶。");
        }
    }

    /**
     * 保留原始供给和段首选择。移景只应用于这一段，后续补段重新使用当地原始供给。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Segment(long startedAt, long endsAt, ElementEnvironment environment, int absorbMask,
                   ElementHistory.@Nullable Shift shift, BigDecimal moved) {
        Segment {
            if (startedAt < 0 || endsAt <= startedAt || (absorbMask & ~ALL) != 0
                    || (shift == null ? moved.signum() != 0 : moved.signum() <= 0
                    || moved.compareTo(environment.neighbors().get(ElementStock.BASE.indexOf(shift.to()))) > 0)) {
                throw new IllegalArgumentException("噬元种本段起止、移景或吸收选择无效。");
            }
        }
    }

    /** 出生只入账一次。真正种下时再按当时启用的特性确定首轮段长。 */
    static ElementPlant initial(ElementOrigin origin) {
        return new ElementPlant(origin, 0, origin.birth(), 0, origin.seed().growthMillis(), ALL, false, null,
                ElementHistory.EMPTY);
    }

    /** 继承主亲品系和两亲耐受、互补均值。库存只用本次实际入子量，经历从零开始。 */
    static ElementPlant child(UUID childId, ElementOrigin main, ElementOrigin mate, int tier, int capacity,
                              ElementStock stock, @Nullable ElementDirection direction) {
        return initial(new ElementOrigin(childId, null, main.seed(), stock,
                main.heat().add(mate.heat()).divide(BigDecimal.TWO),
                main.wet().add(mate.wet()).divide(BigDecimal.TWO),
                main.heatPair().add(mate.heatPair()).divide(BigDecimal.TWO),
                main.wetPair().add(mate.wetPair()).divide(BigDecimal.TWO),
                main.plantId(), mate.plantId(), Math.incrementExact(Math.max(main.generation(), mate.generation())),
                tier, capacity, direction));
    }

    List<BigDecimal> stored() {
        return stock.loose();
    }

    boolean mature() {
        return completed == 4;
    }

    boolean full() {
        return stock.occupied().compareTo(BigDecimal.valueOf(origin.capacity())) == 0;
    }

    /** @return 本段预计实收，未开始一段时没有新增库存 */
    List<BigDecimal> income() {
        return running == null ? ElementEnvironment.NONE : intake(stock, running, completed).amounts();
    }

    /** @return 本段非风贡献是否受限，或成熟后是否只剩给一次借粉预留的空位 */
    boolean reserved() {
        if (mature()) {
            var wind = stored().getFirst();
            return wind.compareTo(WIND_COST) < 0 && stock.occupied().subtract(wind)
                    .compareTo(BigDecimal.valueOf(origin.capacity()).subtract(WIND_COST)) >= 0;
        }
        return running != null && intake(stock, running, completed).reserved();
    }

    /**
     * 预览、在线入账和离线补算共用同一笔实收结果。只有原档没有实收归属。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Intake(List<BigDecimal> amounts, boolean reserved, ElementHistory.@Nullable Harvest receipt) {
    }

    /** 先按全株空位分摊，再只缩减非风超额部分。邻格实收按最终入账比例向下截取六位。 */
    private Intake intake(ElementStock balance, Segment segment, int count) {
        var env = segment.environment();
        var local = new ArrayList<>(env.neighbors());
        var direction = origin.direction();
        int mask = segment.absorbMask();
        if (count == 0 && direction != null) {
            int from = ElementStock.BASE.indexOf(direction.from());
            int to = ElementStock.BASE.indexOf(direction.to());
            if ((mask & (1 << from)) != 0 && (mask & (1 << to)) != 0 && local.get(to).signum() > 0
                    && local.get(from).signum() > 0) {
                var give = direction.full() ? local.get(from)
                        : local.get(from).divide(BigDecimal.valueOf(3), 6, RoundingMode.DOWN);
                local.set(from, local.get(from).subtract(give));
                local.set(to, local.get(to).add(give));
            }
        }
        int borrowed = -1;
        if (segment.shift() != null) {
            int lost = ElementStock.BASE.indexOf(segment.shift().to());
            local.set(lost, local.get(lost).subtract(segment.moved()));
            borrowed = ElementStock.BASE.indexOf(segment.shift().from());
        }
        var supply = new ArrayList<BigDecimal>(6);
        for (int i = 0; i < 6; i++) {
            var amount = env.biome().get(i).add(env.dimension().get(i)).add(local.get(i));
            if (i == borrowed) {
                amount = amount.add(segment.moved());
            }
            supply.add((mask & (1 << i)) == 0 ? BigDecimal.ZERO : amount);
        }
        var gains = new ArrayList<>(supply);
        var room = BigDecimal.valueOf(origin.capacity()).subtract(balance.occupied());
        share(gains, room);
        var otherRoom = room.add(balance.loose().getFirst()).subtract(WIND_COST).max(BigDecimal.ZERO);
        boolean limited = share(gains.subList(1, gains.size()), otherRoom);
        if (env.soil() == null) {
            return new Intake(List.copyOf(gains), limited, null);
        }
        var own = new ArrayList<>(gains);
        for (int i = 0; i < 6; i++) {
            var received = gains.get(i);
            if (received.signum() == 0) {
                local.set(i, BigDecimal.ZERO);
                continue;
            }
            local.set(i, received.multiply(local.get(i)).divide(supply.get(i), 6, RoundingMode.DOWN));
            if (i == borrowed) {
                var nativeSupply = supply.get(i).subtract(segment.moved());
                own.set(i, received.multiply(nativeSupply).divide(supply.get(i), 6, RoundingMode.DOWN));
            }
        }
        return new Intake(List.copyOf(gains), limited, new ElementHistory.Harvest(env.soil(), own, local));
    }

    /**
     * 只在贡献超过空位时缩减。按精确余数从大到小补齐尾差，同余按原元素顺序。
     * 默认分到百万分之一。多代平均后的群系实收可能更细，此时保留空位已有精度才能填满。
     * 每项最多补一次，零贡献项没有余数，不参与补齐。
     *
     * @param gains 已选贡献，原位替换为分摊后的实收
     * @param room 可用空间
     * @return 是否实际发生缩减
     */
    private static boolean share(List<BigDecimal> gains, BigDecimal room) {
        var total = gains.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(room) <= 0) {
            return false;
        }
        var left = room;
        int scale = Math.max(6, room.stripTrailingZeros().scale());
        var unit = BigDecimal.valueOf(1, scale);
        var remainders = new ArrayList<BigDecimal>(gains.size());
        for (int index = 0; index < gains.size(); index++) {
            var weighted = gains.get(index).multiply(room);
            var gain = weighted.divide(total, scale, RoundingMode.DOWN);
            gains.set(index, gain);
            left = left.subtract(gain);
            remainders.add(weighted.subtract(gain.multiply(total)));
        }
        while (left.compareTo(unit) >= 0) {
            int best = remainders.indexOf(Collections.max(remainders));
            gains.set(best, gains.get(best).add(unit));
            remainders.set(best, BigDecimal.ZERO);
            left = left.subtract(unit);
        }
        return true;
    }

    /** 成交双方各自从已实扣的后像开休养，不能给原株另选试用。 */
    ElementPlant start(long now, ElementEnvironment env, CropBreeding breeding) {
        if (!history.resting() || completed != 0) {
            throw new IllegalStateException("只有刚成交的亲株可以开始休养。");
        }
        return start(now, env, breeding, requireNonNull(history.owner()), false, false, null);
    }

    /**
     * 本轮第一段记录本人和练习资格。暂停后沿用原段长，只有首次跨田接段可借上段邻源。
     *
     * @param now 在田开始时间，待扣种回执时用零占位
     * @param env 本次现场的完整供给
     * @param breeding 用于读取新一轮的有效特性
     * @param owner 本次实际种植者
     * @param practice 是否新开一轮带练
     * @param trial 本轮是否可移景一次
     * @param shift 异地接段时选定的替换，空为照常接段
     * @return 保留同一株号及实存的生长快照
     * @throws IllegalStateException 本轮不能开段或选定的替换已经失效
     */
    ElementPlant start(long now, ElementEnvironment env, CropBreeding breeding, UUID owner,
                       boolean practice, boolean trial, ElementHistory.@Nullable Shift shift) {
        if (running != null || mature() && full() || env.soil() == null) {
            throw new IllegalStateException("生长中、已满储的成熟株或缺少当前田位时不能开段。");
        }
        int next = mature() ? 0 : completed;
        var seed = origin.seed();
        long duration = next == 0
                ? breeding.species(seed.species()).traits().effective(seed).growthMillis()
                : durationMillis;
        var progress = history;
        var moved = BigDecimal.ZERO;
        if (shift != null) {
            var amount = history.shifts(owner, env, absorbMask).get(shift);
            if (next == 0 || amount == null) {
                throw new IllegalStateException("上段实收或当地邻源已不支持这次移景。");
            }
            moved = amount;
        }
        if (next == 0 && !history.resting()) {
            progress = new ElementHistory(Math.incrementExact(history.round()), owner, practice, trial, false,
                    history.evidence(), List.of());
        } else if (!owner.equals(history.owner())) {
            progress = new ElementHistory(Math.max(1, history.round()), owner, false, false, history.resting(),
                    history.evidence(), List.of());
        } else if (history.trial() && history.moved(env)) {
            progress = new ElementHistory(history.round(), owner, history.practice(), false, history.resting(),
                    history.evidence(), history.receipts());
        }
        var segment = new Segment(now, Math.addExact(now, duration), env, absorbMask, shift, moved);
        return new ElementPlant(origin, Math.incrementExact(revision), stock, next, duration, absorbMask, false,
                segment, progress);
    }

    /** 按种取回执确定起算时间，禁止重新采样、换定向或再次消耗本轮试用。 */
    ElementPlant retime(long time) {
        if (running == null || running.startedAt() != 0) {
            throw new IllegalStateException("只有待种下的首段可以按回执确定时间。");
        }
        var segment = new Segment(time, Math.addExact(time, durationMillis), running.environment(),
                running.absorbMask(), running.shift(), running.moved());
        return new ElementPlant(origin, revision, stock, completed, durationMillis, absorbMask, false, segment, history);
    }

    /** 成熟株移栽不重开轮次。原种植者的实收不能由新主人用于练习。 */
    ElementPlant replanted() {
        if (!mature()) {
            throw new IllegalStateException("未成熟的噬元种必须接续原轮。");
        }
        return new ElementPlant(origin, Math.incrementExact(revision), stock, completed, durationMillis, absorbMask,
                false, null, history);
    }

    /**
     * 在线只在段界采样，缺邻区时保留已入账进度，待现场可读才接续。
     * 卸载期间只用上次可信的原始环境，最远推到本轮结束或预约点。
     *
     * @param now 本次结算时刻
     * @param env 新一段的现场供给，未持区或离线补算时为空
     * @param offline 是否在载入时补算
     * @param owner 田档记录的本轮种植者，旧档第一次现场采样后才开始归因
     * @return 已入账并确定下一段的快照，无变化时为原对象
     */
    ElementPlant settle(long now, @Nullable ElementEnvironment env, boolean offline, UUID owner) {
        var progress = history;
        if (history.owner() == null && env != null && (!offline || running == null)) {
            progress = new ElementHistory(1, owner, false, false, false, Map.of(), List.of());
        }
        if (running == null) {
            if (completed == 0 || mature() || pauseAfter || env == null) {
                return this;
            }
            var next = new Segment(now, Math.addExact(now, durationMillis), env, absorbMask, null, BigDecimal.ZERO);
            return new ElementPlant(origin, Math.incrementExact(revision), stock, completed,
                    durationMillis, absorbMask, false, next, progress);
        }
        if (now < running.endsAt()) {
            return this;
        }
        var balance = stock;
        int count = completed;
        var segment = running;
        do {
            var intake = intake(balance, segment, count);
            var loose = new ArrayList<>(balance.loose());
            for (int i = 0; i < loose.size(); i++) {
                var gain = intake.amounts().get(i);
                if (gain.signum() > 0) {
                    loose.set(i, loose.get(i).add(gain));
                }
            }
            balance = new ElementStock(loose, balance.compounds(), balance.reserves());
            count++;
            if (intake.receipt() != null) {
                progress = progress.receive(intake.receipt(), count == 4);
            }
            var following = offline ? segment.environment() : env;
            if (count == 4 || pauseAfter || following == null) {
                segment = null;
                break;
            }
            long start = segment.endsAt();
            segment = new Segment(start, Math.addExact(start, durationMillis), following, absorbMask, null,
                    BigDecimal.ZERO);
        } while (now >= segment.endsAt());
        return new ElementPlant(origin, Math.addExact(revision, count - completed), balance, count,
                durationMillis, absorbMask, count < 4 && pauseAfter, segment, progress);
    }

    /** 在本段中途改选时，段首冻结的选择不变。 */
    ElementPlant withAbsorbMask(int mask) {
        return mask == absorbMask ? this : new ElementPlant(origin, Math.incrementExact(revision), stock, completed,
                durationMillis, mask, pauseAfter, running, history);
    }

    /** 只在生长中接受预约或取消，暂停后的接续须先重新读取环境。 */
    ElementPlant withPauseAfter(boolean pause) {
        if (running == null) {
            throw new IllegalStateException("只有生长中的噬元种可以预约段末暂停。");
        }
        return pause == pauseAfter ? this : new ElementPlant(origin, Math.incrementExact(revision), stock, completed,
                durationMillis, absorbMask, pause, running, history);
    }

    /** 成熟株合拆、留量、借粉与工业实扣共用同一份库存和本轮净余。 */
    ElementPlant withStock(ElementStock balance) {
        if (!mature()) {
            throw new IllegalStateException("只有成熟噬元种可以调动实存。");
        }
        return balance.equals(stock) ? this : new ElementPlant(origin, Math.incrementExact(revision), balance,
                completed, durationMillis, absorbMask, false, null, history.spend(stock, balance));
    }

    /** 真正出苗后生成同笔区块结算的供能株后像，预览和空检不调用。 */
    ElementPlant spendWind(BigDecimal amount) {
        if (!mature() || amount.compareTo(WIND_COST) != 0 || stock.available("wind").compareTo(amount) < 0) {
            throw new IllegalStateException("借粉要求成熟株有足额可用风，扣风量须与本次借粉定额一致。");
        }
        return withStock(stock.spendWind());
    }

    /** 两亲成交后先扣实交、记本人实传并进入待开休养。已会者新轮可移景一次，不沿用旧练习。 */
    ElementPlant retire(UUID owner, UUID childId, Map<String, Integer> out, boolean learned) {
        if (!mature() || childId.equals(origin.plantId()) || out.isEmpty()) {
            throw new IllegalStateException("只有成熟株向另一粒实际交付后才会休养。");
        }
        return new ElementPlant(origin, Math.incrementExact(revision), stock.spend(out), 0, durationMillis,
                absorbMask, false, null, history.retire(owner, childId, out.getOrDefault("life", 0) > 0, learned));
    }

    /** @return 本人是否用这株实际传出过生命 */
    boolean spentLife(UUID owner) {
        var evidence = history.evidence().get(owner);
        return evidence != null && evidence.lifeChild() != null;
    }

    /** @return 本株是否已具备本人传出生命及两地实收的解种条件 */
    boolean canTeach(UUID owner) {
        return mature() && origin.generation() > 0 && spentLife(owner)
                && history.evidence().get(owner).fields().size() == 2;
    }

    /** @return 交前本轮两地自产净余及实际可动量是否足以凭这笔实交练成 */
    boolean learns(UUID owner, Map<String, Integer> out) {
        return mature() && history.learns(owner, out, stock);
    }

    /** 前三段各有两张图，开花用第六号，实际成熟才换第七号。 */
    int stage(long now) {
        if (mature()) {
            return 7;
        }
        boolean half = completed < 3 && running != null && now >= running.startedAt() + Math.ceilDiv(durationMillis, 2);
        return 2 * completed + (half ? 1 : 0);
    }

    /** @return 下次换图或结算的绝对时间，非运行态由外部事件接续 */
    long nextWake(long now) {
        if (running == null) {
            return Long.MAX_VALUE;
        }
        long half = running.startedAt() + Math.ceilDiv(durationMillis, 2);
        return completed < 3 && now < half ? half : running.endsAt();
    }
}
