package org.zexnocs.teaneko.mc.core.menu.anvil;

import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;

import java.util.Objects;

/**
 * 声明使用虚拟物品承载文本输入的铁砧菜单；图标保存为独立快照，不消费玩家物品或经验。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaAnvilMenu {
    private final Component title;
    private final byte[] input;
    private final String initialText;
    private final byte[] confirmation;

    /**
     * @param title 窗口标题
     * @param inputItem 左侧输入图标，调用时须由当前执行域独占
     * @param initialText 初始文本，原生铁砧最多接受五十个字符
     * @param confirmItem 右侧确认图标，调用时须由当前执行域独占
     * @throws IllegalArgumentException 图标为空或初始文本超过原生长度时抛出
     */
    public FoliaAnvilMenu(Component title, ItemStack inputItem, String initialText, ItemStack confirmItem) {
        this.title = Objects.requireNonNull(title, "铁砧菜单标题不能为空。");
        Objects.requireNonNull(inputItem, "铁砧输入图标不能为空。");
        Objects.requireNonNull(confirmItem, "铁砧确认图标不能为空。");
        if (inputItem.isEmpty() || confirmItem.isEmpty()) {
            throw new IllegalArgumentException("铁砧菜单图标必须为非空物品。");
        }
        this.initialText = Objects.requireNonNull(initialText, "铁砧初始文本不能为空。");
        if (initialText.length() > 50) {
            throw new IllegalArgumentException("铁砧初始文本不能超过五十个字符。");
        }
        input = inputItem.serializeAsBytes().clone();
        confirmation = confirmItem.serializeAsBytes().clone();
    }

    /** @return 不可变窗口标题 */
    public Component title() {
        return title;
    }

    /** @return 初始输入文本 */
    public String initialText() {
        return initialText;
    }

    /** 在玩家实体域创建本次视图独占的输入图标。 */
    ItemStack createInput() {
        ItemStack item = ItemStack.deserializeBytes(input.clone());
        item.setAmount(1);
        item.editMeta(meta -> meta.displayName(Component.text(initialText)));
        return item;
    }

    /** 在玩家实体域创建本次视图独占的确认图标。 */
    ItemStack createConfirmation() {
        ItemStack item = ItemStack.deserializeBytes(confirmation.clone());
        item.setAmount(1);
        return item;
    }
}
