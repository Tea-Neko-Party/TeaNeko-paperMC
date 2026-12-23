package org.zexnocs.teaneko.mc.feature.breeding;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.UUID;
import java.util.function.Function;

/**
 * 直接编码区块和物品持久字段。两个入口各自携带格式版本，物种与性状只写稳定标识。
 * 不使用展示文本、枚举序号或服务端物品序列化作为选育数据。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.2.0
 */
final class CropData {
    private static final int SEED_VERSION = 1;
    private static final int FIELD_VERSION = 2;

    private CropData() {
    }

    /** 相同品系写入完全相同的字节，不写入田间状态和出生记录。 */
    static byte[] seed(CropStrain strain) {
        var output = ByteStreams.newDataOutput();
        output.writeByte(SEED_VERSION);
        writeStrain(output, strain);
        return output.toByteArray();
    }

    /** 未知、损坏或不属于该物品的品系不能降级为普通种苗。 */
    static CropStrain seed(byte[] bytes, NamespacedKey key, CropBreeding breeding) {
        var strain = decode(bytes, SEED_VERSION, input -> readStrain(input, breeding));
        if (!key.equals(strain.species())) {
            throw new IllegalArgumentException("种苗身份与保存的品系不一致。");
        }
        return strain;
    }

    /** 育种田单独保存搭架状态，植株另存是否具有自然出生记录。 */
    static byte[] field(CropFieldState state) {
        var output = ByteStreams.newDataOutput();
        output.writeByte(FIELD_VERSION);
        output.writeBoolean(state.supported());
        output.writeLong(state.emptySince());
        output.writeLong(state.pollenSince());
        var plant = state.plant();
        output.writeBoolean(plant != null);
        if (plant != null) {
            output.writeBoolean(plant.pedigree() != null);
            output.writeLong(plant.id().getMostSignificantBits());
            output.writeLong(plant.id().getLeastSignificantBits());
            output.writeLong(plant.plantedAt());
            writeStrain(output, plant.strain());
            var birth = plant.pedigree();
            if (birth != null) {
                writeParent(output, birth.first());
                writeParent(output, birth.second());
                output.writeDouble(birth.growth());
                output.writeDouble(birth.yield());
                output.writeDouble(birth.resistance());
                writeStrain(output, birth.baseline());
            }
        }
        return output.toByteArray();
    }

    /** 按当前田间格式还原植株，不依赖原版方块的朝向或开关状态。 */
    static CropFieldState field(byte[] bytes, CropBreeding breeding) {
        return decode(bytes, FIELD_VERSION, input -> {
            boolean supported = input.readBoolean();
            long emptySince = input.readLong();
            long pollenSince = input.readLong();
            var plant = input.readBoolean() ? readPlant(input, breeding, input.readBoolean()) : null;
            return new CropFieldState(supported, emptySince, pollenSince, plant);
        });
    }

    /** 旧双架用层数标记出生记录。原空单架从改土时才开始接粉，不追补升级前的等待。 */
    static CropFieldState legacyRack(byte[] bytes, CropBreeding breeding, long now) {
        return decode(bytes, 1, input -> {
            boolean crossed = input.readBoolean();
            long emptySince = input.readLong();
            long pollenSince = input.readLong();
            if (!crossed && pollenSince != -1) {
                throw new IllegalArgumentException("旧单架不能含有授粉计时。");
            }
            var plant = input.readBoolean() ? readPlant(input, breeding, crossed) : null;
            var restored = new CropFieldState(false, emptySince, pollenSince, plant);
            return !crossed && plant == null ? CropFieldState.empty(now) : restored;
        });
    }

    /** 两代格式的植株主体相同，自然出苗额外记录实际亲本和取整基准。 */
    private static CropPlant readPlant(ByteArrayDataInput input, CropBreeding breeding, boolean natural) {
        var id = new UUID(input.readLong(), input.readLong());
        long time = input.readLong();
        var strain = readStrain(input, breeding);
        CropPedigree birth = null;
        if (natural) {
            birth = new CropPedigree(readParent(input, breeding), readParent(input, breeding),
                    input.readDouble(), input.readDouble(), input.readDouble(), readStrain(input, breeding));
            if (!strain.species().equals(birth.baseline().species())
                    || !strain.genes().equals(birth.baseline().genes())) {
                throw new IllegalArgumentException("出生记录与植株物种或基因型不一致。");
            }
        }
        return new CropPlant(id, strain, time, birth);
    }

    private static <T> T decode(byte[] bytes, int version, Function<ByteArrayDataInput, T> read) {
        var source = new ByteArrayInputStream(bytes);
        var input = ByteStreams.newDataInput(source);
        try {
            if (input.readUnsignedByte() != version) {
                throw new IllegalArgumentException("无法识别作物数据版本。");
            }
            T value = read.apply(input);
            if (source.available() != 0) {
                throw new IllegalArgumentException("作物数据包含多余字段。");
            }
            return value;
        } catch (IllegalStateException failure) {
            throw new IllegalArgumentException("作物持久数据不完整。", failure);
        }
    }

    private static void writeParent(ByteArrayDataOutput output, CropParent parent) {
        output.writeByte(parent.slot());
        output.writeLong(parent.matureAt());
        writeStrain(output, parent.strain());
    }

    private static CropParent readParent(ByteArrayDataInput input, CropBreeding breeding) {
        int slot = input.readUnsignedByte();
        long time = input.readLong();
        return new CropParent(slot, readStrain(input, breeding), time);
    }

    private static void writeStrain(ByteArrayDataOutput output, CropStrain strain) {
        output.writeUTF(strain.species().asString());
        output.writeByte(strain.growth());
        output.writeByte(strain.yield());
        output.writeByte(strain.resistance());
        output.writeUTF(strain.genes().notation());
        output.writeInt(strain.traits().size());
        strain.traits().forEach((name, value) -> {
            output.writeUTF(name);
            output.writeByte(value);
        });
    }

    /** 逐项核对物种声明，不丢弃未知性状，不用初始值补齐残缺品系。 */
    private static CropStrain readStrain(ByteArrayDataInput input, CropBreeding breeding) {
        var key = NamespacedKey.fromString(input.readUTF());
        if (key == null) {
            throw new IllegalArgumentException("持久化的作物标识无效。");
        }
        var definitions = breeding.species(key).traits();
        int growth = input.readUnsignedByte();
        int yield = input.readUnsignedByte();
        int resistance = input.readUnsignedByte();
        var genes = CropGenes.parse(input.readUTF());
        if (input.readInt() != definitions.size()) {
            throw new IllegalArgumentException("保存的性状数量与物种不符：" + key);
        }
        var traits = new HashMap<String, Integer>();
        for (int i = 0; i < definitions.size(); i++) {
            String name = input.readUTF();
            if (!definitions.containsKey(name) || traits.putIfAbsent(name, input.readUnsignedByte()) != null) {
                throw new IllegalArgumentException("保存的性状未知或重复：" + name);
            }
        }
        return new CropStrain(key, growth, yield, resistance, traits, genes);
    }
}
