package org.zexnocs.teaneko.mc.core.menu.api;

import net.kyori.adventure.text.Component;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;

import java.util.Map;

/**
 * 可复用的只读库存布局契约。实现保存不可变声明，每次打开创建独立库存，
 * 不持有玩家或已打开的库存；需要原生输入行为的界面由专用菜单服务管理。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaInventoryMenu {
    /** @return 玩家可见标题 */
    Component title();

    /** @return 顶部库存的槽位总数 */
    int size();

    /** @return 不可变按钮映射，槽位必须处于顶部库存范围内 */
    Map<Integer, FoliaMenuButton> buttons();

    /**
     * 在玩家 Entity 域创建仅供当前会话使用的展示库存。
     *
     * @param holder 必须原样设置的会话所有者，禁止另建所有者或复用库存
     * @return 与声明大小一致、没有真实物品所有权的库存
     */
    Inventory createInventory(InventoryHolder holder);
}
