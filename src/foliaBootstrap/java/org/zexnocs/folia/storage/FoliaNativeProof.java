package org.zexnocs.folia.storage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.StringTag;
import org.jspecify.annotations.Nullable;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

/**
 * 与实际库存同档的不可变标记。普通保存只继承原检查点，每次取证重新核对原生内容，绝不持久化“已核验”布尔值。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public final class FoliaNativeProof {
    private static final String MARK = "teaneko:storage";
    private static final int FORMAT = 1;

    private FoliaNativeProof() {
    }

    /** 所需两幅槽表在前像阶段一次确定，不从已改过的现场反推。 */
    static FoliaStorageFact before(FoliaStorageRequest ticket) throws IOException {
        var target = ticket.target();
        if (ticket.sample().isEmpty() || ticket.slots().getFirst().index() == 40) {
            var address = FoliaStorageAddress.parse(target.unit());
            if (!address.player() || !ticket.endpoint().equals("player:" + address.id())) {
                throw new IOException("整批交付和副手扣件只能绑定本人原生玩家档。");
            }
        }
        var sample = ticket.sample().isEmpty() ? null : FoliaSlotImage.sample(ticket.sample());
        return new FoliaStorageFact(ticket.archive(), ticket.run(), ticket.opId(), ticket.token(),
                ticket.sequence(), ticket.previous(), target.unit(), ticket.endpoint(), target.identity(),
                ticket.beforeReceipt(), ticket.afterReceipt(), false, Math.multiplyExact(ticket.sequence(), 2),
                FoliaSlotImage.expected(ticket.slots(), sample, false),
                FoliaSlotImage.expected(ticket.slots(), sample, true), true);
    }

    /** 受保护检查点使用每次尝试专属的两代，普通保存另有逐次递增的原生捕获代次。 */
    static FoliaStorageFact after(FoliaStorageFact before) {
        return new FoliaStorageFact(before.archive(), before.run(), before.opId(), before.token(), before.sequence(),
                before.previous(), before.unit(), before.endpoint(), before.identity(), before.beforeReceipt(),
                before.afterReceipt(), true, Math.incrementExact(before.generation()), before.before(), before.after(), true);
    }

    /**
     * 将不可变证据写入脱离游戏对象的原生根。两幅槽表可能超过单个 NBT 字符串上限，使用完整字节数组。
     *
     * @param root 本次捕获的完整原生数据
     * @param fact 捕获当时绑定的标记
     */
    public static void stamp(CompoundTag root, FoliaStorageFact fact) {
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            out.writeInt(FORMAT);
            for (var value : new UUID[]{fact.archive(), fact.run(), fact.opId(), fact.token()}) {
                out.writeLong(value.getMostSignificantBits());
                out.writeLong(value.getLeastSignificantBits());
            }
            out.writeLong(fact.sequence());
            out.writeLong(fact.previous());
            out.writeBoolean(fact.applied());
            out.writeLong(fact.generation());
            for (var value : new String[]{fact.unit(), fact.endpoint(), fact.identity(), fact.beforeReceipt(),
                    fact.afterReceipt(), fact.before(), fact.after()}) {
                var bytes = value.getBytes(StandardCharsets.UTF_8);
                out.writeInt(bytes.length);
                out.write(bytes);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("无法编码原生检查点。", failure);
        }
        var bytes = buffer.toByteArray();
        var mark = new CompoundTag();
        mark.putByteArray("data", bytes);
        mark.putByteArray("sha256", FoliaStorageFiles.digest().digest(bytes));
        root.put(MARK, mark);
    }

    /**
     * @param root 正式玩家文件或实际区块入口读回的完整根
     * @return 最后一份标记及本次实物核验结果，没有标记时为空
     * @throws IOException 标记、版本、身份或原生结构损坏
     */
    public static Optional<FoliaStorageFact> read(CompoundTag root) throws IOException {
        if (!root.contains(MARK)) {
            return Optional.empty();
        }
        if (!(root.get(MARK) instanceof CompoundTag mark)
                || !IntTag.valueOf(5023).equals(root.get("DataVersion"))) {
            throw new IOException("原生保护标记或数据版本不符。");
        }
        var bytes = mark.getByteArray("data").orElseThrow(() -> new IOException("原生检查点缺失原文。"));
        var checksum = mark.getByteArray("sha256").orElseThrow(() -> new IOException("原生检查点缺失摘要。"));
        if (!MessageDigest.isEqual(checksum, FoliaStorageFiles.digest().digest(bytes))) {
            throw new IOException("原生保护标记与原文摘要不符。");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != FORMAT) {
                throw new IOException("不支持此版本的原生检查点。");
            }
            var archive = uuid(in);
            var run = uuid(in);
            var op = uuid(in);
            var token = uuid(in);
            long sequence = in.readLong();
            long previous = in.readLong();
            int phase = in.readUnsignedByte();
            long generation = in.readLong();
            var unit = field(in);
            var endpoint = field(in);
            var identity = field(in);
            var beforeReceipt = field(in);
            var afterReceipt = field(in);
            var before = field(in);
            var after = field(in);
            if (phase > 1 || sequence > Long.MAX_VALUE / 2 || generation != sequence * 2 + phase
                    || in.available() != 0) {
                throw new IOException("原生标记阶段、代次或长度不符。");
            }
            boolean applied = phase == 1;
            var point = FoliaStorageAddress.Point.parse(unit, identity);
            boolean exact = matches(root, point, applied ? afterReceipt : beforeReceipt, applied ? after : before);
            return Optional.of(new FoliaStorageFact(archive, run, op, token, sequence, previous, unit, endpoint,
                    identity, beforeReceipt, afterReceipt, applied, generation, before, after, exact));
        } catch (IllegalArgumentException failure) {
            throw new IOException("原生检查点内容无效。", failure);
        }
    }

    /**
     * 普通保存和重载只允许继承同一份原文。实物在终态后可以移动，不能要求原槽仍与交付时相同。
     *
     * @param root 当前正式文件或待发布的普通快照
     * @param checkpoint 捕获链应继承的检查点，首次保护前为空
     * @throws IOException 同一物理代次出现未经授权的检查点、缺失或替换
     */
    public static void verifyInherited(CompoundTag root, @Nullable FoliaStorageFact checkpoint) throws IOException {
        if (checkpoint == null) {
            if (root.contains(MARK)) {
                throw new IOException("原生快照出现未经授权的检查点。");
            }
            return;
        }
        var expected = new CompoundTag();
        stamp(expected, checkpoint);
        if (!expected.get(MARK).equals(root.get(MARK))) {
            throw new IOException("原生快照未继承最近一次发布的检查点，操作号 " + checkpoint.opId());
        }
    }

    /**
     * @param root 待写或最终路径重新解码的原生内容
     * @param fact 捕获时已封存的预期检查点
     * @throws IOException 任何身份、槽、封签、业务回执或原文不符
     */
    public static void verify(CompoundTag root, FoliaStorageFact fact) throws IOException {
        if (!fact.exact() || read(root).filter(fact::equals).isEmpty()) {
            throw new IOException("原生存档与本次交付检查点不一致，操作号 " + fact.opId());
        }
    }

    /** 物理单元不符属于读错文件。单元正确但实物后来已换手时保留水位，只撤销精确匹配。 */
    private static boolean matches(CompoundTag root, FoliaStorageAddress.Point point,
                                   String receipt, String slots) throws IOException {
        var address = point.address();
        if (address.player()) {
            if (!FoliaStorageAddress.matches(root, "UUID", address.id())) {
                throw new IOException("实际玩家文件身份与原生标记不符。");
            }
            return receipt(root, "BukkitValues", point.receiptKey(), true, receipt)
                    && FoliaSlotImage.matches(root, true, slots);
        }
        if (!IntTag.valueOf(address.chunkX()).equals(root.get("xPos"))
                || !IntTag.valueOf(address.chunkZ()).equals(root.get("zPos"))) {
            throw new IOException("实际区块坐标与原生标记不符。");
        }
        if (!FoliaChunkStorage.matchesBlock(root, point.x(), point.y(), point.z(), point.type())) {
            return false;
        }
        if (!(root.get("block_entities") instanceof ListTag entities)) {
            throw new IOException("区块缺少原版方块实体列表。");
        }
        CompoundTag container = null;
        for (var raw : entities) {
            if (raw instanceof CompoundTag entity && IntTag.valueOf(point.x()).equals(entity.get("x"))
                    && IntTag.valueOf(point.y()).equals(entity.get("y"))
                    && IntTag.valueOf(point.z()).equals(entity.get("z"))) {
                if (container != null) {
                    throw new IOException("区块内同位置有重复方块实体。");
                }
                container = entity;
            }
        }
        return container != null && point.type().equals(container.getStringOr("id", ""))
                && !container.contains("LootTable")
                && container.get("PublicBukkitValues") instanceof CompoundTag pdc
                && point.seal().equals(pdc.getStringOr(point.sealKey(), ""))
                && receipt(container, "PublicBukkitValues", point.receiptKey(), false, receipt)
                && FoliaSlotImage.matches(container, false, slots);
    }

    private static boolean receipt(CompoundTag owner, String pdcKey, String key, boolean player, String expected) {
        if (!(owner.get(pdcKey) instanceof CompoundTag data)) {
            return expected.isEmpty() && !owner.contains(pdcKey);
        }
        var raw = data.get(key);
        if (expected.isEmpty()) {
            return raw == null;
        }
        if (player) {
            return raw instanceof StringTag && expected.equals(data.getStringOr(key, ""));
        }
        return raw instanceof LongArrayTag && expected.equals(Arrays.toString(data.getLongArray(key).orElseThrow()));
    }

    private static UUID uuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static String field(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > in.available()) {
            throw new IOException("原生标记的文本字段长度错误。");
        }
        byte[] bytes = in.readNBytes(length);
        var field = new String(bytes, StandardCharsets.UTF_8);
        if (!Arrays.equals(bytes, field.getBytes(StandardCharsets.UTF_8))) {
            throw new IOException("原生标记包含损坏的 UTF-8 文本。");
        }
        return field;
    }

}
