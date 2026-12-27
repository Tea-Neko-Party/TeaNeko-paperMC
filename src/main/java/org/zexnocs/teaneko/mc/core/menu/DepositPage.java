package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaDepositMenu.Selection;

import java.util.Map;

/**
 * 投料页在玩家实体域独占的选择和报价。原槽不锁定，刷新和确认时逐次重验。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class DepositPage<T> {
    private final FoliaDepositMenu<T> menu;
    private @Nullable Selection source;
    private @Nullable T quote;
    private boolean ready;

    DepositPage(FoliaDepositMenu<T> menu) {
        this.menu = menu;
    }

    /** 首次绘制还需核对实际窗口大小，避免把背包格当成上方目标。 */
    Map<Integer, FoliaMenuButton> draw(Player player, int size) {
        if (menu.targets().stream().anyMatch(slot -> slot >= size)) {
            throw new IllegalArgumentException("投料目标超出上栏范围。");
        }
        if (source != null && !matches(player, source)) {
            clear();
        }
        var buttons = menu.render().apply(player, quote);
        boolean confirm = false;
        for (int slot : menu.targets()) {
            var target = buttons.get(slot);
            if (target != null && target.hasAction()) {
                if (source == null) {
                    throw new IllegalStateException("未选料时不能发布投料确认动作。");
                }
                confirm = true;
            }
        }
        if (!confirm) {
            clear();
        }
        ready = true;
        return buttons;
    }

    /** 事件域只记录已验证的储物格，避免实体回调误选已经换入的新物品。 */
    @Nullable Selection capture(Player player, int raw, int slot, ClickType click) {
        if (!ready || source != null || slot < 0 || slot >= 36
                || click != ClickType.LEFT && click != ClickType.RIGHT || !eligible(player)) {
            return null;
        }
        var item = player.getInventory().getItem(slot);
        if (item == null || item.isEmpty() || item.getAmount() < 1 || item.getAmount() > item.getMaxStackSize()) {
            return null;
        }
        return new Selection(raw, slot, click, item);
    }

    /** 复核事件到调度之间的原槽，只有业务接收的报价才进入待确认状态。 */
    void select(Player player, Selection selection) {
        if (ready && source == null && matches(player, selection)) {
            quote = menu.select().apply(player, selection);
            if (quote != null) {
                source = selection;
                ready = false;
            }
        }
    }

    /** 接收确认前消费当前选择。其他有效上栏动作同时放弃选择，空格和错误按键除外。 */
    boolean consume(Player player, int slot, ClickType click) {
        if (!ready || !player.getItemOnCursor().isEmpty()) {
            return false;
        }
        boolean target = menu.targets().contains(slot);
        if (target && (click != ClickType.LEFT || source == null)) {
            return false;
        }
        boolean allowed = !target || matches(player, source);
        clear();
        ready = false;
        return allowed;
    }

    private void clear() {
        quote = null;
        source = null;
    }

    private static boolean eligible(Player player) {
        var mode = player.getGameMode();
        return (mode == GameMode.SURVIVAL || mode == GameMode.ADVENTURE) && player.getItemOnCursor().isEmpty();
    }

    /** 不按材料或相邻位置猜测来源，改名、数量变化和组件变化均使旧报价失效。 */
    private static boolean matches(Player player, Selection selected) {
        if (!eligible(player)) {
            return false;
        }
        var actual = player.getInventory().getItem(selected.slot());
        return actual != null && !actual.isEmpty() && selected.count() == actual.getAmount()
                && actual.getAmount() <= actual.getMaxStackSize() && actual.isSimilar(selected.stack());
    }
}
