package org.zexnocs.teaneko;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.zexnocs.teaneko.app.TeaNekoAppApplication;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.base.DatabaseTaskConfig;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseRetryException;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseTaskRepeatedSubmissionException;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用插件的 Spring 入口和独立内存库检查生产 Bean。构造器注入即使标注延迟也必须能直接装配。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class SpringBeanBoundaryTest {
    private static ConfigurableApplicationContext start(Path directory) {
        return new SpringApplicationBuilder(TeaNekoAppApplication.class)
                .web(WebApplicationType.NONE)
                .registerShutdownHook(false)
                .allowCircularReferences(false)
                .initializers(application -> {
                    var beans = (DefaultListableBeanFactory) application.getBeanFactory();
                    beans.registerSingleton("testOutputFilter", new TestOutputFilter());
                    SpringBeanGraph.requireDirectInjection(beans);
                })
                .run("--spring.profiles.active=prod", "--spring.main.banner-mode=off",
                        "--spring.main.allow-circular-references=false", "--spring.main.lazy-initialization=false",
                        "--spring.config.location=classpath:/application.properties",
                        "--spring.datasource.driver-class-name=org.h2.Driver",
                        "--spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID(),
                        "--spring.jpa.hibernate.ddl-auto=create-drop",
                        "--teaneko.mc.data-directory=" + directory, "--teaneko.paper.data-directory=" + directory,
                        "--teaneko.plugin.version=MC-1.0.0");
    }

    @Test
    void quickTaskCommitsBeforeCacheUpdate(@TempDir Path directory) throws Exception {
        try (var context = start(directory)) {
            var database = context.getBean(IDatabaseService.class);
            var jdbc = context.getBean(JdbcTemplate.class);
            jdbc.execute("create table task_check (amount int)");
            var transaction = new AtomicBoolean();
            var cache = new AtomicInteger();
            database.pushQuickTask("验证快捷写入事务", () -> {
                transaction.set(TransactionSynchronizationManager.isActualTransactionActive());
                jdbc.update("insert into task_check values (3)");
            }, () -> {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                cache.set(jdbc.queryForObject("select amount from task_check", Integer.class));
            }).toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertTrue(transaction.get(), "写入回调必须处于数据库事务内");
            assertEquals(3, cache.get());

            var cause = new IOException("合并任务的第二次写入失败");
            var first = new DatabaseTaskConfig(database, "组合写入");
            var second = new DatabaseTaskConfig(database, "后续写入");
            first.addTransactionTask(() -> jdbc.update("update task_check set amount = 8"));
            second.addTransactionTask(() -> {
                throw cause;
            }).addCacheTask(() -> cache.set(8));
            var failed = first.merge(second).pushWithFuture().finish(ignored -> {});
            var error = assertThrows(ExecutionException.class, () -> failed.get(5, TimeUnit.SECONDS));
            assertSame(cause, TaskFuture.unwrapException(error));
            assertEquals(3, jdbc.queryForObject("select amount from task_check", Integer.class));
            assertEquals(3, cache.get());
            assertThrows(DatabaseTaskRepeatedSubmissionException.class, second::push);

            var attempts = new AtomicInteger();
            var committed = database.pushQuickTask("已提交后缓存失败",
                    () -> jdbc.update("update task_check set amount = amount + 1"),
                    () -> {
                        if (attempts.incrementAndGet() == 1) {
                            throw new DatabaseRetryException("缓存更新不能重新提交数据库事务");
                        }
                    }).toCompletableFuture();
            assertThrows(ExecutionException.class, () -> committed.get(5, TimeUnit.SECONDS));
            assertEquals(1, attempts.get());
            assertEquals(4, jdbc.queryForObject("select amount from task_check", Integer.class));
        }
    }

    @Test
    void easyDataCommitsToTheCurrentViewEvenWhenRefreshedAfterStaging(@TempDir Path directory) throws Exception {
        try (var context = start(directory)) {
            var storage = new GeneralEasyData(context.getBean(IEasyDataService.class), "test.lifecycle");
            var row = storage.get("sample");
            var write = row.getTaskConfig("写入刷新后的视图").set("text", "样本").set("number", 42);
            row.refresh();
            assertTrue(row.keySet().isEmpty());
            write.pushWithFuture().finish().get(5, TimeUnit.SECONDS);
            assertEquals("样本", row.get("text"));
            assertEquals(42, row.get("number", Integer.class));
            var remove = row.getTaskConfig("验证两种删除入口").remove("text").set("number", null);
            row.refresh();
            assertEquals(2, row.keySet().size());
            remove.pushWithFuture().finish().get(5, TimeUnit.SECONDS);
            assertTrue(row.keySet().isEmpty());
            row.refresh();
            assertTrue(row.keySet().isEmpty());
        }
    }

    @Test
    void productionBeansStartWithoutCircularReferences(@TempDir Path directory) {
        try (var context = start(directory)) {
            var beans = (DefaultListableBeanFactory) context.getBeanFactory();
            SpringBeanGraph.assertAcyclic(beans, TeaNekoAppApplication.class,
                    ITaskService.class, FoliaExecutionService.class);
        }
    }

    /**
     * 测试目录包含故意冲突的扫描样本，只跳过该目录中的测试类，生产扫描范围保持完整。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class TestOutputFilter extends TypeExcludeFilter {
        private static final String TEST_OUTPUT =
                SpringBeanBoundaryTest.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm();

        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            return reader.getResource().getURL().toExternalForm().startsWith(TEST_OUTPUT);
        }
    }
}
