package org.zexnocs.folia.storage;

import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Inventory;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 按 #31 的 ItemStackWithSlot 和独立装备表核对原生槽位。仅忽略复合标签键序，保留数字类型、列表顺序和所有组件。
 * 单品交付沿用首版共用品样，整批交付逐槽记录完整品样并核对换物前后的身份。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class FoliaSlotImage {
    private FoliaSlotImage() {
    }

    /** CraftItemStack.serializeAsBytes 使用同一物品编码，额外携带 DataVersion。 */
    static byte[] sample(String encoded) throws IOException {
        try {
            var input = new ByteArrayInputStream(Base64.getDecoder().decode(encoded));
            var item = NbtIo.readCompressed(input, NbtAccounter.create(32L << 20));
            if (!IntTag.valueOf(5023).equals(item.get("DataVersion")) || item.contains("Slot")
                    || !IntTag.valueOf(1).equals(item.get("count"))) {
                throw new IOException("单件样品不符合 Folia 26.3 Build 31 的物品格式。");
            }
            item.remove("DataVersion");
            item.remove("count");
            return item(item);
        } catch (IllegalArgumentException failure) {
            throw new IOException("物品样品的原版压缩编码无效。", failure);
        }
    }

    /** @return 含全部受影响槽序号、件数及品样的规范化原文 */
    static String expected(List<FoliaStorageRequest.Slot> slots, byte @Nullable [] common,
                           boolean applied) throws IOException {
        var amounts = new TreeMap<Integer, Integer>();
        var samples = new TreeMap<Integer, byte[]>();
        for (var slot : slots) {
            int count = applied ? slot.after() : slot.before();
            amounts.put(slot.index(), count);
            if (count > 0) {
                samples.put(slot.index(), common != null ? common
                        : sample(applied ? slot.afterSample() : slot.beforeSample()));
            }
        }
        return image(amounts, samples, common == null);
    }

    /** 两版均按槽号升序列出件数，含空槽。第二版再依次写入每个非空槽的长度及品样。 */
    private static String image(Map<Integer, Integer> amounts, TreeMap<Integer, byte[]> samples,
                                boolean exchange) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) {
            data.writeByte(exchange ? 2 : 1);
            data.writeByte(amounts.size());
            for (var entry : amounts.entrySet()) {
                data.writeByte(entry.getKey());
                data.writeInt(entry.getValue());
            }
            if (exchange) {
                for (var sample : samples.values()) {
                    data.writeInt(sample.length);
                    data.write(sample);
                }
            } else if (!samples.isEmpty()) {
                data.write(samples.firstEntry().getValue());
            }
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    /** 只比较本次覆盖的槽，拒绝重复槽、缺失槽表、越界及与原生编码不同的数字类型。 */
    static boolean matches(CompoundTag owner, boolean player, String expected) throws IOException {
        if (!(owner.get(player ? "Inventory" : "Items") instanceof ListTag contents)) {
            return false;
        }
        int size = player ? 36 : "minecraft:hopper".equals(owner.getStringOr("id", "")) ? 5 : 27;
        var items = new CompoundTag[size];
        for (var raw : contents) {
            if (!(raw instanceof CompoundTag item) || !(item.get("Slot") instanceof ByteTag slot)) {
                throw new IOException("原版物品缺少字节类型的槽号。");
            }
            int index = Byte.toUnsignedInt(slot.byteValue());
            if (index >= size || items[index] != null) {
                throw new IOException("原版存档包含越界或重复槽号。");
            }
            items[index] = item;
        }
        var source = Base64.getDecoder().decode(expected);
        boolean exchange = source.length > 0 && source[0] == 2 && player;
        if (source.length < 2 || !exchange && source[0] != 1 || source[1] <= 0 || source[1] > size
                || source.length < 2 + 5 * source[1]) {
            throw new IOException("持久槽位证明的版本或长度错误。");
        }
        var amounts = new TreeMap<Integer, Integer>();
        var samples = new TreeMap<Integer, byte[]>();
        for (int n = 0; n < source[1]; n++) {
            int slot = Byte.toUnsignedInt(source[2 + n * 5]);
            CompoundTag stack;
            if (player && slot == Inventory.SLOT_OFFHAND) {
                // 槽表按编号升序，双手扣件的主手排在副手之前。副手从未写入 Inventory 列表。
                if (exchange ? source[1] != 2 || n != 1 || amounts.firstKey() >= Inventory.SELECTION_SIZE
                        : source[1] != 1) {
                    throw new IOException("副手证明只能对应单手或双手扣件。");
                }
                stack = offhand(owner);
            } else if (slot >= size || amounts.containsKey(slot)) {
                throw new IOException("持久槽位证明包含越界或重复槽号。");
            } else {
                stack = items[slot];
            }
            if (stack == null) {
                amounts.put(slot, 0);
                continue;
            }
            if (!(stack.get("count") instanceof IntTag count) || count.intValue() < 1 || count.intValue() > 99) {
                throw new IOException("原版物品件数缺失、类型错误或超出编码范围。");
            }
            amounts.put(slot, count.intValue());
            var one = stack.copy();
            one.remove("Slot");
            one.remove("count");
            var current = item(one);
            if (!exchange && !samples.isEmpty() && !java.util.Arrays.equals(samples.firstEntry().getValue(), current)) {
                return false;
            }
            samples.put(slot, current);
        }
        return image(amounts, samples, exchange).equals(expected);
    }

    /** #31 不写入空装备，其他装备及主手也为空时整个 equipment 均可缺省。损坏的值不能当作已扣空。 */
    private static @Nullable CompoundTag offhand(CompoundTag player) throws IOException {
        var raw = player.get("equipment");
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof CompoundTag equipment)) {
            throw new IOException("玩家装备表类型错误。");
        }
        var value = equipment.get("offhand");
        if (value == null) {
            return null;
        }
        if (!(value instanceof CompoundTag item) || item.contains("Slot")) {
            throw new IOException("玩家副手装备不符合原版物品编码。");
        }
        return item;
    }

    private static byte[] item(CompoundTag item) throws IOException {
        if (!(item.get("id") instanceof StringTag) || item.getStringOr("id", "").isBlank()
                || item.contains("components") && !(item.get("components") instanceof CompoundTag)) {
            throw new IOException("原版物品缺少完整标识或组件格式无法解析。");
        }
        var output = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(output)) {
            canonical(data, item);
        }
        return output.toByteArray();
    }

    /** 保留标签的数字类型和数组边界，避免 SNBT 文本或散列表顺序影响相等性。 */
    private static void canonical(DataOutputStream data, Tag tag) throws IOException {
        data.writeByte(tag.getId());
        if (tag instanceof CompoundTag compound) {
            var keys = compound.keySet().stream().sorted(Comparator.naturalOrder()).toList();
            data.writeInt(keys.size());
            for (var key : keys) {
                data.writeUTF(key);
                canonical(data, compound.get(key));
            }
        } else if (tag instanceof ListTag list) {
            data.writeInt(list.size());
            for (var entry : list) {
                canonical(data, entry);
            }
        } else {
            tag.write(data);
        }
    }
}
