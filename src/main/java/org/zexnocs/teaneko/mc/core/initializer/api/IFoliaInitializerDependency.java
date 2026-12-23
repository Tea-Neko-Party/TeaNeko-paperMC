package org.zexnocs.teaneko.mc.core.initializer.api;

/**
 * 标记可声明初始化顺序的业务契约。
 * 运行服务可依赖提供者公开的业务接口，无需取得其初始化或关闭权限。
 * 由带初始化器注解的 Bean 或其明确发布的对象提供依赖，普通业务实现不会被自动启动。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaInitializerDependency {
}
