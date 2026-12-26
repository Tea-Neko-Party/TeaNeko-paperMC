package org.zexnocs.folia;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 登记只保留可跨插件重启核对的值，关闭时按实例撤销。无插件时配置连接不触发实体展示适配器初始化。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record FoliaBundledPack(UUID id, String digest, String fingerprint) {
    static final AtomicReference<FoliaBundledPack> REGISTERED = new AtomicReference<>();

    boolean matches(UUID pack, String hash) {
        return id.equals(pack) && digest.equalsIgnoreCase(hash);
    }
}
