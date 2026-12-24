package org.zexnocs.teaneko.core.framework.spatial;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 通过查询结果核对空间剪枝、同坐标实例、批量恢复和不同写入线程的版本隔离。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
class DynamicKdTreeTest {
    private static final Point ORIGIN = new Point(0, 0, 0, 0);

    @Test
    void distancesAndClosedBoundariesWorkAcrossPointTypes() {
        var tree = new DynamicKdTree<Point>(3);
        var target = new Position(0, 0, 0);
        assertTrue(tree.nearest(target).isEmpty());
        assertFalse(tree.anyWithin(target, 0));
        assertTrue(tree.within(target, 2).isEmpty());

        var edge = new Point(1, -3, 4, 0);
        IMetricPoint<ISpatialPoint> metric = edge;
        assertEquals(5, metric.distance(target));
        assertTrue(tree.add(edge));
        assertTrue(tree.add(new Point(2, -3, 4, 1)));
        assertSame(edge, tree.nearest(target).orElseThrow());
        assertFalse(tree.anyWithin(target, Math.nextDown(5.0)));
        assertTrue(tree.anyWithin(target, 5));
        assertEquals(List.of(edge), tree.within(target, 5));
        assertEquals(List.of(edge), tree.range(new double[]{-3, 4, 0}, new double[]{-3, 4, 0}));
        assertTrue(tree.add(ORIGIN));
        assertSame(ORIGIN, tree.nearest(ORIGIN).orElseThrow());
        assertEquals(List.of(ORIGIN), tree.within(target, 0));
        assertThrows(UnsupportedOperationException.class, () -> tree.within(target, 1).clear());
        assertThrows(UnsupportedOperationException.class, () -> tree.points().clear());
    }

    @Test
    void distancesRemainComparableWhenSquaresOverflowUnderflowOrRoundDown() {
        for (double step : new double[]{1E-170, 1E180}) {
            var near = new Point(1, step, 0, 0);
            assertEquals(step, near.distance(ORIGIN));
            var tree = new DynamicKdTree<>(3,
                    List.of(near, new Point(2, 2 * step, 0, 0), new Point(3, 3 * step, 0, 0)));
            assertSame(near, tree.nearest(ORIGIN).orElseThrow());
            assertFalse(tree.anyWithin(ORIGIN, 0));
            assertFalse(tree.anyWithin(ORIGIN, Math.nextDown(step)));
            assertEquals(List.of(near), tree.within(ORIGIN, step));
        }
        var diagonal = new Point(1, 1, 1, 1);
        var tree = new DynamicKdTree<>(3, List.of(diagonal));
        assertEquals(Math.sqrt(3), diagonal.distance(ORIGIN));
        assertTrue(tree.anyWithin(ORIGIN, Math.sqrt(3)));
        assertFalse(tree.anyWithin(ORIGIN, Math.nextDown(Math.sqrt(3))));
        for (double step : new double[]{0x1p-700, 0x1p700}) {
            for (int factor : new int[]{1, 3}) {
                var point = new Point(1, step, factor * step, 2 * step);
                var index = new DynamicKdTree<>(3, List.of(point));
                double distance = point.distance(ORIGIN);
                assertTrue(index.anyWithin(ORIGIN, distance));
                assertFalse(index.anyWithin(ORIGIN, Math.nextDown(distance)));
            }
        }
        var opposite = new Point(2, -Double.MAX_VALUE, 0, 0);
        var far = new Point(3, Double.MAX_VALUE, 0, 0);
        assertFalse(new DynamicKdTree<>(3, List.of(opposite)).anyWithin(far, Double.MAX_VALUE));
    }

    @Test
    void planeAndHigherDimensionsUseEveryAxisForPruningAndMembership() {
        var west = new Position(-16, -0.0);
        var east = new Position(16, 0.0);
        var plane = new DynamicKdTree<>(2, List.of(west, east));
        assertSame(west, plane.nearest(new Position(-15, 0)).orElseThrow());
        assertTrue(plane.anyWithin(new Position(-16, 0.0), 0));
        assertEquals(List.of(west), plane.range(new double[]{-16, 0}, new double[]{-1, 0}));
        assertTrue(plane.remove(west));
        assertSame(east, plane.nearest(west).orElseThrow());

        var points = IntStream.range(-32, 32).mapToObj(i -> new Position(0, 0, 0, i)).toList();
        var tree = new DynamicKdTree<>(4, points);
        assertSame(points.get(12), tree.nearest(new Position(0, 0, 0, -19.75)).orElseThrow());
        assertEquals(3, tree.within(new Position(0, 0, 0, 0), 1).size());
        assertTrue(tree.remove(points.get(12)));
        assertFalse(tree.anyWithin(new Position(0, 0, 0, -20), 0));
    }

    @Test
    void unloadReactivationAndRestartPreserveInstanceIdentity() {
        var a = new Point(1, -16, 64, 15);
        var b = new Point(2, -16, 64, 15);
        var neighbor = new Point(3, -17, 64, 16);
        var loaded = List.of(a, b, a);
        var tree = new DynamicKdTree<>(3, List.of(neighbor));
        assertTrue(tree.update(List.of(), loaded));
        assertFalse(tree.update(List.of(), loaded));
        assertFalse(tree.add(new Point(1, -16, 64, 15)));
        assertEquals(Set.of(a, b), Set.copyOf(tree.within(a, 0)));

        var beforeUnload = tree.snapshot();
        assertTrue(tree.update(loaded, List.of()));
        assertFalse(tree.update(loaded, List.of()));
        assertEquals(List.of(neighbor), tree.points());
        assertEquals(3, beforeUnload.size());
        assertEquals(2, beforeUnload.within(a, 0).size());

        assertTrue(tree.update(List.of(), List.of(b)));
        assertFalse(tree.remove(a));
        assertSame(b, tree.nearest(a).orElseThrow());
        var restored = new DynamicKdTree<>(3, tree.points());
        assertEquals(Set.of(b, neighbor), Set.copyOf(restored.points()));
        var snapshot = restored.snapshot();
        restored.clear();
        assertTrue(restored.points().isEmpty());
        assertFalse(restored.replaceIfUnchanged(snapshot, loaded));
        assertTrue(restored.replaceIfUnchanged(restored.snapshot(), loaded));
        assertEquals(2, restored.size());
        assertEquals(Set.of(a, b), Set.copyOf(restored.points()));
    }

    @Test
    void rejectsInvalidCoordinatesOrBoundsBeforePublishingAnyChange() {
        var tree = new DynamicKdTree<ISpatialPoint>(3, List.of(ORIGIN));
        var invalid = new Position(2, Double.NaN, 0);
        var plane = new Position(1, 1);
        assertThrows(IllegalArgumentException.class, () -> new DynamicKdTree<>(0));
        assertThrows(IllegalArgumentException.class, () -> new DynamicKdTree<>(3, List.of(), -1));
        assertThrows(IllegalArgumentException.class, () -> ORIGIN.distance(plane));
        assertThrows(IllegalArgumentException.class, () -> ORIGIN.distance(invalid));
        assertThrows(IllegalArgumentException.class, () -> tree.update(List.of(ORIGIN), List.of(invalid)));
        assertThrows(IllegalArgumentException.class, () -> tree.add(plane));
        assertThrows(IllegalArgumentException.class, () -> tree.remove(invalid));
        assertThrows(IllegalArgumentException.class, () -> tree.nearest(plane));
        assertThrows(IllegalArgumentException.class, () -> tree.anyWithin(ORIGIN, -1));
        assertThrows(IllegalArgumentException.class, () -> tree.within(ORIGIN, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> tree.range(new double[3], new double[2]));
        assertThrows(IllegalArgumentException.class, () -> tree.range(new double[3], new double[]{1, -1, 2}));
        assertThrows(IllegalArgumentException.class, () -> tree.range(new double[3], new double[]{1, Double.NaN, 2}));
        assertEquals(List.of(ORIGIN), tree.points());
    }

    @Test
    void orderedInsertionsAndDeletedSplitsStayQueryableBeforeAndAfterMaintenance() {
        var line = IntStream.range(-2048, 2048).mapToObj(i -> new Point(i, 0, 0, i)).toList();
        var tree = new DynamicKdTree<Point>(3);
        for (var point : line) {
            assertTrue(tree.add(point));
        }
        assertFalse(tree.needsRebuild());
        var old = tree.snapshot();
        var removed = line.stream().filter(p -> p.id % 2 == 0).toList();
        assertTrue(tree.update(removed, List.of()));
        assertFalse(tree.needsRebuild());
        assertEquals(2048, tree.size());
        assertEquals(1, tree.nearest(ORIGIN).orElseThrow().distance(ORIGIN));
        assertTrue(old.anyWithin(ORIGIN, 0));
        assertFalse(tree.anyWithin(ORIGIN, 0));

        var deferred = new DynamicKdTree<Point>(3, List.of(), 0);
        for (var point : line.subList(0, 160)) {
            assertTrue(deferred.add(point));
        }
        assertTrue(deferred.needsRebuild());
        var before = deferred.snapshot();
        assertTrue(deferred.rebuild());
        assertFalse(deferred.needsRebuild());
        assertFalse(deferred.rebuild());
        assertEquals(Set.copyOf(before.points()), Set.copyOf(deferred.points()));
    }

    @Test
    void rebuildingDeletedSplitsAlsoBalancesAncestorsThatBecomeSkewed() {
        var line = IntStream.range(0, 14).mapToObj(i -> new Point(i, i, 0, 0)).toList();
        var tree = new DynamicKdTree<>(3, line.subList(0, 7), 0);
        assertTrue(tree.update(List.of(), line.subList(7, 14)));
        assertTrue(tree.remove(line.get(1)));
        var previous = tree.snapshot();
        assertTrue(tree.needsRebuild());
        assertTrue(tree.rebuild());
        assertFalse(tree.needsRebuild());
        assertFalse(tree.rebuild());
        assertEquals(Set.copyOf(previous.points()), Set.copyOf(tree.points()));
        assertEquals(13, tree.size());
    }

    @Test
    void removingInternalNodesNeverReturnsTombstonesAndAnEmptyTreeCanBeReused() {
        var line = IntStream.range(0, 31).mapToObj(i -> new Point(i, i, 10, 10)).toList();
        var tree = new DynamicKdTree<>(3, line, 0);
        var removed = line.stream().filter(p -> p.id % 2 == 1).toList();
        assertTrue(tree.update(removed, List.of()));
        assertTrue(tree.needsRebuild());
        assertEquals(16, tree.size());
        for (var point : removed) {
            assertFalse(tree.anyWithin(point, 0));
            assertEquals(1, tree.nearest(point).orElseThrow().distance(point));
        }
        assertTrue(tree.rebuild());
        assertFalse(tree.needsRebuild());
        assertTrue(tree.update(line, List.of()));
        assertTrue(tree.nearest(ORIGIN).isEmpty());
        assertTrue(tree.add(ORIGIN));
        assertTrue(tree.remove(ORIGIN));
        assertEquals(0, tree.size());
    }

    @Test
    void mixedEditsAndAllSearchesMatchLinearScan() {
        var random = new Random(16942);
        var pool = IntStream.range(0, 800)
                .mapToObj(i -> new Point(i, random.nextInt(-20, 21), random.nextInt(-2, 3), random.nextInt(-20, 21)))
                .toList();
        var tree = new DynamicKdTree<>(3, pool.subList(0, 200), 24);
        var live = new HashSet<>(tree.points());
        for (int i = 0; i < 2_000; i++) {
            var candidate = pool.get(random.nextInt(pool.size()));
            if (random.nextBoolean()) {
                assertEquals(live.add(candidate), tree.add(candidate));
            } else {
                assertEquals(live.remove(candidate), tree.remove(candidate));
            }
            if (i % 83 == 0) {
                tree.rebuild();
            }
            var query = new Point(-1, random.nextInt(-25, 26), random.nextInt(-5, 6), random.nextInt(-25, 26));
            double radius = random.nextInt(12);
            double min = Double.POSITIVE_INFINITY;
            var sphere = new HashSet<Point>();
            var box = new HashSet<Point>();
            for (var point : live) {
                double dx = point.x - query.x;
                double dy = point.y - query.y;
                double dz = point.z - query.z;
                double distance = dx * dx + dy * dy + dz * dz;
                min = Math.min(min, distance);
                if (distance <= radius * radius) {
                    sphere.add(point);
                }
                if (Math.abs(dx) <= radius && Math.abs(dy) <= radius && Math.abs(dz) <= radius) {
                    box.add(point);
                }
            }
            assertEquals(live.size(), tree.size());
            var nearest = tree.nearest(query).orElseThrow();
            assertTrue(live.contains(nearest));
            assertEquals(Math.sqrt(min), nearest.distance(query), 1E-12);
            assertEquals(!sphere.isEmpty(), tree.anyWithin(query, radius));
            var found = tree.within(query, radius);
            assertEquals(sphere.size(), found.size());
            assertEquals(sphere, Set.copyOf(found));
            var inBox = tree.range(new double[]{query.x - radius, query.y - radius, query.z - radius},
                    new double[]{query.x + radius, query.y + radius, query.z + radius});
            assertEquals(box.size(), inBox.size());
            assertEquals(box, Set.copyOf(inBox));
        }
        assertEquals(live, Set.copyOf(tree.points()));
    }

    @Test
    void concurrentWritersAndRebuildsPublishWholeBatches() throws Exception {
        int workers = 4;
        int rounds = 120;
        var tree = new DynamicKdTree<Point>(3, List.of(), 4);
        var start = new CyclicBarrier(workers + 1);
        try (var executor = Executors.newFixedThreadPool(workers + 1)) {
            var tasks = new ArrayList<Future<?>>();
            for (int worker = 0; worker < workers; worker++) {
                int id = worker;
                tasks.add(executor.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    for (int round = 0; round < rounds; round++) {
                        var a = new Point(id, id, round, -1);
                        var b = new Point(id, id, round, 1);
                        assertTrue(tree.update(List.of(), List.of(a, b)));
                    }
                    return null;
                }));
            }
            tasks.add(executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                for (int round = 0; round < rounds; round++) {
                    var snapshot = tree.snapshot();
                    tree.rebuild();
                    var points = Set.copyOf(snapshot.points());
                    assertEquals(snapshot.size(), points.size());
                    for (var point : points) {
                        assertTrue(points.contains(new Point(point.id, point.x, point.y, -point.z)));
                    }
                }
                return null;
            }));
            for (var task : tasks) {
                task.get(15, TimeUnit.SECONDS);
            }
        }
        assertEquals(workers * rounds * 2, tree.size());
        assertEquals(tree.size(), Set.copyOf(tree.points()).size());
    }

    @Test
    void staleBackgroundRestoreCannotOverwriteNewWrites() throws Exception {
        var tree = new DynamicKdTree<ISpatialPoint>(3, List.of(ORIGIN));
        var previous = tree.snapshot();
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var incoming = new ISpatialPoint() {
            @Override
            public int dimensions() {
                return 3;
            }

            @Override
            public double coordinate(int axis) {
                started.countDown();
                try {
                    assertTrue(resume.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
                return 1;
            }
        };
        try (var executor = Executors.newSingleThreadExecutor()) {
            var restoring = executor.submit(() -> tree.replaceIfUnchanged(previous, List.of(incoming)));
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                assertTrue(tree.remove(ORIGIN));
                assertTrue(tree.add(new Point(5, 0, 0, 0)));
            } finally {
                resume.countDown();
            }
            assertFalse(restoring.get(5, TimeUnit.SECONDS));
        }
        assertEquals(List.of(new Point(5, 0, 0, 0)), tree.points());
        assertEquals(List.of(ORIGIN), previous.points());
    }

    /**
     * 同一坐标可同时存在不同编号的实例。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Point(int id, double x, double y, double z) implements ISpatialPoint {
        @Override
        public int dimensions() {
            return 3;
        }

        @Override
        public double coordinate(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                case 2 -> z;
                default -> throw new IndexOutOfBoundsException(axis);
            };
        }
    }

    /**
     * 不带实例身份的查询坐标。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Position(double... axes) implements ISpatialPoint {
        @Override
        public int dimensions() {
            return axes.length;
        }

        @Override
        public double coordinate(int axis) {
            return axes[axis];
        }
    }
}
