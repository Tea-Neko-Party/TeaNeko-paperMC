package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.zexnocs.teaneko.mc.core.menu.api.IFoliaInventoryMenu;

import java.util.Map;
import java.util.Objects;

/**
 * 提供漏斗、发射器和投掷器的只读按钮布局，复用箱式菜单的会话与动作管理。
 * 原生加工、输入和交易界面需要相应适配，不能作为普通储物格直接开放。
 *
 * @param title 标题
 * @param type 无加工行为的容器界面类型
 * @param buttons 槽位按钮
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaContainerMenu(Component title, InventoryType type,
                                 Map<Integer, FoliaMenuButton> buttons) implements IFoliaInventoryMenu {
    /** @throws IllegalArgumentException 类型或槽位不属于支持的展示布局时抛出 */
    public FoliaContainerMenu {
        Objects.requireNonNull(title, "菜单标题不能为空。");
        if (type != InventoryType.HOPPER && type != InventoryType.DISPENSER && type != InventoryType.DROPPER) {
            throw new IllegalArgumentException("容器菜单只支持漏斗、发射器和投掷器布局。");
        }
        buttons = Map.copyOf(buttons);
        for (int slot : buttons.keySet()) {
            if (slot < 0 || slot >= type.getDefaultSize()) {
                throw new IllegalArgumentException("菜单按钮槽位超出范围：" + slot);
            }
        }
    }

    @Override
    public int size() {
        return type.getDefaultSize();
    }

    @Override
    public Inventory createInventory(InventoryHolder holder) {
        return Bukkit.createInventory(holder, type, title);
    }
}
