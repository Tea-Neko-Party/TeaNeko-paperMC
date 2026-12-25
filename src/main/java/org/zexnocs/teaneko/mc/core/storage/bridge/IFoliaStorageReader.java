package org.zexnocs.teaneko.mc.core.storage.bridge;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/**
 * 仅在独占停写窗口下使用的 #31 物理文件入口。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IFoliaStorageReader {
    /**
     * @param target 本服 plugins/TeaNekoMC 目录下的 JSON 凭据
     * @param content 核准的完整原文，重复发布只能逐字节一致
     * @throws IOException 路径、已有原文冲突或持久发布失败
     */
    void publishOnce(Path target, byte[] content) throws IOException;

    /**
     * @param root 停写且已核准迁移的服务器根目录
     * @return 仅在空登记上新建或沿用的存档世代
     * @throws IOException 目录冲突、已有登记单元或发布失败
     */
    UUID initialize(Path root) throws IOException;

    /**
     * @param root 服务器根目录
     * @return 可在重做之前取得的原始证据
     * @throws IOException 存档登记损坏或无法完整取证
     */
    Evidence probe(Path root) throws IOException;

    /**
     * @param root 服务器根目录
     * @param repair 仅核准后允许完成已发布的重做
     * @return 已检查物理状态的冷读端
     * @throws IOException 存档不存在或物理状态有冲突
     */
    IFoliaStorageView open(Path root, boolean repair) throws IOException;

    /**
     * @param archive 存档世代，未建立的新档为空
     * @param redo 存在必须先处理的物理重做
     * @param digest 原始输入的确定性摘要
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Evidence(Optional<UUID> archive, boolean redo, String digest) {
    }
}
