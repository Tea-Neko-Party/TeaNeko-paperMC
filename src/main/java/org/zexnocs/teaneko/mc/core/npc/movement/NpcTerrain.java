package org.zexnocs.teaneko.mc.core.npc.movement;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

/**
 * 本体同层的可落脚格快照。未知和危险格都不入图，异步搜索不能访问世界。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
record NpcTerrain(Cell origin, int y, Set<Cell> floor) {
    static final int RADIUS = 6;
    private static final int NODE_LIMIT = 128;

    NpcTerrain {
        floor = Set.copyOf(floor);
    }

    /**
     * 四向广搜避免斜穿墙角。优先在停距内收尾，主人较远时只走到确实更近的格子，
     * 避免死路中反复折返。首点为原格中心，转弯前先收回伸到邻格的身体。
     *
     * @param targetX 目标横坐标
     * @param targetZ 目标纵坐标
     * @param stop 到达目标附近后停止搜索的距离
     * @return 依次经过的格子，无进展时为空
     */
    List<Cell> detour(double targetX, double targetZ, double stop) {
        var queue = new ArrayDeque<Cell>();
        var previous = new HashMap<Cell, Cell>();
        queue.add(origin);
        previous.put(origin, origin);
        var best = origin;
        double distance = origin.distance(targetX, targetZ);
        while (!queue.isEmpty()) {
            var current = queue.removeFirst();
            double next = current.distance(targetX, targetZ);
            if (next < distance) {
                best = current;
                distance = next;
                if (distance <= stop) {
                    break;
                }
            }
            int x = current.x();
            int z = current.z();
            for (var cell : List.of(new Cell(x + 1, z), new Cell(x - 1, z), new Cell(x, z + 1), new Cell(x, z - 1))) {
                if (previous.size() < NODE_LIMIT && floor.contains(cell)
                        && previous.putIfAbsent(cell, current) == null) {
                    queue.addLast(cell);
                }
            }
        }
        if (best.equals(origin)) {
            return List.of();
        }
        var path = new ArrayDeque<Cell>();
        for (var cell = best; !cell.equals(origin); cell = previous.get(cell)) {
            path.addFirst(cell);
        }
        path.addFirst(origin);
        return List.copyOf(path);
    }

    /**
     * 同层方块的水平坐标，短步以格心为目标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Cell(int x, int z) {
        double distance(double targetX, double targetZ) {
            return Math.hypot(x + 0.5 - targetX, z + 0.5 - targetZ);
        }
    }
}
