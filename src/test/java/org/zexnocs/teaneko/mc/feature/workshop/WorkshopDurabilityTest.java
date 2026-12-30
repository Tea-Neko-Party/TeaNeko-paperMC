package org.zexnocs.teaneko.mc.feature.workshop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.database.easydata.core.EasyDataRepositoryScanner;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 在真实事务已提交、受管执行器尚未执行核对时制造故障，验证热路径不能把可见回执提前兑现。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
class WorkshopDurabilityTest {
    @Test
    void inMemoryDatabaseCannotAuthorizeWorkshopWrites() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "");
        assertThrows(IllegalStateException.class, () -> new WorkshopDurability(source));
    }

    /** 单连接池还可检出持有上笔事务连接等待同步回调的错误。 */
    @Test
    @Timeout(60)
    void aVisibleReceiptCannotBypassMissingRowsUnexpectedRowsOrLostSyncRights(@TempDir Path root) throws Exception {
        String url = "jdbc:h2:file:" + root.resolve("ledger").toString().replace('\\', '/') + ";WRITE_DELAY=0";
        try (var context = new SpringApplicationBuilder(WorkshopOfflineDatabase.class)
                .web(WebApplicationType.NONE).registerShutdownHook(false)
                .run("--spring.profiles.active=prod", "--spring.main.banner-mode=off",
                        "--spring.config.location=classpath:/application.properties",
                        "--spring.datasource.driver-class-name=org.h2.Driver", "--spring.datasource.url=" + url,
                        "--spring.datasource.username=sa", "--spring.datasource.password=",
                        "--spring.datasource.hikari.maximum-pool-size=1", "--spring.jpa.hibernate.ddl-auto=create")) {
            context.getBean(TaskStageScanner.class).init();
            context.getBean(EasyDataRepositoryScanner.class).init();
            var source = context.getBean(DataSource.class);
            var jdbc = new JdbcTemplate(source);
            var callbacks = new ArrayBlockingQueue<Runnable>(1);
            var journal = new WorkshopJournal(context.getBean(IEasyDataService.class), callbacks::add, source);
            journal.openWrites();
            var archive = UUID.randomUUID();
            var owner = UUID.randomUUID();
            for (var fault : new String[]{"缺行", "多行", "延迟写入", "权限"}) {
                var instance = UUID.randomUUID();
                var operation = UUID.randomUUID();
                var identity = new WorkshopJournal.Identity(owner, null, instance, true,
                        WorkshopRequest.of(operation, "register"));
                var changes = new WorkshopJournal.Changes(identity, Map.of(), Map.of(instance.toString(), "已登记"), null);
                var receipt = new Transfer(operation, 1, Transfer.Status.COMMITTED);
                var completion = journal.internal(archive, changes, receipt).toCompletableFuture();
                var verify = callbacks.poll(10, TimeUnit.SECONDS);
                assertNotNull(verify);
                assertTrue(journal.snapshot().get("operation/" + operation).containsKey("outcome"));
                assertThrows(IllegalStateException.class, () -> journal.previous(identity, archive));
                switch (fault) {
                    case "缺行" -> assertEquals(1, jdbc.update("DELETE FROM general_data WHERE target=? AND o_key=?",
                            "registry", "site/" + instance));
                    case "多行" -> jdbc.update("""
                            INSERT INTO general_data (namespace,target,o_key,o_value,version) VALUES (?,?,?,?,0)
                            """, "teaneko.workshop", "registry", "pending/" + operation, "意外未决");
                    case "延迟写入" -> jdbc.execute("SET WRITE_DELAY 500");
                    case "权限" -> {
                        jdbc.execute("CREATE USER recovery_admin PASSWORD '' ADMIN");
                        jdbc.execute("GRANT ALL ON general_data TO sa");
                        jdbc.execute("ALTER USER sa ADMIN FALSE");
                    }
                }
                verify.run();
                assertThrows(ExecutionException.class, () -> completion.get(5, TimeUnit.SECONDS));
                assertThrows(IllegalStateException.class, () -> journal.previous(identity, archive));
                assertThrows(IllegalStateException.class, () -> journal.internal(archive, changes, receipt));
                if ("延迟写入".equals(fault)) {
                    assertThrows(IllegalStateException.class, () -> new WorkshopDurability(source));
                    jdbc.execute("SET WRITE_DELAY 0");
                }
            }
            assertThrows(IllegalStateException.class, () -> new WorkshopDurability(source));
        }
    }
}
