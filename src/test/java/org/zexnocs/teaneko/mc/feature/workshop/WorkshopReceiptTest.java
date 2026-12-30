package org.zexnocs.teaneko.mc.feature.workshop;

import jakarta.persistence.EntityManagerFactory;
import org.bukkit.NamespacedKey;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.zexnocs.teaneko.app.TeaNekoAppApplication;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 以独立 H2 库和真实合并事务核对回执的防重与驻留边界。用首次查询次数探测共享视图，
 * 避免依赖缓存实现的私有字段或垃圾回收时机。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.12.0
 */
class WorkshopReceiptTest {
    @Test
    @Timeout(90)
    void sharedDirectoryRetainsNeitherReceiptsNorMisses(@TempDir Path directory) throws Exception {
        var storage = mock(FoliaStorageService.class);
        var key = new NamespacedKey("teaneko", "test_receipt");
        when(storage.archive()).thenReturn(UUID.randomUUID());
        try (var context = new SpringApplicationBuilder(TeaNekoAppApplication.class)
                .web(WebApplicationType.NONE)
                .registerShutdownHook(false)
                .initializers(application -> application.getBeanFactory()
                        .registerSingleton("testOutputFilter", new TestOutputFilter()))
                .run("--spring.profiles.active=prod", "--spring.main.banner-mode=off",
                        "--spring.main.lazy-initialization=true",
                        "--spring.config.location=classpath:/application.properties",
                        "--spring.datasource.driver-class-name=org.h2.Driver",
                        "--spring.datasource.url=jdbc:h2:file:" + directory.resolve("receipt").toString().replace('\\', '/')
                                + ";WRITE_DELAY=0",
                        "--spring.jpa.hibernate.ddl-auto=create-drop",
                        "--teaneko.mc.data-directory=" + directory, "--teaneko.paper.data-directory=" + directory,
                        "--teaneko.plugin.version=MC-1.8.0");
             var store = new WorkshopStore(context.getBean(IEasyDataService.class), List.of(() -> Set.of(key)),
                     storage, mock(), context.getBean(DataSource.class))) {
            store.journal().openWrites();
            var data = new GeneralEasyData(context.getBean(IEasyDataService.class), "teaneko.workshop");
            var registry = data.get("registry");
            var owner = UUID.randomUUID();
            var id = UUID.randomUUID();
            var ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0),
                    key, id, owner);
            Function<UUID, WorkshopJournal.Identity> identity = operation -> new WorkshopJournal.Identity(
                    owner, null, id, true, WorkshopRequest.of(operation, "register"));
            var misses = new ArrayList<UUID>();
            for (int i = 0; i < 1024; i++) {
                var op = UUID.randomUUID();
                assertNull(store.previous(identity.apply(op)));
                misses.add(op);
            }

            var receipts = new ArrayList<Transfer>();
            for (int i = 0; i < 256; i++) {
                var op = UUID.randomUUID();
                assertNull(store.previous(identity.apply(op)));
                boolean accept = i % 2 == 0;
                var row = store.codec().encode(ref, i / 2 + 1, Map.of());
                var batch = new WorkshopStore.Batch(owner, op, store.snapshot(owner), Map.of(id, row), null);
                var result = accept ? new Transfer(op, 1, Transfer.Status.COMMITTED)
                        : new Transfer(op, 0, Transfer.Status.REJECTED);
                assertEquals(result, store.finish(batch, result).toCompletableFuture().get(5, TimeUnit.SECONDS));
                receipts.add(result);
            }

            // 对已拒绝的操作强行改写结论，冲突须连同前面的目录更新一起回滚。
            var rejected = receipts.getLast();
            var current = store.current(ref);
            assertNotNull(current);
            var next = store.codec().encode(ref, current.revision() + 1, Map.of());
            var conflict = new WorkshopStore.Batch(owner, rejected.opId(),
                    store.snapshot(owner), Map.of(id, next), null);
            var changed = new Transfer(rejected.opId(), 1, Transfer.Status.COMMITTED);
            assertThrows(ExecutionException.class, () -> store.journal().internal(storage.archive(), conflict.changes(), changed)
                    .toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertEquals(rejected, store.finish(conflict, changed)
                    .toCompletableFuture().get(5, TimeUnit.SECONDS));
            registry.refresh();
            assertEquals(current.raw(), registry.get("site/" + id));
            assertEquals(current, store.current(ref));
            for (var receipt : receipts) {
                assertEquals(receipt, store.previous(identity.apply(receipt.opId())));
            }

            // 所有写入结束后第一次走共享入口。若此前驻留了命中或空查的视图，这里就会少查相应的次数。
            var stats = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
            stats.setStatisticsEnabled(true);
            long before = stats.getQueryExecutionCount();
            assertSame(registry, data.get("registry"));
            assertEquals(current.raw(), data.get("registry").get("site/" + id));
            assertEquals(before, stats.getQueryExecutionCount());
            for (var op : misses) {
                assertNull(data.get("operation/" + op).get("outcome"));
            }
            assertEquals(before + misses.size(), stats.getQueryExecutionCount());
            for (var receipt : receipts) {
                assertNotNull(data.get("operation/" + receipt.opId()).get("outcome"));
            }
            assertEquals(before + misses.size() + receipts.size(), stats.getQueryExecutionCount());
        }
    }

    /**
     * 隔离包含冲突声明的测试用例，只让生产组件参与扫描。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class TestOutputFilter extends TypeExcludeFilter {
        private static final String OUTPUT =
                WorkshopReceiptTest.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm();

        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            return reader.getResource().getURL().toExternalForm().startsWith(OUTPUT);
        }
    }
}
