package org.zexnocs.teaneko.core.framework.spatial;

/**
 * 可与同一度量空间内的点计算距离。实现应满足非负性、对称性和三角不等式。
 *
 * @param <T> 可相互测距的点类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
@FunctionalInterface
public interface IMetricPoint<T extends IMetricPoint<T>> {
    /**
     * @param other 同一空间中的另一个点
     * @return 两点之间的距离
     */
    double distance(T other);
}
