package org.zexnocs.teaneko.mc.core.command.completion.interfaces;

import org.zexnocs.teaneko.mc.core.command.completion.api.IFoliaCommandCompletionProvider;

/**
 * 定义 Folia 补全提供器 Spring Bean 的快照注册与解析能力。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandCompletionProviderRegistry {
    /**
     * 扫描、校验并原子发布全部补全提供器。
     */
    void initialize();

    /**
     * 只从已发布快照解析对应的 Spring Bean。调用方先在编译阶段显式初始化。
     *
     * @param providerType 提供器声明类型
     * @return 对应的 Spring Bean
     * @throws IllegalStateException 注册表尚未就绪或提供器没有注册时抛出
     */
    IFoliaCommandCompletionProvider resolve(
            Class<? extends IFoliaCommandCompletionProvider> providerType);

    /**
     * 清理已经发布的提供器快照。
     */
    void clear();
}
