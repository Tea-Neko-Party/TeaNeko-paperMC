package org.zexnocs.teaneko.mc.build;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 对照原版标题的三个字形与生成器产物，验证背景和普通物品各自的资源边界。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class MenuSkinResourcesTest {
    @TempDir
    Path root;

    @Test
    void restoresTitleOriginAfterTransparentColumnsAndRemovesStaleAssets() throws Exception {
        var source = png("demo/textures/gui/menu/book/page.png", 176, 71, 173);
        var skin = new FoliaMenuSkin(new NamespacedKey("demo", "book/page"), 3);
        var title = Component.text("田间观察");
        assertSame(title, skin.title(title, 3, false));
        assertSame(title, skin.title(title, 6, true));
        assertThrows(IllegalArgumentException.class, () -> new FoliaMenuSkin(skin.key(), 0));
        assertThrows(IllegalArgumentException.class, () -> new FoliaMenuSkin(skin.key(), 7));

        generate();
        var decorated = skin.title(title, 3, true);
        assertNull(decorated.font());
        assertEquals(2, decorated.children().size());
        var prefix = assertInstanceOf(TextComponent.class, decorated.children().getFirst());
        assertEquals(Key.key("demo:menu/book/page"), prefix.font());
        assertEquals(NamedTextColor.WHITE, prefix.color());
        assertEquals(ShadowColor.none(), prefix.shadowColor());
        assertEquals(TextDecoration.State.FALSE, prefix.decoration(TextDecoration.BOLD));
        assertEquals(TextDecoration.State.FALSE, prefix.decoration(TextDecoration.ITALIC));
        assertEquals(title.font(Key.key("minecraft:default")).color(TextColor.color(0x404040)),
                decorated.children().getLast());

        var output = root.resolve("output/assets/demo");
        var font = output.resolve("font/menu/book/page.json");
        var texture = output.resolve("textures/gui/menu/book/page.png");
        var providers = JsonMapper.builder().build().readTree(font.toFile()).get("providers");
        var advances = providers.get(0).get("advances");
        var bitmap = providers.get(1);
        assertEquals("\uE001\uE002\uE003", prefix.content());
        assertEquals(-8, advances.get("\uE001").asInt());
        assertEquals(-167, advances.get("\uE003").asInt());
        assertEquals("\uE002", bitmap.at("/chars/0").asString());
        assertEquals("demo:gui/menu/book/page.png", bitmap.get("file").asString());
        assertEquals(13, bitmap.get("ascent").asInt());
        assertEquals(71, bitmap.get("height").asInt());
        assertEquals(-1, Files.mismatch(source, texture));
        assertFalse(Files.exists(output.resolve("items/book/page.json")));
        Files.delete(source);
        generate();
        assertFalse(Files.exists(font));
        assertFalse(Files.exists(texture));
    }

    @Test
    void rejectsInvalidDimensionsEmptyImagesAndPreviewsBeforeWriting() throws IOException {
        String path = "demo/textures/gui/menu/board.png";
        png(path, 175, 71, 0);
        assertThrows(IllegalArgumentException.class, this::generate);
        png(path, 176, 72, 0);
        assertThrows(IllegalArgumentException.class, this::generate);
        png(path, 176, 143, 0);
        assertThrows(IllegalArgumentException.class, this::generate);
        var file = png(path, 176, 71, -1);
        assertThrows(IllegalArgumentException.class, this::generate);
        Files.delete(file);
        png("demo/textures/gui/menu/previews/board.png", 176, 71, 175);
        assertThrows(IllegalArgumentException.class, this::generate);
        assertFalse(Files.exists(root.resolve("output")));
    }

    @Test
    void rejectsDuplicateKeysAndEscapingPaths() throws IOException {
        var assets = root.resolve("assets");
        var name = "demo/textures/gui/menu/example.png";
        var file = png(name, 176, 125, 175);
        var backgrounds = new MenuSkinResources();
        assertTrue(backgrounds.collect(assets, name, file));
        assertThrows(IllegalArgumentException.class, () -> backgrounds.collect(assets, name, file));
        assertThrows(IllegalArgumentException.class, () -> backgrounds.collect(assets,
                "demo/textures/gui/menu/../escape.png", file));
        var outside = Files.copy(file, root.resolve("outside.png"));
        assertThrows(IllegalArgumentException.class, () -> backgrounds.collect(assets,
                "demo/textures/gui/menu/escape.png", outside));
    }

    private Path png(String relative, int width, int height, int lastColumn) throws IOException {
        var path = root.resolve("assets").resolve(relative);
        Files.createDirectories(path.getParent());
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        if (lastColumn >= 0) {
            image.setRGB(lastColumn, height - 1, 0x01FFFFFF);
        }
        assertTrue(ImageIO.write(image, "png", path.toFile()));
        return path;
    }

    private void generate() throws IOException, ClassNotFoundException {
        TeaNekoResourcePackGenerator.main(new String[]{
                root.resolve("assets").toString(), root.resolve("output").toString(),
                "97.1", root.resolve("classes").toString()
        });
    }
}
