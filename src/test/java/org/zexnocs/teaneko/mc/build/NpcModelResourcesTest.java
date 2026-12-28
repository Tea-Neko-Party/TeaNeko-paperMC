package org.zexnocs.teaneko.mc.build;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcModel;
import org.zexnocs.teaneko.view.ViewAssets;
import org.zexnocs.teaneko.view.ViewCatalog;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 从小头版源件走正式构建入口，核对运行时读取、姿势引用、增量清理和坏输入保留上次产物。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
class NpcModelResourcesTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final Path SOURCE = Path.of("docs/schema/sketches/npc/chachamao-small");
    private static final Path PROJECT = SOURCE.resolve("chachamao.bbmodel");
    private static final String CATALOG = "assets/teaneko/npc/catalog.json";

    @TempDir
    Path root;

    @Test
    void catalogResolvesEveryPoseThroughTheSharedAssetIndexAndRemovesRetiredModels() throws Exception {
        var pack = generate(PROJECT);
        byte[] index = Files.readAllBytes(pack.resolve(ViewAssets.FILE));
        var assets = ViewAssets.read(index).hashes();
        byte[] bytes = Files.readAllBytes(pack.resolve(CATALOG));
        assertEquals(ViewCatalog.digest(bytes), assets.get(CATALOG));
        var catalog = JSON.readTree(bytes);
        assertEquals(1, catalog.path("format").asInt());
        var model = JSON.treeToValue(catalog.at("/models/teaneko:chachamao"), FoliaNpcModel.class);
        assertEquals(0.92, model.scale() * 0.72, 1e-6);
        assertEquals(new FoliaNpcModel.Bounds(1.4f, 1.8f), model.bounds());
        var keys = new HashSet<String>();
        keys.add(model.still());
        for (var clip : model.clips().values()) {
            for (var frame : clip.frames()) {
                keys.add(frame.itemModel());
            }
        }
        assertEquals(53, keys.size());
        var atlas = "assets/teaneko/textures/item/npc/chachamao.png";
        assertEquals(ViewCatalog.digest(Files.readAllBytes(SOURCE.resolve("chachamao.png"))), assets.get(atlas));
        var poses = new HashSet<String>();
        for (String key : keys) {
            String item = "assets/" + key.replace(":", "/items/") + ".json";
            byte[] entry = Files.readAllBytes(pack.resolve(item));
            assertEquals(ViewCatalog.digest(entry), assets.get(item), key);
            var definition = JSON.readTree(entry).path("model");
            assertEquals("minecraft:model", definition.path("type").asString());
            String path = "assets/" + definition.path("model").asString().replace(":", "/models/") + ".json";
            byte[] shape = Files.readAllBytes(pack.resolve(path));
            assertEquals(ViewCatalog.digest(shape), assets.get(path), key);
            var document = JSON.readTree(shape);
            assertEquals(198, document.path("elements").size(), key);
            assertEquals(atlas, "assets/" + document.at("/textures/atlas").asString().replace(":", "/textures/") + ".png");
            poses.add(assets.get(path));
        }
        assertTrue(poses.size() > 1, "动作不能全部退化为静态模型");
        generate(PROJECT);
        assertArrayEquals(index, Files.readAllBytes(pack.resolve(ViewAssets.FILE)));
        generate();
        assertFalse(Files.exists(pack.resolve(CATALOG)));
        assertFalse(Files.exists(pack.resolve(atlas)));
        assertFalse(Files.exists(pack.resolve("assets/teaneko/models/item/npc/chachamao/still.json")));
    }

    @Test
    void rejectsDuplicateModelAndMismatchedExportsBeforeChangingThePack() throws Exception {
        var pack = generate(PROJECT);
        byte[] index = Files.readAllBytes(pack.resolve(ViewAssets.FILE));
        assertThrows(IllegalArgumentException.class, () -> generate(PROJECT, PROJECT));
        var project = copyProject();
        var animation = root.resolve("chachamao.animation.json");
        var data = JSON.readTree(animation.toFile());
        ((ObjectNode) data.at("/animations/animation.chachamao.greet/bones")).remove("Body");
        Files.write(animation, JSON.writeValueAsBytes(data));
        assertThrows(IllegalArgumentException.class, () -> generate(project));
        Files.write(animation, Files.readAllBytes(SOURCE.resolve(animation.getFileName())));
        var geometry = root.resolve("chachamao.geo.json");
        var geo = JSON.readTree(geometry.toFile());
        ((ObjectNode) geo.at("/minecraft:geometry/0/bones/0")).putArray("pivot").add(1).add(0).add(0);
        Files.write(geometry, JSON.writeValueAsBytes(geo));
        assertThrows(IllegalArgumentException.class, () -> generate(project));
        Files.delete(geometry);
        assertThrows(IOException.class, () -> generate(project));
        assertArrayEquals(index, Files.readAllBytes(pack.resolve(ViewAssets.FILE)));
    }

    @Test
    void rejectsInflatedCubeWhenTheExportStillHasTheOriginalSize() throws Exception {
        var project = copyProject();
        var bb = JSON.readTree(project.toFile());
        ((ObjectNode) bb.at("/elements/0")).put("inflate", 0.5);
        Files.write(project, JSON.writeValueAsBytes(bb));
        assertThrows(IllegalArgumentException.class, () -> generate(project));
        assertFalse(Files.exists(root.resolve("output").resolve(CATALOG)));
    }

    @Test
    void rejectsStartDelayInsteadOfPlayingTheGestureEarly() throws Exception {
        var project = copyProject();
        var bb = JSON.readTree(project.toFile());
        ((ObjectNode) bb.at("/animations/1")).put("start_delay", "0.5");
        Files.write(project, JSON.writeValueAsBytes(bb));
        assertThrows(IllegalArgumentException.class, () -> generate(project));
        assertFalse(Files.exists(root.resolve("output").resolve(CATALOG)));
    }

    private Path copyProject() throws IOException {
        for (String suffix : List.of("bbmodel", "png", "geo.json", "animation.json")) {
            var name = "chachamao." + suffix;
            Files.copy(SOURCE.resolve(name), root.resolve(name));
        }
        return root.resolve(PROJECT.getFileName());
    }

    private Path generate(Path... projects) throws IOException, ClassNotFoundException {
        var pack = root.resolve("output");
        var args = new ArrayList<>(List.of(root.resolve("assets").toString(), pack.toString(), "97.1"));
        for (var project : projects) {
            args.add("--npc=" + project);
        }
        args.add(Files.createDirectories(root.resolve("classes")).toString());
        TeaNekoResourcePackGenerator.main(args.toArray(String[]::new));
        return pack;
    }
}
