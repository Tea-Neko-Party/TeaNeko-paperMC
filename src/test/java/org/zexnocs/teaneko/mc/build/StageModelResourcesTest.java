package org.zexnocs.teaneko.mc.build;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModels;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.view.ViewCatalog;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 分开扫描作物和承载它的上层声明，核对原版入口、网格以及可选客户端对同一派生阶段的解释。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class StageModelResourcesTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String SOURCE = "field:crops";
    private static final String TARGET = "pots:plants";
    private static final String GEOMETRY = """
            {
              "textures": {"particle": "#layer0"},
              "elements": [
                {
                  "from": [0, 0, 2], "to": [16, 20, 14],
                  "rotation": {"origin": [6, 8, 12], "axis": "y", "angle": 45},
                  "faces": {"north": {"texture":"#layer0", "uv":[0, 1, 14, 15]}}
                },
                {
                  "from": [7, -2, 0], "to": [9, 6, 16],
                  "faces": {"south": {"texture":"#layer0", "uv":[1, 0, 15, 16]}}
                }
              ]
            }
            """;

    @TempDir
    Path root;

    @Test
    void separateDeclarationsProduceTheSamePairOfEntriesInEitherOrder() throws Exception {
        sources(GEOMETRY);
        var first = generate("first", Planter.class, Crop.class);
        var second = generate("second", Crop.class, Planter.class);
        var gridFile = "assets/teaneko/items/render/grid_1.json";
        for (String output : List.of(FoliaGridModel.FILE, ViewCatalog.FILE, gridFile)) {
            assertEquals(-1L, Files.mismatch(first.resolve(output), second.resolve(output)), output);
        }
        var pack = JSON.readTree(first.resolve("pack.mcmeta").toFile()).get("pack");
        assertEquals(JSON.valueToTree(List.of(97, 1)), pack.get("min_format"));
        assertEquals(pack.get("min_format"), pack.get("max_format"));
        var catalog = JSON.readValue(first.resolve(ViewCatalog.FILE).toFile(), ViewCatalog.class);
        var table = JSON.readValue(first.resolve(FoliaGridModel.FILE).toFile(), FoliaGridModel[].class);
        var cases = JSON.readTree(first.resolve(gridFile).toFile()).at("/model/models/1/cases");
        assertEquals(ViewCatalog.FORMAT, catalog.format());
        // 六个田间阶段与一个静态部件中，只有来源目录下的四个阶段可以派生。
        assertEquals(11, table.length);
        assertEquals(table.length, catalog.models().size());
        assertFalse(Files.exists(first.resolve("assets/pots/textures")));
        for (String shape : List.of("grain/plain", "grain/twin")) {
            var form = FoliaItemModelUtils.derived(NamespacedKey.fromString(SOURCE + "/" + shape),
                    NamespacedKey.fromString(SOURCE), NamespacedKey.fromString(TARGET));
            assertEquals(TARGET + "/" + shape, form.asString());
            for (int stage = 0; stage < 2; stage++) {
                String path = shape + "/" + stage;
                var modelKey = FoliaItemModelUtils.stage(form, stage);
                var key = new ViewCatalog.Key(form.asString(), stage, true, 0, 0);
                var expected = new ViewCatalog.Model(key, modelKey.asString(), 9f / 16, ViewCatalog.ITEM);
                int index = catalog.models().indexOf(expected);
                assertTrue(index >= 0, expected.toString());
                var grid = table[index];
                assertTrue(grid.detail());
                assertEquals(modelKey.asString(), grid.model());
                assertEquals(grid.model(), grid.source());
                assertEquals(expected.lift(), grid.lift());
                var branch = cases.get(index + 1);
                assertEquals(grid.code(), branch.get("when").asString());
                assertEquals(expected.lift(), branch.at("/model/transformation/7").asDouble());
                String asset = "pots:item/plants/" + path;
                assertEquals(asset, branch.at("/model/model").asString());
                var entry = first.resolve("assets/pots/items/plants/" + path + ".json");
                var definition = first.resolve("assets/pots/models/item/plants/" + path + ".json");
                var item = JSON.readTree(entry.toFile()).get("model");
                assertEquals("minecraft:model", item.get("type").asString());
                assertEquals(asset, item.get("model").asString());
                for (var file : List.of(entry, definition)) {
                    assertEquals(-1L, Files.mismatch(file, second.resolve(first.relativize(file))));
                }
                checkGeometry(first, path, definition);
            }
        }
    }

    /** 在模板、田间模型和派生模型间分别比对像素、纹理键、几何原点和旋转。 */
    private void checkGeometry(Path output, String path, Path definition) throws IOException {
        var texture = Path.of("assets/field/textures/item/crops/" + path + ".png");
        assertEquals(-1L, Files.mismatch(root.resolve(texture), output.resolve(texture)));
        var field = JSON.readTree(output.resolve("assets/field/models/item/crops/" + path + ".json").toFile());
        var plant = JSON.readTree(definition.toFile());
        assertEquals(JSON.readTree(GEOMETRY).get("elements"), field.get("elements"));
        assertEquals("field:item/crops/" + path, field.at("/textures/layer0").asString());
        assertEquals(field.get("textures"), plant.get("textures"));
        assertEquals(JSON.valueToTree(List.of(4d, 0d, 5d)), plant.at("/elements/0/from"));
        assertEquals(JSON.valueToTree(List.of(12d, 10d, 11d)), plant.at("/elements/0/to"));
        assertEquals(JSON.valueToTree(List.of(7d, 4d, 10d)), plant.at("/elements/0/rotation/origin"));
        assertEquals("y", plant.at("/elements/0/rotation/axis").asString());
        assertEquals(45, plant.at("/elements/0/rotation/angle").asInt());
        assertEquals(JSON.valueToTree(List.of(7.5, -1d, 4d)), plant.at("/elements/1/from"));
        assertEquals(JSON.valueToTree(List.of(8.5, 3d, 12d)), plant.at("/elements/1/to"));
        assertFalse(plant.at("/elements/1").has("rotation"));
        for (int part = 0; part < 2; part++) {
            var faces = "/elements/" + part + "/faces";
            assertEquals(field.at(faces), plant.at(faces));
        }
    }

    @Test
    void missingOriginalOrAttemptToDeriveAgainFails() throws Exception {
        sources(GEOMETRY);
        var missing = assertThrows(IllegalArgumentException.class, () -> generate("missing", Planter.class));
        assertTrue(missing.getMessage().contains(SOURCE));
        var recursive = assertThrows(IllegalArgumentException.class,
                () -> generate("recursive", Crop.class, Planter.class, Recursive.class));
        assertTrue(recursive.getMessage().contains(TARGET));
        var source = NamespacedKey.fromString(SOURCE);
        var target = NamespacedKey.fromString(TARGET);
        for (String outside : List.of(SOURCE, "other:crops/grain", "field:crops_extra/grain")) {
            assertThrows(IllegalArgumentException.class,
                    () -> FoliaItemModelUtils.derived(NamespacedKey.fromString(outside), source, target));
        }
    }

    @Test
    void rejectsDuplicateTargetsInvalidDeclarationsAndExistingItems() throws Exception {
        sources(GEOMETRY);
        for (var request : Invalid.class.getDeclaredAnnotation(FoliaViewModels.class).value()) {
            var grid = new GridModelResources();
            assertThrows(IllegalArgumentException.class,
                    () -> grid.bind(Invalid.class, request, Set.of(), 0, Set.of()), request.toString());
        }
        var duplicate = assertThrows(IllegalArgumentException.class,
                () -> generate("duplicate", Planter.class, Crop.class, Oversized.class));
        assertTrue(duplicate.getMessage().contains(TARGET));
        texture("pots", "plants/grain/plain/0");
        var collision = assertThrows(IllegalArgumentException.class,
                () -> generate("collision", Crop.class, Planter.class));
        assertTrue(collision.getMessage().contains(TARGET + "/grain/plain/0"));
        assertFalse(Files.exists(root.resolve("collision")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"origin\": 4,", "\"origin\": [8, 2],", "\"origin\": [8, null, 8],"})
    void invalidRotationOriginIsRejectedWithTheSource(String origin) throws Exception {
        sources(GEOMETRY.replace("\"origin\": [6, 8, 12],", origin));
        var error = assertThrows(IllegalArgumentException.class, () -> generate("bad", Crop.class, Planter.class));
        assertTrue(error.getMessage().contains("grain/plain/0"), error.getMessage());
    }

    @Test
    void scaleCannotMoveGeometryOutsideTheSupportedRange() throws Exception {
        sources(GEOMETRY);
        var error = assertThrows(IllegalArgumentException.class, () -> generate("bad", Crop.class, Oversized.class));
        assertTrue(error.getMessage().contains("grain/plain/0"), error.getMessage());
    }

    private void sources(String geometry) throws IOException {
        var template = root.resolve("assets/field/models/templates/rows.json");
        Files.createDirectories(template.getParent());
        Files.writeString(template, geometry);
        for (String shape : List.of("crops/grain/plain", "crops/grain/twin", "crops_extra/grain")) {
            texture("field", shape);
            texture("field", shape + "/0");
            texture("field", shape + "/1");
        }
        texture("field", "crops/still/0");
    }

    private void texture(String namespace, String key) throws IOException {
        var file = root.resolve("assets/" + namespace + "/textures/item/" + key + ".png");
        Files.createDirectories(file.getParent());
        var texture = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        texture.setRGB(0, 0, 0xFF000000 | key.hashCode());
        assertTrue(ImageIO.write(texture, "png", file.toFile()));
    }

    /** 每个声明单独提供编译目录，用命令行参数控制真实扫描顺序。 */
    private Path generate(String name, Class<?>... declarations) throws Exception {
        var output = root.resolve(name);
        var args = new ArrayList<>(List.of(root.resolve("assets").toString(), output.toString(), "97.1"));
        for (var type : declarations) {
            String file = type.getName().replace('.', '/') + ".class";
            var folder = root.resolve(name + "-classes-" + args.size());
            var copy = folder.resolve(file);
            Files.createDirectories(copy.getParent());
            try (var stream = type.getResourceAsStream("/" + file)) {
                assertNotNull(stream);
                Files.copy(stream, copy);
            }
            args.add(folder.toString());
        }
        TeaNekoResourcePackGenerator.main(args.toArray(String[]::new));
        return output;
    }

    /**
     * 同一作物的两个形态和一个目录前缀相似的形态。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "field:crops/grain/plain", variants = {"field:crops/grain/twin", "field:crops_extra/grain"},
            stages = 2, stageTemplate = "field:rows")
    @FoliaViewModel(lift = 15f / 16)
    private record Crop(NamespacedKey key) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            throw new AssertionError("构建期间不得创建运行时物品。");
        }
    }

    /**
     * 同目录数字结尾的静态部件不能被当作作物阶段。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaViewModels({
            @FoliaViewModel(value = "field:crops/still/0", detail = true),
            @FoliaViewModel(stageSource = SOURCE, stageTarget = TARGET, stageScale = 0.5, detail = true, lift = 9f / 16)
    })
    private static final class Planter {
    }

    /**
     * 不能把本次构建派生出的结果再次用作来源。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaViewModel(stageSource = TARGET, stageTarget = "pots:second", detail = true)
    private static final class Recursive {
    }

    /**
     * 比例本身为正，但最高点缩放后超出合法坐标。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaViewModel(stageSource = SOURCE, stageTarget = TARGET, stageScale = 2, detail = true)
    private static final class Oversized {
    }

    /**
     * 单独核对互斥声明、无效比例与错误目录。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaViewModels({
            @FoliaViewModel(stageSource = SOURCE, stageTarget = TARGET),
            @FoliaViewModel(stageSource = SOURCE, stageTarget = SOURCE, detail = true),
            @FoliaViewModel(stageSource = SOURCE, stageTarget = "pots:../bad", detail = true),
            @FoliaViewModel(stageSource = SOURCE, stageTarget = TARGET, detail = true, stageScale = 0),
            @FoliaViewModel(stageSource = SOURCE, stageTarget = TARGET, detail = true, stageScale = Double.NaN),
            @FoliaViewModel(stageSource = SOURCE, stageTarget = TARGET, detail = true, value = "pots:static"),
            @FoliaViewModel(stageSource = SOURCE, stageTarget = TARGET, detail = true, template = "field:rows")
    })
    private static final class Invalid {
    }
}
