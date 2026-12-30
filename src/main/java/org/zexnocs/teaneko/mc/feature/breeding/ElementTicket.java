package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * 原田与随身凭证共用的种取原文。第一次栽入及每次再种都核销携带号，不按目的田另开核销号。
 * 取回成交本身是下一份携带凭证。原田标记另存本次结案后像，恢复不重放物品动作。
 *
 * @param slot 负一取回，其余为种下时选中的主手热栏槽
 * @param payload 玩家成交必须逐字匹配的原文
 * @param settled 正数为已成交的结案时刻，负数为原况退回，零为尚未结案
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementTicket(UUID id, FoliaBlockPosition position, FoliaBlockInstance field, UUID owner, int slot,
                     byte[] before, ElementPlant plant, String payload, long settled) {
    static final String PREFIX = "element-move/1|";
    static final FoliaBlockField<String> MARKER = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "crop/element_transfer"), PersistentDataType.STRING);
    private static final String BIRTH = "element-origin/1|";

    static boolean pending(Block soil) {
        return MARKER.read(soil.getChunk(), FoliaBlockPosition.capture(soil)).isPresent();
    }

    /** 拆封与育成共用旧核销号，已有还种凭据不可再换物。 */
    static UUID redemption(UUID sample) {
        return UUID.nameUUIDFromBytes(("teaneko:crop/unseal/" + sample).getBytes(StandardCharsets.UTF_8));
    }

    /** 同一携带号下无论尝试多少块田，最多只能有一次成交。 */
    static UUID planting(UUID carry) {
        return UUID.nameUUIDFromBytes(("teaneko:element/sow/" + carry).getBytes(StandardCharsets.UTF_8));
    }

    /** 版本一固定首粒换算，原样本号可回查完整双亲与当时的定收原文。 */
    static String birth(ElementPlant plant, int group, String sha256) {
        return BIRTH + plant.origin().sampleId() + "|" + group + "|" + sha256 + "|"
                + Base64.getEncoder().encodeToString(CropData.element(plant));
    }

    /** 只认已成交的育成或取回。种下的纯扣回执永远不签发随身凭证。 */
    static @Nullable ElementPlant carried(UUID carry, String receipt, CropBreeding breeding) {
        if (receipt.startsWith(ElementWork.CHILD)) {
            int end = receipt.lastIndexOf('|');
            return end > ElementWork.CHILD.length() && Long.parseLong(receipt.substring(end + 1)) > 0
                    ? ElementWork.child(carry, receipt.substring(0, end), breeding) : null;
        }
        if (!receipt.startsWith(BIRTH) && !receipt.startsWith(PREFIX)) {
            return null;
        }
        var parts = receipt.split("\\|", -1);
        if (receipt.startsWith(BIRTH)) {
            if (parts.length != 5 || !carry.equals(redemption(UUID.fromString(parts[1])))
                    || Integer.parseInt(parts[2]) < 1 || !parts[3].matches("[a-fA-F0-9]{64}")) {
                return null;
            }
            var plant = CropData.element(Base64.getDecoder().decode(parts[4]), breeding);
            return plant.origin().generation() == 0 && parts[1].equals(String.valueOf(plant.origin().sampleId()))
                    && plant.equals(ElementPlant.initial(plant.origin())) ? plant : null;
        }
        if (parts.length != 13 || !parts[1].equals(carry.toString()) || !parts[9].equals("-1")
                || !parts[10].equals(parts[1])) {
            return null;
        }
        var before = CropData.field(Base64.getDecoder().decode(parts[11]), breeding, 0);
        var plant = CropData.element(Base64.getDecoder().decode(parts[12]), breeding);
        return parts[8].equals(String.valueOf(before.owner())) && plant.equals(before.element())
                && plant.running() == null ? plant : null;
    }

    /** 一次尝试绑定原田、原植株和独立操作号，预留不占用玩家物品。 */
    static ElementTicket create(UUID carry, FoliaBlockPosition pos, FoliaBlockInstance field, UUID owner,
                                int slot, byte[] before, ElementPlant plant) {
        var id = slot < 0 ? carry : planting(carry);
        var encoder = Base64.getEncoder();
        var payload = PREFIX + id + "|" + UUID.randomUUID() + "|" + pos.worldId() + "|" + pos.x() + "|" + pos.y()
                + "|" + pos.z() + "|" + field.instanceId() + "|" + owner + "|" + slot + "|" + carry + "|"
                + encoder.encodeToString(before) + "|" + encoder.encodeToString(CropData.element(plant));
        if (payload.length() > 65_500) {
            throw new IllegalArgumentException("原田与噬元种凭据超出单格保存范围。");
        }
        return new ElementTicket(id, pos, field, owner, slot, before, plant, payload, 0);
    }

    /** 只读原世界、原田实例的待办。已知结案后像必须与原文同时匹配。 */
    static ElementTicket parse(FoliaBlockPosition pos, FoliaBlockInstance field, String value, CropBreeding breeding) {
        var parts = value.split("\\|", -1);
        if (!value.startsWith(PREFIX) || parts.length != 13 && parts.length != 14
                || !pos.worldId().toString().equals(parts[3]) || pos.x() != Integer.parseInt(parts[4])
                || pos.y() != Integer.parseInt(parts[5]) || pos.z() != Integer.parseInt(parts[6])
                || !field.instanceId().toString().equals(parts[7]) || !field.type().equals(NekoCrops.FIELD)
                || field.carrier() != Material.FARMLAND || !UUID.fromString(parts[2]).toString().equals(parts[2])) {
            throw new IllegalArgumentException("噬元种种取凭证与原田不符。");
        }
        var owner = UUID.fromString(parts[8]);
        int slot = Integer.parseInt(parts[9]);
        var carry = UUID.fromString(parts[10]);
        var id = slot < 0 ? carry : planting(carry);
        var decoder = Base64.getDecoder();
        var before = decoder.decode(parts[11]);
        var plot = CropData.field(before, breeding, 0);
        var plant = CropData.element(decoder.decode(parts[12]), breeding);
        long settled = parts.length == 14 ? Long.parseLong(parts[13]) : 0;
        if (!id.toString().equals(parts[1]) || slot < -1 || slot > 8
                || parts.length == 14 && (settled == 0 || settled == Long.MIN_VALUE)
                || slot < 0 && plant.running() != null
                || slot >= 0 && !plant.mature() && (plant.running() == null || plant.running().startedAt() != 0)
                || plot.supported() || plot.plant() != null || plot.harvest() != null
                || slot < 0 && (!owner.equals(plot.owner()) || !plant.equals(plot.element()))
                || slot >= 0 && plot.element() != null) {
            throw new IllegalArgumentException("种取凭证的原株、核销号或所有者不一致。");
        }
        var payload = parts.length == 13 ? value : value.substring(0, value.lastIndexOf('|'));
        return new ElementTicket(id, pos, field, owner, slot, before, plant, payload, settled);
    }

    /**
     * A 田预留后可能尚未扣种就随区块卸载，同一粒随后可在 B 田成交。
     * 只接受另一笔可完整解析的同号播种，不接受取回、结案后缀、同一尝试改文或不同株。
     * 两田允许环境和种植者不同，携带的原株、实存和阶段必须一致。
     */
    boolean replacedBy(String receipt, CropBreeding breeding) {
        if (slot < 0 || settled > 0 || !receipt.startsWith(PREFIX)) {
            return false;
        }
        var other = receipt.split("\\|", -1);
        var own = payload.split("\\|", -1);
        if (other.length != 13 || !other[1].equals(id.toString()) || other[2].equals(own[2])
                || !other[10].equals(own[10])) {
            return false;
        }
        var pos = new FoliaBlockPosition(UUID.fromString(other[3]), Integer.parseInt(other[4]),
                Integer.parseInt(other[5]), Integer.parseInt(other[6]));
        var target = new FoliaBlockInstance(NekoCrops.FIELD, UUID.fromString(other[7]), Material.FARMLAND);
        var replacement = parse(pos, target, receipt, breeding);
        var actual = replacement.plant();
        return replacement.slot() >= 0 && actual.origin().equals(plant.origin())
                && actual.revision() == plant.revision() && actual.stock().equals(plant.stock())
                && (actual.history().round() == plant.history().round()
                || plant.history().equals(ElementHistory.EMPTY) && actual.history().round() == 1)
                && actual.history().resting() == plant.history().resting()
                && actual.history().evidence().equals(plant.history().evidence())
                && actual.completed() == plant.completed() && actual.absorbMask() == plant.absorbMask();
    }

    /**
     * 用已确认的首段环境和时长生成唯一后像。排队、扣件待决期间绝不推进生长。
     * 取回只清原株，复种成熟株不会重开一轮。
     */
    byte[] after(CropBreeding breeding, long time) {
        var plot = CropData.field(before, breeding, 0);
        if (slot < 0) {
            return CropData.field(plot.cleared(time));
        }
        return CropData.field(plot.planted(owner, plant.running() == null ? plant : plant.retime(time)));
    }
}
