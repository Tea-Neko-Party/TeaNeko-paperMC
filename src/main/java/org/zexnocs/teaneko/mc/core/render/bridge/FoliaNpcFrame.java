package org.zexnocs.teaneko.mc.core.render.bridge;

/**
 * 单次投递的脚底坐标、Bukkit 朝向和姿势。裁剪直径与高度已按最终尺寸计算。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaNpcFrame(double x, double y, double z, float yaw, String itemModel,
                            float scale, float width, float height) {
}
