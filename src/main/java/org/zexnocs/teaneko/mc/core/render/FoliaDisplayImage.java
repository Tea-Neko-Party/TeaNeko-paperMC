package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.joml.Matrix4f;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;

import java.util.Arrays;
import java.util.List;

/**
 * 原版显示的不可变参数。真实和虚拟展示共用物品、朝向、根部支点与插值。
 * 这里不包含可交互物品的身份、名称或持久数据。
 *
 * @param model 物品模型
 * @param material 客户端物品载体
 * @param lift 相对方块底面的抬升量
 * @param rotation 模型的水平旋转
 * @param angle 围绕模型底部摆动的弧度
 * @param ticks 插值帧数，零表示立即生效
 * @param slots 组合模型的槽位参数
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
record FoliaDisplayImage(NamespacedKey model, Material material, float lift, FoliaViewRotation rotation,
                         float angle, int ticks, List<String> slots) {
    FoliaDisplayImage {
        slots = List.copyOf(slots);
    }

    /** 无附属件时保留普通网格的两层长度。每次重建完整物品，缩短时旧槽位一并清除。 */
    static FoliaDisplayImage grid(FoliaGridSize size, String[] slots) {
        int length = size.slot(0, 0, 2);
        for (int i = length; i < slots.length; i++) {
            if (!slots[i].equals(FoliaGridModel.EMPTY)) {
                length = slots.length;
                break;
            }
        }
        return new FoliaDisplayImage(size.item(), Material.PAPER, 0, FoliaViewRotation.NONE, 0, 0,
                Arrays.asList(slots).subList(0, length));
    }

    /** 物品内容与展示变换可独立更新。 */
    boolean sameItem(FoliaDisplayImage other) {
        return model.equals(other.model) && material == other.material && slots.equals(other.slots);
    }

    boolean samePose(FoliaDisplayImage other) {
        return rotation == other.rotation && lift == other.lift && angle == other.angle && ticks == other.ticks;
    }

    /** 仅在实际输出时创建物品，不能跨区域共享可变物品对象。 */
    ItemStack stack() {
        if (material.isAir()) {
            throw new IllegalArgumentException("展示载体不能是空气：" + model);
        }
        var stack = ItemStack.of(material);
        if (!stack.editMeta(meta -> {
            meta.setItemModel(model);
            if (!slots.isEmpty()) {
                var data = meta.getCustomModelDataComponent();
                data.setStrings(slots);
                meta.setCustomModelDataComponent(data);
            }
        })) {
            throw new IllegalStateException("无法设置展示物品模型：" + model);
        }
        return stack;
    }

    /** 以底部为支点旋转，再抵消展示取光点的偏移。物品仍精确落在原网格上。 */
    Matrix4f matrix(FoliaDisplayKey key) {
        var matrix = new Matrix4f().translate(-key.offsetX(), (float) (lift - FoliaDisplayKey.HEIGHT), -key.offsetZ());
        if (rotation != FoliaViewRotation.NONE) {
            matrix.rotateY((float) Math.atan2(rotation.sin(), rotation.cos()));
        }
        if (angle != 0) {
            matrix.rotateZ(angle);
        }
        return matrix.translate(0, 0.5f, 0);
    }
}
