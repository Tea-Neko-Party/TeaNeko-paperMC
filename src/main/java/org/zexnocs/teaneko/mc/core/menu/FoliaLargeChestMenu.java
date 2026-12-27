package org.zexnocs.teaneko.mc.core.menu;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * 在已有分页箱子上按连接协商滚动视图。沿用同一份条目、按钮和权限，不增加真实容器槽。
 * 每次从分类进入时创建一个实例，详情返回时复用该实例，便可恢复同一连接最后确认的查询和位置。
 *
 * @param <T> 已按可见性筛选的公开条目
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public final class FoliaLargeChestMenu<T> {
    private final FoliaPagedMenu<T> pages;
    private final @Nullable Function<T, String> searchText;
    private volatile @Nullable Bookmark last;

    /** @param pages 普通分页和增强滚动共用的声明，默认禁用搜索 */
    public FoliaLargeChestMenu(FoliaPagedMenu<T> pages) {
        this(pages, null);
    }

    /**
     * @param pages 普通分页和增强滚动共用的声明
     * @param searchText 显式允许检索的公开字段。空值禁搜，取数不得阻塞或访问未授权数据
     */
    public FoliaLargeChestMenu(FoliaPagedMenu<T> pages, @Nullable Function<T, String> searchText) {
        this.pages = Objects.requireNonNull(pages, "巨型箱子必须提供普通分页。");
        this.searchText = searchText;
    }

    /**
     * @param click 当前原版或增强窗口的操作
     * @param number 普通分页从一开始的页码
     * @return 基础窗口完成绘制的阶段，增强失败时仍可使用普通分页
     */
    public CompletionStage<Void> show(FoliaMenuClick click, int number) {
        return show(click.player(), click.sessionId(), number);
    }

    /**
     * @param session 已打开或按来源替换后的窗口
     * @param number 普通分页从一开始的页码
     * @return 基础窗口完成绘制的阶段
     */
    public CompletionStage<Void> show(FoliaMenuSession session, int number) {
        return show(session.player(), session.id(), number);
    }

    private CompletionStage<Void> show(FoliaOnlinePlayerRef player, UUID session, int number) {
        if (number < 1 || number > pages.pageCount()) {
            throw new IllegalArgumentException("巨型箱子普通页码超出范围：" + number);
        }
        var saved = last;
        boolean resume = saved != null && player.connectionId() != null && player.equals(saved.player());
        int size = pages.pageSize();
        var grid = new LargeMenuGrid(pages.label(), pages.entries().size(), size, pages.back(),
                index -> pages.renderer().apply(pages.entries().get(index), index / size + 1),
                searchText == null ? null : index -> searchText.apply(pages.entries().get(index)),
                () -> pages.page(number), resume ? saved.query() : "", resume ? saved.offset() : (number - 1) * size,
                (query, offset) -> last = new Bookmark(player, query, offset));
        return pages.menus().showLarge(player, session, grid);
    }

    /**
     * 只保留该导航链最近一次完成显示的位置，不保存窗口、按钮或玩家活对象。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Bookmark(FoliaOnlinePlayerRef player, String query, int offset) {
    }
}
