package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 栽培盆实物档位。三档共用地块上限与成品收集规则，实物、存档和交付仍按各自的完整键核对。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
public enum PlanterTier {
    BASIC("planter", 1), POWERED("powered_planter", 2), AUTO("auto_planter", 3);

    private static final Map<NamespacedKey, PlanterTier> TYPES = Stream.of(values())
            .collect(Collectors.toUnmodifiableMap(PlanterTier::key, Function.identity()));
    private final NamespacedKey key;
    private final int slots;

    PlanterTier(String id, int slots) {
        key = new NamespacedKey("teaneko", id);
        this.slots = slots;
    }

    public NamespacedKey key() {
        return key;
    }

    public int slots() {
        return slots;
    }

    /** @return 共用同一生产和存档规则的实物键 */
    public static Set<NamespacedKey> keys() {
        return TYPES.keySet();
    }

    /** @return 对应的盆型，其他机器返回空值 */
    public static @Nullable PlanterTier find(NamespacedKey type) {
        return TYPES.get(type);
    }

    /** @return 是否参与栽培盆混合限量和收集器供货 */
    public static boolean isPlanter(NamespacedKey type) {
        return TYPES.containsKey(type);
    }
}
