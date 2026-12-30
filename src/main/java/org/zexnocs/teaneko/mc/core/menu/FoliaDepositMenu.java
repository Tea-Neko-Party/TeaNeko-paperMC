package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * 在只读菜单中声明原槽选料和上栏确认。每次订阅独占一份选择，取消、换页和关窗不搬动物品。
 * 回调只在所属玩家实体域借用玩家。业务核定可收数量、现场权限和修订，提交仍由业务交易入口执行。
 *
 * @param targets 允许左键确认的上栏格，未选料时只能显示静态图标
 * @param select 从原槽快照生成不可变报价，返回空值表示不接收
 * @param render 按当前有效报价绘制；没有报价时传空值，撤下所有确认动作即放弃本次报价
 * @param <T> 业务报价类型，不保存玩家、库存或世界活对象
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
public record FoliaDepositMenu<T>(Set<Integer> targets, BiFunction<Player, Selection, @Nullable T> select,
        BiFunction<Player, @Nullable T, Map<Integer, FoliaMenuButton>> render) {
    public FoliaDepositMenu {
        targets = Set.copyOf(targets);
        if (targets.isEmpty() || targets.stream().anyMatch(slot -> slot < 0)) {
            throw new IllegalArgumentException("投料菜单必须指定有效的上栏确认格。");
        }
        Objects.requireNonNull(select, "投料选槽回调不能为空。");
        Objects.requireNonNull(render, "投料绘制回调不能为空。");
    }

    /**
     * 选择时的整叠样品与真实储物槽。只用于复核原料和只读预览，不能用作库存或持久化凭证。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.9.0
     * @version MC-1.14.0
     */
    public static final class Selection {
        private final int rawSlot;
        private final int slot;
        private final ClickType click;
        private final int count;
        private final byte[] image;

        Selection(int rawSlot, int slot, ClickType click, ItemStack stack) {
            this.rawSlot = rawSlot;
            this.slot = slot;
            this.click = click;
            count = stack.getAmount();
            image = stack.serializeAsBytes();
        }

        /** @return 窗口中的原始格号 */
        public int rawSlot() {
            return rawSlot;
        }

        /** @return 玩家储物槽号，范围为 0 到 35 */
        public int slot() {
            return slot;
        }

        /** @return 选择时的原始按键，不随确认格的点击变化 */
        public ClickType click() {
            return click;
        }

        /** @return 原储物槽的完整堆叠数 */
        public int count() {
            return count;
        }

        /** @return 左键请求整叠，右键请求一件 */
        public int amount() {
            return click == ClickType.RIGHT ? 1 : count;
        }

        /** @return 含全部物品组件的独立整叠副本 */
        public ItemStack stack() {
            return ItemStack.deserializeBytes(image.clone());
        }

        static boolean eligible(Player player) {
            var mode = player.getGameMode();
            return (mode == GameMode.SURVIVAL || mode == GameMode.ADVENTURE) && player.getItemOnCursor().isEmpty();
        }

        /**
         * 在原玩家实体域复核选择。改名、数量变化和组件变化均使旧选择失效。
         *
         * @param player 当前窗口的原玩家
         * @return 模式、光标和原储物槽整叠仍符合选择时的要求
         */
        public boolean matches(Player player) {
            if (!eligible(player)) {
                return false;
            }
            var actual = player.getInventory().getItem(slot);
            return actual != null && !actual.isEmpty() && count == actual.getAmount()
                    && actual.getAmount() <= actual.getMaxStackSize() && actual.isSimilar(stack());
        }
    }
}
