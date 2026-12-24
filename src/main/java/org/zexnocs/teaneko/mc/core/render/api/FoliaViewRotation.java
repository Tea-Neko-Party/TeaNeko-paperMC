package org.zexnocs.teaneko.mc.core.render.api;

/**
 * 相对模型默认方向的水平旋转。基础层与独立部件可各自指定方向。
 * 整数正余弦保证单格变换与资源包组合变换的轴向完全一致。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public enum FoliaViewRotation {
    NONE(1, 0),
    LEFT(0, 1),
    BACK(-1, 0),
    RIGHT(0, -1);

    private final int cos;
    private final int sin;

    FoliaViewRotation(int cos, int sin) {
        this.cos = cos;
        this.sin = sin;
    }

    /** @return 绕 Y 轴旋转的余弦 */
    public int cos() {
        return cos;
    }

    /** @return 绕 Y 轴旋转的正弦 */
    public int sin() {
        return sin;
    }
}
