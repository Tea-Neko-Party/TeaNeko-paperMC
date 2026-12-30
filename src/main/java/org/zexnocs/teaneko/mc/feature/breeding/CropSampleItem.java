package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

import java.util.List;
import java.util.UUID;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 封样只保存服务端核验号。直接复用田间图标，不将空模板加入管理员模型领取目录或配方图鉴。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.14.0
 */
@Component
record CropSampleItem(CropLabels labels) implements IFoliaItemDefinition {
    private static final NamespacedKey KEY = new NamespacedKey("teaneko", "crop_sample");
    private static final NamespacedKey MODEL = new NamespacedKey("teaneko", "crops/journal/family");
    static final NamespacedKey SAMPLE = new NamespacedKey("teaneko", "crop/sample");

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return KEY;
    }

    /** @return 无核验号、不能拆封的单件模板，载体不参与普通纸张合成 */
    @Override
    public ItemStack createStack() {
        var item = ItemStack.of(Material.CLOCK);
        if (!item.editMeta(meta -> {
            meta.setMaxStackSize(1);
            meta.setItemModel(MODEL);
            meta.itemName(text(labels.field("sample.item"), labels.name));
            meta.lore(List.of(text(labels.field("sample.itemHint"), labels.body).decoration(ITALIC, false),
                    text(labels.field("initial.hint"), labels.body).decoration(ITALIC, false)));
        })) {
            throw new IllegalStateException("无法写入种子封样说明。");
        }
        return item;
    }

    /**
     * @param items 已登记封样的物品服务
     * @param id 本次实收对应的独立样本号
     * @return 只含平台身份、核验号和公开说明的单件封样
     * @throws IllegalStateException 无法写入核验号
     */
    static ItemStack create(IFoliaItemRegistry items, UUID id) {
        return certificate(items, KEY, SAMPLE, id);
    }

    /** 两种独立凭证只共享单件组件校验，物品身份、凭证键和业务号分别绑定。 */
    static ItemStack certificate(IFoliaItemRegistry items, NamespacedKey key, NamespacedKey tag, UUID id) {
        var item = items.create(key, 1);
        if (!item.editPersistentDataContainer(data -> data.set(tag, PersistentDataType.STRING, id.toString()))) {
            throw new IllegalStateException("无法写入种粒凭证核验号。");
        }
        return item;
    }

    /**
     * 物品名称和说明可随语言表更新，铁砧可设置自定义名。只在比对用的模板上适配这三项，
     * 其余组件均须与注册原型一致。未核销状态仍由服务端记录判定。
     *
     * @param items 当前物品服务
     * @param stack 原槽中借用的物品
     * @return 单件完整封样的核验号，空槽、损坏、混入普通种数据或伪造组件时为空
     */
    static @Nullable UUID id(IFoliaItemRegistry items, @Nullable ItemStack stack) {
        return certificateId(items, stack, KEY, SAMPLE);
    }

    /** 只允许名称与说明独立于凭证更新，混入另一种身份或伪造额外组件均拒绝。 */
    static @Nullable UUID certificateId(IFoliaItemRegistry items, @Nullable ItemStack stack,
                                        NamespacedKey key, NamespacedKey tag) {
        if (stack == null || stack.getAmount() != 1) {
            return null;
        }
        UUID id;
        try {
            if (!key.equals(items.keyOf(stack).orElse(null))) {
                return null;
            }
            var encoded = stack.getPersistentDataContainer().get(tag, PersistentDataType.STRING);
            if (encoded == null) {
                return null;
            }
            id = UUID.fromString(encoded);
            if (!id.toString().equals(encoded)) {
                return null;
            }
        } catch (IllegalArgumentException damaged) {
            return null;
        }
        var template = certificate(items, key, tag, id);
        var shown = stack.getItemMeta();
        if (!template.editMeta(meta -> {
            meta.itemName(shown.itemName());
            meta.lore(shown.lore());
            meta.displayName(shown.displayName());
        })) {
            throw new IllegalStateException("无法核对种子封样的显示组件。");
        }
        return stack.isSimilar(template) ? id : null;
    }

    /** 一次确认只认打开时的原槽整件，期间即使只改了名称也须重新打开。 */
    static boolean stillHeld(PlayerInventory inventory, int slot, ItemStack original) {
        if (slot < 0 || slot >= 9 || inventory.getHeldItemSlot() != slot) {
            return false;
        }
        var current = inventory.getItem(slot);
        return current != null && current.getAmount() == 1 && current.isSimilar(original);
    }
}
