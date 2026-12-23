package org.zexnocs.teaneko.mc.core.initializer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.initializer.api.IFoliaInitializerDependency;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.*;

/**
 * 将声明的类型和接口解析为具体 Folia 初始化器，完整拓扑排序后一次发布不可变启动计划。
 * 优先级和类名只比较已经满足依赖的候选，重扫失败保留上一份完整计划。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@Service
public class TeaNekoInitializerScanner
        extends AbstractScanner<List<TeaNekoInitializerScanner.InitializerDefinition>> {
    private final IBeanScanner iBeanScanner;

    /** @param iBeanScanner 提供注解声明及去除代理后的实际类型 */
    @Autowired
    public TeaNekoInitializerScanner(IBeanScanner iBeanScanner) {
        this.iBeanScanner = iBeanScanner;
    }

    /** @return 最近一次完整的有序计划，尚未成功构建时为空列表 */
    public List<InitializerDefinition> getInitializerDefinitions() {
        return lastSuccessfulScan().orElse(List.of());
    }

    /** 校验发布契约与依赖，拓扑排序完成后由扫描器统一发布。 */
    @Override
    protected List<InitializerDefinition> scan() {
        var beans = iBeanScanner.getBeansWithAnnotationAndInterface(
                TeaNekoInitializer.class, ITeaNekoInitializer.class);
        var providers = new LinkedHashMap<Class<? extends ITeaNekoInitializer>,
                Pair<TeaNekoInitializer, ITeaNekoInitializer>>();
        var publications = new LinkedHashMap<Class<? extends ITeaNekoInitializer>, IFoliaInitializerDependency>();
        for (var pair : beans.values()) {
            var type = iBeanScanner.getBeanClass(pair.second(), ITeaNekoInitializer.class);
            if (providers.putIfAbsent(type, pair) != null) {
                throw new IllegalArgumentException("同一初始化器类型存在多个 Bean：" + type.getName());
            }
            publications.put(type, Objects.requireNonNull(pair.second().publication(),
                    "初始化器发布的对象不能为空：" + type.getName()));
        }

        Map<Class<? extends ITeaNekoInitializer>, Integer> remaining = new HashMap<>();
        Map<Class<? extends ITeaNekoInitializer>, List<InitializerDefinition>> consumers = new HashMap<>();
        var ready = new PriorityQueue<>(Comparator
                .comparingInt((InitializerDefinition definition) -> definition.metadata().priority())
                .reversed()
                .thenComparing(definition -> definition.type().getName()));
        for (var entry : providers.entrySet()) {
            var type = entry.getKey();
            var pair = entry.getValue();
            var dependencies = resolveDependencies(type, pair.first(), publications);
            var definition = new InitializerDefinition(pair.first(), pair.second(), type, dependencies);
            remaining.put(type, dependencies.size());
            for (var dependency : dependencies) {
                consumers.computeIfAbsent(dependency, ignored -> new ArrayList<>()).add(definition);
            }
            if (definition.dependencies().isEmpty()) {
                ready.add(definition);
            }
        }

        List<InitializerDefinition> ordered = new ArrayList<>(providers.size());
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
        if (ordered.size() != providers.size()) {
            var unresolved = remaining.entrySet().stream()
                    .filter(entry -> entry.getValue() > 0)
                    .map(entry -> entry.getKey().getName()).sorted().toList();
            throw new IllegalArgumentException("初始化器存在循环依赖，无法就绪的类型：" + unresolved);
        }
        return List.copyOf(ordered);
    }

    /**
     * 具体类型按原声明精确匹配，业务接口按初始化器及其发布的实例匹配唯一提供者。
     * 在建图前将不同接口指向的同一个提供者合并，关闭顺序和失败传播只使用实际类型。
     */
    private static List<Class<? extends ITeaNekoInitializer>> resolveDependencies(
            Class<? extends ITeaNekoInitializer> consumer, TeaNekoInitializer metadata,
            Map<Class<? extends ITeaNekoInitializer>, IFoliaInitializerDependency> publications) {
        var declared = new HashSet<Class<? extends IFoliaInitializerDependency>>();
        var resolved = new LinkedHashSet<Class<? extends ITeaNekoInitializer>>();
        for (var dependency : metadata.dependsOn()) {
            if (!declared.add(dependency)) {
                throw new IllegalArgumentException("初始化器 " + consumer.getName()
                        + " 重复声明依赖：" + dependency.getName());
            }
            var candidates = publications.keySet().stream()
                    .filter(type -> dependency.isInterface()
                            ? dependency.isAssignableFrom(type) || dependency.isInstance(publications.get(type))
                            : dependency == type)
                    .toList();
            if (candidates.isEmpty()) {
                throw new IllegalArgumentException("初始化器 " + consumer.getName()
                        + " 缺少依赖：" + dependency.getName());
            }
            if (candidates.size() > 1) {
                throw new IllegalArgumentException("初始化器 " + consumer.getName() + " 的依赖 "
                        + dependency.getName() + " 有多个提供者："
                        + candidates.stream().map(Class::getName).sorted().toList());
            }
            var provider = candidates.getFirst();
            if (provider == consumer) {
                throw new IllegalArgumentException("初始化器不能依赖自身：" + consumer.getName());
            }
            resolved.add(provider);
        }
        return List.copyOf(resolved);
    }

    /**
     * 保存初始化器实例及其启动元数据。
     *
     * @param metadata 初始化器注解元数据
     * @param initializer 初始化器实例
     * @param type 去除代理后的真实初始化器类型
     * @param dependencies 已解析且去重的实际初始化器类型
     * @author zExNocs
     * @date 2026/12/20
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
