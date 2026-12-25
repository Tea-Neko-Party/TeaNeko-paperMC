package org.zexnocs.teaneko.mc.feature.workshop;

import org.mockito.invocation.InvocationOnMock;
import org.zexnocs.teaneko.mc.core.handler.FoliaSpringSettings;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageRecovery;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mockStatic;

/**
 * 测试独占的临时插件目录。只模拟独立引导的不可覆盖发布，票据、签认和数据库原文走正式路径。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorkshopArchiveFixture {
    private WorkshopArchiveFixture() {
    }

    static WorkshopBinding configure(Path root, String url) throws IOException {
        var data = Files.createDirectories(root.resolve("plugins/TeaNekoMC"));
        Files.writeString(data.resolve("application-prod.properties"),
                "spring.datasource.driver-class-name=org.h2.Driver\nspring.datasource.url=" + url
                        + "\nspring.datasource.username=sa\nspring.datasource.password=\n", StandardOpenOption.CREATE_NEW);
        return new WorkshopBinding(FoliaSpringSettings.load(data, "prod"));
    }

    static WorkshopBinding prepare(Path root, String url) throws IOException {
        var binding = configure(root, url);
        try (var cold = mockStatic(FoliaStorageRecovery.class)) {
            cold.when(() -> FoliaStorageRecovery.publishOnce(any(), any())).thenAnswer(WorkshopArchiveFixture::publish);
            binding.issue(binding.inspect(null, Map.of()), "a".repeat(64));
        }
        return binding;
    }

    static Void publish(InvocationOnMock call) throws IOException {
        Path path = call.getArgument(0);
        byte[] content = call.getArgument(1);
        if (Files.exists(path)) {
            assertArrayEquals(content, Files.readAllBytes(path));
        } else {
            Files.write(path, content, StandardOpenOption.CREATE_NEW);
        }
        return null;
    }
}
