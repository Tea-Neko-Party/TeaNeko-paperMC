package org.zexnocs.teaneko.mc.core.menu.template;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 处理菜单 JSON 的格式、文件名校验和带版本检查的原子替换。仅由模板服务在异步队列中调用。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
final class FoliaMenuTemplateFiles {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    private FoliaMenuTemplateFiles() {
    }

    /**
     * @param directory 已创建的模板目录
     * @return 所有文件都通过校验后的模板表
     * @throws IOException 无法读取目录或模板文件
     * @throws IllegalArgumentException 文件格式错误、标识重复或文件名不匹配
     */
    static Map<String, FoliaMenuTemplate> readAll(Path directory) throws IOException {
        var templates = new HashMap<String, FoliaMenuTemplate>();
        try (var paths = Files.newDirectoryStream(directory, "*.json")) {
            for (Path path : paths) {
                FoliaMenuTemplate template = read(path);
                String expected = template.id() + ".json";
                if (!path.getFileName().toString().equals(expected)) {
                    throw new IllegalArgumentException("模板 ID 与文件名不一致：" + path.getFileName());
                }
                if (templates.putIfAbsent(template.id(), template) != null) {
                    throw new IllegalArgumentException("重复的菜单模板 ID：" + template.id());
                }
            }
        }
        return templates;
    }

    /**
     * 在同一目录写好临时文件，检查磁盘版本和服务生命周期后再替换目标。
     *
     * @param directory 模板目录
     * @param template 待保存的完整模板
     * @param expected 编辑开始时的版本，新建时为空
     * @param beforeCommit 替换前由服务确认本次操作仍属于当前生命周期
     * @throws IOException 读写或原子替换失败
     * @throws IllegalStateException 磁盘内容已改变
     */
    static void save(Path directory, FoliaMenuTemplate template, @Nullable FoliaMenuTemplate expected,
                     Runnable beforeCommit) throws IOException {
        Path target = directory.resolve(template.id() + ".json");
        Path temporary = Files.createTempFile(directory, ".menu-", ".tmp");
        try {
            Files.write(temporary, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(template));
            FoliaMenuTemplate actual = Files.exists(target) ? read(target) : null;
            if (!Objects.equals(actual, expected)) {
                throw new IllegalStateException("菜单模板已被其他编辑者或外部文件修改，请重新打开后编辑："
                        + template.id());
            }
            beforeCommit.run();
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** 仅接收直接位于模板目录的普通文件，未指定行数时使用默认六行。 */
    private static FoliaMenuTemplate read(Path path) throws IOException {
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path)) {
            throw new IllegalArgumentException("菜单模板必须是普通文件：" + path.getFileName());
        }
        try (var stream = Files.newInputStream(path)) {
            JsonNode node = MAPPER.readTree(stream);
            if (!(node instanceof ObjectNode object)) {
                throw new IllegalArgumentException("菜单模板文件必须包含一个 JSON 对象：" + path.getFileName());
            }
            if (!object.has("rows")) {
                object.put("rows", FoliaMenu.DEFAULT_ROWS);
            }
            return MAPPER.treeToValue(object, FoliaMenuTemplate.class);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("菜单模板文件无效：" + path.getFileName(), exception);
        }
    }
}
