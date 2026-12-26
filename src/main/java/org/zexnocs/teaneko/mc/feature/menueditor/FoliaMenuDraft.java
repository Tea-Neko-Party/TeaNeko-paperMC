package org.zexnocs.teaneko.mc.feature.menueditor;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplate;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateItem;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateText;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 管理单个管理员的槽位选择、外观修改和保存基准。只在所属玩家的 Entity 回调中操作，
 * 窗口关闭后仍可保留，不持有玩家、事件或库存。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
final class FoliaMenuDraft {
    private FoliaMenuTemplate current;
    private @Nullable FoliaMenuTemplate expected;
    private int selected;
    private @Nullable CompletableFuture<Void> saving;

    FoliaMenuDraft(FoliaMenuTemplate current, @Nullable FoliaMenuTemplate expected) {
        this.current = current;
        this.expected = expected;
    }

    FoliaMenuTemplate current() {
        return current;
    }

    int selected() {
        return selected;
    }

    /**
     * 保存期间冻结当前快照。下次修改前根据文件结果更新基准，即使保存后的玩家反馈调度失败也不丢失版本。
     *
     * @throws IllegalStateException 文件保存尚未结束
     */
    void requireEditable() {
        if (saving == null) {
            return;
        }
        if (!saving.isDone()) {
            throw new FoliaMenuEditException("editor.teaneko.saving");
        }
        if (!saving.isCompletedExceptionally()) {
            expected = current;
        }
        saving = null;
    }

    /**
     * @param templates 异步模板存储服务
     * @return 当前草稿的保存结果，失败时保留原基准
     */
    CompletionStage<Void> save(FoliaMenuTemplateService templates) {
        requireEditable();
        saving = templates.save(current, expected).toCompletableFuture();
        return saving;
    }

    /** 修改标题前先验证展示文本，失败时不改动草稿。 */
    void setTitle(String title) {
        requireEditable();
        if (title.isBlank()) {
            throw new FoliaMenuEditException("editor.teaneko.blank_title");
        }
        FoliaMenuTemplateText.render(title);
        current = new FoliaMenuTemplate(current.id(), title, current.rows(), current.slots());
    }

    /** 只覆盖名称，保留物品原始数据和描述。 */
    void setName(@Nullable String name) {
        var item = selectedItem();
        replaceSelected(new FoliaMenuTemplateItem(item.data(), name, item.lore()));
    }

    /** 只覆盖描述，保留物品原始数据和名称。 */
    void setLore(List<String> lore) {
        var item = selectedItem();
        replaceSelected(new FoliaMenuTemplateItem(item.data(), item.name(), lore));
    }

    private FoliaMenuTemplateItem selectedItem() {
        var item = current.slots().get(selected);
        if (item == null) {
            throw new FoliaMenuEditException("editor.teaneko.empty_slot");
        }
        return item;
    }

    /** 仅接收编辑器已校验的顶部槽位。 */
    void select(int slot) {
        requireEditable();
        selected = slot;
    }

    /** 在实体域确认图标能够还原后替换选中槽位，空值表示清除。 */
    void replaceSelected(@Nullable FoliaMenuTemplateItem item) {
        requireEditable();
        var slots = new HashMap<>(current.slots());
        if (item == null) {
            slots.remove(selected);
        } else {
            item.createItem();
            slots.put(selected, item);
        }
        current = new FoliaMenuTemplate(current.id(), current.title(), current.rows(), slots);
    }
}
