package org.zexnocs.teaneko.mc.core.menu.book;

import net.kyori.adventure.text.Component;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * 声明书本正文和一次性确认按钮。客户端关闭书本没有可观察事件，确认权按明确有效期失效。
 *
 * @param title 书本标题
 * @param author 书本作者
 * @param pages 一至九十九页正文，服务另加独立确认页；正文排版遵循原生书本限制
 * @param confirmLabel 确认按钮文字
 * @param lifetime 确认有效期，从请求提交时起计时
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaBookMenu(Component title, Component author, List<Component> pages,
                            Component confirmLabel, Duration lifetime) {
    /** @throws IllegalArgumentException 正文为空、页数过多或有效期不是正数时抛出 */
    public FoliaBookMenu {
        Objects.requireNonNull(title, "书本标题不能为空。");
        Objects.requireNonNull(author, "书本作者不能为空。");
        pages = List.copyOf(pages);
        if (pages.isEmpty() || pages.size() > 99) {
            throw new IllegalArgumentException("书本正文必须包含一至九十九页，并为确认按钮保留一页。");
        }
        Objects.requireNonNull(confirmLabel, "书本确认按钮不能为空。");
        Objects.requireNonNull(lifetime, "书本确认有效期不能为空。");
        if (lifetime.isNegative() || lifetime.isZero()) {
            throw new IllegalArgumentException("书本确认有效期必须为正数。");
        }
        try {
            lifetime.toNanos();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("书本确认有效期超过可调度范围。", exception);
        }
    }

    /**
     * 使用两分钟确认有效期。
     *
     * @param title 书本标题
     * @param author 书本作者
     * @param pages 正文页面
     * @param confirmLabel 确认按钮文字
     */
    public FoliaBookMenu(Component title, Component author, List<Component> pages, Component confirmLabel) {
        this(title, author, pages, confirmLabel, Duration.ofMinutes(2));
    }
}
