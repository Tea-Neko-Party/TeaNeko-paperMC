package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;

/**
 * 箱子菜单的不可变分页布局。末行用于前后翻页、页码和可选的返回按钮。
 * 每个动作从当前点击取得玩家和会话，不保存共享页码。渲染器只为当前页创建图标。
 *
 * @param <T> 不持有玩家、库存或其他活对象的条目
 * @param menus 窗口所属菜单服务
 * @param rows 箱子行数，含底部导航行
 * @param label 页码旁显示的当前目录名称
 * @param entries 有序条目快照
 * @param renderer 根据条目和从一开始的页码构造按钮
 * @param back 可选的上级菜单按钮
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
public record FoliaPagedMenu<T>(FoliaMenuService menus, int rows, Component label, List<T> entries,
                                BiFunction<T, Integer, FoliaMenuButton> renderer, @Nullable FoliaMenuButton back) {
    /** @throws IllegalArgumentException 箱子没有同时容纳内容和导航的空间，或行数超过六行 */
    public FoliaPagedMenu {
        if (rows < 2 || rows > FoliaMenu.DEFAULT_ROWS) {
            throw new IllegalArgumentException("分页菜单必须为二至六行，最后一行为导航栏。");
        }
        Objects.requireNonNull(menus, "分页菜单服务不能为空。");
        Objects.requireNonNull(label, "分页菜单名称不能为空。");
        entries = List.copyOf(entries);
        Objects.requireNonNull(renderer, "分页菜单的条目渲染器不能为空。");
    }

    /** @return 除去底部导航行后的每页容量 */
    public int pageSize() {
        return FoliaMenu.sizeForRows(rows - 1);
    }

    /** @return 总页数，空目录保留一页用于展示提示和返回按钮 */
    public int pageCount() {
        return Math.max(1, Math.ceilDiv(entries.size(), pageSize()));
    }

    /**
     * 在玩家实体域构建一页。首屏可直接传给相同行数的 {@link FoliaMenu}。
     *
     * @param number 从一开始的页码
     * @return 包含导航栏的完整按钮快照，未使用的槽位保持空白
     * @throws IllegalArgumentException 请求的页面不存在
     */
    public Map<Integer, FoliaMenuButton> page(int number) {
        return page(number, this::show);
    }

    /**
     * 让动态目录的翻页动作按新页码重新订阅，避免复用上次读取的旧条目。
     *
     * @param number 目标页码
     * @param navigate 处理当前点击和新页码的动作
     * @return 本页完整布局
     * @throws IllegalArgumentException 请求的页面不存在
     */
    public Map<Integer, FoliaMenuButton> page(int number,
            BiFunction<FoliaMenuClick, Integer, CompletionStage<Void>> navigate) {
        int count = pageCount();
        if (number < 1 || number > count) {
            throw new IllegalArgumentException("菜单页码超出范围：" + number);
        }
        int capacity = pageSize();
        int start = (number - 1) * capacity;
        int visible = Math.min(capacity, entries.size() - start);
        var messages = menus.messages();
        Map<Integer, FoliaMenuButton> buttons = new HashMap<>();
        for (int slot = 0; slot < visible; slot++) {
            buttons.put(slot, renderer.apply(entries.get(start + slot), number));
        }
        if (entries.isEmpty()) {
            buttons.put((rows - 2) / 2 * 9 + 4, FoliaMenuButton.named(Material.BARRIER,
                    Component.text(messages.text("menu.teaneko.page.empty"), NamedTextColor.GRAY)));
        }
        if (number > 1) {
            buttons.put(capacity, FoliaMenuButton.named(Material.ARROW,
                            Component.text(messages.text("menu.teaneko.page.previous"), NamedTextColor.GREEN))
                    .withAction(click -> navigate.apply(click, number - 1)));
        }
        if (back != null) {
            buttons.put(capacity + 2, back);
        }
        var suffix = messages.format("menu.teaneko.page.suffix", Map.of("page", number, "pages", count));
        buttons.put(capacity + 4, FoliaMenuButton.named(Material.BOOK,
                label.append(Component.text(suffix, NamedTextColor.GRAY))));
        if (number < count) {
            buttons.put(capacity + 8, FoliaMenuButton.named(Material.ARROW,
                            Component.text(messages.text("menu.teaneko.page.next"), NamedTextColor.GREEN))
                    .withAction(click -> navigate.apply(click, number + 1)));
        }
        return Map.copyOf(buttons);
    }

    /**
     * 在按钮的实体域回调中翻页，也可用于同一窗口进入下级目录或返回上级。
     *
     * @param click 目标窗口中的当前点击
     * @param number 从一开始的目标页码
     * @return 原会话的更新阶段，窗口过期时取消
     * @throws IllegalArgumentException 请求的页面不存在
     */
    public CompletionStage<Void> show(FoliaMenuClick click, int number) {
        return menus.update(click.player(), click.sessionId(), page(number));
    }
}
