package org.zexnocs.teaneko.app._app_config;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.zexnocs.teaneko.app.TeaNekoAppApplication;

/**
 * 让 JPA 仓库和实体使用应用的统一扫描根。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
@Configuration
@EnableJpaRepositories(basePackages = TeaNekoAppApplication.ROOT_SCAN_PACKAGE)
@EntityScan(basePackages = TeaNekoAppApplication.ROOT_SCAN_PACKAGE)
public class JpaConfig {
}
