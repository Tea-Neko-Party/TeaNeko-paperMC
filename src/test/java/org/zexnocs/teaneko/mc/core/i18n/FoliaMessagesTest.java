package org.zexnocs.teaneko.mc.core.i18n;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证语言覆盖、参数原样替换及重新启动前已加载的文案不受磁盘变化影响。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.5.0
 * @version MC-1.5.0
 */
class FoliaMessagesTest {
    @TempDir
    Path directory;

    @Test
    void partialOverridePreservesArgumentsAndLiteralPlayerText() throws IOException {
        var file = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("render.json");
        Files.writeString(file, """
                {"render.teaneko.recommend":"{mod} 可以在田边试试。"}
                """);
        var messages = FoliaMessages.load(directory, "render");
        Files.writeString(file, "{}");
        assertEquals("$1\\\\{mod} 可以在田边试试。",
                messages.format("render.teaneko.recommend", Map.of("mod", "$1\\\\{mod}")));
        assertTrue(messages.text("render.teaneko.install").contains("安装指南"));
        assertThrows(IllegalArgumentException.class, () -> messages.text("render.teaneko.recommend"));
        assertThrows(IllegalArgumentException.class, () -> messages.text("unknown"));
    }

    @Test
    void invalidKeysAndSubstitutionsCannotBePublished() throws IOException {
        var file = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("render.json");
        Files.writeString(file, """
                {"render.teaneko.recommend":"{missing}"}
                """);
        assertThrows(IllegalArgumentException.class, () -> FoliaMessages.load(directory, "render"));
        assertThrows(IllegalArgumentException.class, () -> FoliaMessages.load(directory, "../render"));
    }
}
