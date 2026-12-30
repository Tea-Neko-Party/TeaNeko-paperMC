package org.zexnocs.teaneko.mc.feature.breeding;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.core.esc.EscComponents;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * 物品只写可合堆的品系，田地另存检测窗口、单株生长进度和出生记录。
 * 原种苗与原田中亲本按各自的旧格式读取，避免新旧品系共同供粉时丢失旧记录。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
final class CropData {
    private static final int LEGACY_SEED = 1;
    private static final int EXTENDED_SEED = 2;
    private static final int SEED = 3;
    private static final int QUARTER_FIELD = 4;
    static final int FIELD = 5;
    static final int HARVEST = 6;
    private static final int ELEMENT_FIELD = 7;
    private static final int BORROWED_FIELD = 8;
    private static final int BORROWED_HARVEST = 9;
    private static final int INITIAL_ELEMENT = 1;
    private static final int ELEMENT = 2;

    private CropData() {
    }

    static byte[] seed(CropStrain strain) {
        var output = ByteStreams.newDataOutput();
        writeStrain(output, strain);
        return output.toByteArray();
    }

    /** 物品身份必须和品系一致，不能靠改名或替换图标播种。 */
    static CropStrain seed(byte[] bytes, NamespacedKey key, CropBreeding breeding) {
        var strain = decode(bytes, (input, version) -> readStrain(input, breeding, version, true));
        if (!key.equals(strain.species())) {
            throw new IllegalArgumentException("种子身份与保存的品系不一致。");
        }
        return strain;
    }

    /** 每份嵌套品系自带版本，可在同一出生记录中混用存量亲本和新苗。 */
    static byte[] field(CropFieldState state) {
        var output = ByteStreams.newDataOutput();
        if (state.element() != null) {
            output.writeByte(ELEMENT_FIELD);
            output.writeLong(state.emptySince());
            writeId(output, state.owner());
            output.write(element(state.element()));
            return output.toByteArray();
        }
        var plant = state.plant();
        var birth = plant == null ? null : plant.pedigree();
        boolean borrowed = birth != null && birth.first().fieldId() != null;
        if (borrowed) {
            output.writeByte(state.harvest() == null ? BORROWED_FIELD : BORROWED_HARVEST);
        } else {
            output.writeByte(state.harvest() == null ? FIELD : HARVEST);
        }
        output.writeBoolean(state.supported());
        output.writeLong(state.emptySince());
        output.writeLong(state.pollenSince());
        output.writeLong(state.pollenDue());
        output.writeBoolean(plant != null);
        if (plant != null) {
            output.writeBoolean(birth != null);
            writeId(output, plant.id());
            output.writeLong(plant.plantedAt());
            output.writeLong(plant.duration());
            output.writeByte(plant.weedLevel());
            output.writeLong(plant.since());
            output.writeLong(plant.units());
            output.writeByte(plant.pressure());
            writeStrain(output, plant.strain());
            if (birth != null) {
                for (var parent : new CropParent[]{birth.first(), birth.second()}) {
                    output.writeByte(parent.slot());
                    output.writeLong(parent.matureAt());
                    writeStrain(output, parent.strain());
                    if (borrowed) {
                        writeId(output, parent.fieldId());
                        writeId(output, parent.plantId());
                    }
                }
                output.writeDouble(birth.growth());
                output.writeDouble(birth.yield());
                output.writeDouble(birth.resistance());
                writeStrain(output, birth.baseline());
            }
        }
        if (state.harvest() != null) {
            writeHarvest(output, state.harvest());
        }
        return output.toByteArray();
    }

    /** 旧无架田取消未完成的接粉。原有实架从首次载入新规则开始等待。 */
    static CropFieldState field(byte[] bytes, CropBreeding breeding, long now) {
        return decode(bytes, (input, version) -> {
            if (version < 2 || version > BORROWED_HARVEST) {
                throw new IllegalArgumentException("无法识别田块数据版本。");
            }
            if (version == ELEMENT_FIELD) {
                long empty = input.readLong();
                var owner = new UUID(input.readLong(), input.readLong());
                return CropFieldState.empty(empty).planted(owner, readElement(input, breeding, input.readUnsignedByte()));
            }
            boolean rack = input.readBoolean();
            long empty = input.readLong();
            long since = input.readLong();
            long due = version >= QUARTER_FIELD ? input.readLong() : -1;
            var plant = input.readBoolean() ? readPlant(input, breeding, input.readBoolean(), version) : null;
            if (version >= BORROWED_FIELD && (plant == null || plant.pedigree() == null)) {
                throw new IllegalArgumentException("借粉田缺少子株或双亲来历。");
            }
            if (version >= QUARTER_FIELD) {
                return new CropFieldState(rack, empty, since, due, plant,
                        version == HARVEST || version == BORROWED_HARVEST ? readHarvest(input, breeding) : null);
            }
            if (since != -1 && (rack || plant != null || since < empty) || rack && plant != null || empty < 0) {
                throw new IllegalArgumentException("旧育种田的占用或等待时间无效。");
            }
            if (version == 3) {
                var birth = plant == null ? null : plant.pedigree();
                if (plant == null || !plant.strain().hasAttributes() && (birth == null
                        || !birth.first().strain().hasAttributes() && !birth.second().strain().hasAttributes()
                        && !birth.baseline().hasAttributes())) {
                    throw new IllegalArgumentException("扩展田块缺少附加属性。");
                }
            }
            return rack ? CropFieldState.rack(now) : new CropFieldState(false, empty, -1, -1, plant);
        });
    }

    /** 旧档及未播封样粒沿用原字节，保证已登记的原田、待办及携带凭证仍能逐字复核。 */
    static byte[] element(ElementPlant plant) {
        var output = ByteStreams.newDataOutput();
        var origin = plant.origin();
        var history = plant.history();
        boolean legacy = origin.generation() == 0 && history.equals(ElementHistory.EMPTY)
                && plant.stock().reserves().isEmpty();
        output.writeByte(legacy ? INITIAL_ELEMENT : ELEMENT);
        writeId(output, origin.plantId());
        if (!legacy) {
            output.writeInt(origin.generation());
        }
        if (origin.generation() == 0) {
            writeId(output, origin.sampleId());
        } else {
            writeId(output, origin.mainId());
            writeId(output, origin.mateId());
            output.writeByte(origin.tier());
            output.writeByte(origin.capacity());
            var direction = origin.direction();
            output.writeBoolean(direction != null);
            if (direction != null) {
                output.writeUTF(direction.from());
                output.writeUTF(direction.to());
                output.writeBoolean(direction.full());
            }
            writeCounts(output, origin.birth().compounds());
        }
        writeStrain(output, origin.seed());
        origin.innate().forEach(value -> output.writeUTF(value.toString()));
        output.writeUTF(origin.heat().toString());
        output.writeUTF(origin.wet().toString());
        output.writeUTF(origin.heatPair().toString());
        output.writeUTF(origin.wetPair().toString());
        output.writeLong(plant.revision());
        plant.stored().forEach(value -> output.writeUTF(value.toString()));
        if (!legacy) {
            writeCounts(output, plant.stock().compounds());
            writeCounts(output, plant.stock().reserves());
            writeHistory(output, history);
        }
        output.writeByte(plant.completed());
        output.writeLong(plant.durationMillis());
        output.writeByte(plant.absorbMask());
        var segment = plant.running();
        output.writeByte((plant.pauseAfter() ? 1 : 0) | (segment != null ? 2 : 0));
        if (segment != null) {
            output.writeLong(segment.startedAt());
            output.writeLong(segment.endsAt());
            var env = segment.environment();
            env.biome().forEach(value -> output.writeUTF(value.toString()));
            output.writeByte(segment.absorbMask());
            if (!legacy) {
                writePosition(output, env.soil());
                env.dimension().forEach(value -> output.writeUTF(value.toString()));
                env.neighbors().forEach(value -> output.writeUTF(value.toString()));
                output.writeBoolean(segment.shift() != null);
                if (segment.shift() != null) {
                    output.writeUTF(segment.shift().from());
                    output.writeUTF(segment.shift().to());
                    output.writeUTF(segment.moved().toString());
                }
            }
        }
        return output.toByteArray();
    }

    /** 携带成交原文按独立快照读取，拒绝缺字节或拼接第二株。 */
    static ElementPlant element(byte[] bytes, CropBreeding breeding) {
        return decode(bytes, (input, version) -> readElement(input, breeding, version));
    }

    /** 旧档只认先天封样，不根据现存量倒推实传、田位或上一段的邻源。 */
    private static ElementPlant readElement(ByteArrayDataInput input, CropBreeding breeding, int version) {
        if (version != INITIAL_ELEMENT && version != ELEMENT) {
            throw new IllegalArgumentException("无法识别噬元种数据版本。");
        }
        boolean legacy = version == INITIAL_ELEMENT;
        var plant = readId(input);
        int generation = legacy ? 0 : input.readInt();
        var sample = generation == 0 ? readId(input) : null;
        var main = generation == 0 ? null : readId(input);
        var mate = generation == 0 ? null : readId(input);
        int tier = generation == 0 ? 0 : input.readUnsignedByte();
        int capacity = generation == 0 ? 60 : input.readUnsignedByte();
        var direction = generation != 0 && input.readBoolean()
                ? new ElementDirection(input.readUTF(), input.readUTF(), input.readBoolean()) : null;
        var compounds = generation == 0 ? Map.<String, Integer>of() : readCounts(input);
        var seed = readStrain(input, breeding, input.readUnsignedByte(), true);
        var birth = new ElementStock(elements(input), compounds, Map.of());
        var origin = new ElementOrigin(plant, sample, seed, birth, decimal(input), decimal(input),
                decimal(input), decimal(input), main, mate, generation, tier, capacity, direction);
        long revision = input.readLong();
        var stock = new ElementStock(elements(input), legacy ? Map.of() : readCounts(input),
                legacy ? Map.of() : readCounts(input));
        var history = legacy ? ElementHistory.EMPTY : readHistory(input);
        int completed = input.readUnsignedByte();
        long duration = input.readLong();
        int mask = input.readUnsignedByte();
        int flags = input.readUnsignedByte();
        if (flags > 3) {
            throw new IllegalArgumentException("噬元种的暂停或运行标记无效。");
        }
        ElementPlant.Segment segment = null;
        if ((flags & 2) != 0) {
            long start = input.readLong();
            long end = input.readLong();
            var biome = elements(input);
            int frozenMask = input.readUnsignedByte();
            var env = legacy ? new ElementEnvironment(null, biome, ElementEnvironment.NONE, ElementEnvironment.NONE)
                    : new ElementEnvironment(readPosition(input), biome, elements(input), elements(input));
            var shift = !legacy && input.readBoolean() ? new ElementHistory.Shift(input.readUTF(), input.readUTF()) : null;
            segment = new ElementPlant.Segment(start, end, env, frozenMask, shift,
                    shift == null ? BigDecimal.ZERO : decimal(input));
        }
        return new ElementPlant(origin, revision, stock, completed, duration, mask, (flags & 1) != 0, segment, history);
    }

    /** 按固定键序写入，避免不同进程的不可变映射迭代顺序影响原文核对。 */
    private static void writeCounts(ByteArrayDataOutput output, Map<String, Integer> counts) {
        output.writeByte(counts.size());
        for (var entry : new TreeMap<>(counts).entrySet()) {
            output.writeUTF(entry.getKey());
            output.writeByte(entry.getValue());
        }
    }

    private static Map<String, Integer> readCounts(ByteArrayDataInput input) {
        var counts = new HashMap<String, Integer>();
        for (int n = input.readUnsignedByte(); n > 0; n--) {
            if (counts.putIfAbsent(input.readUTF(), input.readUnsignedByte()) != null) {
                throw new IllegalArgumentException("噬元种的实存或留量含重复项。");
            }
        }
        return counts;
    }

    /** 本人终身经历和本轮逐段净余分开保存，轮次为零的未播种粒没有持有人。 */
    private static void writeHistory(ByteArrayDataOutput output, ElementHistory history) {
        output.writeLong(history.round());
        if (history.owner() == null) {
            return;
        }
        writeId(output, history.owner());
        output.writeBoolean(history.practice());
        output.writeBoolean(history.trial());
        output.writeBoolean(history.resting());
        output.writeInt(history.evidence().size());
        history.evidence().forEach((owner, proof) -> {
            writeId(output, owner);
            output.writeBoolean(proof.lifeChild() != null);
            if (proof.lifeChild() != null) {
                writeId(output, proof.lifeChild());
            }
            output.writeByte(proof.fields().size());
            proof.fields().forEach(field -> writePosition(output, field));
        });
        output.writeByte(history.receipts().size());
        for (var receipt : history.receipts()) {
            writePosition(output, receipt.soil());
            receipt.local().forEach(n -> output.writeUTF(n.toString()));
            receipt.neighbors().forEach(n -> output.writeUTF(n.toString()));
        }
    }

    /** 不能用后一份同名记录覆盖本人已经保存的实传凭据。 */
    private static ElementHistory readHistory(ByteArrayDataInput input) {
        long round = input.readLong();
        if (round == 0) {
            return ElementHistory.EMPTY;
        }
        var owner = readId(input);
        boolean practice = input.readBoolean();
        boolean trial = input.readBoolean();
        boolean resting = input.readBoolean();
        var evidence = new LinkedHashMap<UUID, ElementHistory.Evidence>();
        int size = input.readInt();
        if (size < 0) {
            throw new IllegalArgumentException("噬元种的经历人数无效。");
        }
        for (int i = 0; i < size; i++) {
            var player = readId(input);
            var life = input.readBoolean() ? readId(input) : null;
            var fields = new ArrayList<FoliaBlockPosition>();
            for (int n = input.readUnsignedByte(); n > 0; n--) {
                fields.add(readPosition(input));
            }
            if (evidence.putIfAbsent(player, new ElementHistory.Evidence(life, fields)) != null) {
                throw new IllegalArgumentException("噬元种的个人经历重复。");
            }
        }
        var receipts = new ArrayList<ElementHistory.Harvest>();
        for (int n = input.readUnsignedByte(); n > 0; n--) {
            receipts.add(new ElementHistory.Harvest(readPosition(input), elements(input), elements(input)));
        }
        return new ElementHistory(round, owner, practice, trial, resting, evidence, receipts);
    }

    private static void writePosition(ByteArrayDataOutput output, FoliaBlockPosition position) {
        writeId(output, position.worldId());
        output.writeInt(position.x());
        output.writeInt(position.y());
        output.writeInt(position.z());
    }

    private static FoliaBlockPosition readPosition(ByteArrayDataInput input) {
        return new FoliaBlockPosition(readId(input), input.readInt(), input.readInt(), input.readInt());
    }

    private static UUID readId(ByteArrayDataInput input) {
        return new UUID(input.readLong(), input.readLong());
    }

    private static List<BigDecimal> elements(ByteArrayDataInput input) {
        return List.of(decimal(input), decimal(input), decimal(input), decimal(input), decimal(input), decimal(input));
    }

    /** 保留原精度，拒绝用短指数令运算展开到远超单个存档字段的长度。 */
    private static BigDecimal decimal(ByteArrayDataInput input) {
        var value = new BigDecimal(input.readUTF());
        if (value.scale() < -65_535 || value.scale() > 65_535) {
            throw new IllegalArgumentException("噬元种数值的十进制位数超出存档范围。");
        }
        return value;
    }

    private static void writeId(ByteArrayDataOutput output, UUID id) {
        output.writeLong(id.getMostSignificantBits());
        output.writeLong(id.getLeastSignificantBits());
    }

    /** 定收与核销共用同一份原始田间记录，普通袋和未定收田仍使用原格式。 */
    private static void writeHarvest(ByteArrayDataOutput output, CropLot lot) {
        writeId(output, lot.id());
        writeId(output, lot.field());
        output.writeLong(lot.harvestedAt());
        output.writeLong(lot.time());
        output.writeBoolean(lot.companion());
        output.writeByte(lot.result().products());
        output.writeByte(lot.result().seeds());
        output.writeByte(lot.result().extras().size());
        lot.result().extras().forEach(material -> output.writeUTF(material.name()));
        output.writeByte(lot.groups().size());
        lot.groups().forEach((seed, count) -> {
            writeStrain(output, seed);
            output.writeByte(count);
        });
        var rules = lot.rules();
        output.writeUTF(rules.release());
        output.writeUTF(rules.channel());
        output.writeUTF(rules.sha256());
        output.writeInt(rules.tier());
        output.writeUTF("percent");
        for (var vector : List.of(rules.first(), rules.second(), rules.target())) {
            output.writeByte(vector.size());
            vector.forEach((name, value) -> {
                output.writeUTF(name);
                output.writeByte(value);
            });
        }
    }

    /** 只解码定收时的向量与实粒，不从现行配方或周围植株补写历史。 */
    private static CropLot readHarvest(ByteArrayDataInput input, CropBreeding breeding) {
        var id = new UUID(input.readLong(), input.readLong());
        var field = new UUID(input.readLong(), input.readLong());
        long at = input.readLong();
        long time = input.readLong();
        boolean companion = input.readBoolean();
        int products = input.readUnsignedByte();
        int seeds = input.readUnsignedByte();
        var extras = new ArrayList<Material>();
        for (int n = input.readUnsignedByte(); n > 0; n--) {
            extras.add(Material.valueOf(input.readUTF()));
        }
        var groups = new LinkedHashMap<CropStrain, Integer>();
        for (int n = input.readUnsignedByte(); n > 0; n--) {
            var seed = readStrain(input, breeding, input.readUnsignedByte(), true);
            if (groups.putIfAbsent(seed, input.readUnsignedByte()) != null) {
                throw new IllegalArgumentException("定收记录含有重复品系。");
            }
        }
        String release = input.readUTF();
        String channel = input.readUTF();
        String sha256 = input.readUTF();
        int tier = input.readInt();
        if (!input.readUTF().equals("percent")) {
            throw new IllegalArgumentException("定收成分单位无法识别。");
        }
        var rules = new CropLot.Basis(release, channel, sha256, tier,
                vector(input), vector(input), vector(input));
        return new CropLot(id, field, at, time, companion, new CropHarvest(products, seeds, extras), groups, rules, true);
    }

    private static Map<String, Integer> vector(ByteArrayDataInput input) {
        var values = new HashMap<String, Integer>();
        for (int n = input.readUnsignedByte(); n > 0; n--) {
            if (values.putIfAbsent(input.readUTF(), input.readUnsignedByte()) != null) {
                throw new IllegalArgumentException("定收记录含有重复成分。");
            }
        }
        return values;
    }

    /** 以原始定收记录配合所选组号核销。零为无封样，正数按实收顺序从一开始。 */
    static String receipt(String encoded, int group) {
        return "crop-harvest/1|" + group + "|" + encoded;
    }

    /** 校验已成交的业务原文，不能拿别株、别组或拆封回执清田。 */
    static int selection(String receipt, String encoded, CropLot lot) {
        int split = receipt.indexOf('|', "crop-harvest/1|".length());
        if (split < 0 || !receipt.startsWith("crop-harvest/1|")) {
            throw new IllegalArgumentException("收获凭据的版本或类别不匹配。");
        }
        int group = Integer.parseInt(receipt.substring("crop-harvest/1|".length(), split));
        if (group < 0 || group > lot.groups().size() || !receipt.equals(receipt(encoded, group))) {
            throw new IllegalArgumentException("收获凭据与定收田块或所选品系不符。");
        }
        return group;
    }

    /** 历史架只恢复已出苗的植株，不重新发放架子或延续旧等待。 */
    static CropFieldState legacyRack(byte[] bytes, CropBreeding breeding, long now) {
        return decode(bytes, (input, version) -> {
            if (version != 1) {
                throw new IllegalArgumentException("无法识别旧作物架数据版本。");
            }
            boolean crossed = input.readBoolean();
            long empty = input.readLong();
            long since = input.readLong();
            var plant = input.readBoolean() ? readPlant(input, breeding, crossed, version) : null;
            if (empty < 0 || since != -1 && (!crossed || since < empty || plant != null)) {
                throw new IllegalArgumentException("旧作物架的计时无效。");
            }
            return plant == null ? CropFieldState.empty(now) : CropFieldState.empty(empty).planted(plant);
        });
    }

    /** 老植株继续按原时长走完这一轮，新发种子才使用新曲线。 */
    private static CropPlant readPlant(ByteArrayDataInput input, CropBreeding breeding, boolean natural, int version) {
        var id = new UUID(input.readLong(), input.readLong());
        long time = input.readLong();
        boolean current = version >= QUARTER_FIELD;
        long duration = current ? input.readLong() : 0;
        int weed = current ? input.readUnsignedByte() : 0;
        long since = current ? input.readLong() : time;
        long units = current ? input.readLong() : 0;
        int pressure = current ? input.readUnsignedByte() : 0;
        if (version == QUARTER_FIELD) {
            // 旧田按四分之一毫秒累计，放大五倍后精确保留原有半程、阶段和完成时间。
            if (units < 0 || units > Long.MAX_VALUE / 5) {
                throw new IllegalArgumentException("旧田的累计生长量越界。");
            }
            units *= 5;
        }
        int format = version == 3 ? EXTENDED_SEED : LEGACY_SEED;
        var strain = readStrain(input, breeding, current ? input.readUnsignedByte() : format, current);
        var original = strain.components().find(CropStrain.HISTORY);
        long previous = original.map(raw -> (150 - 6 * raw.growth()) * 1000L).orElse(-1L);
        if (!current) {
            duration = previous;
        } else if (duration != previous && !strain.acceptsDuration(duration)) {
            throw new IllegalArgumentException("生长时长不符合存档品系。");
        }
        CropPedigree birth = null;
        if (natural) {
            var parents = new CropParent[2];
            for (int i = 0; i < parents.length; i++) {
                int slot = input.readUnsignedByte();
                long matureAt = input.readLong();
                var parent = readStrain(input, breeding, current ? input.readUnsignedByte() : format, current);
                parents[i] = version >= BORROWED_FIELD
                        ? new CropParent(slot, parent, matureAt, new UUID(input.readLong(), input.readLong()),
                                new UUID(input.readLong(), input.readLong()))
                        : new CropParent(slot, parent, matureAt);
            }
            birth = new CropPedigree(parents[0], parents[1], input.readDouble(), input.readDouble(),
                    input.readDouble(), readStrain(input, breeding, current ? input.readUnsignedByte() : format, current));
            if (!strain.species().equals(birth.baseline().species())
                    || !original.map(CropStrain.Legacy::genes).equals(
                    birth.baseline().components().find(CropStrain.HISTORY).map(CropStrain.Legacy::genes))) {
                throw new IllegalArgumentException("出生记录与植株物种或旧基因不一致。");
            }
        }
        var active = breeding.species(strain.species()).traits().effective(strain);
        return new CropPlant(id, strain, time, birth, duration, weed, since, units, pressure, active);
    }

    /** 截断、尾部多余字段和未知版本均明确拒绝。 */
    private static <T> T decode(byte[] bytes, BiFunction<ByteArrayDataInput, Integer, T> read) {
        var source = new ByteArrayInputStream(bytes);
        var input = ByteStreams.newDataInput(source);
        try {
            T value = read.apply(input, input.readUnsignedByte());
            if (source.available() != 0) {
                throw new IllegalArgumentException("作物数据包含多余字段。");
            }
            return value;
        } catch (IllegalStateException failure) {
            throw new IllegalArgumentException("作物持久数据不完整。", failure);
        }
    }

    /** 存量物品刷新说明时仍写原始字节，避免仅查看就改变品系。 */
    private static void writeStrain(ByteArrayDataOutput output, CropStrain strain) {
        var legacy = strain.components().find(CropStrain.HISTORY).orElse(null);
        int version = legacy == null ? SEED : strain.hasAttributes() ? EXTENDED_SEED : LEGACY_SEED;
        output.writeByte(version);
        output.writeUTF(strain.species().asString());
        if (legacy == null) {
            output.writeByte(strain.growth());
            output.writeByte(strain.yield());
            output.writeByte(strain.resistance());
            output.writeByte(strain.potential());
            output.writeInt(strain.baseSeconds());
            output.writeByte(strain.traits().size());
            strain.traits().forEach((name, value) -> {
                output.writeUTF(name);
                output.writeByte(value);
            });
        } else {
            output.writeByte(legacy.growth());
            output.writeByte(legacy.yield());
            output.writeByte(legacy.resistance());
            output.writeUTF(legacy.genes().notation());
            output.writeInt(1);
            output.writeUTF(legacy.trait());
            output.writeByte(legacy.value());
        }
        if (version != LEGACY_SEED) {
            var attributes = strain.attributes();
            output.writeInt(attributes.size());
            for (var attribute : attributes) {
                output.writeUTF(attribute.id());
                output.writeUTF(attribute.encode(strain.components()));
            }
        }
    }

    /** 旧扩展田里的部分亲本允许零属性，独立的二版种子必须确实含有扩展。 */
    private static CropStrain readStrain(ByteArrayDataInput input, CropBreeding breeding, int version,
                                         boolean standalone) {
        if (version < LEGACY_SEED || version > SEED) {
            throw new IllegalArgumentException("无法识别种子数据版本。");
        }
        var key = NamespacedKey.fromString(input.readUTF());
        if (key == null) {
            throw new IllegalArgumentException("持久化的作物标识无效。");
        }
        var type = breeding.species(key);
        int growth = input.readUnsignedByte();
        int yield = input.readUnsignedByte();
        int resistance = input.readUnsignedByte();
        CropStrain strain;
        if (version == SEED) {
            int potential = input.readUnsignedByte();
            int baseSeconds = input.readInt();
            int size = input.readUnsignedByte();
            if (size > 2) {
                throw new IllegalArgumentException("普通种子的特性超过两项。");
            }
            var traits = new HashMap<String, Integer>();
            for (int i = 0; i < size; i++) {
                String name = input.readUTF();
                if (traits.putIfAbsent(name, input.readUnsignedByte()) != null) {
                    throw new IllegalArgumentException("保存的特性重复：" + name);
                }
            }
            strain = new CropStrain(key, potential, baseSeconds, growth, yield, resistance, traits);
            type.validate(strain);
        } else {
            strain = legacy(input, type, growth, yield, resistance);
        }
        if (version == LEGACY_SEED) {
            return strain;
        }
        int count = input.readInt();
        var definitions = breeding.systems().attributes();
        if (count < 0 || count > definitions.size() || count == 0 && version == EXTENDED_SEED && standalone) {
            throw new IllegalArgumentException("保存的附加属性数量与当前注册表不符：" + key);
        }
        if (count == 0) {
            return strain;
        }
        var entries = new ArrayList<>(strain.components().entries());
        for (int index = 0; index < count; index++) {
            String id = input.readUTF();
            var attribute = definitions.get(id);
            if (attribute == null) {
                throw new IllegalArgumentException("保存的附加属性未注册：" + id);
            }
            entries.add(attribute.decode(input.readUTF()));
        }
        return new CropStrain(key, new EscComponents(entries.toArray(EscComponents.Entry<?>[]::new)));
    }

    /** 存量正点数原值保留，零点抬到一，给足容纳三项的最低潜力。旧特殊外观映射为本族专属一级。 */
    private static CropStrain legacy(ByteArrayDataInput input, CropSpecies type, int growth, int yield, int resistance) {
        var genes = CropGenes.parse(input.readUTF());
        String trait = type.legacyTrait();
        if (trait == null || input.readInt() != 1 || !trait.equals(input.readUTF())) {
            throw new IllegalArgumentException("旧性状与物种不符：" + type.name());
        }
        var old = new CropStrain.Legacy(growth, yield, resistance, genes, trait, input.readUnsignedByte());
        int potential = Math.max(growth, Math.max(yield, resistance)) > 5 ? 1 : 0;
        Map<String, Integer> traits = genes.form() == CropGenes.Pair.RECESSIVE ? Map.of(trait, 1) : Map.of();
        var initial = type.initial();
        var strain = new CropStrain(initial.species(), potential, initial.baseSeconds(),
                Math.max(1, growth), Math.max(1, yield), Math.max(1, resistance), traits);
        return new CropStrain(strain.species(), strain.components().with(CropStrain.HISTORY, old));
    }
}
