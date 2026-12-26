package org.zexnocs.teaneko.mc.build;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.support.GenericApplicationContext;
import org.zexnocs.teaneko.core.scanner.ClassScanner;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.FoliaMenuIcons;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModels;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.view.ViewAssets;
import org.zexnocs.teaneko.view.ViewCatalog;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 在临时源目录中执行构建入口，检查生产类发现、资源路径、生成文档和重复构建结果。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class TeaNekoResourcePackGeneratorTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String FRAME = """
            {
              "textures": {"layer0": "icons:item/rack"},
              "elements": [{
                "from": [0, -1, 7], "to": [16, 21, 9],
                "faces": {"south": {"uv": [0, 0, 16, 4], "texture": "#layer0"}}
              }]
            }
            """;
    @TempDir
    Path root;

    @Test
    void generatesVanillaModelsAcrossNamespacesAndFindsNestedDefinitions() throws Exception {
        includeDefinition(NestedDefinition.class);
        writeTexture("icons/textures/item/shared/test.png");
        writeTexture("other/textures/item/shared/test.png");
        writeTexture("other/textures/item/plain.png");
        generate();

        var pack = JSON.readTree(root.resolve("output/pack.mcmeta").toFile()).get("pack");
        assertEquals(JSON.valueToTree(List.of(97, 1)), pack.get("min_format"));
        assertEquals(pack.get("min_format"), pack.get("max_format"));
        for (String namespace : List.of("icons", "other")) {
            Path assets = root.resolve("output/assets").resolve(namespace);
            String model = namespace + ":item/shared/test";
            var item = JSON.readTree(assets.resolve("items/shared/test.json").toFile());
            assertEquals("minecraft:model", item.at("/model/type").asString());
            assertEquals(model, item.at("/model/model").asString());
            var definition = JSON.readTree(assets.resolve("models/item/shared/test.json").toFile());
            assertEquals("minecraft:item/generated", definition.get("parent").asString());
            assertEquals(model, definition.at("/textures/layer0").asString());
        }
        assertTrue(Files.isRegularFile(root.resolve("output/assets/other/items/plain.json")));
        assertFalse(Files.exists(root.resolve("assets/icons/items")));
        var index = ViewAssets.read(Files.readAllBytes(root.resolve("output").resolve(ViewAssets.FILE)));
        assertFalse(index.hashes().containsKey("pack.mcmeta"));
        assertFalse(index.hashes().containsKey(FoliaGridModel.FILE));
        for (var asset : index.hashes().entrySet()) {
            assertEquals(asset.getValue(), ViewCatalog.digest(Files.readAllBytes(
                    root.resolve("output").resolve(asset.getKey()))));
        }
        assertTrue(index.hashes().containsKey("assets/icons/textures/item/shared/test.png"));
        assertTrue(index.hashes().containsKey("assets/other/items/plain.json"));
    }

    @Test
    void fullAssetIdentityChangesWithNonWorldFilesAndRejectsTruncatedOrAmbiguousInput() {
        String image = "assets/teaneko/textures/gui/menu/field.png";
        String font = "assets/teaneko/font/menu/field.json";
        var a = new byte[]{1};
        var b = new byte[]{2};
        var index = ViewAssets.index(Map.of(image, a, font, b));
        assertArrayEquals(index, ViewAssets.index(Map.of("pack.mcmeta", b, font, b, image, a)));
        var original = ViewAssets.read(index);
        assertNotEquals(original.fingerprint(), ViewAssets.read(ViewAssets.index(Map.of(image, b, font, b))).fingerprint());
        assertNotEquals(original.fingerprint(), ViewAssets.read(ViewAssets.index(Map.of(image, a, font, a))).fingerprint());
        assertNotEquals(original.fingerprint(), ViewAssets.read(ViewAssets.index(Map.of(font, b))).fingerprint());
        var text = new String(index, StandardCharsets.UTF_8);
        for (var invalid : List.of(text.strip(), text.replace("v1", "v2"), text.replace(font, image),
                text.replace(image, "assets/../bad.png"), text.replace(image, "assets//bad.png"))) {
            assertThrows(IllegalArgumentException.class, () -> ViewAssets.read(invalid.getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void numberedIconsShareVanillaDigitsAndKeepNormalAndFocusedModelsIndependent() throws Exception {
        includeDefinition(NumberedIcons.class);
        includeDefinition(FocusedCounter.class);
        writeTexture("icons/textures/item/shared/test.png");
        writeTexture("icons/textures/item/focus.png");
        writeTexture("other/textures/item/counter.png");
        generate();

        Path assets = root.resolve("output/assets");
        var source = JSON.readTree(assets.resolve("minecraft/atlases/items.json").toFile()).at("/sources/0");
        assertEquals("minecraft:single", source.get("type").asString());
        assertEquals("minecraft:font/ascii", source.get("resource").asString());
        var counter = JSON.readTree(assets.resolve("icons/items/menu/shared/test/number.json").toFile()).get("model");
        var other = JSON.readTree(assets.resolve("other/items/menu/counter/number.json").toFile()).get("model");
        assertEquals("minecraft:composite", counter.get("type").asString());
        assertEquals(4, counter.get("models").size());
        assertEquals("icons:item/menu/shared/test/number", counter.at("/models/0/model").asString());
        assertEquals("other:item/menu/counter/number", other.at("/models/0/model").asString());
        var folder = assets.resolve("icons/models/item/menu/shared/test");
        for (var variant : List.of("number", "flat", "focus")) {
            var model = JSON.readTree(folder.resolve(variant + ".json").toFile());
            assertEquals("icons:item/shared/test", model.at("/textures/layer0").asString());
            assertEquals(variant.equals("focus"), model.get("textures").has("layer1"));
        }
        assertEquals("icons:item/shared/test", JSON.readTree(assets.resolve("icons/items/shared/test.json")
                .toFile()).at("/model/model").asString());
        assertFalse(Files.exists(assets.resolve("other/items/menu/counter/flat.json")));

        for (int index = 0; index < 3; index++) {
            var part = counter.get("models").get(index + 1);
            assertEquals(other.get("models").get(index + 1), part);
            assertEquals("minecraft:range_dispatch", part.get("type").asString());
            assertEquals("minecraft:custom_model_data", part.get("property").asString());
            assertEquals("minecraft:empty", part.at("/fallback/type").asString());
            assertEquals(index, part.get("index").asInt());
            var entries = part.get("entries");
            assertEquals(10, entries.size());
            for (int digit = 0; digit < 10; digit++) {
                var entry = entries.get(digit);
                assertEquals(digit, entry.get("threshold").asInt());
                var key = NamespacedKey.fromString(entry.at("/model/model").asString());
                assertNotNull(key);
                var file = assets.resolve(key.namespace() + "/models/" + key.value() + ".json");
                var glyph = JSON.readTree(file.toFile());
                assertEquals(source.get("sprite"), glyph.at("/textures/layer0"));
                assertEquals(digit, glyph.at("/elements/1/faces/south/uv/0").asInt());
                assertEquals(11 - index * 5, glyph.at("/elements/1/from/0").asDouble());
            }
        }
    }

    @Test
    void missingNumberTextureAndModelConflictsFailBeforeReplacingThePack() throws Exception {
        includeDefinition(NumberedIcons.class);
        writeTexture("icons/textures/item/shared/test.png");
        var failure = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(failure.getMessage().contains("other:counter"));
        assertTrue(failure.getMessage().contains(NumberedIcons.class.getName()));
        writeTexture("other/textures/item/counter.png");
        generate();
        var entry = root.resolve("output/assets/other/items/menu/counter/number.json");
        var previous = Files.readString(entry);
        var conflict = writeTexture("other/textures/item/menu/counter/number.png");
        var collision = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(collision.getMessage().contains("menu/counter/number.json"));
        assertEquals(previous, Files.readString(entry));
        Files.delete(conflict);
        Files.delete(root.resolve("classes/" + NumberedIcons.class.getName().replace('.', '/') + ".class"));
        generate();
        assertFalse(Files.exists(entry));
        assertFalse(Files.exists(root.resolve("output/assets/minecraft/atlases/items.json")));
        assertFalse(Files.exists(root.resolve("output/assets/teaneko/models/item/menu/digits/0/0.json")));
        assertTrue(Files.isRegularFile(root.resolve("output/assets/other/items/counter.json")));
    }

    @Test
    void pairedGeometryChangesOnlyTheModelAndRemovingItRestoresTheFlatIcon() throws Exception {
        writeTexture("icons/textures/item/rack.png");
        var source = root.resolve("assets/icons/models/item/rack.json");
        Files.createDirectories(source.getParent());
        Files.writeString(source, FRAME);
        generate();

        var output = root.resolve("output/assets/icons/models/item/rack.json");
        var item = root.resolve("output/assets/icons/items/rack.json");
        assertEquals(JSON.readTree(FRAME), JSON.readTree(output.toFile()));
        var entry = JSON.readTree(item.toFile());
        assertEquals("icons:item/rack", entry.at("/model/model").asString());
        Files.delete(source);
        generate();
        assertEquals(entry, JSON.readTree(item.toFile()));
        assertEquals("minecraft:item/generated", JSON.readTree(output.toFile()).path("parent").asString());
    }

    @Test
    void handTransformsKeepTheFlatTextureAndEveryOtherDisplayContext() throws Exception {
        var original = writeTexture("icons/textures/item/tools/test.png");
        writeTexture("icons/textures/item/other.png");
        generate();
        var assets = root.resolve("output/assets/icons");
        var model = assets.resolve("models/item/tools/test.json");
        var entry = assets.resolve("items/tools/test.json");
        var other = assets.resolve("models/item/other.json");
        var expected = (ObjectNode) JSON.readTree(model.toFile());
        var before = Files.readAllBytes(entry);
        var unchanged = Files.readAllBytes(other);
        var source = root.resolve("assets/icons/models/item/tools/test.json");
        Files.createDirectories(source.getParent());
        var display = expected.putObject("display");
        for (var hand : List.of("firstperson_righthand", "firstperson_lefthand",
                "thirdperson_righthand", "thirdperson_lefthand")) {
            display.putObject(hand).putArray("rotation").add(0).add(90).add(25);
        }
        Files.writeString(source, JSON.writeValueAsString(Map.of("display", display)));
        generate();
        assertEquals(expected, JSON.readTree(model.toFile()));
        assertArrayEquals(before, Files.readAllBytes(entry));
        assertArrayEquals(unchanged, Files.readAllBytes(other));
        assertArrayEquals(Files.readAllBytes(original), Files.readAllBytes(assets.resolve("textures/item/tools/test.png")));
    }

    @Test
    void handOverridesCannotReplaceGuiTexturesOrBypassGeometryChecks() throws Exception {
        writeTexture("icons/textures/item/tool.png");
        var source = root.resolve("assets/icons/models/item/tool.json");
        Files.createDirectories(source.getParent());
        String valid = """
                {"display":{"firstperson_righthand":{"translation":[0,4,-3],"scale":[0.68,0.68,0.68]}}}
                """;
        Files.writeString(source, valid);
        generate();
        var output = root.resolve("output/assets/icons/models/item/tool.json");
        var before = Files.readAllBytes(output);
        for (var invalid : List.of("{\"display\":{}}", valid.replace("firstperson_righthand", "gui"),
                valid.replace("translation", "offset"), valid.replace("[0,4,-3]", "[0,4]"),
                valid.replace("0.68", "5"), valid.replace("-3", "81"),
                valid.replace("\"display\"", "\"elements\":[],\"display\""),
                valid.replace("\"display\"", "\"textures\":{},\"display\""))) {
            Files.writeString(source, invalid);
            var failure = assertThrows(IllegalArgumentException.class, this::generate);
            assertTrue(failure.getMessage().contains("tool.json"));
            assertArrayEquals(before, Files.readAllBytes(output));
        }
    }

    @Test
    void invalidGeometryOrMissingAtlasKeepsTheLastGeneratedModel() throws Exception {
        var texture = writeTexture("icons/textures/item/rack.png");
        var source = root.resolve("assets/icons/models/item/rack.json");
        Files.createDirectories(source.getParent());
        Files.writeString(source, FRAME);
        generate();
        var output = root.resolve("output/assets/icons/models/item/rack.json");
        for (var invalid : List.of("{", FRAME.replace("icons:item/rack", "icons:item/missing"),
                FRAME.replace("#layer0", "#other"), FRAME.replace("16, 4", "17, 4"),
                FRAME.replace("south", "diagonal"), FRAME.replace("21, 9", "33, 9"),
                FRAME.replace("21, 9", "21, 6"))) {
            Files.writeString(source, invalid);
            var failure = assertThrows(IllegalArgumentException.class, this::generate);
            assertTrue(failure.getMessage().contains("rack.json"));
            assertEquals(JSON.readTree(FRAME), JSON.readTree(output.toFile()));
        }
        Files.writeString(source, FRAME);
        Files.delete(texture);
        var missing = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(missing.getMessage().contains("rack.json"));
        assertEquals(JSON.readTree(FRAME), JSON.readTree(output.toFile()));
    }

    @Test
    void missingTextureReportsTheOwnerAndDoesNotReplaceAnExistingPack() throws Exception {
        includeDefinition(NestedDefinition.class);
        var texture = writeTexture("icons/textures/item/shared/test.png");
        generate();
        Files.delete(texture);
        var failure = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(failure.getMessage().contains(NestedDefinition.class.getName()));
        assertTrue(failure.getMessage().contains("assets/icons/textures/item/shared/test.png"));
        assertTrue(Files.isRegularFile(root.resolve("output/assets/icons/items/shared/test.json")));
    }

    @Test
    void emptyPackIsValidAndRemovedTexturesLeaveNoGeneratedModels() throws Exception {
        generate();
        assertTrue(Files.isRegularFile(root.resolve("output/pack.mcmeta")));
        var source = writeTexture("icons/textures/item/old.png");
        generate();
        Path entry = root.resolve("output/assets/icons/items/old.json");
        Path model = root.resolve("output/assets/icons/models/item/old.json");
        assertTrue(Files.isRegularFile(entry));
        assertTrue(Files.isRegularFile(model));
        Files.delete(source);
        generate();
        assertFalse(Files.exists(entry));
        assertFalse(Files.exists(model));
        assertFalse(Files.exists(root.resolve("output/assets/icons/textures/item/old.png")));
    }

    @Test
    void rejectsInvalidPngAndNonCanonicalPathsBeforeWriting() throws IOException {
        var texture = writeTexture("icons/textures/item/bad.png");
        Files.writeString(texture, "这不是 PNG 文件");
        var broken = assertThrows(IOException.class, this::generate);
        assertTrue(broken.getMessage().contains("bad.png"));
        Files.delete(texture);
        for (var invalid : List.of("icons/textures/item/Bad.png", "icons/items/bad.json")) {
            var file = writeTexture(invalid);
            var failure = assertThrows(IllegalArgumentException.class, this::generate);
            assertTrue(failure.getMessage().contains(file.getFileName().toString()));
            Files.delete(file);
        }
        assertFalse(Files.exists(root.resolve("output")));
    }

    @Test
    void rejectsLargerAndNonSquareTexturesBeforePackaging() throws IOException {
        var texture = writeTexture("icons/textures/item/size.png");
        for (int[] size : new int[][]{{32, 32}, {16, 32}, {8, 16}}) {
            var image = new BufferedImage(size[0], size[1], BufferedImage.TYPE_INT_ARGB);
            assertTrue(ImageIO.write(image, "png", texture.toFile()));
            var failure = assertThrows(IllegalArgumentException.class, this::generate);
            assertTrue(failure.getMessage().contains("16×16"));
            assertTrue(failure.getMessage().contains("size.png"));
        }
        assertFalse(Files.exists(root.resolve("output")));
    }

    @Test
    void checksSecondaryModelsWithoutRegisteringExtraItems() throws Exception {
        includeDefinition(ChangingDefinition.class);
        writeTexture("icons/textures/item/normal.png");
        var missing = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(missing.getMessage().contains("assets/icons/textures/item/curled.png"));
        writeTexture("icons/textures/item/curled.png");
        generate();
        assertTrue(Files.isRegularFile(root.resolve("output/assets/icons/items/curled.json")));
    }

    @Test
    void printsEachVariantOnOneTemplateWithoutChangingInputsOrPackingTheTemplate() throws Exception {
        includeDefinition(PrintedDefinition.class);
        var base = writeTexture("icons/textures/templates/packet.png");
        var front = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        front.setRGB(2, 2, 0xffffcc66);
        front.setRGB(11, 12, 0xff235247);
        assertTrue(ImageIO.write(front, "png", base.toFile()));
        Files.writeString(base.resolveSibling("packet.json"), "{\"print\":[4,6,12,13]}");
        var colors = List.of(0xffffbb22, 0xff55bb22);
        for (int index = 0; index < colors.size(); index++) {
            var source = writeTexture("icons/textures/item/form" + index + ".png");
            var symbol = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            for (int x = 0; x < 8; x++) {
                for (int y = 0; y < 8; y++) {
                    symbol.setRGB(x, y, colors.get(index));
                }
            }
            assertTrue(ImageIO.write(symbol, "png", source.toFile()));
        }
        var other = writeTexture("icons/textures/item/separate.png");
        generate();
        var output = root.resolve("output/assets/icons/textures");
        assertFalse(Files.exists(output.resolve("templates")));
        assertFalse(Files.exists(root.resolve("output/assets/icons/items/packet.json")));
        assertArrayEquals(Files.readAllBytes(other), Files.readAllBytes(output.resolve("item/separate.png")));
        for (int index = 0; index < colors.size(); index++) {
            var target = ImageIO.read(output.resolve("item/form" + index + ".png").toFile());
            assertEquals(16, target.getWidth());
            assertEquals(16, target.getHeight());
            assertEquals(0xffffcc66, target.getRGB(2, 2));
            assertEquals(0, target.getRGB(3, 6));
            assertEquals(colors.get(index), target.getRGB(4, 6));
            assertEquals(0xff235247, target.getRGB(11, 12));
            assertEquals(0, target.getRGB(12, 13));
        }
        assertEquals(0, ImageIO.read(base.toFile()).getRGB(4, 6));
        assertEquals(0, ImageIO.read(root.resolve("assets/icons/textures/item/form0.png").toFile()).getRGB(11, 12));
    }

    @Test
    void rejectsMissingOrOutOfBoundsPrintAreaBeforeReplacingThePreviousPack() throws Exception {
        includeDefinition(PrintedDefinition.class);
        writeTexture("icons/textures/item/form0.png");
        writeTexture("icons/textures/item/form1.png");
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("icons:packet"));
        var base = writeTexture("icons/textures/templates/packet.png");
        var config = base.resolveSibling("packet.json");
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("icons:packet"));
        Files.writeString(config, "{\"print\":[0,0,16,16]}");
        generate();
        var output = root.resolve("output/assets/icons/textures/item/form0.png");
        var previous = Files.readAllBytes(output);
        for (String invalid : List.of("[]", "[1,2,3]", "[0,0,17,16]", "[0,1,8,1]", "[0,0,2.5,3]")) {
            Files.writeString(config, "{\"print\":" + invalid + "}");
            var failure = assertThrows(IllegalArgumentException.class, this::generate);
            assertTrue(failure.getMessage().contains("packet.json"));
            assertArrayEquals(previous, Files.readAllBytes(output));
        }
        Files.delete(base);
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("packet.json"));
    }

    @Test
    void stagesShareGeometryButKeepTheirOwnTextureAndFlatInventoryIcon() throws Exception {
        includeDefinition(StagedDefinition.class);
        writeTexture("icons/textures/item/focus.png");
        for (String shape : List.of("a", "b")) {
            writeTexture("icons/textures/item/" + shape + ".png");
            writeTexture("icons/textures/item/" + shape + "/0.png");
            writeTexture("icons/textures/item/" + shape + "/1.png");
        }
        var missing = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(missing.getMessage().contains("icons:rows"));
        var template = root.resolve("assets/icons/models/templates/rows.json");
        Files.createDirectories(template.getParent());
        Files.writeString(template, FRAME);
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("layer0"));
        Files.writeString(template, FRAME.replace("\"layer0\": \"icons:item/rack\"", "\"particle\": \"#layer0\""));
        generate();

        var table = JSON.readValue(root.resolve("output/teaneko-render.json").toFile(), FoliaGridModel[].class);
        assertEquals(4, table.length);
        var catalog = JSON.readValue(root.resolve("output").resolve(ViewCatalog.FILE).toFile(), ViewCatalog.class);
        assertEquals(4, catalog.models().size());
        for (int i = 0; i < table.length; i++) {
            var model = catalog.models().get(i);
            assertEquals(new ViewCatalog.Key(i < 2 ? "icons:a" : "icons:b", i % 2, true, 0, 0), model.key());
            assertEquals(table[i].model(), model.asset());
            assertEquals(table[i].lift(), model.lift());
        }
        for (var shape : FoliaGridSize.values()) {
            int width = shape.width();
            int depth = shape.depth();
            var entry = root.resolve("output/assets/teaneko/items/render/grid_" + shape + ".json");
            var composite = JSON.readTree(entry.toFile()).get("model");
            assertEquals("minecraft:composite", composite.get("type").asString());
            var parts = composite.get("models");
            int size = width * depth;
            assertEquals(size * 2, parts.size());
            for (int i = 0; i < parts.size(); i++) {
                var part = parts.get(i);
                assertEquals("minecraft:select", part.get("type").asString());
                assertEquals("minecraft:custom_model_data", part.get("property").asString());
                assertEquals(i, part.get("index").asInt());
                assertEquals((width - 1) / 2.0 - i % width, part.at("/transformation/3").asDouble());
                assertEquals((depth - 1) / 2.0 - i / width % depth, part.at("/transformation/11").asDouble());
                assertFalse(part.has("fallback"));
                var cases = part.get("cases");
                assertEquals(i < size ? 1 : 5, cases.size());
                assertEquals("_", cases.at("/0/when").asString());
                assertEquals("minecraft:empty", cases.at("/0/model/type").asString());
                for (int j = 1; j < cases.size(); j++) {
                    var row = table[j - 1];
                    assertEquals(row.code(), cases.get(j).get("when").asString());
                    assertEquals(row.model().replace(":", ":item/"), cases.get(j).at("/model/model").asString());
                    assertEquals(15.0 / 16, cases.get(j).at("/model/transformation/7").asDouble());
                }
            }
        }

        var output = root.resolve("output/assets/icons/models");
        assertFalse(Files.exists(output.resolve("templates")));
        for (String shape : List.of("a", "b")) {
            var item = JSON.readTree(output.resolve("item/" + shape + ".json").toFile());
            assertEquals("minecraft:item/generated", item.get("parent").asString());
            for (int stage = 0; stage < 2; stage++) {
                var path = shape + "/" + stage;
                var model = JSON.readTree(output.resolve("item/" + path + ".json").toFile());
                assertEquals("icons:item/" + path, model.at("/textures/layer0").asString());
                assertEquals(JSON.readTree(FRAME).get("elements"), model.get("elements"));
            }
        }

        for (String shape : List.of("a", "b")) {
            var folder = output.resolve("item/menu/" + shape);
            assertFalse(Files.exists(folder.resolve("0")));
            var flat = JSON.readTree(folder.resolve("1/flat.json").toFile());
            var focus = JSON.readTree(folder.resolve("1/focus.json").toFile());
            assertEquals("minecraft:item/generated", flat.path("parent").asString());
            assertEquals("icons:item/" + shape + "/1", flat.at("/textures/layer0").asString());
            assertEquals(flat.at("/textures/layer0"), focus.at("/textures/layer0"));
            assertFalse(flat.path("textures").has("layer1"));
            assertEquals("icons:item/focus", focus.at("/textures/layer1").asString());
            var entry = output.getParent().resolve("items/menu/" + shape + "/1/focus.json");
            assertEquals("icons:item/menu/" + shape + "/1/focus", JSON.readTree(entry.toFile()).at("/model/model").asString());
        }

        var model = output.resolve("item/b/1.json");
        var previous = Files.readString(model);
        var conflict = root.resolve("assets/icons/models/item/b/1.json");
        Files.createDirectories(conflict.getParent());
        Files.writeString(conflict, previous);
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("icons:b/1"));
        Files.delete(conflict);
        Files.delete(root.resolve("assets/icons/textures/item/b/1.png"));
        var absent = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(absent.getMessage().contains("icons/textures/item/b/1.png"));
        assertEquals(previous, Files.readString(model));
    }

    @Test
    void runtimeScannerFindsTheSameCategoryDeclarationsWithoutCreatingBeans() {
        try (var context = new GenericApplicationContext()) {
            AutoConfigurationPackages.register(context, getClass().getPackageName());
            context.refresh();
            var categories = new ClassScanner(context).getClassesWithAnnotation(FoliaItemCategory.class);
            assertEquals("materials", categories.get(VanillaCategory.class).value());
            assertEquals(Material.IRON_INGOT, categories.get(VanillaCategory.class).icon());
            assertEquals("icons:category", categories.get(ModelCategory.class).model());
            assertTrue(context.getBeansWithAnnotation(FoliaItemCategory.class).isEmpty());
        }
    }

    @Test
    void validatesCategoryModelsWithoutRequiringTexturesForVanillaIcons() throws Exception {
        includeDefinition(VanillaCategory.class);
        generate();
        includeDefinition(ModelCategory.class);
        var failure = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(failure.getMessage().contains("assets/icons/textures/item/category.png"));
        writeTexture("icons/textures/item/category.png");
        generate();
        assertTrue(Files.isRegularFile(root.resolve("output/assets/icons/items/category.json")));
    }

    @Test
    void rejectsModelAnnotationsOnUnrelatedClasses() throws IOException {
        includeDefinition(WrongTarget.class);
        var failure = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(failure.getMessage().contains(WrongTarget.class.getName()));
    }

    @Test
    void worldNumbersHaveFourSlotsWithoutChangingMenusOrThePublicCatalog() throws Exception {
        includeDefinition(StackModels.class);
        writeTexture("icons/textures/item/body.png");
        writeTexture("icons/textures/item/indicator.png");
        generate();
        var output = root.resolve("output");
        var assets = output.resolve("assets/teaneko");
        var entry = assets.resolve("items/render/number.json");
        var digits = JSON.readTree(entry.toFile()).at("/model/models");
        assertEquals(4, digits.size());
        assertFalse(Files.exists(assets.resolve("models/item/menu/digits")));
        assertFalse(Files.readString(output.resolve(ViewCatalog.FILE)).contains("render/number"));
        for (int i = 0; i < digits.size(); i++) {
            var slot = digits.get(i);
            assertEquals(i, slot.get("index").asInt());
            assertEquals("minecraft:empty", slot.at("/fallback/type").asString());
            var entries = slot.get("entries");
            assertEquals(10, entries.size());
            for (int n = 0; n < entries.size(); n++) {
                var glyph = entries.get(n);
                assertEquals(n, glyph.get("threshold").asInt());
                assertEquals("teaneko:item/render/digits/" + i + "/" + n, glyph.at("/model/model").asString());
                var file = assets.resolve("models/item/render/digits/" + i + "/" + n + ".json");
                var part = JSON.readTree(file.toFile()).at("/elements/0");
                assertEquals(12.25 - 4 * i, part.at("/from/0").asDouble());
                assertEquals(n, part.at("/faces/south/uv/0").asInt());
                assertEquals(0, part.at("/faces/south/tintindex").asInt());
            }
        }
        includeDefinition(NumberedIcons.class);
        writeTexture("icons/textures/item/shared/test.png");
        writeTexture("other/textures/item/counter.png");
        generate();
        assertEquals(digits, JSON.readTree(entry.toFile()).at("/model/models"));
        var menu = output.resolve("assets/other/items/menu/counter/number.json");
        var parts = JSON.readTree(menu.toFile()).at("/model/models");
        assertEquals(4, parts.size());
        assertEquals("minecraft:model", parts.get(0).get("type").asString());
        assertEquals(2, parts.get(3).get("index").asInt());
    }

    @Test
    void standaloneBodiesAndIndicatorsNeedNoInventoryDefinition() throws Exception {
        includeDefinition(StackModels.class);
        writeTexture("icons/textures/item/body.png");
        var missing = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(missing.getMessage().contains("icons:indicator"));
        writeTexture("icons/textures/item/indicator.png");
        generate();
        var table = JSON.readValue(root.resolve("output/teaneko-render.json").toFile(), FoliaGridModel[].class);
        assertEquals(5, table.length);
        var parts = JSON.readTree(root.resolve("output/assets/teaneko/items/render/grid_1.json").toFile())
                .at("/model/models");
        for (int i = 0; i < 4; i++) {
            var choice = parts.get(0).get("cases").get(i + 1);
            assertEquals(table[i].code(), choice.get("when").asString());
            assertEquals("icons:item/body", choice.at("/model/model").asString());
            assertEquals(new int[]{1, 0, -1, 0}[i], choice.at("/model/transformation/0").asInt());
            assertEquals(new int[]{0, 1, 0, -1}[i], choice.at("/model/transformation/2").asInt());
            var matrix = choice.at("/model/transformation");
            // 两轴的方块中心在四个朝向都必须保持原位。
            assertEquals(0.5, 0.5 * (matrix.get(0).asDouble() + matrix.get(2).asDouble()) + matrix.get(3).asDouble());
            assertEquals(0.5, 0.5 * (matrix.get(8).asDouble() + matrix.get(10).asDouble()) + matrix.get(11).asDouble());
        }
        assertTrue(table[4].detail());
        assertEquals("icons:item/indicator", parts.at("/1/cases/1/model/model").asString());
        assertEquals(0.25, parts.at("/1/cases/1/model/transformation/7").asDouble());
    }

    /**
     * 只声明世界模型的扩展夹具，不注册物品、方块和机器玩法。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.7.0
     */
    @FoliaViewModels({
            @FoliaViewModel(value = "icons:body", rotations = {FoliaViewRotation.NONE, FoliaViewRotation.LEFT,
                    FoliaViewRotation.BACK, FoliaViewRotation.RIGHT}),
            @FoliaViewModel(value = "icons:indicator", detail = true, lift = 0.25f)
    })
    private static final class StackModels {
    }

    @Test
    void connectedSurfacesHideOnlySharedEdgesAndKeepTheirTextureReferences() throws Exception {
        includeDefinition(ConnectedView.class);
        writeTexture("icons/textures/item/panel.png");
        var absent = assertThrows(IllegalArgumentException.class, this::generate);
        assertTrue(absent.getMessage().contains("icons:rack"));
        writeTexture("icons/textures/item/rack.png");
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("立体几何"));

        var source = root.resolve("assets/icons/models/item/rack.json");
        Files.createDirectories(source.getParent());
        var model = JSON.readTree(FRAME);
        var edges = List.of("north", "east", "south", "west");
        var elements = (ArrayNode) model.get("elements");
        var textures = (ObjectNode) model.get("textures");
        textures.put("rim", "icons:item/panel");
        for (String direction : edges) {
            var edge = (ObjectNode) JSON.readTree(FRAME.replace("#layer0", "#rim")).at("/elements/0");
            edge.put("name", direction);
            edge.put("teaneko:edge", direction);
            elements.add(edge);
        }
        Files.writeString(source, model.toString());
        generate();

        var assets = root.resolve("output/assets/icons");
        var table = JSON.readValue(root.resolve("output/teaneko-render.json").toFile(), FoliaGridModel[].class);
        assertEquals(17, table.length);
        var catalog = JSON.readValue(root.resolve("output").resolve(ViewCatalog.FILE).toFile(), ViewCatalog.class);
        assertEquals(17, catalog.models().size());
        assertEquals("icons:panel", table[0].model());
        for (int mask = 1; mask <= 16; mask++) {
            var variant = catalog.models().get(mask);
            assertEquals(new ViewCatalog.Key("icons:panel", -1, false, 0, mask), variant.key());
            assertEquals(table[mask].model(), variant.asset());
            String path = mask == 16 ? "rack" : "rack/joined_" + mask;
            assertEquals(mask, table[mask].links());
            assertEquals("icons:panel", table[mask].source());
            assertEquals("icons:" + path, table[mask].model());
            var entry = JSON.readTree(assets.resolve("items/" + path + ".json").toFile());
            assertEquals("icons:item/" + path, entry.at("/model/model").asString());
            var geometry = JSON.readTree(assets.resolve("models/item/" + path + ".json").toFile());
            assertEquals("icons:item/panel", geometry.at("/textures/rim").asString());
            assertFalse(geometry.toString().contains("teaneko:edge"));
            var parts = geometry.get("elements");
            assertEquals(elements.get(0), parts.get(0));
            int visible = 1;
            for (int bit = 0; bit < edges.size(); bit++) {
                if ((mask & (1 << bit)) == 0) {
                    var part = parts.get(visible++);
                    assertEquals(edges.get(bit), part.get("name").asString());
                    assertEquals("#rim", part.at("/faces/south/texture").asString());
                }
            }
            assertEquals(visible, parts.size());
        }
        assertEquals(model, JSON.readTree(source.toFile()));
    }

    @Test
    void invalidEdgeOrMissingExtraTextureCannotReplaceTheLastValidView() throws Exception {
        includeDefinition(ConnectedView.class);
        writeTexture("icons/textures/item/panel.png");
        writeTexture("icons/textures/item/rack.png");
        var source = root.resolve("assets/icons/models/item/rack.json");
        Files.createDirectories(source.getParent());
        Files.writeString(source, FRAME);
        generate();
        var result = root.resolve("output/assets/icons/models/item/rack/joined_15.json");
        String valid = Files.readString(result);
        String edge = FRAME.replace("\"from\"", "\"teaneko:edge\": \"north\", \"from\"");
        Files.writeString(source, edge.replace("north", "top"));
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("边缘方向"));
        Files.writeString(source, edge);
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("主体"));
        Files.writeString(source, FRAME.replace("\"layer0\"", "\"rim\": \"icons:item/lost\", \"layer0\""));
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("icons:item/lost"));
        assertEquals(valid, Files.readString(result));
    }

    /**
     * 无背包物品的面板。单格保留标志，拼接时只显示外侧边框。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.7.0
     */
    @FoliaViewModel(value = "icons:panel", connected = "icons:rack")
    private static final class ConnectedView {
    }

    /**
     * 用实际框架模板核对八邻变体，同时约束两条渲染路径使用同一份去重结果。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @FoliaViewModel(value = "teaneko:crops/rack_single", connected = "teaneko:crops/rack_single", lift = -1f / 16)
    private static final class FrameView {
    }

    @Test
    void sharedFrameGeometryCoversEveryMaskAndKeepsThePublishedClientCatalogReadable() throws Exception {
        includeDefinition(FrameView.class);
        writeTexture("teaneko/textures/item/crops/rack_single.png");
        writeTexture("teaneko/textures/item/crops/breeding_field.png");
        var source = Path.of("assets/teaneko/models/item/crops/rack_single.json");
        Files.createDirectories(root.resolve(source).getParent());
        Files.copy(Path.of("resourcepack").resolve(source), root.resolve(source));
        generate();

        var output = root.resolve("output");
        var table = JSON.readValue(output.resolve(FoliaGridModel.FILE).toFile(), FoliaGridModel[].class);
        var catalog = JSON.readValue(output.resolve(ViewCatalog.FILE).toFile(), ViewCatalog.class);
        assertEquals(151, table.length);
        assertEquals(table.length, catalog.models().size());
        int[] faces = new int[256];
        for (int i = 0; i < table.length; i++) {
            var row = table[i];
            var variant = catalog.models().get(i);
            assertEquals(new ViewCatalog.Key(row.model(), -1, false, 0, 0), variant.key());
            assertEquals(row.model(), variant.asset());
            assertEquals(-1f / 16, variant.lift());
            String path = row.model().substring("teaneko:".length());
            var model = JSON.readTree(output.resolve("assets/teaneko/models/item/" + path + ".json").toFile());
            assertFalse(model.has("teaneko:frame"));
            int count = 0;
            for (var part : model.path("elements")) {
                assertFalse(part.has("teaneko:part"));
                count += part.path("faces").size();
            }
            assertEquals(0, faces[row.links()]);
            faces[row.links()] = count;
            for (int mask : row.aliases()) {
                assertEquals(0, faces[mask]);
                faces[mask] = count;
            }
        }
        for (int count : faces) {
            assertTrue(count > 0);
        }
        assertEquals(195, faces[0]);
        assertEquals(322, faces[FoliaGridModel.EAST] + faces[FoliaGridModel.WEST]);
        assertEquals(362, faces[FoliaGridModel.SOUTH_EAST] + faces[FoliaGridModel.NORTH_WEST]);
        assertEquals(531, faces[FoliaGridModel.EAST | FoliaGridModel.SOUTH | FoliaGridModel.SOUTH_EAST]
                + faces[FoliaGridModel.WEST | FoliaGridModel.SOUTH | FoliaGridModel.SOUTH_WEST]
                + faces[FoliaGridModel.EAST | FoliaGridModel.NORTH | FoliaGridModel.NORTH_EAST]
                + faces[FoliaGridModel.WEST | FoliaGridModel.NORTH | FoliaGridModel.NORTH_WEST]);
    }

    @Test
    void oneStaticDeclarationFeedsBothOutputsWithoutGuessingStagesFromThePath() throws Exception {
        includeDefinition(Marker.class);
        writeTexture("example/textures/item/marker/3.png");
        generate();
        var path = root.resolve("output").resolve(ViewCatalog.FILE);
        var catalog = JSON.readValue(path.toFile(), ViewCatalog.class);
        var expected = new ViewCatalog.Key("example:marker/3", -1, false, 0, 0);
        assertEquals(List.of(new ViewCatalog.Model(expected, expected.form(), 0, ViewCatalog.ITEM)), catalog.models());
        var grid = JSON.readTree(root.resolve("output/assets/teaneko/items/render/grid_4.json").toFile());
        assertEquals("example:item/marker/3", grid.at("/model/models/0/cases/1/model/model").asString());
        assertFalse(Files.readString(path).contains("\"code\""));
    }

    @FoliaViewModel("example:marker/3")
    private static final class Marker {
    }

    @Test
    void duplicatedViewOrConflictingGridIdentifierCannotOverwriteTheBundle() throws Exception {
        includeDefinition(BaseView.class);
        writeTexture("icons/textures/item/base.png");
        generate();
        var grid = root.resolve("output/assets/teaneko/items/render/grid_2.json");
        String valid = Files.readString(grid);
        var conflict = writeTexture("teaneko/textures/item/render/grid_2.png");
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("组合入口"));
        Files.delete(conflict);
        includeDefinition(RepeatedView.class);
        assertTrue(assertThrows(IllegalArgumentException.class, this::generate).getMessage().contains("展示模型重复"));
        assertEquals(valid, Files.readString(grid));
    }

    /**
     * 同一基础模型允许声明两个方向。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.7.0
     */
    @FoliaItemModel("icons:base")
    @FoliaViewModel(value = "icons:base", rotations = {FoliaViewRotation.NONE, FoliaViewRotation.LEFT})
    private record BaseView(NamespacedKey key) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            throw new AssertionError("构建期间不得调用运行时物品工厂。");
        }
    }

    /**
     * 不同定义不能为同一世界外观分配两个短码。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.7.0
     */
    @FoliaItemModel("icons:base")
    @FoliaViewModel("icons:base")
    private record RepeatedView(NamespacedKey key) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            throw new AssertionError("构建期间不得调用运行时物品工厂。");
        }
    }

    private void generate() throws IOException, ClassNotFoundException {
        TeaNekoResourcePackGenerator.main(new String[]{
                root.resolve("assets").toString(), root.resolve("output").toString(), "97.1",
                root.resolve("classes").toString()
        });
    }

    private Path writeTexture(String relative) throws IOException {
        Path file = root.resolve("assets").resolve(relative);
        Files.createDirectories(file.getParent());
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        assertTrue(ImageIO.write(image, "png", file.toFile()));
        return file;
    }

    /** 每次只向编译目录提供本用例需要的类，其他测试声明不应被构建扫描发现。 */
    private void includeDefinition(Class<?> type) throws IOException {
        String name = type.getName().replace('.', '/') + ".class";
        Path file = root.resolve("classes").resolve(name);
        Files.createDirectories(file.getParent());
        try (var input = type.getResourceAsStream("/" + name)) {
            assertNotNull(input);
            Files.copy(input, file);
        }
    }

    /**
     * 使用同一物品身份的两种外观。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.7.0
     */
    @FoliaItemModel(value = "icons:normal", variants = "icons:curled")
    private record ChangingDefinition(NamespacedKey key) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            throw new AssertionError("构建期间不得调用运行时物品工厂。");
        }
    }

    /**
     * 共用一张底图的两种印记。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.1
     * @version MC-1.7.0
     */
    @FoliaItemModel(value = "icons:form0", variants = "icons:form1", iconTemplate = "icons:packet")
    private record PrintedDefinition(NamespacedKey key) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            throw new AssertionError("构建期间不得调用运行时物品工厂。");
        }
    }

    /**
     * 主图和变体各有两个田间阶段，共用一份立体模板。仅末阶段同时用作菜单图标。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.1
     * @version MC-1.7.0
     */
    @FoliaItemModel(value = "icons:a", variants = "icons:b", stages = 2, stageTemplate = "icons:rows")
    @FoliaViewModel(lift = 15f / 16)
    @FoliaMenuIcons(stages = 1, focus = "icons:focus")
    private record StagedDefinition(NamespacedKey key) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            throw new AssertionError("构建期间不得调用运行时物品工厂。");
        }
    }

    /**
     * 使用两个命名空间的菜单图标，无须声明可领取的物品或普通平面模型。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @FoliaMenuIcons(numbered = {"icons:shared/test", "other:counter"})
    private static final class NumberedIcons {
    }

    /**
     * 同一张贴图既是焦点图标，又有另一菜单共用的数字入口。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @FoliaMenuIcons(value = "icons:shared/test", focus = "icons:focus", numbered = "icons:shared/test")
    private static final class FocusedCounter {
    }

    /**
     * 模拟内容模块中的嵌套物品定义，构建时无需创建实例。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.0.0
     * @version MC-1.7.0
     */
    @FoliaItemModel("icons:shared/test")
    private record NestedDefinition(NamespacedKey key) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            throw new AssertionError("构建期间不得调用运行时物品工厂。");
        }
    }

    /**
     * 声明模型但未实现物品定义的错误用例。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.0.0
     * @version MC-1.7.0
     */
    @FoliaItemModel("icons:shared/test")
    private static final class WrongTarget {
    }

    /**
     * 无需自定义贴图的分类声明。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.0.0
     * @version MC-1.7.0
     */
    @FoliaItemCategory(value = "materials", name = "材料", icon = Material.IRON_INGOT)
    private static final class VanillaCategory {
    }

    /**
     * 使用独立模型的分类声明。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.0.0
     * @version MC-1.7.0
     */
    @FoliaItemCategory(value = "machines", name = "机器", icon = Material.PAPER, model = "icons:category")
    private static final class ModelCategory {
    }
}
