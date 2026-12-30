package org.zexnocs.teaneko.mc.build;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSeedAppearance;
import org.zexnocs.teaneko.view.ViewAssets;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 生成客户端资源包的描述、模型、NPC 姿势目录与最终贴图。所有源素材都只读，Gradle 只打包生成目录。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
public final class TeaNekoResourcePackGenerator {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private TeaNekoResourcePackGenerator() {
    }

    /**
     * @param args 依次为源 assets 目录、生成目录、格式版本、可重复的 --npc=工程路径、--element=原画目录和生产类目录
     * @throws IllegalArgumentException 资源包参数、贴图路径、物品声明或 NPC 源件无效
     * @throws IOException 无法读取资源或写入生成目录
     * @throws ClassNotFoundException 无法加载生产类
     */
    public static void main(String[] args) throws IOException, ClassNotFoundException {
        if (args.length < 4) {
            throw new IllegalArgumentException("生成资源包需要贴图目录、输出目录、格式版本和生产类目录。");
        }
        if (!args[2].matches("[0-9]+\\.[0-9]+")) {
            throw new IllegalArgumentException("资源包格式版本必须为主版本.次版本：" + args[2]);
        }
        var format = Arrays.stream(args[2].split("\\.")).map(Integer::valueOf).toList();
        var skins = new MenuSkinResources();
        var models = ItemModelResources.read(JSON, Path.of(args[0]), skins);
        var grids = new GridModelResources();
        var stages = new LinkedHashMap<NamespacedKey, Path>();
        var menuIcons = new MenuIconResources();
        var prints = new LinkedHashMap<NamespacedKey, ItemIconTemplate>();
        var projects = new ArrayList<Path>();
        int firstClass = 3;
        while (firstClass < args.length && args[firstClass].startsWith("--npc=")) {
            projects.add(Path.of(args[firstClass++].substring("--npc=".length())));
        }
        Path elementArt = null;
        if (firstClass < args.length && args[firstClass].startsWith("--element=")) {
            elementArt = Path.of(args[firstClass++].substring("--element=".length()));
        }
        if (firstClass == args.length) {
            throw new IllegalArgumentException("生成资源包缺少生产类目录。");
        }
        for (int index = firstClass; index < args.length; index++) {
            var classes = TeaNekoClassScanner.scan(Path.of(args[index]), true);
            models.validateBindings(classes, stages, prints, grids, menuIcons);
        }

        Map<String, Object> documents = new TreeMap<>();
        var description = FoliaMessages.bundled("render").text("render.teaneko.pack.description");
        documents.put("pack.mcmeta", Map.of("pack", Map.of(
                "description", description, "min_format", format, "max_format", format)));
        models.addModels(JSON, documents, stages);
        menuIcons.addModels(documents);
        var files = new TreeMap<String, byte[]>();
        models.addTextures(files, prints, stages);
        if (elementArt != null) {
            ElementSeedResources.generate(elementArt, documents, files);
            for (var part : ElementSeedAppearance.parts()) {
                grids.decoration(part.key(), part.role(), 15f / 16);
            }
        }
        grids.addModels(documents);
        skins.generate(documents, files);
        NpcModelResources.generate(projects, documents, files);
        for (var entry : documents.entrySet()) {
            files.put(entry.getKey(), (JSON.writeValueAsString(entry.getValue()) + "\n").getBytes(StandardCharsets.UTF_8));
        }
        files.put(ViewAssets.FILE, ViewAssets.index(files));
        writePack(Path.of(args[1]), files);
        System.out.println("已校验并生成资源包，包含 " + models.textures().size()
                + " 个普通物品模型，其中 " + models.geometry().size() + " 个单独定义手持姿势或几何，"
                + stages.size() + " 个复用几何模板，" + prints.size() + " 个套印图标。另转换 "
                + projects.size() + " 个 NPC 模型工程。");
    }

    /**
     * 所有声明校验和套印成功后才写入生成目录。贴图被删除或改名时，清理失去来源的模型与贴图。
     *
     * @param output 供 Gradle 独占的资源包生成目录
     * @param entries 本次应输出的全部文件
     * @throws IOException 文件无法写入或陈旧文档无法移除
     */
    private static void writePack(Path output, Map<String, byte[]> entries) throws IOException {
        for (var entry : entries.entrySet()) {
            Path target = output.resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.write(target, entry.getValue());
        }
        Path assets = output.resolve("assets");
        if (Files.isDirectory(assets)) {
            try (var files = Files.walk(assets)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    String name = output.relativize(file).toString().replace(File.separatorChar, '/');
                    if ((name.endsWith(".json") || name.endsWith(".png")) && !entries.containsKey(name)) {
                        Files.delete(file);
                    }
                }
            }
        }
    }
}
