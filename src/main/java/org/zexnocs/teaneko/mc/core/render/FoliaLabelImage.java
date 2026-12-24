package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaScaledDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 私有标牌的连接投影。只在已验权的玩家实体域创建图标与数字，不参与网格或客户端模型目录。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record FoliaLabelImage(UUID instance, FoliaViewRotation rotation, FoliaPrivateLabel label) {
    /**
     * 当前连接独占的图标和数字编号，必须成对撤销。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Sent(int icon, int number, UUID instance, FoliaViewRotation rotation, FoliaPrivateLabel label) {
        int[] ids() {
            return new int[]{icon, number};
        }
    }

    /** 只有同一放置实例的相同布局可以复用原有编号。 */
    boolean compatible(Sent previous) {
        return instance.equals(previous.instance) && rotation == previous.rotation
                && label.layout().equals(previous.label.layout());
    }

    /** 首次创建第二个部件失败时撤销第一个。后续只更新实际变化的部件。 */
    Sent send(Player player, IFoliaScaledDisplayConnection link, FoliaBlockPosition position,
              @Nullable Sent previous) {
        if (previous != null) {
            if (previous.label() == label) {
                return previous;
            }
            var old = previous.label();
            if (old.material() != label.material() || !Objects.equals(old.model(), label.model())) {
                link.update(player, previous.icon(), icon(), null, 0);
            }
            if (old.amount() != label.amount()) {
                link.update(player, previous.number(), number(), pose(numberX()), 0);
            }
            return new Sent(previous.icon(), previous.number(), instance, rotation, label);
        }
        var key = new FoliaDisplayKey(position, FoliaGridSize.ONE, false);
        // 将任意模型压成薄片，避免立体物的背面穿过牌面或正面突出到邻格。
        var layout = label.layout();
        float width = layout.iconWidth() / 16;
        int icon = link.spawnScaled(player, key.x(), key.y(), key.z(), key.bounds(), key.range(), icon(),
                pose(layout.iconX()), new Vector3f(width, width, 0.01f));
        try {
            int number = link.spawnScaled(player, key.x(), key.y(), key.z(), key.bounds(), key.range(), number(),
                    pose(numberX()), new Vector3f(layout.numberWidth() / 16));
            return new Sent(icon, number, instance, rotation, label);
        } catch (RuntimeException failure) {
            try {
                link.remove(player, new int[]{icon});
            } catch (RuntimeException cleanup) {
                if (cleanup != failure) {
                    failure.addSuppressed(cleanup);
                }
                link.close();
            }
            throw failure;
        }
    }

    /** 客户端会再绕 Y 轴旋转半圈。先反转模型空间的两个水平偏移，再跟随机身转向。 */
    private Matrix4f pose(float x) {
        return new Matrix4f().rotateY((float) Math.atan2(rotation.sin(), rotation.cos()))
                .translate((8 - x) / 16, label.layout().y() / 16 - (float) FoliaDisplayKey.HEIGHT,
                        (8 - label.layout().z()) / 16);
    }

    /** 数位从右向左占用。每省略一位，模型中心左移半个字距。 */
    private float numberX() {
        int unused = 4 - Integer.toString(label.amount()).length();
        return label.layout().numberX() - unused * label.layout().numberWidth() / 8;
    }

    /** 重新构造一件同材质物品，仅复制模型键。 */
    private ItemStack icon() {
        var stack = ItemStack.of(label.material());
        if (label.model() != null && !stack.editMeta(meta -> meta.setItemModel(label.model()))) {
            throw new IllegalStateException("无法设置私有标牌图标。");
        }
        return stack;
    }

    /** 高位空白使用负值。个位和中间零必须正常显示。 */
    private ItemStack number() {
        int value = label.amount();
        var stack = ItemStack.of(Material.PAPER);
        if (!stack.editMeta(meta -> {
            meta.setItemModel(FoliaPrivateLabel.NUMBER_MODEL);
            var data = meta.getCustomModelDataComponent();
            data.setFloats(List.of((float) (value % 10), value < 10 ? -1f : value / 10 % 10,
                    value < 100 ? -1f : value / 100 % 10, value < 1000 ? -1f : value / 1000));
            meta.setCustomModelDataComponent(data);
        })) {
            throw new IllegalStateException("无法设置私有标牌数量。");
        }
        return stack;
    }
}
