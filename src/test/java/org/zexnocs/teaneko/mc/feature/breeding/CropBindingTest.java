package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 生成物种名后，已有服务器仍应按原文件及文案键覆盖显示名称。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class CropBindingTest {
    @Test
    void generatedNamesKeepTheirOriginalOverrideFiles(@TempDir Path folder) throws IOException {
        var language = Files.createDirectories(folder.resolve("i18n/zh_cn"));
        var panel = language.resolve("breeding-panel.json");
        Files.writeString(panel, """
                {"species.teaneko.wheat_seedling":"试验麦","species.teaneko.dandelion_seedling":"试验绒"}
                """);
        Files.writeString(language.resolve("breeding.json"), """
                {"species.teaneko.cat_tail":"试验双尾麦"}
                """);
        Files.writeString(language.resolve("breeding-guide.json"), """
                {"guide.teaneko.timing.body":"旧版固定机会说明"}
                """);
        var crops = new NekoCrops(new CropLabels(folder.toString()));
        var plants = crops.species().stream().collect(Collectors.toMap(
                type -> type.initial().species(), Function.identity()));
        assertEquals("试验双尾麦", plants.get(NekoCrops.CAT_TAIL).name());
        assertEquals("试验麦", plants.get(new NamespacedKey("teaneko", "wheat_seedling")).name());
        assertEquals("试验绒", plants.get(new NamespacedKey("teaneko", "dandelion_seedling")).name());
        Files.writeString(panel, """
                {"species.teaneko.cat_tail":"放错了文件"}
                """);
        assertThrows(IllegalArgumentException.class, () -> new CropLabels(folder.toString()));
    }
}
