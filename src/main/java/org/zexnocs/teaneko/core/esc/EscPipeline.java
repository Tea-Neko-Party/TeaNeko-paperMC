package org.zexnocs.teaneko.core.esc;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 初始化时校验并排序的系统集合。仅在业务事件发生时执行，多个执行域可以共享只读声明。
 *
 * @param <E> 实体类型
 * @param <C> 事件类型
 * @param <R> 结果类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public final class EscPipeline<E extends IEscEntity<?>, C, R> {
    private final List<EscSystem<E, C, R>> systems;
    private final Set<EscComponent<?>> dependencies;

    /**
     * @param declarations 当前事件的系统声明
     * @throws IllegalArgumentException 系统标识重复或依赖的组件声明冲突
     */
    public EscPipeline(Collection<EscSystem<E, C, R>> declarations) {
        var ordered = new ArrayList<>(declarations);
        var ids = new HashSet<String>();
        var components = new HashMap<String, EscComponent<?>>();
        for (var system : ordered) {
            if (!ids.add(system.id())) {
                throw new IllegalArgumentException("系统标识重复：" + system.id());
            }
            for (var key : system.requires()) {
                var previous = components.putIfAbsent(key.id(), key);
                if (previous != null && previous != key) {
                    throw new IllegalArgumentException("系统依赖了同名的不同组件：" + key.id());
                }
            }
        }
        ordered.sort(Comparator.comparingInt(EscSystem<E, C, R>::priority).reversed().thenComparing(EscSystem::id));
        systems = List.copyOf(ordered);
        dependencies = Set.copyOf(components.values());
    }

    /** @return 所有系统引用的组件声明，供所属模块在初始化时校验，实际匹配仍以单个系统为准 */
    public Set<EscComponent<?>> dependencies() {
        return dependencies;
    }

    /** @return 本事件未注册系统时，调用方可跳过构造上下文和逐项计算 */
    public boolean isEmpty() {
        return systems.isEmpty();
    }

    /**
     * 仅执行满足全部依赖的系统，同优先级按标识排序。出错时停止计算并传播原异常。
     *
     * @param entity 只读实体
     * @param context 本次事件参数
     * @param initial 无系统匹配时的原始结果
     * @return 最后一项匹配系统的结果
     */
    public R run(E entity, C context, R initial) {
        R result = Objects.requireNonNull(initial, "系统初始结果不能为空。");
        var components = entity.components();
        nextSystem:
        for (var system : systems) {
            for (var required : system.requires()) {
                if (!components.has(required)) {
                    continue nextSystem;
                }
            }
            result = Objects.requireNonNull(system.operation().apply(entity, context, result),
                    () -> "系统返回了空结果：" + system.id());
        }
        return result;
    }
}
