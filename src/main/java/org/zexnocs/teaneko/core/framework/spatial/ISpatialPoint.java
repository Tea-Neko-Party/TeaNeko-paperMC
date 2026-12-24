package org.zexnocs.teaneko.core.framework.spatial;

/**
 * 固定维数的欧氏空间点。索引按坐标计算距离和包围盒下界，所有轴使用相同单位。
 * 保存到索引中的实例须保持坐标和相等性不变，查询点可以使用另一种实现。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public interface ISpatialPoint extends IMetricPoint<ISpatialPoint> {
    /** @return 正整数维数 */
    int dimensions();

    /**
     * @param axis 从零开始的轴编号
     * @return 该轴上的有限坐标
     */
    double coordinate(int axis);

    /**
     * @param other 维数相同的空间点
     * @return 欧氏距离
     * @throws IllegalArgumentException 维数无效、维数不一致或坐标不是有限数
     */
    @Override
    default double distance(ISpatialPoint other) {
        int dimensions = dimensions();
        if (dimensions <= 0 || dimensions != other.dimensions()) {
            throw new IllegalArgumentException("测距的两个点必须具有相同的正整数维数。");
        }
        double squared = 0;
        for (int axis = 0; axis < dimensions; axis++) {
            double a = coordinate(axis);
            double b = other.coordinate(axis);
            if (!Double.isFinite(a) || !Double.isFinite(b)) {
                throw new IllegalArgumentException("空间坐标必须为有限数。");
            }
            double delta = a - b;
            squared += delta * delta;
        }
        if (squared >= Double.MIN_NORMAL && Double.isFinite(squared)) {
            return Math.sqrt(squared);
        }
        // 避免差值的平方溢出或下溢掩盖本可表示的实际距离。
        double distance = 0;
        for (int axis = 0; axis < dimensions; axis++) {
            distance = Math.hypot(distance, coordinate(axis) - other.coordinate(axis));
        }
        return distance;
    }
}
