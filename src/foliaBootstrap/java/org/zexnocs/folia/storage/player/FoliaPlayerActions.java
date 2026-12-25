package org.zexnocs.folia.storage.player;

import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.EnumSet;

/**
 * 原生实体域独占的短期动作队列。伤害由原版当场结算，只有死亡掉落等物品操作延后。
 * 连接继续由 Folia 持有，待动作完成后才可执行完整的断开流程。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaPlayerActions {
    private final ArrayDeque<Runnable> actions = new ArrayDeque<>();
    private final EnumSet<Kind> queued = EnumSet.noneOf(Kind.class);
    private @Nullable Runnable respawn;

    /**
     * 原版交互中需要保留原回调的动作类型。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public enum Kind {
        GIVE, DEATH, RESPAWN, CLOSE
    }

    /** @return 已收到应在下一次改槽授权前处理的动作 */
    public boolean pending() {
        return !actions.isEmpty() || respawn != null;
    }

    /** @return 生命值已归零但死亡事件及掉落尚未完成，此时不能单独保存人物 */
    boolean dying() {
        return queued.contains(Kind.DEATH);
    }

    /**
     * @param kind 当前被保护阻断的操作
     * @param action 保留原版参数和回调，每份指令物品独立排队
     */
    public void defer(Kind kind, Runnable action) {
        if (kind == Kind.RESPAWN) {
            if (respawn == null) {
                respawn = action;
            }
        } else if (kind == Kind.GIVE || queued.add(kind)) {
            actions.addLast(action);
        }
    }

    /**
     * 重生会直接移出当前区域，必须最后执行，异常时不重放已执行的动作。
     *
     * @param publish 在死亡和发物完成后、离开原实体域前执行保存和视图同步
     */
    void resume(Runnable publish) {
        try {
            while (!actions.isEmpty()) {
                actions.removeFirst().run();
            }
            publish.run();
            if (respawn != null) {
                respawn.run();
            }
        } finally {
            respawn = null;
            actions.clear();
            queued.clear();
        }
    }
}
