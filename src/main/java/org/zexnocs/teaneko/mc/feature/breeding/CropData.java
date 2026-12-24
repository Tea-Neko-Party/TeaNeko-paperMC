package org.zexnocs.teaneko.mc.feature.breeding;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.core.esc.EscComponents;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * 物品只写可合堆的品系，田地另存检测窗口、单株生长进度和出生记录。
 * 原种苗与原田中亲本按各自的旧格式读取，避免新旧品系共同供粉时丢失旧记录。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.7.0
 */
final class CropData {
    private static final int LEGACY_SEED = 1;
    private static final int EXTENDED_SEED = 2;
    private static final int SEED = 3;
    private static final int QUARTER_FIELD = 4;
    static final int FIELD = 5;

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
        output.writeByte(FIELD);
        output.writeBoolean(state.supported());
        output.writeLong(state.emptySince());
        output.writeLong(state.pollenSince());
        output.writeLong(state.pollenDue());
        var plant = state.plant();
        output.writeBoolean(plant != null);
        if (plant != null) {
            output.writeBoolean(plant.pedigree() != null);
            output.writeLong(plant.id().getMostSignificantBits());
            output.writeLong(plant.id().getLeastSignificantBits());
            output.writeLong(plant.plantedAt());
            output.writeLong(plant.duration());
            output.writeByte(plant.weedLevel());
            output.writeLong(plant.since());
            output.writeLong(plant.units());
            output.writeByte(plant.pressure());
            writeStrain(output, plant.strain());
            var birth = plant.pedigree();
            if (birth != null) {
                for (var parent : new CropParent[]{birth.first(), birth.second()}) {
                    output.writeByte(parent.slot());
                    output.writeLong(parent.matureAt());
                    writeStrain(output, parent.strain());
                }
                output.writeDouble(birth.growth());
                output.writeDouble(birth.yield());
                output.writeDouble(birth.resistance());
                writeStrain(output, birth.baseline());
            }
        }
        return output.toByteArray();
    }

    /** 旧无架田取消未完成的接粉。原有实架从首次载入新规则开始等待。 */
    static CropFieldState field(byte[] bytes, CropBreeding breeding, long now) {
        return decode(bytes, (input, version) -> {
            if (version < 2 || version > FIELD) {
                throw new IllegalArgumentException("无法识别田块数据版本。");
            }
            boolean rack = input.readBoolean();
            long empty = input.readLong();
            long since = input.readLong();
            long due = version >= QUARTER_FIELD ? input.readLong() : -1;
            var plant = input.readBoolean() ? readPlant(input, breeding, input.readBoolean(), version) : null;
            if (version >= QUARTER_FIELD) {
                return new CropFieldState(rack, empty, since, due, plant);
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
                parents[i] = new CropParent(slot, parent, matureAt);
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
