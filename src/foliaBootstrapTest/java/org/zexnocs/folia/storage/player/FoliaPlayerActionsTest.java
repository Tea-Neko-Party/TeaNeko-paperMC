package org.zexnocs.folia.storage.player;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zexnocs.folia.storage.player.FoliaPlayerActions.Kind.CLOSE;
import static org.zexnocs.folia.storage.player.FoliaPlayerActions.Kind.DEATH;
import static org.zexnocs.folia.storage.player.FoliaPlayerActions.Kind.GIVE;
import static org.zexnocs.folia.storage.player.FoliaPlayerActions.Kind.RESPAWN;

/**
 * 关窗和死亡各执行一次，给予命令逐堆保留，原实体移出区域之前合并捕获最终保存。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaPlayerActionsTest {
    @Test
    void keepsAllGiveBatchesAndPublishesDeathBeforeRespawn() {
        var queue = new FoliaPlayerActions();
        var seen = new ArrayList<String>();
        assertFalse(queue.pending());
        for (var kind : List.of(GIVE, GIVE, CLOSE, CLOSE, DEATH, DEATH, RESPAWN, RESPAWN, GIVE)) {
            queue.defer(kind, () -> seen.add(kind.name()));
        }
        assertTrue(queue.pending());
        assertTrue(seen.isEmpty());
        assertTrue(queue.dying());
        queue.resume(() -> {
            assertTrue(queue.dying());
            seen.add("保存");
        });
        assertFalse(queue.dying());
        assertFalse(queue.pending());
        queue.resume(() -> seen.add("刷新"));
        assertEquals(List.of("GIVE", "GIVE", "CLOSE", "DEATH", "GIVE", "保存", "RESPAWN", "刷新"), seen);
    }

    @Test
    void failedDeathDoesNotReplayPreviousGiftsOrPublishAnIncompleteDeath() {
        var queue = new FoliaPlayerActions();
        var seen = new ArrayList<String>();
        queue.defer(GIVE, () -> seen.add("首批"));
        queue.defer(DEATH, () -> {
            throw new IllegalStateException("模拟死亡处理失败");
        });
        queue.defer(RESPAWN, () -> seen.add("重生"));
        assertThrows(IllegalStateException.class, () -> queue.resume(() -> seen.add("保存")));
        assertFalse(queue.pending());
        assertFalse(queue.dying());
        queue.resume(() -> seen.add("刷新"));
        assertEquals(List.of("首批", "刷新"), seen);
    }
}
