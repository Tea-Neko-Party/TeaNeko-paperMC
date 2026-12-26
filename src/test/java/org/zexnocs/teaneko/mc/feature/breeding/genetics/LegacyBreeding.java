package org.zexnocs.teaneko.mc.feature.breeding.genetics;

import org.zexnocs.teaneko.mc.feature.breeding.HybridBaseline;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 从测试专属目录冷启动，检验真实外置文件及同登记旧算法夹具的装配结果。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public final class LegacyBreeding {
    private LegacyBreeding() {
    }

    /**
     * @param directory 当前用例独占的临时目录
     * @param families 接入本次装配的作物族和扩展
     * @return 按旧版规则登记的育种服务
     * @throws IOException 临时配置无法写入或加载
     */
    public static CropBreeding open(Path directory, List<ICropFamily> families) throws IOException {
        var file = directory.resolve(HybridConfig.RESOURCE);
        Files.createDirectories(file.getParent());
        Files.write(file, JsonMapper.builder().build().writeValueAsBytes(HybridBaseline.legacyForCurrentBindings()));
        return openExisting(directory, families);
    }

    /**
     * 保留测试提供的外置文件，由正式启动流程校验登记。
     *
     * @param directory 外置文件所在的插件数据目录
     * @param families 本次装配的作物族和扩展
     * @return 按目录中的配置启动的育种服务
     * @throws IOException 配置无法加载
     */
    public static CropBreeding openExisting(Path directory, List<ICropFamily> families) throws IOException {
        return new CropBreeding(families, directory.toString());
    }
}
