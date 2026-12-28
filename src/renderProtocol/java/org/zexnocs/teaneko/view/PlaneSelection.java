package org.zexnocs.teaneko.view;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;

/**
 * 在点击面内广搜连续的支撑格。两端只共享顺序、连通性和件数预算，各自从当前世界探测一次尝试。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public final class PlaneSelection {
    private PlaneSelection() {
    }

    /**
     * 声明顺序决定同一距离上材料不足时的优先级。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public enum Face {
        UP(0, 1, 0), NORTH(0, 0, -1), EAST(1, 0, 0),
        SOUTH(0, 0, 1), WEST(-1, 0, 0), DOWN(0, -1, 0);

        private final int x;
        private final int y;
        private final int z;

        Face(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    /**
     * 支撑格相对原始命中格的整格偏移。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Offset(int dx, int dy, int dz) {
    }

    /**
     * 预算内冻结的尝试顺序。只有多找到一件有效候选时才判定短料。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Result<T>(List<T> cells, boolean shortOfMaterial) {
        public Result {
            cells = List.copyOf(cells);
        }
    }

    /**
     * @param face 点击面的外法线
     * @param limit 单次尝试上限，取 1 至 64
     * @param available 副手件数，创造模式持有有效样品时传入上限
     * @param probe 返回一件材料的尝试，返回 null 时不向该格周围继续搜索
     * @param <T> 各端自己持有的一次尝试，可以包含多个落点或未知外观
     * @return 有序候选及是否受材料限制
     * @throws IllegalArgumentException 预算无效时抛出
     */
    public static <T> Result<T> collect(Face face, int limit, int available, Function<Offset, T> probe) {
        if (limit < 1 || limit > 64 || available < 0) {
            throw new IllegalArgumentException("选面上限或可用件数无效。");
        }
        var queue = new ArrayDeque<Offset>();
        var seen = new HashSet<Offset>();
        var origin = new Offset(0, 0, 0);
        queue.add(origin);
        seen.add(origin);
        var cells = new ArrayList<T>(Math.min(limit, available));
        var directions = Face.values();
        while (!queue.isEmpty()) {
            var pos = queue.remove();
            var cell = probe.apply(pos);
            if (cell == null) {
                continue;
            }
            if (cells.size() == available) {
                return new Result<>(cells, true);
            }
            cells.add(cell);
            if (cells.size() == limit) {
                break;
            }
            for (var direction : directions) {
                if (direction.x * face.x + direction.y * face.y + direction.z * face.z != 0) {
                    continue;
                }
                var next = new Offset(pos.dx + direction.x, pos.dy + direction.y, pos.dz + direction.z);
                if (seen.add(next)) {
                    queue.add(next);
                }
            }
        }
        return new Result<>(cells, false);
    }
}
