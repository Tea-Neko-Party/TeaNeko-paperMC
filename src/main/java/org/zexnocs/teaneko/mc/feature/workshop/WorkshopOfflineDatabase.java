package org.zexnocs.teaneko.mc.feature.workshop;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.zexnocs.teaneko.core._app_config.JacksonConfig;
import org.zexnocs.teaneko.core._app_config.ThreadPoolConfig;
import org.zexnocs.teaneko.core.actuator.task.TaskService;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.cache.CacheService;
import org.zexnocs.teaneko.core.database.base.DatabaseService;
import org.zexnocs.teaneko.core.database.easydata.core.EasyDataRepositoryScanner;
import org.zexnocs.teaneko.core.database.easydata.core.EasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyDataObject;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyDataRepository;
import org.zexnocs.teaneko.core.scanner.BeanScanner;
import org.zexnocs.teaneko.mc.core.logger.JavaLogger;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;

import javax.sql.DataSource;
import java.sql.SQLException;

/**
 * 独立命令的精简装配。沿用 EasyData 的事务、队列与缓存契约，不启用游戏服务、网络、热重载或定时生产。
 * 本类只作为离线应用的显式启动源，不能标注为供插件根扫描发现的组件。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@EnableAutoConfiguration
@EntityScan(basePackageClasses = GeneralEasyDataObject.class)
@EnableJpaRepositories(basePackageClasses = GeneralEasyDataRepository.class)
@Import({ThreadPoolConfig.class, JacksonConfig.class, JavaLogger.class, BeanScanner.class, CacheService.class})
@ComponentScan(basePackageClasses = {DatabaseService.class, TaskService.class, EasyDataService.class})
@ComponentScan(basePackageClasses = WorkshopOfflineDatabase.class, useDefaultFilters = false,
        includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = IWorkshopRecords.class))
final class WorkshopOfflineDatabase {
    /**
     * 使用与游戏进程相同的数据库目标，禁止 Hibernate 自动建表或改表。
     *
     * @param environment 当前持锁服务器的完整配置环境
     * @param readOnly 核对模式下连接池仅供只读事务使用
     * @return 由命令持有并在所有数据库工作结束后关闭的上下文
     */
    static ConfigurableApplicationContext open(StandardEnvironment environment, boolean readOnly) {
        var context = new SpringApplicationBuilder(WorkshopOfflineDatabase.class)
                .web(WebApplicationType.NONE)
                .registerShutdownHook(false)
                .logStartupInfo(false)
                .environment(environment)
                .run("--spring.profiles.active=" + environment.getActiveProfiles()[0], "--spring.main.banner-mode=off",
                        "--spring.main.lazy-initialization=true", "--logging.level.root=OFF",
                        "--spring.jpa.hibernate.ddl-auto=none", "--spring.jpa.properties.hibernate.hbm2ddl.auto=none",
                        "--spring.sql.init.mode=never", "--spring.datasource.hikari.read-only=" + readOnly);
        try {
            context.getBean(TaskStageScanner.class).init();
            context.getBean(EasyDataRepositoryScanner.class).init();
            return context;
        } catch (RuntimeException | Error failure) {
            context.close();
            throw failure;
        }
    }

    /**
     * 全新数据库首次启动前可以没有任何表。已有业务表却缺通用表时不可视为空库。
     *
     * @param source 当前停写核对所用的同一数据源
     * @return 通用表是否已建立
     * @throws SQLException 元数据读取失败，禁止据此推断存档为空
     */
    static boolean initialized(DataSource source) throws SQLException {
        try (var connection = source.getConnection();
             var tables = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(),
                     "%", new String[]{"TABLE", "BASE TABLE"})) {
            boolean any = false;
            while (tables.next()) {
                if ("general_data".equalsIgnoreCase(tables.getString("TABLE_NAME"))) {
                    return true;
                }
                any = true;
            }
            if (any) {
                throw new IllegalStateException("已有业务表但通用数据表缺失，不能按新档初始化。");
            }
            return false;
        }
    }
}
