package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSupply.Source;
import org.zexnocs.teaneko.mc.feature.workshop.api.IBowPorts.Seals;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.processing.IndustryStock.Line.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.*;

/**
 * 专线单机实存。输入以原格保管，开批时一次消耗并锁定届时交货的出口容量。
 * 分弓保留两路原件，最后一把出机以前不接受下斗。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record IndustryStock(Line line, Map<Integer, Pile> inputs, Map<Integer, Pile> outputs,
                     @Nullable Source source, int remaining, @Nullable Seals seals,
                     @Nullable UUID batch, long due, List<StackSample> west, List<StackSample> east) {
    /**
     * 旧提取机缺专线字段时保持普通工艺。输入、输出按机内逻辑口编号，独立于菜单位置。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    enum Line {
        DRY(EXTRACTOR, "", 0, 0, 0),
        FURNACE(SMELTER, "furnace", 6, 2, 1),
        SPRING(EXTRACTOR, "spring", 8, 1, 2),
        PIVOT(STORAGE_INTERFACE, "pivot", 0, 5, 0);

        final NamespacedKey machine;
        final String compound;
        final int seconds;
        final int in;
        final int out;

        Line(NamespacedKey machine, String compound, int seconds, int in, int out) {
            this.machine = machine;
            this.compound = compound;
            this.seconds = seconds;
            this.in = in;
            this.out = out;
        }

        /** 每口本批应交件数。 */
        int yieldAt(int port) {
            return this == SPRING && port == 0 ? 1 : 3;
        }

        /** 在所属区域按固定工艺生成单件，已有货时只沿用同品原样。 */
        Material product(int port) {
            return this == FURNACE ? Material.GUNPOWDER : port == 0 ? Material.SPRUCE_LOG : Material.PAPER;
        }
    }

    /**
     * 单格库存，数量必须能随原样整叠还原。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Pile(StackSample sample, int count) {
        Pile {
            if (count < 1 || count > sample.maxStackSize()) {
                throw new IllegalArgumentException("专线库存超出单格上限。");
            }
        }
    }

    IndustryStock {
        inputs = Map.copyOf(inputs);
        outputs = Map.copyOf(outputs);
        west = List.copyOf(west);
        east = List.copyOf(east);
        boolean waiting = !west.isEmpty() || !east.isEmpty();
        if (inputs.keySet().stream().anyMatch(i -> i < 0 || i >= line.in)
                || outputs.keySet().stream().anyMatch(i -> i < 0 || i >= line.out)
                || remaining < 0 || (source == null) != (remaining == 0)
                || source != null && (line == DRY || remaining > source.available())
                || (seals != null) != (line == PIVOT && (remaining > 0 || waiting))
                || line == PIVOT && inputs.values().stream().anyMatch(p -> p.count != 1)
                || waiting && (line != PIVOT || west.size() + east.size() > 5 || !inputs.isEmpty())
                || (batch != null) != (waiting || due > 0) || due < 0
                || due > 0 && (line.seconds == 0 || shortage(line, outputs) >= 0)) {
            throw new IllegalArgumentException("专线工艺、授权、批次或出入口库存不符。");
        }
    }

    /** @return 旧机缺字段时的无授权初值 */
    static IndustryStock initial(NamespacedKey type) {
        return empty(SMELTER.equals(type) ? FURNACE : STORAGE_INTERFACE.equals(type) ? PIVOT : DRY);
    }

    static IndustryStock empty(Line line) {
        return new IndustryStock(line, Map.of(), Map.of(), null, 0, null, null, 0, List.of(), List.of());
    }

    /** 在制或仍有授权时不允许拆机、转回普通线。 */
    boolean clear() {
        return batch == null && remaining == 0 && inputs.isEmpty() && outputs.isEmpty();
    }

    /** @return 最先不足的出口，全部放得下时返回负数 */
    static int shortage(Line line, Map<Integer, Pile> outputs) {
        for (int port = 0; port < line.out; port++) {
            var pile = outputs.get(port);
            if (pile != null && pile.count + line.yieldAt(port) > pile.sample.maxStackSize()) {
                return port;
            }
        }
        return -1;
    }

    /** 关闭供给只撤额度。已付的分弓仍须沿绑定的原路发完。 */
    IndustryStock authorize(@Nullable Source next, int count, @Nullable Seals ports) {
        return new IndustryStock(line, inputs, outputs, next, count, ports, batch, due, west, east);
    }

    /** 按指定口增减同种原件，正数仅可入原料格，已付原料不再可退。 */
    IndustryStock move(boolean output, int port, StackSample sample, int delta) {
        var slots = new HashMap<>(output ? outputs : inputs);
        var current = slots.get(port);
        if (delta == 0 || output && delta > 0 || current != null && !current.sample.equals(sample)
                || line == PIVOT && (batch != null || delta < 0 && remaining > 0)) {
            throw new IllegalArgumentException("专线原件与实存不符。");
        }
        int count = Math.addExact(current == null ? 0 : current.count, delta);
        if (count == 0) {
            slots.remove(port);
        } else {
            slots.put(port, new Pile(sample, count));
        }
        return new IndustryStock(line, output ? inputs : slots, output ? slots : outputs, source, remaining,
                seals, batch, due, west, east);
    }

    /** 在区域内仅改动还原副本的损伤，任何额外组件或无磨损的原件都留看。 */
    static boolean expendable(ItemStack bow) {
        if (bow.getType() != Material.BOW || !(bow.getItemMeta() instanceof Damageable damage)
                || damage.getDamage() <= 0) {
            return false;
        }
        var copy = bow.clone();
        damage.resetDamage();
        return copy.setItemMeta(damage) && copy.isSimilar(ItemStack.of(Material.BOW));
    }

    /** 先核机内原料、授权与整批出口余量，避免缺料或堵塞也去占用供株。 */
    boolean canStart() {
        return batch == null && remaining > 0 && inputs.size() == line.in && shortage(line, outputs) < 0;
    }

    /**
     * 只计算一个后像。提交前还要复验田间同号预留及现场，分弓按本次实际分路数验两桶。
     *
     * @param id 本次开批号
     * @param now 实际接单时间
     * @return 材料、额度或机内空间不足时为空
     */
    @Nullable IndustryStock start(UUID id, long now) {
        if (!canStart()) {
            return null;
        }
        var unused = new HashMap<Integer, Pile>();
        var left = new ArrayList<StackSample>();
        var right = new ArrayList<StackSample>();
        for (int port = 0; port < line.in; port++) {
            var pile = inputs.get(port);
            if (line == PIVOT) {
                var bow = pile.sample.item(1);
                if (bow.getType() != Material.BOW) {
                    return null;
                }
                (expendable(bow) ? left : right).add(pile.sample);
            } else if (pile.count > 1) {
                unused.put(port, new Pile(pile.sample, pile.count - 1));
            }
        }
        return new IndustryStock(line, unused, outputs, remaining > 1 ? source : null, remaining - 1,
                seals, id, line == PIVOT ? 0 : now + line.seconds * 1000L, left, right);
    }

    /** 只结已经接下的一批，两个出口同时写入。卸载时间不产生后续批次。 */
    IndustryStock finish(long now) {
        if (due == 0 || now < due) {
            return this;
        }
        var ready = new HashMap<Integer, Pile>();
        for (int port = 0; port < line.out; port++) {
            var old = outputs.get(port);
            var sample = old == null ? StackSample.of(ItemStack.of(line.product(port))) : old.sample;
            ready.put(port, new Pile(sample, (old == null ? 0 : old.count) + line.yieldAt(port)));
        }
        return new IndustryStock(line, inputs, ready, source, remaining, seals, null, 0, west, east);
    }

    /** 每笔桶交付只能移除本路首件，另一边的原件不变。 */
    IndustryStock dispatch(boolean left) {
        var nextWest = left ? west.subList(1, west.size()) : west;
        var nextEast = left ? east : east.subList(1, east.size());
        boolean more = !nextWest.isEmpty() || !nextEast.isEmpty();
        return new IndustryStock(line, inputs, outputs, source, remaining, more || remaining > 0 ? seals : null,
                more ? batch : null, 0, nextWest, nextEast);
    }
}
