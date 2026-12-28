package org.zexnocs.teaneko.client;

import com.google.gson.JsonParser;
import mezz.jei.api.IModPlugin;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.ViewAssets;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用本次编译实际选取的客户端核对加载条件和着色器接口，防止切换版本时混入另一版资源。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.6.0
 * @version MC-1.11.0
 */
class ClientResourcesTest {
    @Test
    void metadataMatchesInstalledGameAndApi() throws IOException {
        var game = JsonParser.parseString(read("/version.json")).getAsJsonObject().get("id").getAsString();
        var mod = JsonParser.parseString(read("/fabric.mod.json")).getAsJsonObject();
        var dependencies = mod.getAsJsonObject("depends");
        assertEquals("teaneko_render", mod.get("id").getAsString());
        assertEquals("client", mod.get("environment").getAsString());
        assertEquals(game, dependencies.get("minecraft").getAsString());
        assertTrue(dependencies.get("fabric-api").getAsString().endsWith("+" + game));
        for (var mixin : mod.getAsJsonArray("mixins")) {
            assertTrue(JsonParser.parseString(read("/" + mixin.getAsString())).isJsonObject());
        }
    }

    @Test
    void optionalJeiEntrypointIsDiscoverableWithoutStartingTheGame() throws ReflectiveOperationException, IOException {
        var mod = JsonParser.parseString(read("/fabric.mod.json")).getAsJsonObject();
        assertFalse(mod.getAsJsonObject("depends").has("jei"));
        var entrypoints = mod.getAsJsonObject("entrypoints");
        var name = entrypoints.getAsJsonArray("jei_mod_plugin").getAsString();
        var plugin = Class.forName(name, false, getClass().getClassLoader()).asSubclass(IModPlugin.class);
        plugin.getConstructor();
        for (var entry : entrypoints.getAsJsonArray("client")) {
            assertNotEquals(name, entry.getAsString());
        }
    }

    @Test
    void completeServerAssetsAreIncludedWithoutClientOnlyMetadataInTheirFingerprint() throws IOException {
        var index = ViewAssets.read(read("/" + ViewAssets.FILE).getBytes(StandardCharsets.UTF_8));
        assertTrue(index.hashes().containsKey(ViewCatalog.FILE));
        assertTrue(index.hashes().containsKey("assets/teaneko/textures/gui/menu/recipe_detail.png"));
        assertTrue(index.hashes().containsKey("assets/teaneko/font/menu/recipe_detail.json"));
        assertTrue(index.hashes().keySet().stream().noneMatch(path -> path.contains("/reader/")));
        for (var entry : index.hashes().entrySet()) {
            try (var input = getClass().getResourceAsStream("/" + entry.getKey())) {
                assertNotNull(input, entry.getKey());
                assertEquals(entry.getValue(), ViewCatalog.digest(input.readAllBytes()), entry.getKey());
            }
        }
    }

    @Test
    void readerFallbacksUseTheSameBytesAsTheCurrentItemTextures() throws IOException {
        var plates = new Properties();
        try (var input = getClass().getResourceAsStream("/assets/teaneko/reader/plates.properties")) {
            assertNotNull(input);
            plates.load(input);
        }
        var index = ViewAssets.read(read("/" + ViewAssets.FILE).getBytes(StandardCharsets.UTF_8));
        for (var key : plates.stringPropertyNames()) {
            if (key.startsWith("wide.")) {
                continue;
            }
            var file = "/" + plates.getProperty(key) + ".png";
            var sources = index.hashes().entrySet().stream()
                    .filter(e -> e.getKey().startsWith("assets/teaneko/textures/item/") && e.getKey().endsWith(file))
                    .toList();
            assertEquals(1, sources.size(), key);
            try (var input = getClass().getResourceAsStream("/assets/teaneko/textures/reader" + file)) {
                assertNotNull(input, key);
                assertEquals(sources.getFirst().getValue(), ViewCatalog.digest(input.readAllBytes()), key);
            }
        }
    }

    @Test
    void shaderSharesTheGamesItemInputsAndOutputs() throws IOException {
        var vanilla = read("/assets/minecraft/shaders/core/item.vsh").lines().map(String::strip).toList();
        var mesh = read("/assets/teaneko/shaders/core/world_mesh.vsh").lines().map(String::strip).toList();
        for (var line : mesh) {
            if (line.startsWith("#include ") || line.startsWith("#moj_import ")
                    || line.startsWith("layout(") || line.startsWith("in ") || line.startsWith("out ")) {
                assertTrue(vanilla.contains(line), () -> "物品着色器接口不匹配：" + line);
            }
        }
        assertTrue(mesh.stream().anyMatch(line -> line.endsWith("in vec3 Position;")));
        assertTrue(mesh.stream().anyMatch(line -> line.endsWith("out float sphericalVertexDistance;")));
    }

    private static String read(String name) throws IOException {
        try (var input = ClientResourcesTest.class.getResourceAsStream(name)) {
            assertNotNull(input, () -> "未找到客户端资源：" + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
