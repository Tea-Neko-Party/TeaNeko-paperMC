package org.zexnocs.teaneko.mc.core.item.api;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;

/**
 * 声明一个可由扩展创建的物品。实现注册为独立 Spring Bean 或由内容模块提供，平台负责唯一标识和版本盖章。
 * 定义应保持稳定，工厂可以在不同区域同时调用，且只创建本次调用拥有的物品。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
public interface IFoliaItemDefinition {
    /** @return 扩展拥有的稳定物品标识 */
    NamespacedKey key();

    /** @return 物品数据格式版本，更新格式时由扩展显式升级，必须为正数 */
    default int version() {
        return 1;
    }

    /**
     * 构造外观和数据组件。平台在副本上填写身份与最终数量，并应用实现类声明的 {@link FoliaItemModel}。
     * 未声明模型时保留工厂设置的外观。
     * 初始化时也会调用此方法校验材料，调用期间应避免访问世界和玩家。
     *
     * @return 本次构造的物品
     */
    ItemStack createStack();
}
