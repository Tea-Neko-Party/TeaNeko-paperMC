package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 在无客户端的测试里执行真实按钮动作，逐次限定会话工作范围，不开放生产按钮内部方法。
 *
 * @param player 由测试执行域持有的玩家
 * @param reference 当前连接身份
 * @param session 观察窗口会话
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
public record FoliaMenuActionFixture(Player player, FoliaOnlinePlayerRef reference, UUID session) {
    /** @return 使用真实内置分页文案的模拟服务，业务测试自行绑定开窗和刷新行为 */
    public static FoliaMenuService menus() {
        var menus = mock(FoliaMenuService.class);
        when(menus.messages()).thenReturn(FoliaMessages.bundled("menu"));
        return menus;
    }

    /** @return 可供检查标题、提示、材料和模型的图标副本 */
    public ItemStack icon(Map<Integer, FoliaMenuButton> buttons, int slot) {
        return buttons.get(slot).createIcon();
    }

    /**
     * @param buttons 当前布局
     * @param slot 点击的格子
     * @param type 点击方式
     * @throws Exception 动作失败或未在限时内结束
     */
    public void click(Map<Integer, FoliaMenuButton> buttons, int slot, ClickType type) throws Exception {
        try (var work = new StageScope()) {
            var click = new FoliaMenuClick(reference, session, slot, type);
            buttons.get(slot).execute(click, player, work).toCompletableFuture().get(1, TimeUnit.SECONDS);
        }
    }

    /** @return 复用生产选料、原槽复核及报价消费的同窗测试驱动 */
    public Deposit deposit(FoliaDepositMenu<?> menu) {
        return new Deposit(this, new DepositPage<>(menu));
    }

    /**
     * 驱动加工机等上层业务。原版事件映射、权限和调度在菜单服务测试中独立验证。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    public static final class Deposit {
        private final FoliaMenuActionFixture fixture;
        private final DepositPage<?> page;
        private Map<Integer, FoliaMenuButton> buttons = Map.of();

        private Deposit(FoliaMenuActionFixture fixture, DepositPage<?> page) {
            this.fixture = fixture;
            this.page = page;
        }

        /** @return 当前选择对应的真实业务按钮 */
        public Map<Integer, FoliaMenuButton> draw() {
            buttons = page.draw(fixture.player(), 54);
            return buttons;
        }

        /** 从原储物槽选取，选择本身不触发交付。 */
        public void select(int slot, ClickType click) {
            int raw = 54 + (slot < 9 ? slot + 27 : slot - 9);
            var selection = page.capture(fixture.player(), raw, slot, click);
            if (selection != null) {
                page.select(fixture.player(), selection);
                draw();
            }
        }

        /** 对当前已发布的格子执行一次动作，并刷新仍打开的业务页。 */
        public void click(int slot, ClickType click) throws Exception {
            var button = buttons.get(slot);
            if (button != null && button.hasAction()) {
                if (page.consume(fixture.player(), slot, click)) {
                    fixture.click(buttons, slot, click);
                }
                draw();
            }
        }
    }
}
