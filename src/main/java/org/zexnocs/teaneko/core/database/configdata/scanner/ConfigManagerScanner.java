package org.zexnocs.teaneko.core.database.configdata.scanner;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.database.configdata.exception.ConfigManagerNotFoundException;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.*;

/**
 * 收集已启用的配置管理器，同一次发布更新规则名称和命名空间索引。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service
public class ConfigManagerScanner extends AbstractScanner<ConfigManagerScanner.Index> {
    private final IBeanScanner beanScanner;

    public ConfigManagerScanner(IBeanScanner beanScanner) {
        this.beanScanner = beanScanner;
    }

    /** 任一声明无效时，原有两个索引均保持不变。 */
    @Override
    protected Index scan() {
        var byName = new HashMap<String, ConfigManager>();
        Map<String, Set<ConfigManager>> byNamespace = new HashMap<>();
        for (var pair : beanScanner.getBeansWithAnnotation(ConfigManager.class).values()) {
            var manager = pair.first();
            if (!manager.enabled()) {
                continue;
            }
            String name = manager.value();
            if (name.isBlank() || byName.putIfAbsent(name, manager) != null) {
                throw new IllegalStateException("配置管理器名称为空或重复：" + name + "，声明类型："
                        + beanScanner.getBeanClass(pair.second()).getName());
            }
            for (String namespace : manager.namespaces()) {
                if (namespace.isBlank()) {
                    throw new IllegalStateException("配置管理器包含空命名空间：" + name);
                }
                byNamespace.computeIfAbsent(namespace, ignored -> new HashSet<>()).add(manager);
            }
        }
        byNamespace.replaceAll((namespace, managers) -> Set.copyOf(managers));
        return new Index(Map.copyOf(byName), Map.copyOf(byNamespace));
    }

    /**
     * @param name 规则名称
     * @return 对应配置管理器声明
     * @throws ConfigManagerNotFoundException 名称为空或未注册时抛出
     */
    public ConfigManager getConfigManager(@Nullable String name) {
        if (name == null || name.isBlank()) {
            throw new ConfigManagerNotFoundException("配置管理器名称不能为空或空字符串。");
        }
        var manager = snapshot().byName().get(name);
        if (manager == null) {
            throw new ConfigManagerNotFoundException("未找到配置管理器：" + name);
        }
        return manager;
    }

    /**
     * @param namespace 配置命名空间
     * @return 命名空间内的只读规则集合
     * @throws IllegalArgumentException 命名空间为空时抛出
     */
    public Set<ConfigManager> getConfigManagersByNamespace(@Nullable String namespace) {
        if (namespace == null || namespace.isBlank()) {
            throw new IllegalArgumentException("命名空间不能为空或空字符串。");
        }
        return snapshot().byNamespace().getOrDefault(namespace, Set.of());
    }

    /** @return 所有已启用配置管理器名称的只读集合 */
    public Collection<String> getKeySet() {
        return snapshot().byName().keySet();
    }

    /**
     * 同一轮扫描生成的配置管理器索引。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    record Index(Map<String, ConfigManager> byName, Map<String, Set<ConfigManager>> byNamespace) {
    }
}
