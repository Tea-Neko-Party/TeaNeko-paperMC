package org.zexnocs.teaneko.mc.core.execution;

import java.util.UUID;

/**
 * 非玩家实体的一次调度登记。UUID 复用、实体重载和服务重启均不会沿用旧票据。
 *
 * @param uuid 原生实体标识
 * @param registration 本次登记标识
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaEntityRef(UUID uuid, UUID registration) {
}
