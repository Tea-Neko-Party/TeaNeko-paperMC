package org.zexnocs.teaneko.mc.core.block.api;

/**
 * 描述持久方块身份被解除的原因，扩展据此决定自身资源的返还与清理。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public enum FoliaBlockRemoval {
    PLAYER_BREAK,
    EXPLOSION,
    REPLACED,
    PROGRAMMATIC
}
