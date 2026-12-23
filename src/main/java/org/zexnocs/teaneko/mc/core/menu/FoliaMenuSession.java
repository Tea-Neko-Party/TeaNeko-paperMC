package org.zexnocs.teaneko.mc.core.menu;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 不持有 Bukkit 活对象的菜单会话句柄。异步结果通过此句柄更新原会话，
 * 不会把旧操作的结果写入玩家后来打开的窗口。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaMenuSession {
    private final FoliaOnlinePlayerRef player;
    private final UUID id;
    private final CompletionStage<Void> closed;
    private final Function<Map<Integer, FoliaMenuButton>, CompletionStage<Void>> update;
    private final Function<IFoliaInventoryMenu, CompletionStage<FoliaMenuSession>> replace;
    private final Supplier<CompletionStage<Void>> close;

    FoliaMenuSession(FoliaOnlinePlayerRef player, UUID id, CompletionStage<Void> closed,
                     Function<Map<Integer, FoliaMenuButton>, CompletionStage<Void>> update,
                     Function<IFoliaInventoryMenu, CompletionStage<FoliaMenuSession>> replace,
                     Supplier<CompletionStage<Void>> close) {
        this.player = player;
        this.id = id;
        this.closed = closed;
        this.update = update;
        this.replace = replace;
        this.close = close;
    }

    /** @return 当前会话标识 */
    public UUID id() {
        return id;
    }

    /** @return 玩家安全身份 */
    public FoliaOnlinePlayerRef player() {
        return player;
    }

    /** @return 实际关闭、离线或服务释放后的完成阶段 */
    public CompletionStage<Void> closed() {
        return closed;
    }

    /**
     * 保持窗口和标题不变，替换全部按钮。图标应提前构造成独立快照。
     * @param buttons 新按钮，未声明的槽位会清空
     * @return 应用完成阶段；会话已过期时异常结束
     */
    public CompletionStage<Void> update(Map<Integer, FoliaMenuButton> buttons) {
        return update.apply(buttons);
    }

    /**
     * 更换布局或标题，同时保证该句柄仍是当前窗口。
     * @param menu 新菜单声明
     * @return 新窗口实际打开后的句柄
     */
    public CompletionStage<FoliaMenuSession> replace(IFoliaInventoryMenu menu) {
        return replace.apply(menu);
    }

    /** @return 仅关闭此会话的完成阶段，不影响后来打开的窗口 */
    public CompletionStage<Void> close() {
        return close.get();
    }
}
