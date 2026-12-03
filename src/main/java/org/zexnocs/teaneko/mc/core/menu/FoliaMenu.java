package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.zexnocs.teaneko.mc.core.menu.api.IFoliaInventoryMenu;

import java.util.Map;
import java.util.Objects;

/**
 * 声明只读动作菜单。布局在构造时形成不可变快照，可供多个玩家分别打开。
 *
 * @param title 玩家可见的标题
 * @param rows 箱式菜单行数，范围为一至六
 * @param buttons 槽位与按钮，未声明的槽位为空
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaMenu(Component title, int rows, Map<Integer, FoliaMenuButton> buttons)
        implements IFoliaInventoryMenu {
    /** @throws IllegalArgumentException 行数或按钮槽位超出菜单范围时抛出 */
    public FoliaMenu {
        Objects.requireNonNull(title, "菜单标题不能为空。");
        if (rows < 1 || rows > 6) {
            throw new IllegalArgumentException("菜单行数必须在一至六之间。");
        }
        buttons = Map.copyOf(buttons);
        for (int slot : buttons.keySet()) {
            if (slot < 0 || slot >= rows * 9) {
                throw new IllegalArgumentException("菜单按钮槽位超出范围：" + slot);
            }
        }
    }

    /**
     * 创建默认六行九列的箱子菜单。
     * @param title 标题
     * @param buttons 槽位按钮
     */
    public FoliaMenu(Component title, Map<Integer, FoliaMenuButton> buttons) {
        this(title, 6, buttons);
    }

    @Override
    public int size() {
        return rows * 9;
    }

    @Override
    public Inventory createInventory(InventoryHolder holder) {
        return Bukkit.createInventory(holder, size(), title);
    }
}
