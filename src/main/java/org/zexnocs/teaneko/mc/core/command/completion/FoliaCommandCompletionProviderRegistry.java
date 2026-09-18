package org.zexnocs.teaneko.mc.core.command.completion;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.utils.scanner.inerfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProviderRegistry;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 扫描并保存 Folia 指令补全提供器的不可变 Spring Bean 快照。
 * <p>
 * 注册表延迟到指令编译阶段初始化，并拒绝同一实际类型对应多个 Bean，避免提供器解析结果
 * 依赖 Spring 返回顺序。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
public final class FoliaCommandCompletionProviderRegistry
        implements IFoliaCommandCompletionProviderRegistry {
    private final IBeanScanner beanScanner;
    private volatile Map<Class<?>, IFoliaCommandCompletionProvider> providersByClass = Map.of();
    private volatile boolean initialized;

    /**
     * 创建 Folia 指令补全提供器注册表。
     *
     * @param beanScanner Spring Bean 扫描器
     */
    public FoliaCommandCompletionProviderRegistry(IBeanScanner beanScanner) {
        this.beanScanner = beanScanner;
    }

    /**
     * 扫描全部补全提供器并一次性发布不可变快照。
     */
    @Override
    public synchronized void initialize() {
        if (initialized) {
            return;
        }
        Map<Class<?>, IFoliaCommandCompletionProvider> providers = new LinkedHashMap<>();
        for (IFoliaCommandCompletionProvider provider
                : beanScanner.getBeansOfType(IFoliaCommandCompletionProvider.class).values()) {
            Class<?> providerClass = beanScanner.getBeanClass(provider);
            IFoliaCommandCompletionProvider previous = providers.putIfAbsent(
                    providerClass,
                    provider
            );
            if (previous != null && previous != provider) {
                throw new IllegalStateException("补全提供器类型注册了多个 Spring Bean："
                        + providerClass.getName());
            }
        }
        providersByClass = Map.copyOf(providers);
        initialized = true;
    }

    /**
     * 解析注解中引用的 Spring 补全提供器。
     *
     * @param providerType 提供器声明类型
     * @return 对应的 Spring Bean
     * @throws IllegalStateException 提供器不是 Spring Bean 时抛出
     */
    @Override
    public synchronized IFoliaCommandCompletionProvider resolve(
            Class<? extends IFoliaCommandCompletionProvider> providerType) {
        initialize();
        IFoliaCommandCompletionProvider provider = providersByClass.get(providerType);
        if (provider == null) {
            throw new IllegalStateException("@CommandComplete 引用的补全提供器不是 Spring Bean："
                    + providerType.getName());
        }
        return provider;
    }

    /**
     * 清理已经发布的提供器快照，使下一次注册重新扫描 Spring Bean。
     */
    @Override
    public synchronized void clear() {
        providersByClass = Map.of();
        initialized = false;
    }
}
