package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.view.ViewCatalog.Role;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 启动时一次性装入随插件生成的模型表。单格、组合和临时展示均使用同一高度和朝向。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
final class FoliaDisplayAtlas {
    private final Map<Key, Entry> entries;
    private final Map<String, List<Entry>> connections;
    private final String digest;

    /**
     * 选择键区分上层与基础层，同一模型可同时用于两种位置。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.7.0
     */
    private record Key(NamespacedKey model, boolean detail, FoliaViewRotation rotation) {
    }

    /**
     * 同一声明提供原版短码和客户端目录下标，角色限制部件可以使用的槽位。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.3.2
     * @version MC-1.14.0
     */
    record Entry(String code, FoliaDisplayImage image, int model, Role role) {
        /** @return 原版组合入口的短码，缺件时显式写入空槽 */
        static String codeOf(@Nullable Entry entry) {
            return entry == null ? FoliaGridModel.EMPTY : entry.code();
        }

        /** @return 客户端目录下标，缺件时为 −1 */
        static int modelOf(@Nullable Entry entry) {
            return entry == null ? -1 : entry.model();
        }
    }

    /**
     * 同一上层实例占用的三个位置。更新必须整体替换，避免沿用之前的附属件。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Upper(@Nullable Entry detail, @Nullable Entry extraA, @Nullable Entry extraB) {
        static final Upper EMPTY = new Upper(null, null, null);

        /** 单格装饰共用一个上层物品，抬升已由各自的选择分支给出。 */
        @Nullable FoliaDisplayImage image() {
            if (detail == null) {
                return null;
            }
            if (detail.role() == Role.NORMAL) {
                return detail.image();
            }
            var codes = List.of(detail.code(), Entry.codeOf(extraA), Entry.codeOf(extraB));
            return new FoliaDisplayImage(FoliaGridSize.DETAIL_ITEM, Material.PAPER, 0,
                    FoliaViewRotation.NONE, 0, 0, codes);
        }
    }

    /** 启动时校验构建产物，拒绝用不完整的选择表绘制世界。 */
    FoliaDisplayAtlas() {
        digest = FoliaItemModelUtils.readPackDigest();
        try (var source = FoliaDisplayAtlas.class.getResourceAsStream("/" + FoliaGridModel.FILE)) {
            if (source == null) {
                throw new IllegalStateException("插件缺少组合模型表，请重新构建插件和资源包。");
            }
            var table = new HashMap<Key, Entry>();
            var linked = new HashMap<String, TreeMap<Integer, Entry>>();
            var codes = new HashSet<String>();
            for (var row : JsonMapper.shared().readValue(source, FoliaGridModel[].class)) {
                var model = FoliaItemModelUtils.parse(row.model(), FoliaGridModel.FILE);
                var sourceKey = FoliaItemModelUtils.parse(row.source(), FoliaGridModel.FILE);
                var key = new Key(sourceKey, row.detail(), row.rotation());
                var image = new FoliaDisplayImage(model, row.carrier(), row.lift(), row.rotation(), 0, 0, List.of());
                if (row.code().isBlank() || row.code().equals(FoliaGridModel.EMPTY) || !codes.add(row.code())) {
                    throw new IllegalStateException("组合模型短码重复或无效：" + row.model());
                }
                // 两份表由同一轮构建顺序生成，下标独立于组合物品的短码格式。
                var entry = new Entry(row.code(), image, codes.size() - 1, row.role());
                if (row.links() == 0) {
                    if (!sourceKey.equals(model) || table.putIfAbsent(key, entry) != null) {
                        throw new IllegalStateException("组合模型重复或声明不一致：" + row.model());
                    }
                    if (row.aliases().isEmpty()) {
                        continue;
                    }
                }
                var base = table.get(key);
                if (base == null || row.detail()) {
                    throw new IllegalStateException("连片外观缺少基础模型：" + row.source());
                }
                var variants = linked.computeIfAbsent(base.code(), ignored -> new TreeMap<>(Map.of(0, base)));
                if (row.links() != 0 && variants.putIfAbsent(row.links(), entry) != null) {
                    throw new IllegalStateException("连片模型边缘编号重复：" + row.model());
                }
                for (int alias : row.aliases()) {
                    if (variants.putIfAbsent(alias, entry) != null) {
                        throw new IllegalStateException("连片模型别名重复：" + row.model() + "，编号 " + alias);
                    }
                }
            }
            var index = new HashMap<String, List<Entry>>();
            linked.forEach((code, variants) -> {
                int count = variants.size();
                if (variants.firstKey() != 0 || variants.lastKey() != count - 1
                        || count != FoliaGridModel.DIAGONAL + 1 && count != FoliaGridModel.EIGHT_WAY_VARIANTS) {
                    throw new IllegalStateException("连片模型边缘组合不完整：" + code);
                }
                index.put(code, List.copyOf(variants.values()));
            });
            entries = Map.copyOf(table);
            connections = Map.copyOf(index);
        } catch (IOException failure) {
            throw new UncheckedIOException("无法读取插件中的组合模型表。", failure);
        }
    }

    /** 仅已声明相邻外观的基础层拥有连接表。 */
    List<Entry> connections(Entry base) {
        return connections.getOrDefault(base.code(), List.of());
    }

    String digest() {
        return digest;
    }

    /** 空位只由显式移除产生。业务引用未知外观时保留错误上下文。 */
    Entry resolve(NamespacedKey model, boolean detail, FoliaViewRotation rotation) {
        var entry = entries.get(new Key(model, detail, rotation));
        if (entry == null) {
            throw new IllegalArgumentException("未登记展示模型：" + model + "，上层=" + detail + "，旋转=" + rotation);
        }
        return entry;
    }

    /** 附属件只接受对应槽位的静态模型，不能借用普通上层或另一侧部件的短码。 */
    @Nullable Entry extra(@Nullable NamespacedKey model, Role role) {
        if (model == null) {
            return null;
        }
        var entry = resolve(model, true, FoliaViewRotation.NONE);
        if (entry.role() != role) {
            throw new IllegalArgumentException("展示附属件与槽位不符：" + model + "，要求 " + role);
        }
        return entry;
    }
}
