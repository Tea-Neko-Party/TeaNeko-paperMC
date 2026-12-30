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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 每田保留本列原文、冻结的后像和共同的成交依据。另一列已释放或卸载时，不必再改写那一列。
 * 正时刻为已确认，负时刻为已撤回，零表示必须向原号核账。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementWork(UUID id, UUID owner, Site site, String receipt, long settled) {
    static final String PREFIX = "element-work/1|";
    static final String CHILD = "element-child/1|";
    static final FoliaBlockField<String> MARKER = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "crop/element_work"), PersistentDataType.STRING);

    static boolean pending(Block soil) {
        return MARKER.read(soil.getChunk(), FoliaBlockPosition.capture(soil)).isPresent();
    }

    /**
     * 原田上方必须为空，恢复只核本次原格与原实例。舍株是唯一没有后株的操作。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Site(FoliaBlockPosition position, FoliaBlockInstance field, byte[] before, @Nullable ElementPlant next) {
        String encode() {
            var encoder = Base64.getEncoder();
            return position.worldId() + "|" + position.x() + "|" + position.y() + "|" + position.z()
                    + "|" + field.instanceId() + "|" + encoder.encodeToString(before) + "|"
                    + (next == null ? "-" : encoder.encodeToString(CropData.element(next)));
        }

        /** 把玩家同号回执绑定到两份原田及确定的后像，避免把另一笔单号的扣料拿来结案。 */
        String digest() {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(encode().getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException failure) {
                throw new IllegalStateException("无法确认原田和后像摘要。", failure);
            }
        }
    }

    String encode(long time) {
        var value = PREFIX + id + "|" + owner + "|" + site.encode() + "|" + time + "|" + receipt;
        if (value.length() > 65_535) {
            throw new IllegalArgumentException("噬元种原田凭证超过单格保存上限。");
        }
        return value;
    }

    /** 只从真实成交原文读取子粒。签发时的整株不得带有额外实收或经营经历。 */
    static @Nullable ElementPlant child(UUID id, String receipt, CropBreeding breeding) {
        var parts = receipt.split("\\|", -1);
        if (!receipt.startsWith(CHILD) || parts.length != 9 || !id.toString().equals(parts[1])
                || !parts[3].matches("[1-3]") || !parts[4].matches("[0-9a-f]{64}")
                || !parts[5].matches("[0-9a-f]{64}") || parts[4].equals(parts[5])
                || !parts[6].matches("[01]") || !parts[7].matches("[0-9a-fA-F]{64}")) {
            return null;
        }
        var plant = CropData.element(Base64.getDecoder().decode(parts[8]), breeding);
        return plant.origin().generation() > 0 && id.equals(plant.origin().plantId())
                && plant.equals(ElementPlant.initial(plant.origin())) ? plant : null;
    }

    /** @return 已验证本列位置、实例、原株、后像与原号绑定的凭据 */
    static ElementWork parse(FoliaBlockPosition pos, FoliaBlockInstance instance, String value, CropBreeding breeding) {
        var p = value.split("\\|", 12);
        if (!value.startsWith(PREFIX) || p.length != 12 || !pos.worldId().toString().equals(p[3])
                || pos.x() != Integer.parseInt(p[4]) || pos.y() != Integer.parseInt(p[5])
                || pos.z() != Integer.parseInt(p[6]) || !instance.instanceId().toString().equals(p[7])
                || !instance.type().equals(NekoCrops.FIELD) || instance.carrier() != Material.FARMLAND) {
            throw new IllegalArgumentException("噬元种待办与原田不符。");
        }
        var id = UUID.fromString(p[1]);
        var owner = UUID.fromString(p[2]);
        var before = Base64.getDecoder().decode(p[8]);
        var old = CropData.field(before, breeding, 0);
        var next = p[9].equals("-") ? null : CropData.element(Base64.getDecoder().decode(p[9]), breeding);
        long time = Long.parseLong(p[10]);
        var site = new Site(pos, instance, before, next);
        var work = new ElementWork(id, owner, site, p[11], time);
        var original = old.element();
        if (original == null || !owner.equals(old.owner()) || !original.mature() || time == Long.MIN_VALUE
                || next != null && (!next.origin().equals(original.origin()) || next.revision() <= original.revision())
                || !work.encode(time).equals(value)) {
            throw new IllegalArgumentException("噬元种待办原株或修订不符。");
        }
        if (work.pair()) {
            var child = child(id, work.receipt(), breeding);
            var args = work.receipt().split("\\|", -1);
            if (child == null || next == null || !next.history().resting() || next.running() == null
                    || !args[2].equals(owner.toString()) || !original.origin().plantId().equals(
                    site.digest().equals(args[4]) ? child.origin().mainId()
                            : site.digest().equals(args[5]) ? child.origin().mateId() : null)) {
                throw new IllegalArgumentException("双亲原田与子代成交依据不符。");
            }
        } else if (!work.receipt().equals((next == null ? "teach" : "change") + "|" + site.digest())) {
            throw new IllegalArgumentException("同株待办用途或摘要不符。");
        }
        return work;
    }

    boolean pair() {
        return receipt.startsWith(CHILD);
    }

    /** 只在成交后重设该段起点，不重新抽取容量或读取另一株。 */
    byte[] result(CropBreeding breeding, long time) {
        if (time < 0) {
            return site.before();
        }
        var old = CropData.field(site.before(), breeding, 0);
        var next = site.next();
        return CropData.field(next == null ? old.cleared(time)
                : old.planted(owner, next.running() == null ? next : next.retime(time)));
    }
}

