package org.zexnocs.teaneko.core.actuator.timer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 验证按时间折算周期后，限额、时钟回拨与部分完成都能保留正确的结算边界。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class ElapsedPeriodsTest {
    @Test
    void partialWorkPreservesBacklogAndFractionAtTheSameObservationTime() {
        var first = new ElapsedPeriods(100, 155, 10, 3);
        assertEquals(3, first.available());
        long checkpoint = first.checkpointAfter(2);
        assertEquals(120, checkpoint);

        var second = new ElapsedPeriods(checkpoint, 155, 10, 10);
        assertEquals(3, second.available());
        checkpoint = second.checkpointAfter(3);
        assertEquals(150, checkpoint);
        assertEquals(0, new ElapsedPeriods(checkpoint, 159, 10, 10).available());
        assertEquals(1, new ElapsedPeriods(checkpoint, 160, 10, 10).available());
    }

    @Test
    void rollbackOrZeroBudgetKeepsOriginalCheckpoint() {
        var rollback = new ElapsedPeriods(100, 70, 10, 8);
        assertEquals(0, rollback.available());
        assertEquals(100, rollback.checkpointAfter(0));
        var paused = new ElapsedPeriods(100, 999, 10, 0);
        assertEquals(0, paused.available());
        assertEquals(100, paused.checkpointAfter(0));
    }

    @Test
    void largeTimestampsAndBacklogsFitWithoutOverflow() {
        var backlog = new ElapsedPeriods(0, Long.MAX_VALUE, 1, Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE, backlog.available());
        assertEquals(Integer.MAX_VALUE, backlog.checkpointAfter(Integer.MAX_VALUE));
        var longest = new ElapsedPeriods(0, Long.MAX_VALUE, Long.MAX_VALUE, 2);
        assertEquals(1, longest.available());
        assertEquals(Long.MAX_VALUE, longest.checkpointAfter(1));
    }

    @Test
    void rejectsInvalidClockOrCompletionValues() {
        assertThrows(IllegalArgumentException.class, () -> new ElapsedPeriods(-1, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new ElapsedPeriods(0, -1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new ElapsedPeriods(0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new ElapsedPeriods(0, 0, 1, -1));
        var window = new ElapsedPeriods(0, 100, 1, 3);
        assertThrows(IllegalArgumentException.class, () -> window.checkpointAfter(-1));
        assertThrows(IllegalArgumentException.class, () -> window.checkpointAfter(4));
    }
}
