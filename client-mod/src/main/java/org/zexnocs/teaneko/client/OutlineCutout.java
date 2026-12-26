package org.zexnocs.teaneko.client;

import net.minecraft.world.phys.Vec3;
import org.zexnocs.teaneko.client.OutlineShape.Edge;
import org.zexnocs.teaneko.client.OutlineShape.Face;

import java.util.BitSet;
import java.util.List;
import java.util.Set;

/**
 * 静态材质在一个面上实际取用的像素。按连续实像素生成求交面，仅沿透明交界画线。
 * 四角从贴图左上开始顺时针排列，所有插值都留在原模型平面内。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record OutlineCutout(Face face, double left, double top, double right, double bottom, BitSet pixels) {
    /** 将像素行和轮廓分别投影到同一张斜面。相邻行之间不绘制分割线。 */
    void project(List<Face> surfaces, Set<Edge> edges) {
        int width = (int) Math.ceil(right) - (int) left;
        int height = (int) Math.ceil(bottom) - (int) top;
        for (int y = 0; y < height; y++) {
            int row = y * width;
            int first = pixels.nextSetBit(row);
            while (first >= row && first < row + width) {
                int end = Math.min(pixels.nextClearBit(first), row + width);
                int x0 = first - row;
                int x1 = end - row;
                surfaces.add(new Face(point(x0, y), point(x1, y), point(x1, y + 1), point(x0, y + 1)));
                first = pixels.nextSetBit(end);
            }
        }
        trace(edges, width, height, true);
        trace(edges, width, height, false);
    }

    /** 逐行或逐列比较分界线两侧的透明度，将连续边界合成一段。 */
    private void trace(Set<Edge> edges, int width, int height, boolean horizontal) {
        int rows = horizontal ? height : width;
        int columns = horizontal ? width : height;
        int stride = horizontal ? width : 1;
        for (int row = 0; row <= rows; row++) {
            int start = -1;
            for (int i = 0; i <= columns; i++) {
                int index = horizontal ? row * width + i : i * width + row;
                boolean before = row > 0 && i < columns && pixels.get(index - stride);
                boolean after = row < rows && i < columns && pixels.get(index);
                boolean boundary = before != after;
                if (boundary && start < 0) {
                    start = i;
                } else if (!boundary && start >= 0) {
                    edges.add(horizontal ? new Edge(point(start, row), point(i, row))
                            : new Edge(point(row, start), point(row, i)));
                    start = -1;
                }
            }
        }
    }

    /** 首末像素可能只使用一部分，插值不能跨出实际 UV 边界。 */
    private Vec3 point(int x, int y) {
        double u = Math.clamp(((int) left + x - left) / (right - left), 0, 1);
        double v = Math.clamp(((int) top + y - top) / (bottom - top), 0, 1);
        return face.a().lerp(face.b(), u).lerp(face.d().lerp(face.c(), u), v);
    }
}
