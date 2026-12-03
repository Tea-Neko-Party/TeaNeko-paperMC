package org.zexnocs.teaneko.mc.core.menu.template;

import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * 保存图标的序列化副本与可读文字覆盖。模板不保存按钮行为，也不持有库存中的真实物品。
 *
 * @param data 完整物品数据的 Base64 编码
 * @param name 名称覆盖，空值表示保留物品名称
 * @param lore 描述覆盖，空值表示保留原描述，空列表表示清除描述
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaMenuTemplateItem(String data, @Nullable String name, @Nullable List<String> lore) {
    /** @throws IllegalArgumentException 数据为空或不是 Base64 编码时抛出 */
    public FoliaMenuTemplateItem {
        Objects.requireNonNull(data, "模板物品数据不能为空。");
        try {
            if (Base64.getDecoder().decode(data).length == 0) {
                throw new IllegalArgumentException("模板物品数据不能为空。");
            }
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("模板物品必须包含非空的 Base64 数据。", exception);
        }
        if (lore != null) {
            lore = List.copyOf(lore);
        }
    }

    /**
     * 在拥有物品的执行域捕获独立图标，保留数量与全部物品组件。
     *
     * @param item 玩家域借用或调用方独占的非空物品
     * @return 可进入文件异步链的不可变快照
     */
    public static FoliaMenuTemplateItem capture(ItemStack item) {
        Objects.requireNonNull(item, "模板图标不能为空。");
        if (item.isEmpty()) {
            throw new IllegalArgumentException("模板图标必须是非空物品。");
        }
        return new FoliaMenuTemplateItem(Base64.getEncoder().encodeToString(item.serializeAsBytes()), null, null);
    }

    /**
     * 在渲染所属玩家域恢复独立图标，再应用模板文字。物品数据损坏时明确报告。
     *
     * @return 本次渲染独占的物品
     */
    public ItemStack createItem() {
        ItemStack item = ItemStack.deserializeBytes(Base64.getDecoder().decode(data));
        if (item.isEmpty()) {
            throw new IllegalArgumentException("模板物品数据不能恢复为空物品。");
        }
        if (name != null || lore != null) {
            item.editMeta(meta -> {
                if (name != null) {
                    meta.displayName(FoliaMenuTemplateText.render(name));
                }
                if (lore != null) {
                    meta.lore(lore.stream().map(FoliaMenuTemplateText::render).toList());
                }
            });
        }
        return item;
    }
}
