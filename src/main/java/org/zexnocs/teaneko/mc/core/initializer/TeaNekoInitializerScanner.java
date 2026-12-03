package org.zexnocs.teaneko.mc.core.initializer;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.reload.api.IScanner;
import org.zexnocs.teaneko.core.utils.scanner.inerfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.*;

/**
 * 收集 Folia 初始化器并校验真实类型依赖，完整拓扑排序后一次发布不可变启动计划。
 * 优先级和类名只比较已经满足依赖的候选，重扫失败保留上一份完整计划。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@Service
public class TeaNekoInitializerScanner implements IScanner {
    /**
     * 按依赖、就绪优先级和实际类名排列的初始化器定义快照。
     */
    @Getter
    private volatile List<InitializerDefinition> initializerDefinitions = List.of();

    private final IBeanScanner iBeanScanner;
    private boolean initialized;

    /** @param iBeanScanner 提供注解声明及去除代理后的实际类型 */
    @Autowired
    public TeaNekoInitializerScanner(IBeanScanner iBeanScanner) {
        this.iBeanScanner = iBeanScanner;
    }

    /** 首次成功构造后不再隐式扫描；失败时允许调用方显式重试。 */
    @Override
    public synchronized void init() {
        if (!initialized) {
            scan();
            initialized = true;
        }
    }

    /** 构造完整新计划再发布，失败时保留上次快照及其就绪状态。 */
    @Override
    public synchronized void reload() {
        scan();
        initialized = true;
    }

    /** 校验缺失、重复和环依赖，只有整个计划有效时才替换已发布快照。 */
    private void scan() {
        Map<Class<? extends ITeaNekoInitializer>, InitializerDefinition> definitions = new HashMap<>();
        var beans = iBeanScanner.getBeansWithAnnotationAndInterface(
                TeaNekoInitializer.class, ITeaNekoInitializer.class);
        for (var pair : beans.values()) {
            var type = iBeanScanner.getBeanClass(pair.second(), ITeaNekoInitializer.class);
            var dependencies = List.of(pair.first().dependsOn());
            if (new HashSet<>(dependencies).size() != dependencies.size()) {
                throw new IllegalArgumentException("初始化器重复声明依赖：" + type.getName());
            }
            if (dependencies.contains(type)) {
                throw new IllegalArgumentException("初始化器不能依赖自身：" + type.getName());
            }
            var definition = new InitializerDefinition(pair.first(), pair.second(), type, dependencies);
            if (definitions.putIfAbsent(type, definition) != null) {
                throw new IllegalArgumentException("同一初始化器类型存在多个 Bean：" + type.getName());
            }
        }

        Map<Class<? extends ITeaNekoInitializer>, Integer> remaining = new HashMap<>();
        Map<Class<? extends ITeaNekoInitializer>, List<InitializerDefinition>> consumers = new HashMap<>();
        var ready = new PriorityQueue<>(Comparator
                .comparingInt((InitializerDefinition definition) -> definition.metadata().priority())
                .reversed()
                .thenComparing(definition -> definition.type().getName()));
        for (var definition : definitions.values()) {
            remaining.put(definition.type(), definition.dependencies().size());
            for (var dependency : definition.dependencies()) {
                if (!definitions.containsKey(dependency)) {
                    throw new IllegalArgumentException("初始化器 " + definition.type().getName()
                            + " 缺少依赖：" + dependency.getName());
                }
                consumers.computeIfAbsent(dependency, ignored -> new ArrayList<>()).add(definition);
            }
            if (definition.dependencies().isEmpty()) {
                ready.add(definition);
            }
        }

        List<InitializerDefinition> ordered = new ArrayList<>(definitions.size());
        while (!ready.isEmpty()) {
            var definition = ready.remove();
            ordered.add(definition);
            for (var consumer : consumers.getOrDefault(definition.type(), List.of())) {
                int unmet = remaining.compute(consumer.type(), (ignored, count) -> count - 1);
                if (unmet == 0) {
                    ready.add(consumer);
                }
            }
        }
        if (ordered.size() != definitions.size()) {
            var unresolved = remaining.entrySet().stream()
                    .filter(entry -> entry.getValue() > 0)
                    .map(entry -> entry.getKey().getName()).sorted().toList();
            throw new IllegalArgumentException("初始化器存在循环依赖，无法就绪的类型：" + unresolved);
        }
        initializerDefinitions = List.copyOf(ordered);
    }

    /**
     * 保存初始化器实例及其启动元数据。
     *
     * @param metadata 初始化器注解元数据
     * @param initializer 初始化器实例
     * @param type 去除代理后的真实初始化器类型
     * @param dependencies 已校验的具体依赖类型
     * @author zExNocs
     * @date 2026/12/03
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    public record InitializerDefinition(TeaNekoInitializer metadata,
                                        ITeaNekoInitializer initializer,
                                        Class<? extends ITeaNekoInitializer> type,
                                        List<Class<? extends ITeaNekoInitializer>> dependencies) {
        /** 保存独立依赖列表，避免发布后被调用方修改。 */
        public InitializerDefinition {
            dependencies = List.copyOf(dependencies);
        }
    }
}
