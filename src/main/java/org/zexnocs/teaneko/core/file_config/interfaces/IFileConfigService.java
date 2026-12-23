package org.zexnocs.teaneko.core.file_config.interfaces;

import org.jspecify.annotations.NonNull;
import org.zexnocs.teaneko.core.file_config.api.IFileConfigData;
import org.zexnocs.teaneko.core.file_config.exception.FileConfigDataNotFoundException;
import org.zexnocs.teaneko.core.reload.api.IReloadable;

import java.io.IOException;

/**
 * 使用 {@link IFileConfigData} 的类来获取实例。
 * 容器完成单例创建后才初始化配置。需要配置的扩展应在初始化阶段或
 * {@code ApplicationReadyEvent} 回调中读取。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.2.0
 * @version MC-1.0.0
 * @see IFileConfigData
 */
public interface IFileConfigService extends IReloadable {
    /**
     * 获取 config 实例
     *
     * @param clazz 需要返回的 config class
     * @return config 实例
     * @throws FileConfigDataNotFoundException 因为异常原因未找到该 config data
     */
    @NonNull
    <T extends IFileConfigData> T get(Class<T> clazz) throws FileConfigDataNotFoundException;

    /**
     * 写入一个 config 文件
     *
     * @param data 需要写入的 config data
     * @throws FileConfigDataNotFoundException 因为异常原因未找到该 config data 的信息
     * @throws IOException 写入失败
     */
    void write(IFileConfigData data) throws FileConfigDataNotFoundException, IOException;
}
