package org.zexnocs.teaneko.client;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * 复用相应游戏版本的组件绑定流程，构造带服务端身份字段的客户端物品。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public final class PreviewItems {
    static {
        ItemMaterialSample.bindItems();
    }

    private PreviewItems() {
    }

    /**
     * @param item 原版载体
     * @param key 插件身份，空串表示缺少身份
     * @param version 物品数据版本
     * @return 带原始插件数据的测试物品
     */
    public static ItemStack tagged(Item item, String key, int version) {
        var stack = new ItemStack(item);
        var fields = new CompoundTag();
        if (!key.isEmpty()) {
            fields.putString("teanekomc:item/type", key);
        }
        fields.putInt("teanekomc:item/version", version);
        var root = new CompoundTag();
        root.put("PublicBukkitValues", fields);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        return stack;
    }
}
