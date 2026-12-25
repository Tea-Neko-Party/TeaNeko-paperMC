package org.zexnocs.folia.storage;

import org.junit.jupiter.api.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 玩家和容器储物槽授权只适用于当前拥有域的同步回调，正向提交和逆向恢复不能重复或换槽。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaSlotMutationTest {
    @Test
    void rejectsDuplicateForeignAndOutOfOrderWrites() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new FoliaSlotMutation(new int[]{36}, 36));
        assertThrows(IllegalArgumentException.class, () -> new FoliaSlotMutation(new int[]{27}, 27));
        assertThrows(IllegalArgumentException.class, () -> new FoliaSlotMutation(new int[]{2, 2}, 27));
        var slots = new int[]{1, 12, 35};
        var mutation = new FoliaSlotMutation(slots, 36);
        slots[0] = 7;
        assertThrows(IllegalStateException.class, () -> mutation.claim(1));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            pool.submit(() -> assertThrows(IllegalStateException.class, () -> mutation.claim(1)))
                    .get(3, TimeUnit.SECONDS);
        }
        assertTrue(mutation.execute(() -> {
            assertThrows(IllegalStateException.class, () -> mutation.claim(7));
            assertThrows(IllegalStateException.class, () -> mutation.claim(12));
            assertThrows(IllegalStateException.class, () -> mutation.execute(() -> false));
            mutation.claim(1);
            mutation.claim(12);
            mutation.claim(35);
            return true;
        }));
        assertThrows(IllegalStateException.class, () -> mutation.claim(35));
        assertThrows(IllegalStateException.class, () -> mutation.execute(() -> false));
    }

    @Test
    void rollbackStartsWithCurrentFailingSlotAndCannotResumeForwardWrites() {
        var mutation = new FoliaSlotMutation(new int[]{2, 4, 9}, 27);
        assertFalse(mutation.execute(() -> {
            mutation.claim(2);
            mutation.claim(4);
            mutation.claim(4);
            assertThrows(IllegalStateException.class, () -> mutation.claim(9));
            mutation.claim(2);
            return false;
        }));
        assertThrows(IllegalStateException.class, () -> mutation.claim(2));
    }

    @Test
    void rejectionRequiresNoWriteOrCompleteRestorationAndErrorsRemainVisible() {
        assertFalse(new FoliaSlotMutation(new int[]{2}, 36).execute(() -> false));
        for (boolean changed : new boolean[]{false, true}) {
            var mutation = new FoliaSlotMutation(new int[]{2, 4}, 36);
            assertThrows(IllegalStateException.class, () -> mutation.execute(() -> {
                mutation.claim(2);
                return changed;
            }));
        }
        var mutation = new FoliaSlotMutation(new int[]{2, 4}, 27);
        assertThrows(IllegalArgumentException.class, () -> mutation.execute(() -> {
            mutation.claim(2);
            throw new IllegalArgumentException("模拟回滚失败");
        }));
    }
}
