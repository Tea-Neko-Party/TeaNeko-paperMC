package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataType;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一笔专线开批的原田凭据。保留原始前像，后像只允许同株同项减少一份。
 * 零为待核，正负分别为已扣和不扣，复载绝不再请求开批。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementDebit(UUID id, UUID owner, UUID machine, FoliaBlockPosition soil, FoliaBlockInstance field,
                    List<String> arguments, byte[] before, int result) {
    static final String PREFIX = "element-debit/1|";
    static final FoliaBlockField<String> MARKER = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "crop/element_debit"), PersistentDataType.STRING);

    ElementDebit {
        arguments = List.copyOf(arguments);
        if (arguments.size() != 5 || !arguments.get(2).equals(field.instanceId().toString())
                || ElementStock.tier(arguments.get(1)) != 3 || Long.parseLong(arguments.getFirst()) < 0
                || Integer.parseInt(arguments.getLast()) <= 0 || result < -1 || result > 1) {
            throw new IllegalArgumentException("供株前像、原机或开批参数无效。");
        }
    }

    static boolean pending(Block soil) {
        return MARKER.read(soil.getChunk(), FoliaBlockPosition.capture(soil)).isPresent();
    }

    String encode(int state) {
        var value = PREFIX + id + "|" + owner + "|" + machine + "|" + soil.worldId() + "|"
                + soil.x() + "|" + soil.y() + "|" + soil.z() + "|" + String.join("|", arguments) + "|"
                + Base64.getEncoder().encodeToString(before) + "|" + state;
        if (value.length() > 65_535) {
            throw new IllegalArgumentException("供株凭据超出田块字段上限。");
        }
        return value;
    }

    /** 还原时校验原田实例和完整请求，不能把相邻田或其他批次的回执当作本笔。 */
    static ElementDebit decode(String text, FoliaBlockPosition pos, FoliaBlockInstance instance) {
        var bits = text.split("\\|", -1);
        if (bits.length != 15 || !text.startsWith(PREFIX)) {
            throw new IllegalArgumentException("供株凭据格式无效。");
        }
        var debit = new ElementDebit(UUID.fromString(bits[1]), UUID.fromString(bits[2]), UUID.fromString(bits[3]),
                pos, instance, List.of(bits[8], bits[9], bits[10], bits[11], bits[12]),
                Base64.getDecoder().decode(bits[13]), Integer.parseInt(bits[14]));
        if (!text.equals(debit.encode(debit.result()))) {
            throw new IllegalArgumentException("供株凭据位置或内容不符。");
        }
        return debit;
    }

    /** 只从已核对的前像扣一次。不能直接用当前值重算。 */
    byte[] after(CropBreeding breeding) {
        var plot = CropData.field(before, breeding, 0);
        var plant = plot.element();
        var item = arguments.get(1);
        if (plant == null || !owner.equals(plot.owner()) || !plant.mature() || plant.origin().tier() != 3
                || !plant.origin().plantId().toString().equals(arguments.get(3))
                || plant.stock().available(item).intValue() < Integer.parseInt(arguments.getLast())) {
            throw new IllegalArgumentException("供株实存、身份或额度不符。");
        }
        return CropData.field(plot.planted(owner, plant.withStock(plant.stock().spend(Map.of(item, 1)))));
    }
}
