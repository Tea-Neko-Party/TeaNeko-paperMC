package org.zexnocs.teaneko.core.database.easydata;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.zexnocs.teaneko.app.TeaNekoAppApplication;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.easydata.core.exception.EasyDataConflictException;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用真实 Spring 数据库任务、JPA 行锁和独立 H2 库核对条件写入。直接查询持久行和版本，
 * 避免只看 DTO 缓存就把未提交或已回滚的操作判作成功。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EasyDataConditionalWriteTest {
    private ConfigurableApplicationContext context;
    private JdbcTemplate jdbc;
    private GeneralEasyData data;
    private String namespace;

    /** 只加载生产 Bean，测试样本中的重复扫描声明不能混入真实仓库。 */
    @BeforeAll
    void start(@TempDir Path directory) {
        context = new SpringApplicationBuilder(TeaNekoAppApplication.class)
                .web(WebApplicationType.NONE)
                .registerShutdownHook(false)
                .initializers(application -> application.getBeanFactory()
                        .registerSingleton("testOutputFilter", new TestOutputFilter()))
                .run("--spring.profiles.active=prod", "--spring.main.banner-mode=off",
                        "--spring.config.location=classpath:/application.properties",
                        "--spring.datasource.driver-class-name=org.h2.Driver",
                        "--spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID(),
                        "--spring.jpa.hibernate.ddl-auto=create-drop",
                        "--teaneko.mc.data-directory=" + directory, "--teaneko.paper.data-directory=" + directory,
                        "--teaneko.plugin.version=MC-1.8.0");
        jdbc = context.getBean(JdbcTemplate.class);
    }

    @BeforeEach
    void isolate() {
        namespace = "test.condition." + UUID.randomUUID();
        data = new GeneralEasyData(context.getBean(IEasyDataService.class), namespace);
    }

    /** 关闭任务执行器和连接池，释放内存库。 */
    @AfterAll
    void close() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void mergedChangesTransferStockAndPublishOnlyAfterCommit() throws Exception {
        var source = data.get("source");
        var target = data.get("target");
        var seed = source.getTaskConfig("准备原有记录").set("stock", 7).set("active", "yes");
        seed.merge(target.getTaskConfig("准备空仓").set("stock", 0)).pushWithFuture().finish()
                .get(10, TimeUnit.SECONDS);
        var transfer = source.getTaskConfig("转出").replaceIfEqual("stock", "7", "0")
                .replaceIfEqual("active", "yes", "yes").replaceIfEqual("pending", null, null);
        transfer.merge(target.getTaskConfig("转入").replaceIfEqual("stock", "0", "7")
                .replaceIfEqual("receipt", null, "op-1"));
        transfer.addTransactionTask(() -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals("7", source.get("stock"));
            assertEquals("0", target.get("stock"));
            assertFalse(target.has("receipt"));
        });
        source.refresh();
        target.refresh();
        transfer.pushWithFuture().finish().get(10, TimeUnit.SECONDS);
        assertEquals("0", source.get("stock"));
        assertEquals("7", target.get("stock"));
        assertEquals("op-1", target.get("receipt"));
        assertEquals(Map.of("stock", "0", "active", "yes"), persisted("source"));
        assertEquals(Map.of("stock", "7", "receipt", "op-1"), persisted("target"));
        assertEquals(0L, jdbc.queryForObject(
                "select version from general_data where namespace=? and target=? and o_key=?",
                Long.class, namespace, "source", "active"));
    }

    /** 提交响应丢失时的核对必须绕过旧视图和外层未提交事务，多个目标来自同一持久查询。 */
    @Test
    void recoverySnapshotExcludesUncommittedChangesAndCachedMisses() throws Exception {
        var service = context.getBean(IEasyDataService.class);
        var registry = data.get("registry");
        var ticket = data.get("unit");
        registry.getTaskConfig("准备目录和占用").set("pending", "old")
                .merge(ticket.getTaskConfig("准备占用").set("state", "held"))
                .pushWithFuture().finish().get(5, TimeUnit.SECONDS);
        var expected = Map.of("registry", Map.of("pending", "old"), "unit", Map.of("state", "held"));
        var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        transaction.executeWithoutResult(status -> {
            jdbc.update("update general_data set o_value=? where namespace=? and target=?", "never", namespace,
                    "registry");
            assertEquals(expected, service.snapshot(data, Set.of("registry", "unit", "missing")));
            status.setRollbackOnly();
        });
        assertEquals("old", registry.get("pending"));
        jdbc.update("update general_data set o_value=? where namespace=? and target=?", "confirmed", namespace,
                "registry");
        var actual = service.snapshot(data, null);
        assertEquals("confirmed", actual.get("registry").get("pending"));
        assertEquals(Map.of("unit", Map.of("state", "held")), service.snapshot(data, Set.of("unit")));
        assertEquals(Map.of(), service.snapshot(data, Set.of()));
        assertThrows(UnsupportedOperationException.class, () -> actual.remove("registry"));
        assertThrows(UnsupportedOperationException.class, () -> actual.get("registry").remove("pending"));
    }

    @Test
    void readPreconditionsAndOrdinaryWritesNeedNoExtraLookupAfterCommit() throws Exception {
        var row = data.get("conditions");
        row.getTaskConfig("准备读前提").set("stable", "yes").pushWithFuture().finish().get(5, TimeUnit.SECONDS);
        var stats = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
        boolean enabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            var beforeCommit = new AtomicLong();
            var checks = row.getTaskConfig("只核对两项前提，另写一项普通值")
                    .replaceIfEqual("stable", "yes", "yes").replaceIfEqual("absent", null, null)
                    .set("ordinary", 1);
            checks.addTransactionTask(() -> beforeCommit.set(stats.getQueryExecutionCount()));
            checks.pushWithFuture().finish().get(5, TimeUnit.SECONDS);
            assertTrue(beforeCommit.get() > 0);
            assertEquals(beforeCommit.get(), stats.getQueryExecutionCount());
            assertEquals(Map.of("stable", "yes", "ordinary", "1"), persisted("conditions"));
        } finally {
            stats.setStatisticsEnabled(enabled);
        }
    }

    @Test
    void unrelatedFirstWritesDoNotLockMissingRowsButAbsenceChecksStillRead() throws Exception {
        var row = data.get("fresh");
        assertFalse(row.has("first"));
        var stats = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
        boolean enabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            long before = stats.getQueryExecutionCount();
            var writes = row.getTaskConfig("同一间隙首次写入两条独立凭据")
                    .replaceIfEqual("first", null, "a").replaceIfEqual("second", null, "b");
            var afterCreation = new AtomicLong();
            writes.addTransactionTask(() -> afterCreation.set(stats.getQueryExecutionCount()));
            writes.replaceIfEqual("missing", null, null).pushWithFuture().finish().get(5, TimeUnit.SECONDS);
            assertEquals(before, afterCreation.get());
            assertTrue(stats.getQueryExecutionCount() > afterCreation.get());
            assertEquals(Map.of("first", "a", "second", "b"), persisted("fresh"));
        } finally {
            stats.setStatisticsEnabled(enabled);
        }
    }

    @Test
    void removeAndRecreateWithinOneTransactionObservesEarlierDelete() throws Exception {
        var row = data.get("reuse");
        row.getTaskConfig("准备待替换的凭据").set("receipt", "old")
                .pushWithFuture().finish().get(5, TimeUnit.SECONDS);
        row.getTaskConfig("删除后重新创建").replaceIfEqual("receipt", "old", null)
                .replaceIfEqual("receipt", null, "new").pushWithFuture().finish().get(5, TimeUnit.SECONDS);
        assertEquals(Map.of("receipt", "new"), persisted("reuse"));
        assertEquals("new", row.get("receipt"));
    }

    @Test
    void staleReadPreconditionRollsBackEarlierUpdatesDeletesAndInserts() throws Exception {
        var source = data.get("source");
        var target = data.get("target");
        var seed = source.getTaskConfig("准备转出").set("stock", "7").set("active", "yes");
        seed.merge(target.getTaskConfig("准备转入").set("stock", "8")).pushWithFuture().finish()
                .get(10, TimeUnit.SECONDS);
        var transfer = source.getTaskConfig("先改三行").replaceIfEqual("stock", "7", "0")
                .replaceIfEqual("active", "yes", null).replaceIfEqual("receipt", null, "op-2");
        transfer.merge(target.getTaskConfig("最后核对读前提").replaceIfEqual("stock", "08", "08"));
        var failed = transfer.pushWithFuture().finish(ignored -> {});
        var conflict = assertThrows(ExecutionException.class, () -> failed.get(10, TimeUnit.SECONDS));
        assertInstanceOf(EasyDataConflictException.class, TaskFuture.unwrapException(conflict));
        assertEquals(Map.of("stock", "7", "active", "yes"), persisted("source"));
        assertEquals(Map.of("stock", "8"), persisted("target"));
        assertEquals("7", source.get("stock"));
        assertEquals("yes", source.get("active"));
        assertFalse(source.has("receipt"));
        assertEquals("8", target.get("stock"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentCreationAndReplacementCommitExactlyOneReceipt(boolean existing) throws Exception {
        var target = data.get("silo");
        String expected = existing ? "0" : null;
        if (existing) {
            target.getTaskConfig("建立待锁定行").set("stock", expected).pushWithFuture().finish()
                    .get(10, TimeUnit.SECONDS);
        }
        var entrants = new CountDownLatch(2);
        var executions = new AtomicInteger();
        var attempts = new ArrayList<CompletableFuture<?>>();
        for (String id : List.of("left", "right")) {
            var attempt = target.getTaskConfig("并发条件写入 " + id).replaceIfEqual(id, null, "receipt");
            attempt.addTransactionTask(() -> {
                executions.incrementAndGet();
                entrants.countDown();
                if (!entrants.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("两笔独立事务未能同时进入。");
                }
            });
            attempt.replaceIfEqual("stock", expected, id);
            attempts.add(attempt.pushWithFuture().finish(ignored -> {}));
        }
        int committed = 0;
        for (var result : attempts) {
            try {
                result.get(10, TimeUnit.SECONDS);
                committed++;
            } catch (ExecutionException conflict) {
                assertInstanceOf(EasyDataConflictException.class, TaskFuture.unwrapException(conflict));
            }
        }
        assertEquals(0, entrants.getCount());
        assertEquals(2, executions.get(), "同键竞争失败的事务不能自动重做");
        assertEquals(1, committed);
        String winner = target.get("stock");
        assertTrue(List.of("left", "right").contains(winner));
        assertEquals(Map.of("stock", winner, winner, "receipt"), persisted("silo"));
        assertEquals(persisted("silo").keySet(), target.keySet());
    }

    @Test
    void legacySetAndRemoveCanMixWithConditionsAndCacheFailureDoesNotRetry() throws Exception {
        var row = data.get("legacy");
        row.getTaskConfig("旧写入与新写入混合").set("value", 1)
                .replaceIfEqual("value", "1", "2").set("other", "x").remove("other")
                .pushWithFuture().finish().get(10, TimeUnit.SECONDS);
        assertEquals("2", row.get("value"));
        assertEquals(Map.of("value", "2"), persisted("legacy"));
        var writes = new AtomicInteger();
        var task = row.getTaskConfig("提交后缓存回调失败").replaceIfEqual("value", "2", null)
                .set("legacy", 3).set("obsolete", null);
        task.addTransactionTask(writes::incrementAndGet);
        task.addCacheTask(() -> {
            throw new IOException("模拟缓存发布失败。");
        });
        var failed = task.pushWithFuture().finish(ignored -> {});
        assertThrows(ExecutionException.class, () -> failed.get(10, TimeUnit.SECONDS));
        assertEquals(1, writes.get());
        assertEquals(Map.of("legacy", "3"), persisted("legacy"));
        row.refresh();
        assertFalse(row.has("value"));
        assertEquals(3, row.get("legacy", Integer.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"条件修改", "普通修改", "条件删除", "普通删除", "只核对"})
    void earlierCommitCannotOverwriteANewerPublishedValue(String operation) throws Exception {
        var row = data.get("ordered");
        row.getTaskConfig("初始值").set("stock", "0").pushWithFuture().finish().get(5, TimeUnit.SECONDS);
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var first = row.getTaskConfig("先提交后发布");
        first.addCacheTask(() -> {
            entered.countDown();
            if (!resume.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("未能恢复先提交的缓存回调。");
            }
        });
        String next = switch (operation) {
            case "条件修改", "普通修改" -> "1";
            case "条件删除", "普通删除" -> null;
            case "只核对" -> "0";
            default -> throw new IllegalArgumentException("未知写入类型。");
        };
        if (operation.startsWith("普通")) {
            first.set("stock", next);
        } else {
            first.replaceIfEqual("stock", "0", next);
        }
        var pending = first.pushWithFuture().finish();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            row.getTaskConfig("后提交先发布").replaceIfEqual("stock", next, "2")
                    .pushWithFuture().finish().get(5, TimeUnit.SECONDS);
            assertEquals("2", row.get("stock"));
            row.getTaskConfig("继续提交普通写入").set("stock", "3")
                    .pushWithFuture().finish().get(5, TimeUnit.SECONDS);
        } finally {
            resume.countDown();
        }
        pending.get(5, TimeUnit.SECONDS);
        assertEquals(Map.of("stock", "3"), persisted("ordered"));
        assertEquals("3", row.get("stock"));
    }

    /** 在提交阶段结束后经另一条数据库访问路径核对全部目标行。 */
    private Map<String, String> persisted(String target) {
        return jdbc.query("select o_key, o_value from general_data where namespace=? and target=?", result -> {
            var rows = new HashMap<String, String>();
            while (result.next()) {
                assertNull(rows.put(result.getString(1), result.getString(2)));
            }
            return Map.copyOf(rows);
        }, namespace, target);
    }

    /**
     * 生产扫描入口只排除本次编译的测试输出，沿用 Spring 容器边界测试的范围。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class TestOutputFilter extends TypeExcludeFilter {
        private static final String OUTPUT =
                EasyDataConditionalWriteTest.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm();

        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            return reader.getResource().getURL().toExternalForm().startsWith(OUTPUT);
        }
    }
}
