package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitSet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.random.RandomGenerator;

/**
 * 两株亲本至多提供四个候选。先枚举独立入选分支，再解互斥，最后按保护、同名和单边填满两槽。
 * 同一组合的概率合并后交给实际抽取和特殊外观预测，查看不会消耗随机数。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
final class CropInheritance {
    private final CropTraitSet rules;
    private final List<Candidate> candidates = new ArrayList<>(4);
    // 每个入槽组合保存该项的双亲最高级，供后续强化比较。预览按等级分布精确加权，不抽随机数。
    final Map<Map<String, Integer>, Double> outcomes = new LinkedHashMap<>();
    final Set<String> protectedIds = new HashSet<>();

    /** 只传入两株已过滤的亲本，子代的物种与阶位再决定各自能否传递。 */
    CropInheritance(CropSpecies target, CropStrain first, CropStrain second) {
        rules = target.traits();
        var species = target.initial().species();
        var ids = new TreeSet<>(first.traits().keySet());
        ids.addAll(second.traits().keySet());
        for (var id : ids) {
            var trait = rules.get(id);
            if (trait == null) {
                continue;
            }
            int left = rules.inheritedLevel(trait, first, species);
            int right = rules.inheritedLevel(trait, second, species);
            if (left == 0 && right == 0) {
                continue;
            }
            int floor = id.equals("legacy") ? 0 : Math.max(first.level("legacy") > 0 ? left : 0,
                    second.level("legacy") > 0 ? right : 0);
            if (floor > 0) {
                protectedIds.add(id);
            }
            int low = Math.min(left, right);
            int high = Math.max(left, right);
            int priority = floor > 0 ? 2 : low > 0 ? 1 : 0;
            candidates.add(new Candidate(trait, high, priority, LevelOdds.of(low, high, floor, trait.max())));
        }
        candidates.sort(Comparator.comparingInt(Candidate::priority).reversed());
        int required = 0;
        for (var candidate : candidates) {
            if (candidate.priority() > 0) {
                required++;
            }
        }
        int branches = 1 << (candidates.size() - required);
        for (int mask = 0; mask < branches; mask++) {
            int selected = (1 << required) - 1 | mask << required;
            double chance = 1;
            for (int i = required; i < candidates.size(); i++) {
                double rate = candidates.get(i).trait().inheritance() / 100.0;
                chance *= (selected & 1 << i) == 0 ? 1 - rate : rate;
            }
            if (chance > 0) {
                resolve(selected, chance);
            }
        }
    }

    /** 声明保证冲突对互不重叠。保护相等时只平分当前分支，未冲突项保持原有概率。 */
    private void resolve(int mask, double chance) {
        for (int i = 0; i < candidates.size(); i++) {
            if ((mask & 1 << i) == 0) {
                continue;
            }
            var first = candidates.get(i);
            String opposite = rules.opposite(first.trait().id());
            if (opposite == null) {
                continue;
            }
            for (int j = i + 1; j < candidates.size(); j++) {
                var second = candidates.get(j);
                if ((mask & 1 << j) != 0 && opposite.equals(second.trait().id())) {
                    if (first.priority() == second.priority()) {
                        chance /= 2;
                        resolve(mask ^ 1 << i, chance);
                    }
                    resolve(mask ^ 1 << j, chance);
                    return;
                }
            }
        }
        if (Integer.bitCount(mask) <= 2) {
            record(mask, chance);
            return;
        }
        // 排序后最高两项的优先级即为合法双项的优先级。只在同档超额候选间等分。
        int highest = Integer.numberOfTrailingZeros(mask);
        int next = Integer.numberOfTrailingZeros(mask & (mask - 1));
        int best = candidates.get(highest).priority();
        int other = candidates.get(next).priority();
        int count = 0;
        int[] choices = new int[6];
        for (int i = highest; i < candidates.size() && candidates.get(i).priority() == best; i++) {
            if ((mask & 1 << i) != 0) {
                for (int j = i + 1; j < candidates.size(); j++) {
                    if ((mask & 1 << j) != 0 && candidates.get(j).priority() == other) {
                        choices[count++] = 1 << i | 1 << j;
                    }
                }
            }
        }
        for (int i = 0; i < count; i++) {
            record(choices[i], chance / count);
        }
    }

    private void record(int mask, double chance) {
        var traits = new TreeMap<String, Integer>();
        for (int i = 0; i < candidates.size(); i++) {
            if ((mask & 1 << i) != 0) {
                var candidate = candidates.get(i);
                traits.put(candidate.trait().id(), candidate.high());
            }
        }
        outcomes.merge(traits, chance, Double::sum);
    }

    /**
     * 按与外观预测一致的分布抽一组入槽项。最后一档吸收等分概率的浮点尾差。
     *
     * @param random 本株的遗传随机源
     * @return 入槽项与各自的双亲最高等级
     */
    Map<String, Integer> select(RandomGenerator random) {
        double roll = random.nextDouble();
        var choices = outcomes.entrySet().iterator();
        var selected = choices.next();
        while (choices.hasNext() && roll >= selected.getValue()) {
            roll -= selected.getValue();
            selected = choices.next();
        }
        return selected.getKey();
    }

    /**
     * 入槽后才分别抽同名项的等级。单边原级保留，共同持有时先抽等级，再合并上限与传承下限。
     *
     * @param selected 已选中项与各自的双亲最高级
     * @param random 本株的遗传随机源
     * @return 供本次新增、强化或受损使用的独立副本
     */
    Map<String, Integer> levels(Map<String, Integer> selected, RandomGenerator random) {
        var levels = new TreeMap<>(selected);
        for (var candidate : candidates) {
            String id = candidate.trait().id();
            if (selected.containsKey(id)) {
                levels.put(id, candidate.levels().draw(random));
            }
        }
        return levels;
    }

    /**
     * 只失去最后一项有效的植物专属才会改变形态。受保护的项不参与选取，降一级仍保留形态。
     *
     * @param selected 已经入槽的特性，值为双亲最高级，实际等级从对应候选的分布取得
     * @return 已抽中受损分支时，特殊形态消失的条件概率
     */
    double appearanceLoss(Map<String, Integer> selected) {
        int choices = 0;
        double loss = 0;
        for (var candidate : candidates) {
            String id = candidate.trait().id();
            if (!selected.containsKey(id)) {
                continue;
            }
            boolean protectedTrait = protectedIds.contains(id);
            if (!protectedTrait) {
                choices++;
            }
            if (candidate.trait().pool() == CropTrait.Pool.PLANT) {
                if (protectedTrait || loss > 0) {
                    return 0;
                }
                var odds = candidate.levels();
                int third = 100 - odds.first() - odds.second();
                loss = (odds.first() * dropChance(1) + odds.second() * dropChance(2) + third * dropChance(3)) / 100;
            }
        }
        return choices == 0 ? 0 : loss / choices;
    }

    /** 已经选中的特性每高一级，整项脱落的机会变为上一级的五分之一。 */
    static double dropChance(int level) {
        return switch (level) {
            case 1 -> 1;
            case 2 -> 0.20;
            case 3 -> 0.04;
            default -> throw new IllegalArgumentException("无效的受损特性等级：" + level);
        };
    }

    /**
     * 按较高等级分行、较低等级分列。表内是一级和二级的百分比，剩余份额为三级。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record LevelOdds(int first, int second) {
        private static final LevelOdds[][] TABLE = {
                {new LevelOdds(75, 25)},
                {new LevelOdds(30, 68), new LevelOdds(8, 84)},
                {new LevelOdds(10, 40), new LevelOdds(0, 25), new LevelOdds(0, 12)}
        };
        private static final LevelOdds[] FIXED = {
                new LevelOdds(100, 0), new LevelOdds(0, 100), new LevelOdds(0, 0)
        };

        /** 先按传承下限和物种上限合并相应档位，实抽与预览使用完全相同的三档概率。 */
        static LevelOdds of(int low, int high, int floor, int max) {
            if (low == 0 || floor == max || max == 1) {
                return FIXED[high - 1];
            }
            var base = TABLE[high - 1][low - 1];
            if (floor <= 1 && max == 3) {
                return base;
            }
            int first = floor > 1 ? 0 : base.first;
            int belowThird = max == 2 ? 100 : base.first + base.second;
            return new LevelOdds(first, belowThird - first);
        }

        int draw(RandomGenerator random) {
            if (first == 100 || second == 100 || first + second == 0) {
                return first == 100 ? 1 : second == 100 ? 2 : 3;
            }
            int roll = random.nextInt(100);
            return roll < first ? 1 : roll < first + second ? 2 : 3;
        }
    }

    /**
     * 过滤后的候选。只有提供保护那株的等级参与保级，双方都保护时取高。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Candidate(CropTrait trait, int high, int priority, LevelOdds levels) {
    }
}
