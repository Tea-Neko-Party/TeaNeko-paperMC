package org.zexnocs.teaneko.core.framework.lifecycle;

/**
 * 生命周期接口。
 * 判断该对象是否存活。
 * 这种死亡是不可逆的。
 * 如果不存活则会被自动摧毁。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface ILivable {
    /**
     * 检测是否存活。
     * @return 如果存活则返回 true
     */
    boolean isAlive();
}
