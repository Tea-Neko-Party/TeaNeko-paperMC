package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.core.esc.EscComponent;
import org.zexnocs.teaneko.core.esc.EscComponents;
import org.zexnocs.teaneko.core.esc.IEscEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * 品系只包含能随种子传递的数据。植株实例、出生地、亲本和本轮风险由田地单独保存。
 *
 * @param species 种子物品标识
 * @param components 三维、潜力与基础时长、已有特性及可选扩展
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
public record CropStrain(NamespacedKey species, EscComponents components) implements IEscEntity<NamespacedKey> {
    public static final EscComponent<Stats> STATS = new EscComponent<>("teaneko:crop/stats", Stats.class);
    public static final EscComponent<Traits> TRAITS = new EscComponent<>("teaneko:crop/traits", Traits.class);
    public static final EscComponent<Cultivation> CULTIVATION =
            new EscComponent<>("teaneko:crop/cultivation", Cultivation.class);
    public static final Set<EscComponent<?>> BASE = Set.of(STATS, TRAITS, CULTIVATION);
    public static final EscComponent<Legacy> HISTORY = new EscComponent<>("teaneko:crop/legacy", Legacy.class);

    /** 在组装快照时统一校验潜力上限与扩展的物种范围。 */
    public CropStrain {
        Objects.requireNonNull(species, "品系必须指定物种。");
        for (var required : BASE) {
            if (!components.has(required)) {
                throw new IllegalArgumentException("品系 " + species + " 缺少基础组件：" + required.id());
            }
        }
        if (components.require(STATS).highest() > components.require(CULTIVATION).limit()) {
            throw new IllegalArgumentException("三项基础值不能超过本粒种子的潜力上限。");
        }
        if (components.entries().size() > BASE.size()) {
            for (var entry : components.entries()) {
                var key = entry.component();
                if (BASE.contains(key) || key == HISTORY) {
                    continue;
                }
                if (!(key instanceof CropAttribute<?> attribute) || !attribute.appliesTo(species)) {
                    throw new IllegalArgumentException("物种 " + species + " 不能携带组件：" + key.id());
                }
            }
        }
    }

    /** 创建不含来源、亲本和旧版基因的普通品系。 */
    public CropStrain(NamespacedKey species, int potential, int baseSeconds, int growth, int yield, int resistance,
                      Map<String, Integer> traits) {
        this(species, new EscComponents(new EscComponents.Entry<>(CULTIVATION, new Cultivation(potential, baseSeconds)),
                new EscComponents.Entry<>(STATS, new Stats(growth, yield, resistance)),
                new EscComponents.Entry<>(TRAITS, new Traits(traits))));
    }

    @Override
    public NamespacedKey id() {
        return species;
    }

    public int growth() {
        return components.require(STATS).growth();
    }

    public int yield() {
        return components.require(STATS).yield();
    }

    public int resistance() {
        return components.require(STATS).resistance();
    }

    public int potential() {
        return components.require(CULTIVATION).potential();
    }

    public int baseSeconds() {
        return components.require(CULTIVATION).baseSeconds();
    }

    public int limit() {
        return components.require(CULTIVATION).limit();
    }

    public Map<String, Integer> traits() {
        return components.require(TRAITS).values();
    }

    /** 未获得的特性按零生效，不占用位置。 */
    public int level(String trait) {
        return traits().getOrDefault(trait, 0);
    }

    /** 返回带指定扩展值的新快照，原有品系不会被修改。 */
    public <T> CropStrain with(CropAttribute<T> key, T value) {
        var updated = components.with(key, value);
        return updated == components ? this : new CropStrain(species, updated);
    }

    public boolean hasAttributes() {
        return components.entries().size() > BASE.size() + (components.has(HISTORY) ? 1 : 0);
    }

    /** 按稳定顺序编码扩展，确保声明顺序不影响堆叠。 */
    public List<CropAttribute<?>> attributes() {
        if (!hasAttributes()) {
            return List.of();
        }
        var result = new ArrayList<CropAttribute<?>>();
        for (var entry : components.entries()) {
            if (entry.component() instanceof CropAttribute<?> attribute) {
                result.add(attribute);
            }
        }
        return List.copyOf(result);
    }

    /** 以本粒基础时间计算一次，避免复种或载入时再次缩时。 */
    public long growthMillis() {
        return Math.round(baseSeconds() * 1000.0 * (1 - benefit(growth(), 0.30, 0.25)));
    }

    /** 正常成熟后多产一份的概率。 */
    public double extraYield() {
        return benefit(this.yield(), 0.50, 0.50);
    }

    /** 结实与瘪籽先修正每次独立结籽，保种与分蘖在结籽之后处理。 */
    public double seedChance() {
        return Math.clamp(1 - benefit(resistance(), 0.20, 0.50)
                + 0.05 * level("fertile") - 0.10 * level("shriveled"), 0, 1);
    }

    /** 只按最终生长与产量判草。抗性单独越线不会增加风险。 */
    public double weedChance() {
        int high = Math.max(growth(), this.yield());
        return high <= 100 ? 0 : 0.10 + 0.35 * excess(high) + 0.30 * excess(growth()) + 0.20 * excess(this.yield());
    }

    private static double benefit(int points, double safe, double extra) {
        return points <= 100 ? safe * 2 * points / (100.0 + points) : safe + extra * excess(points);
    }

    private static double excess(int points) {
        return points <= 100 ? 0 : (Math.pow(2, (points - 100) / 40.0) - 1) / (Math.pow(2, 2.5) - 1);
    }

    /**
     * 潜力只开放上限，基础时间不参与等级变化。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Cultivation(int potential, int baseSeconds) {
        public static final int MAX = 21;

        public Cultivation {
            if (potential < 0 || potential > MAX || baseSeconds <= 0) {
                throw new IllegalArgumentException("潜力须在 0 至 21 级之间，基础时长须为正数。");
            }
        }

        public int limit() {
            return limit(potential);
        }

        /** 前四级每级五点，之后每级十点。 */
        public static int limit(int level) {
            return 5 * (level + 1) + 5 * Math.max(0, level - 3);
        }
    }

    /**
     * 已经结算完潜力变化与封顶的三项实际点数。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Stats(int growth, int yield, int resistance) {
        public Stats {
            if (growth < 1 || yield < 1 || resistance < 1) {
                throw new IllegalArgumentException("三项基础值均须为正数。");
            }
        }

        int highest() {
            return Math.max(Math.max(growth, this.yield), resistance);
        }
    }

    /**
     * 只有实际拥有的特性才占位，按标识排序以保持序列化稳定。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Traits(Map<String, Integer> values) {
        public Traits {
            if (values.size() > 2 || values.keySet().stream().anyMatch(String::isBlank)
                    || values.values().stream().anyMatch(value -> value < 1 || value > 3)) {
                throw new IllegalArgumentException("普通种子至多携带两项有效特性。");
            }
            values = Collections.unmodifiableMap(new TreeMap<>(values));
        }
    }

    /**
     * 仅存量品系保留的原始记录，包括零点、旧性状和四个位点。新一代不再继承旧规则。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    public record Legacy(int growth, int yield, int resistance, CropGenes genes, String trait, int value) {
        public Legacy {
            if (growth < 0 || growth > 10 || yield < 0 || yield > 10 || resistance < 0 || resistance > 10
                    || value < 0 || value > 10) {
                throw new IllegalArgumentException("旧品系数值必须在零至十之间。");
            }
        }
    }
}
