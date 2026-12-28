package org.zexnocs.teaneko.mc.core.render.bridge;

import java.util.UUID;

/**
 * 已写入同一连接的原生人形。重新跟踪、资源重载及退出旁观都取得新票据。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaNpcTrack(int entityId, UUID entityUuid, long generation) {
}
