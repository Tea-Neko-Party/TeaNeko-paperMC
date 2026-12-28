package org.zexnocs.teaneko.mc.core.render.api;

import java.util.UUID;

/**
 * 一次成功入世的真身。网络编号仅用于匹配本连接实际跟踪的实体，不能单独代表实例。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaNpcBody(UUID npcId, long bodyEpoch, UUID entityUuid, int entityId, UUID worldId) {
}
