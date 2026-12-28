package org.zexnocs.teaneko.mc.core.npc;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcDefinition;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord;
import org.zexnocs.teaneko.mc.core.npc.api.IFoliaNpcRole;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcModel;
import org.zexnocs.teaneko.view.ViewAssets;
import org.zexnocs.teaneko.view.ViewCatalog;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 将声明、处理器和本地化文本一次装配成只读目录。资产的缺失只影响外观，不能改变档案和交互身份。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
record FoliaNpcCatalog(FoliaMessages messages, Map<String, Role> roles) {
    private static final String CATALOG = "assets/teaneko/npc/catalog.json";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .build();

    /** 新目录在全部声明核对完成后才可发布，运行中重载失败保留上一份。 */
    static FoliaNpcCatalog load(Path directory, List<IFoliaNpcRole> handlers, Logger logger, boolean reload) {
        var texts = new HashMap<String, FoliaMessages>();
        var common = FoliaMessages.load(directory, "npc");
        texts.put("npc", common);
        var models = models(logger, reload);
        var result = new HashMap<String, Role>();
        for (var handler : handlers) {
            var definition = handler.definition();
            var messages = texts.computeIfAbsent(definition.bundle(), bundle -> FoliaMessages.load(directory, bundle));
            var name = messages.text(definition.nameKey());
            if (name.isBlank()) {
                throw new IllegalArgumentException("NPC 名牌不能为空，类型为 " + definition.type());
            }
            var model = definition.model() == null ? null : models.get(definition.model());
            if (definition.model() != null && model == null) {
                if (reload) {
                    throw new IllegalArgumentException("没有找到 NPC 模型 " + definition.model());
                }
                logger.warning("NPC 模型缺失，本轮使用原生人形，模型键为 " + definition.model());
            }
            var role = new Role(definition, handler, messages, name, model);
            if (result.putIfAbsent(definition.type(), role) != null) {
                throw new IllegalArgumentException("NPC 角色类型重复注册：" + definition.type());
            }
        }
        return new FoliaNpcCatalog(common, Map.copyOf(result));
    }

    /** 校验目录自身摘要和每个姿势的物品定义。服务端不需要解包客户端图集。 */
    private static Map<String, FoliaNpcModel> models(Logger logger, boolean reload) {
        try (var input = FoliaNpcCatalog.class.getResourceAsStream("/" + CATALOG);
             var index = FoliaNpcCatalog.class.getResourceAsStream("/" + ViewAssets.FILE)) {
            if (input == null || index == null) {
                throw new IllegalArgumentException("缺少 NPC 目录或资源清单。");
            }
            var hashes = ViewAssets.read(index.readAllBytes()).hashes();
            var bytes = input.readAllBytes();
            if (!ViewCatalog.digest(bytes).equals(hashes.get(CATALOG))) {
                throw new IllegalArgumentException("NPC 目录与当前资源清单不一致。");
            }
            var root = JSON.readTree(bytes);
            if (!root.path("format").isInt() || root.path("format").asInt() != 1
                    || !root.path("models").isObject()) {
                throw new IllegalArgumentException("不支持的 NPC 模型目录格式。");
            }
            var models = new HashMap<String, FoliaNpcModel>();
            for (var entry : root.path("models").properties()) {
                var model = JSON.treeToValue(entry.getValue(), FoliaNpcModel.class);
                requireItem(hashes, model.still());
                for (var clip : model.clips().values()) {
                    for (var frame : clip.frames()) {
                        requireItem(hashes, frame.itemModel());
                    }
                }
                models.put(entry.getKey(), model);
            }
            return models;
        } catch (IOException | RuntimeException failure) {
            if (reload) {
                throw new IllegalStateException("NPC 模型重载失败，保留上次目录。", failure);
            }
            logger.log(Level.WARNING, "NPC 模型校验失败，本轮保留原生人形。", failure);
            return Map.of();
        }
    }

    private static void requireItem(Map<String, String> hashes, String key) {
        if (!hashes.containsKey("assets/" + key.replace(":", "/items/") + ".json")) {
            throw new IllegalArgumentException("NPC 姿势缺少物品定义：" + key);
        }
    }

    /** 同名类型不能把旧实例悄悄解释为另一版声明。 */
    Role require(FoliaNpcRecord record) {
        var role = roles.get(record.type());
        if (role == null || record.definitionVersion() != role.definition().version()
                || !role.definition().follows() && record.mode() == FoliaNpcRecord.Mode.FOLLOW
                || role.definition().model() == null && record.look() == FoliaNpcRecord.Look.MODEL) {
            throw new IllegalStateException("NPC 档案与本次声明不兼容：" + record.name());
        }
        return role;
    }

    /**
     * 同一目录内的处理器、名牌、动作文本和姿势必须来自同一轮装配。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Role(FoliaNpcDefinition definition, IFoliaNpcRole handler, FoliaMessages messages,
                String displayName, @Nullable FoliaNpcModel model) {
    }
}
