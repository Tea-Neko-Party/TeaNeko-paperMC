package org.zexnocs.teaneko.client.reader;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.GuideFormat;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 核对原版组件在本地阅读器中的边界、页码与图片来源。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class GuideBookTest {
    private static final GuideFormat FORMAT = new GuideFormat("recipes", 1, 1);
    private static final String RETURN = "/teanekomc:guide";

    @Test
    void followsOriginalContentsAndPairsImagesByStableKey() {
        var book = GuideBook.read(List.of(index(), chapter(2, "collect", 1), chapter(3, "planter", 1)))
                .orElseThrow();
        assertEquals(RETURN, book.command());
        assertEquals(2, book.pages().getFirst().links().getLast().target());
        assertEquals(0, book.pages().getLast().links().getFirst().target());
        assertEquals("planter", book.pages().getLast().illustration());
        assertEquals("按服主文案显示\n换行", book.pages().getLast().body());
    }

    @Test
    void retainsOrdinaryBooksUnknownVersionsAndIncompleteNavigation() {
        assertTrue(GuideBook.read(List.of(Component.literal("配方图鉴"))).isEmpty());
        assertTrue(GuideBook.read(List.of(index().withStyle(s -> s.withInsertion("teaneko:guide/v2/recipes/1/1/1")),
                chapter(2, "collect", 1), chapter(3, "planter", 1))).isEmpty());
        assertTrue(GuideBook.read(List.of(index(), chapter(2, "collect", 1))).isEmpty());
        assertTrue(GuideBook.read(List.of(index(), chapter(3, "collect", 1), chapter(2, "planter", 1))).isEmpty());
        assertTrue(GuideBook.read(List.of(index(), chapter(2, "collect", 1), chapter(3, "planter", 3))).isEmpty());
    }

    @Test
    void onlyAllowsBoundDirectoryOrAdminReturnAndLocalImageKeys() {
        for (String command : List.of(RETURN, RETURN + " recipes", "/teanekomc:adminmenu")) {
            assertTrue(GuideBook.read(List.of(single(command, "new_topic"))).isPresent());
        }
        for (String command : List.of("/op test", RETURN + " home", RETURN + " recipes extra", RETURN + "\n/help")) {
            assertTrue(GuideBook.read(List.of(single(command, ""))).isEmpty());
        }
        assertTrue(GuideBook.read(List.of(single(RETURN, "../bad"))).isEmpty());
        assertTrue(GuideBook.read(List.of(single(RETURN, "https://example.invalid"))).isEmpty());
    }

    @Test
    void returnsOnlyToAnExactPageOfTheSameShelfAndRejectsMalformedNumbers() {
        var format = new GuideFormat("recipes", 46, 0);
        String command = RETURN + " recipes 2";
        var page = Component.literal("第 46 册").withStyle(s -> s.withInsertion(format.marker(1)))
                .append(body("collect")).append(back(command));
        var book = GuideBook.read(List.of(page)).orElseThrow();
        assertEquals(format, book.format());
        assertEquals(command, book.command());
        assertTrue(GuideBook.read(List.of(single(RETURN + " recipes 1", ""))).isPresent());
        for (var suffix : List.of("0", "-1", "02", "+2", " 2", "2 ", "２", "2147483648", "2 3", "2\n/help")) {
            assertTrue(GuideBook.read(List.of(single(RETURN + " recipes " + suffix, ""))).isEmpty(), suffix);
        }
        for (var invalid : List.of(RETURN + " other 2", RETURN + " recipes2 2", RETURN + " 2",
                "/teanekomc:adminmenu 2", "/guide recipes 2", "/op recipes 2")) {
            assertTrue(GuideBook.read(List.of(single(invalid, ""))).isEmpty(), invalid);
        }
        var pagedIndex = Component.literal("配方图鉴").withStyle(s -> s.withInsertion(FORMAT.marker(1)))
                .append(link(2)).append(link(3)).append(back(command));
        assertTrue(GuideBook.read(List.of(pagedIndex, chapter(2, "collect", 1), chapter(3, "planter", 1))).isEmpty());
    }

    @Test
    void everyPlateHasAnImageAndCaption() throws IOException {
        var plates = properties("/assets/teaneko/reader/plates.properties");
        var labels = properties("/assets/teaneko/i18n/zh_cn/reader.properties");
        assertTrue(plates.containsKey("default"));
        for (var key : plates.stringPropertyNames()) {
            String file = plates.getProperty(key);
            boolean wide = key.startsWith("wide.");
            String folder = wide ? "wide/" : "";
            String caption = (wide ? "reader.wide." : "reader.") + file;
            assertFalse(labels.getProperty(caption).isBlank());
            try (var input = getClass().getResourceAsStream("/assets/teaneko/textures/reader/" + folder + file + ".png")) {
                assertNotNull(input, key);
                var image = ImageIO.read(input);
                assertEquals(wide ? 128 : 16, image.getWidth(), key);
                assertEquals(wide ? 96 : 16, image.getHeight(), key);
            }
        }
    }

    @Test
    void resolvesStepDiagramsWithoutReplacingVolumeCovers() throws IOException {
        var plates = properties("/assets/teaneko/reader/plates.properties");
        assertEquals("breeding_layout", plates.getProperty("wide.breeding.layout"));
        assertFalse(plates.containsKey("wide.recipes.planter"));
        assertNull(getClass().getResource("/assets/teaneko/textures/reader/wide/planter.png"));
        assertEquals("collector", plates.getProperty("wide.recipes.collect"));
        assertEquals("network", plates.getProperty("wide.recipes.network"));
        assertEquals("planter", plates.getProperty("recipes.1"));
        assertEquals("cat_tail_ear", plates.getProperty("breeding.1"));
    }

    @Test
    void craftingPagesUseRealItemsAndCountsInWorkbenchSlots() throws IOException, URISyntaxException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // 离线夹具没有登录包，仅为这些样品绑定堆叠上限。
        var defaults = DataComponentMap.builder().set(DataComponents.MAX_STACK_SIZE, 64).build();
        for (var item : List.of(Items.DIRT, Items.COMPOSTER, Items.PAPER, Items.GLASS, Items.SUGAR,
                Items.OAK_FENCE_GATE, Items.GUNPOWDER, Items.BONE_MEAL, Items.FERMENTED_SPIDER_EYE)) {
            var holder = BuiltInRegistries.ITEM.get(BuiltInRegistries.ITEM.getKey(item)).orElseThrow();
            if (!holder.areComponentsBound()) {
                holder.bindComponents(defaults);
            }
        }
        var labels = properties("/assets/teaneko/i18n/zh_cn/reader.properties");
        String orchid = "breeding.spider_orchid_seed";
        for (String key : List.of("recipes.read", "recipes.planter", "breeding.prepare", "breeding.recipe", orchid)) {
            var recipe = GuideRecipe.create(key, ResourceProvider.EMPTY);
            assertNotNull(recipe);
            assertFalse(labels.getProperty(recipe.caption()).isBlank());
            var slots = recipe.slots();
            for (var sample : slots.values()) {
                if (sample.image() != null) {
                    assertNotNull(getClass().getResource("/assets/teaneko/" + sample.image().getPath()));
                }
            }
            var output = slots.get(0).stack();
            if (key.startsWith("recipes.")) {
                assertEquals(Set.of(0, 2, 5, 8), slots.keySet());
                assertEquals(Identifier.parse("teaneko:crops/cat_tail_ear"),
                        slots.get(2).stack().get(DataComponents.ITEM_MODEL));
                assertTrue(slots.get(5).stack().is(Items.DIRT));
                assertTrue(slots.get(8).stack().is(Items.COMPOSTER));
                assertEquals(Identifier.parse("teaneko:machines/planter"), output.get(DataComponents.ITEM_MODEL));
                assertEquals(1, output.getCount());
            } else if (key.equals("breeding.prepare")) {
                assertEquals(Set.of(0, 1, 2), slots.keySet());
                assertTrue(slots.get(1).stack().is(Items.GUNPOWDER));
                assertTrue(slots.get(2).stack().is(Items.BONE_MEAL));
                assertEquals(Identifier.parse("teaneko:crops/nitrophosphate"), output.get(DataComponents.ITEM_MODEL));
                assertEquals(3, output.getCount());
            } else if (key.equals(orchid)) {
                assertEquals(Set.of(0, 1, 2), slots.keySet());
                assertTrue(slots.values().stream().allMatch(sample -> sample.stack().getCount() == 1));
                assertTrue(slots.get(1).stack().is(Items.PAPER));
                assertEquals(Identifier.parse("teaneko:crops/cat_tail_ear"),
                        slots.get(1).stack().get(DataComponents.ITEM_MODEL));
                assertTrue(slots.get(2).stack().is(Items.FERMENTED_SPIDER_EYE));
                assertTrue(output.is(Items.PAPER));
                assertEquals(Identifier.parse("teaneko:crops/spider_orchid"), output.get(DataComponents.ITEM_MODEL));
                assertEquals(Identifier.parse("teaneko:textures/reader/spider_orchid.png"), slots.get(0).image());
                // 无物品模型时也要展示已印好图案的成品袋，与资源包最终图逐字节一致。
                try (var packet = getClass().getResourceAsStream("/assets/teaneko/textures/item/crops/spider_orchid.png");
                     var fallback = getClass().getResourceAsStream("/assets/teaneko/textures/reader/spider_orchid.png")) {
                    assertNotNull(packet);
                    assertNotNull(fallback);
                    assertArrayEquals(packet.readAllBytes(), fallback.readAllBytes());
                }
            } else {
                assertEquals(Set.of(0, 1, 2), slots.keySet());
                assertTrue(slots.get(1).stack().is(Items.OAK_FENCE_GATE));
                assertEquals(Identifier.parse("teaneko:crops/nitrophosphate"),
                        slots.get(2).stack().get(DataComponents.ITEM_MODEL));
                assertEquals(Identifier.parse("teaneko:crops/rack"), output.get(DataComponents.ITEM_MODEL));
                assertEquals(1, output.getCount());
            }
        }
        var location = new PackLocationInfo("teaneko", Component.empty(), PackSource.DEFAULT, Optional.empty());
        var root = Path.of(getClass().getResource("/assets/teaneko").toURI()).getParent().getParent();
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES,
                List.of(new PathPackResources(location, root)))) {
            var recipe = GuideRecipe.create(orchid, resources);
            assertNotNull(recipe);
            assertTrue(recipe.slots().values().stream().allMatch(sample -> sample.image() == null));
        }
        assertNull(GuideRecipe.create("recipes.collect", ResourceProvider.EMPTY));
    }

    private static Properties properties(String path) throws IOException {
        var result = new Properties();
        try (var reader = new InputStreamReader(GuideBookTest.class.getResourceAsStream(path), StandardCharsets.UTF_8)) {
            result.load(reader);
        }
        return result;
    }

    private static MutableComponent index() {
        return Component.literal("配方图鉴").withStyle(s -> s.withInsertion(FORMAT.marker(1)))
                .append(link(2)).append(link(3)).append(back(RETURN));
    }

    private static Component chapter(int page, String key, int destination) {
        return Component.literal("章").withStyle(s -> s.withInsertion(FORMAT.marker(page)))
                .append(body(key)).append(link(destination)).append(back(RETURN));
    }

    private static Component single(String command, String key) {
        return Component.literal("章").withStyle(s -> s.withInsertion(new GuideFormat("recipes", 1, 0).marker(1)))
                .append(body(key)).append(back(command));
    }

    private static Component body(String key) {
        return Component.literal("按服主文案显示\n换行").withStyle(s -> s.withInsertion(GuideFormat.BODY + key));
    }

    private static Component link(int page) {
        return Component.literal("章节").withStyle(s -> s.withClickEvent(new ClickEvent.ChangePage(page)));
    }

    private static Component back(String command) {
        return Component.literal("返回").withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(command)));
    }
}
