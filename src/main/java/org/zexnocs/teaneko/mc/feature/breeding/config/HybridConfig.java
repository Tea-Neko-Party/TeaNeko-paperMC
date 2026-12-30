package org.zexnocs.teaneko.mc.feature.breeding.config;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 一次解析所得的完整育种输入。静态实物投影随构建固定，配对和数值由同一份输入编译。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public record HybridConfig(String release, String channel, String rulesSha256, Rules rules,
                           Map<NamespacedKey, String> labels, Map<NamespacedKey, Species> species, List<Extra> extra) {
    public static final String RESOURCE = HybridNode.RESOURCE;

    public HybridConfig {
        labels = Map.copyOf(labels);
        species = Collections.unmodifiableMap(new LinkedHashMap<>(species));
        extra = List.copyOf(extra);
    }

    /**
     * 检查整份静态登记，禁止结构和公式混改时仅应用一部分。
     *
     * @param expected 包内构建使用的配置
     * @throws IllegalArgumentException 渠道、物种实物或显示名不匹配
     */
    public void requireBindings(HybridConfig expected) {
        if (!expected.channel.equals(channel)) {
            throw new HybridValidationException(RESOURCE, "$.channel", "与构建渠道 " + expected.channel + " 不同。", null);
        }
        var changed = new TreeSet<String>();
        for (var key : expected.species.keySet()) {
            var original = expected.species.get(key);
            var current = species.get(key);
            if (current == null || current.tier != original.tier || !current.model.equals(original.model)
                    || !current.binding.equals(original.binding)) {
                changed.add(key.toString());
            }
        }
        species.keySet().stream().filter(key -> !expected.species.containsKey(key))
                .forEach(key -> changed.add(key.toString()));
        labels.forEach((key, label) -> {
            if (!label.equals(expected.labels.get(key))) {
                changed.add(key.toString());
            }
        });
        if (!changed.isEmpty()) {
            throw new HybridValidationException(RESOURCE, changed);
        }
    }

    /**
     * 与公式同代的准入规则和分配参数。旧版未设上限的组只进入组名集合。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    public record Rules(int maxTierStep, double threshold, double shareCap, double firstShare,
                        Set<String> pools, Map<String, Double> limits, double sameSpecies,
                        Map<String, Map<String, Integer>> expansion, HybridFormula formula,
                        Map<Integer, List<Map<String, Integer>>> reference, double minReserve, double maxReserve) {
        public Rules {
            pools = Set.copyOf(pools);
            limits = Map.copyOf(limits);
            var rows = new LinkedHashMap<String, Map<String, Integer>>();
            expansion.forEach((source, row) -> rows.put(source, Map.copyOf(row)));
            expansion = Map.copyOf(rows);
            var vectors = new TreeMap<Integer, List<Map<String, Integer>>>();
            reference.forEach((tier, group) -> vectors.put(tier, group.stream().map(Map::copyOf).toList()));
            reference = Collections.unmodifiableMap(vectors);
        }

        /** @return 是否采用多目标分配和逐阶育种规则 */
        public boolean diversity() {
            return formula.diversity;
        }

        /**
         * @param leftTier 第一株物种阶位
         * @param rightTier 第二株物种阶位
         * @param childTier 候选物种阶位
         * @return 仅就阶位而言能否产生该目标，首粒和亲本身份由路线装配另行判断
         */
        public boolean reachable(int leftTier, int rightTier, int childTier) {
            int step = diversity() && leftTier != rightTier ? 0 : maxTierStep;
            return childTier > 0 && childTier - Math.max(leftTier, rightTier) <= step;
        }
    }

    /**
     * 一个有实物绑定的育种目标。血统和定向系数不进入物品或玩家界面。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Species(NamespacedKey id, int tier, NamespacedKey model, Binding binding,
                          Map<String, Integer> target, Map<String, Integer> pollen,
                          @Nullable String pool, double base, Map<String, Double> boosts) {
        public Species {
            target = Map.copyOf(target);
            pollen = Map.copyOf(pollen);
            boosts = Collections.unmodifiableMap(new TreeMap<>(boosts));
        }
    }

    /**
     * 已登记实物只有类型，同模板扩种另有完整的静态生成参数。
     * 首粒配方固定获取途径，不会因热载关闭或开放某条杂交路线而变化。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Binding(String kind, @Nullable String shape, @Nullable NamespacedKey specialModel,
                          @Nullable NamespacedKey menuFallback, @Nullable NamespacedKey starter,
                          @Nullable NamespacedKey firstRecipe, @Nullable Initial initial, @Nullable Product product) {
    }

    /**
     * 通用种袋的起始品系，三维取零潜力允许的范围。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Initial(int seconds, int growth, int yield, int resistance, double difficulty) {
    }

    /**
     * 产物可指向原版、已登记物品或复用纸载体模板。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Product(String kind, NamespacedKey id, @Nullable NamespacedKey model,
                          @Nullable NamespacedKey menuFallback) {
    }

    /**
     * 追加的固定配对，不覆盖其他已登记的路线。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Extra(NamespacedKey first, NamespacedKey second, NamespacedKey child,
                        double score, @Nullable Double base) {
    }
}
