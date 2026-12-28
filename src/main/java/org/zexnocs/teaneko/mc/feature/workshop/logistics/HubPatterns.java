package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 中枢按登记号保存的做法。独立于物流改向，不保存仓位、授权或可领取的成品。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
record HubPatterns(Map<UUID, Pattern> entries) {
    static final HubPatterns EMPTY = new HubPatterns(Map.of());

    HubPatterns {
        var copy = new LinkedHashMap<UUID, Pattern>();
        entries.forEach((id, pattern) -> copy.put(Objects.requireNonNull(id), Objects.requireNonNull(pattern)));
        entries = Collections.unmodifiableMap(copy);
    }

    /**
     * 按声明格序锁定具体替代品。读档仅核结构，旧样品能否还原、配方是否仍许可由实体域判断。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Pattern(String recipeId, int version, List<StackSample> inputs, StackSample output, int amount) {
        Pattern {
            inputs = List.copyOf(inputs);
            if (recipeId.isBlank() || version < 1 || inputs.isEmpty() || inputs.size() > 9
                    || inputs.stream().anyMatch(input -> input.maxStackSize() < 2)
                    || output.maxStackSize() < 2 || amount < 1 || amount > output.maxStackSize()) {
                throw new IllegalArgumentException("中枢样板的做法、品样或产量异常。");
            }
        }
    }
}
