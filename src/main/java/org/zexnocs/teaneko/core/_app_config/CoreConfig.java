package org.zexnocs.teaneko.core._app_config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * 启用通用异步任务、定时调度与事务管理。扫描范围由启动应用统一声明。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Configuration
@EnableAsync
@EnableScheduling
@EnableTransactionManagement
public class CoreConfig {
}
