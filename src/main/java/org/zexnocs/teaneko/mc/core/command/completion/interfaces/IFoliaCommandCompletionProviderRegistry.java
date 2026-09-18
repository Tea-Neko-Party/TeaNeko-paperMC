package org.zexnocs.teaneko.mc.core.command.completion.interfaces;

/**
 * 定义 Folia 补全提供器 Spring Bean 的快照注册与解析能力。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandCompletionProviderRegistry {
    /**
     * 扫描、校验并原子发布全部补全提供器。
     */
    void initialize();

    /**
     * 按注解声明类型解析对应的 Spring Bean。
     *
     * @param providerType 提供器声明类型
     * @return 对应的 Spring Bean
     * @throws IllegalStateException 提供器没有注册时抛出
     */
    IFoliaCommandCompletionProvider resolve(
            Class<? extends IFoliaCommandCompletionProvider> providerType);

    /**
     * 清理已经发布的提供器快照。
     */
    void clear();
}
