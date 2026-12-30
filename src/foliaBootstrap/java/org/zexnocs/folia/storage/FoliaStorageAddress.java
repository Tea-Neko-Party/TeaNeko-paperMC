package org.zexnocs.folia.storage;

import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * #31 的单元定位。以服务器根相对路径跨主机复原，不持有加载中的世界或玩家。
 *
 * @param id 玩家 UUID 或世界 UUID
 * @param dimension 玩家档为空串，区块为实际维度键
 * @param chunkX 区块横坐标
 * @param chunkZ 区块纵坐标
 * @param relative 原生数据文件相对路径，以斜杠分隔
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
record FoliaStorageAddress(UUID id, String dimension, int chunkX, int chunkZ, String relative) {
    private static final Pattern KEY = Pattern.compile("[a-z0-9._-]+:[a-z0-9._/-]+");

    /** 不接受绝对路径、别名或把其他文件伪装为原生档案。实际目录的链接在 I/O 时核验。 */
    FoliaStorageAddress {
        var path = Path.of(relative);
        if (path.isAbsolute() || relative.startsWith("/") || relative.contains("\\") || relative.contains(":")
                || relative.contains("|") || relative.contains("#") || relative.chars().anyMatch(Character::isISOControl)
                || !relative.equals(portable(path.normalize())) || path.startsWith("..")) {
            throw new IllegalArgumentException("原生档案相对路径无效。");
        }
        if (dimension.isEmpty()) {
            if (chunkX != 0 || chunkZ != 0 || !relative.endsWith("/players/data/" + id + ".dat")) {
                throw new IllegalArgumentException("玩家档位置与玩家标识不符。");
            }
        } else if (!KEY.matcher(dimension).matches()
                || !relative.endsWith("/dimensions/" + dimension.replace(':', '/') + "/region/r."
                + (chunkX >> 5) + "." + (chunkZ >> 5) + ".mca")) {
            throw new IllegalArgumentException("区域文件与维度或区块坐标不符。");
        }
    }

    static String portable(Path path) {
        return path.toString().replace(path.getFileSystem().getSeparator(), "/");
    }

    /** @return 同一物理区块的所有箱桶共享同一单元 */
    String unit() {
        return player() ? "p1|" + id + "|" + relative
                : "c1|" + id + "|" + dimension + "|" + chunkX + "|" + chunkZ + "|" + relative;
    }

    boolean player() {
        return dimension.isEmpty();
    }

    /** 从持久证据还原，拒绝可能令同一物理位置拥有两个锁名的非规范写法。 */
    static FoliaStorageAddress parse(String unit) throws IOException {
        var parts = unit.split("\\|", -1);
        try {
            FoliaStorageAddress address;
            if (parts.length == 3 && parts[0].equals("p1")) {
                address = new FoliaStorageAddress(UUID.fromString(parts[1]), "", 0, 0, parts[2]);
            } else if (parts.length == 6 && parts[0].equals("c1")) {
                address = new FoliaStorageAddress(UUID.fromString(parts[1]), parts[2],
                        Integer.parseInt(parts[3]), Integer.parseInt(parts[4]), parts[5]);
            } else {
                throw new IOException("无法识别原生存储单元的版本或格式。");
            }
            if (!address.unit().equals(unit)) {
                throw new IOException("原生存储单元包含非规范身份。");
            }
            return address;
        } catch (IllegalArgumentException failure) {
            throw new IOException("原生存储单元身份损坏。", failure);
        }
    }

    /** @return 只允许实际服务器根内部的原生路径，目录重定向不能跨档案借用登记 */
    Path file(Path root) throws IOException {
        var path = root.resolve(relative);
        for (var current = path; !current.equals(root); current = current.getParent()) {
            if (current == null || Files.isSymbolicLink(current)) {
                throw new IOException("原生存储位置包含未授权的目录重定向。");
            }
        }
        if (Files.exists(path) && !path.toRealPath().equals(path)) {
            throw new IOException("原生存储实际位置与登记路径不符。");
        }
        return path;
    }

    /** 区块 NBT 自身没有世界 UUID，还需读取实际维度旁的 Paper 元数据。 */
    Path metadata(Path file) {
        return file.getParent().getParent().resolve("data/paper/metadata.dat");
    }

    /** 替换世界、维度或版本都不能沿用原档保护登记。 */
    void checkWorld(Path file) throws IOException {
        if (player()) {
            return;
        }
        var path = metadata(file);
        if (!path.toRealPath().equals(path)) {
            throw new IOException("维度元数据包含目录重定向。");
        }
        var root = NbtIo.readCompressed(path, NbtAccounter.create(16L << 20));
        if (!IntTag.valueOf(5023).equals(root.get("DataVersion"))
                || !(root.get("data") instanceof CompoundTag data)
                || !matches(data, "uuid", id)) {
            throw new IOException("维度档案的实际世界身份与保护登记不一致。");
        }
    }

    static boolean matches(CompoundTag tag, String key, UUID uuid) {
        var encoded = tag.getIntArray(key).orElse(null);
        return encoded != null && encoded.length == 4
                && ((long) encoded[0] << 32 | Integer.toUnsignedLong(encoded[1])) == uuid.getMostSignificantBits()
                && ((long) encoded[2] << 32 | Integer.toUnsignedLong(encoded[3])) == uuid.getLeastSignificantBits();
    }

    /**
     * 单元内精确实物身份。位置与持久键由拥有域提供，离线核验不需要业务代码。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.14.0
     */
    record Point(FoliaStorageAddress address, int x, int y, int z, String type, String sealKey,
                 String seal, String receiptKey) {
        Point {
            if (!KEY.matcher(receiptKey).matches()) {
                throw new IllegalArgumentException("原生回执键无效。");
            }
            if (address.player()) {
                if (x != 0 || y != 0 || z != 0 || !type.isEmpty() || !sealKey.isEmpty() || !seal.isEmpty()) {
                    throw new IllegalArgumentException("玩家档不能携带方块位置或封签。");
                }
            } else if (x >> 4 != address.chunkX || z >> 4 != address.chunkZ
                    || !("minecraft:chest".equals(type) || "minecraft:barrel".equals(type)
                    || "minecraft:hopper".equals(type))
                    || !KEY.matcher(sealKey).matches() || receiptKey.equals(sealKey)
                    || !UUID.fromString(seal).toString().equals(seal)) {
                throw new IllegalArgumentException("原生容器的区块、材质或封签无效。");
            }
        }

        /** 漏斗只准从五格之一取一件，箱桶仍只准收货。玩家档走独立的手槽校验。 */
        boolean accepts(FoliaStorageRequest request) {
            if (address.player() || !request.endpoint().equals("container:" + seal) || request.sample().isEmpty()) {
                return false;
            }
            if ("minecraft:hopper".equals(type)) {
                var slot = request.slots().getFirst();
                return request.slots().size() == 1 && slot.index() < 5 && slot.after() == slot.before() - 1;
            }
            return request.slots().stream().allMatch(slot -> slot.index() < 27 && slot.before() < slot.after());
        }

        FoliaStorageRequest.Target target() {
            var unit = address.unit();
            var suffix = address.player() ? receiptKey : x + "|" + y + "|" + z + "|" + type + "|"
                    + sealKey + "|" + seal + "|" + receiptKey;
            return new FoliaStorageRequest.Target(unit, unit + "#" + suffix);
        }

        /** 业务端点不可改用另一个物理单元的回执或方块。 */
        static Point parse(String unit, String identity) throws IOException {
            var address = FoliaStorageAddress.parse(unit);
            if (!identity.startsWith(unit + "#")) {
                throw new IOException("原生目标身份没有绑定本单元。");
            }
            var parts = identity.substring(unit.length() + 1).split("\\|", -1);
            try {
                Point point;
                if (address.player() && parts.length == 1) {
                    point = new Point(address, 0, 0, 0, "", "", "", parts[0]);
                } else if (!address.player() && parts.length == 7) {
                    point = new Point(address, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                            Integer.parseInt(parts[2]), parts[3], parts[4], parts[5], parts[6]);
                } else {
                    throw new IOException("原生实物的定位字段不完整。");
                }
                if (!point.target().identity().equals(identity)) {
                    throw new IOException("原生实物定位不规范。");
                }
                return point;
            } catch (IllegalArgumentException failure) {
                throw new IOException("原生实物的位置或封签损坏。", failure);
            }
        }
    }
}
