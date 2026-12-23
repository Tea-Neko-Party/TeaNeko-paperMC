package org.zexnocs.teaneko.app;

import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 统一 Spring Bean 与普通类型的扫描根，使业务模块的事件及元数据声明都能被发现。
 * <p>
 * TeaNeko MC 插件通过 {@code TeaNekoMCPlugin} 创建本应用上下文，不使用独立的 {@code main} 方法，
 * 以确保生命周期由 Folia 管理。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@SpringBootApplication(scanBasePackages = TeaNekoAppApplication.ROOT_SCAN_PACKAGE)
@AutoConfigurationPackage(basePackages = TeaNekoAppApplication.ROOT_SCAN_PACKAGE)
public class TeaNekoAppApplication {
    /** Spring 运行期与 Folia 指令构建期共同使用的根扫描包。 */
    public static final String ROOT_SCAN_PACKAGE = "org.zexnocs";
}
