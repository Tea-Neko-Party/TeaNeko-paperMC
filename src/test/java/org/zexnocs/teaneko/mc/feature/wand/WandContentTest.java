package org.zexnocs.teaneko.mc.feature.wand;

import net.kyori.adventure.text.TextComponent;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.placement.FoliaPlacementService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem.Registered;
import org.zexnocs.teaneko.mc.feature.breeding.PlanterCropFixture;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;
import static org.zexnocs.teaneko.mc.feature.wand.WandContent.DUSK_BELL_WAND;

/**
 * 通过正式育种物品和配方索引核对暮铃手杖的做法、用途与同材质物品的身份边界。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
class WandContentTest {
    @Test
    void readsLimitFromExistingConfigAndRejectsInvalidLimits(@TempDir Path directory) throws IOException {
        var config = directory.resolve("config.yml");
        Files.writeString(config, "debug: false\n");
        assertEquals(24, new WandContent(directory.toString()).limit);
        for (var value : List.of(1, 64)) {
            Files.writeString(config, "building-wand:\n  limit: " + value);
            assertEquals(value, new WandContent(directory.toString()).limit);
        }
        for (var value : List.of("0", "65", "1.5", "true", "'24'")) {
            Files.writeString(config, "building-wand:\n  limit: " + value);
            assertThrows(IllegalStateException.class, () -> new WandContent(directory.toString()));
        }
    }

    @Test
    void craftsOneWandFromHarvestAndTwoOrdinarySticks(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("config.yml"), "building-wand:\n  limit: 3\n");
        FoliaMenuTypeFixture.initialize();
        for (var material : List.of(Material.STICK, Material.ECHO_SHARD, Material.PAPER,
                Material.LILY_OF_THE_VALLEY, Material.PURPLE_DYE)) {
            doReturn(mock(ItemType.class)).when(Registry.ITEM).get(material.getKey());
        }
        var bell = new NamespacedKey("teaneko", "dusk_bell");
        var lily = new NamespacedKey("teaneko", "dusk_lily");
        var seed = PlanterCropFixture.ITEMS.stream().filter(item -> lily.equals(item.key())).findFirst().orElseThrow();
        var wands = new WandContent(directory.toString());
        var content = catalog(wands, PlanterCropFixture.HARVESTS.get(bell), seed);
        var items = new FoliaItemService(content);
        var recipes = new FoliaRecipeService(content, items);
        var placement = mock(FoliaPlacementService.class);
        doReturn(mock(IFoliaBlockPlacement.class)).when(placement).placement();
        var tool = new WandService(wands, items, List::of, placement, mock(FoliaPlayerDirectory.class),
                mock(FoliaExecutionService.class), mock(ILogger.class));
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            items.initialize(plugin);
            recipes.initialize(plugin);
            tool.initialize(plugin);

            var entry = recipes.using(new Registered(bell)).getFirst();
            assertEquals(List.of(entry), recipes.producing(new Registered(DUSK_BELL_WAND)));
            var recipe = assertInstanceOf(FoliaStationRecipe.class, entry.recipe());
            assertTrue(recipe.requiresWorkbench());
            assertEquals(List.of("B  ", " S ", "  S"), recipe.shape());
            var wand = recipe.outputs().getFirst();
            assertEquals(Material.ECHO_SHARD, wand.getType());
            assertEquals(Material.ECHO_SHARD.getKey(), items.menuFallback(wand).orElseThrow());
            var rules = tool.localRules();
            assertEquals(DUSK_BELL_WAND.asString(), rules.tool().key());
            assertEquals("minecraft:echo_shard", rules.tool().material());
            assertEquals(1, rules.tool().version());
            assertEquals(3, rules.limit());
            assertTrue(rules.allowed().isEmpty());
            assertEquals(1, wand.getAmount());
            var granted = items.create(DUSK_BELL_WAND, 1);
            var full = items.create(DUSK_BELL_WAND, 64);
            assertEquals(64, full.getAmount());
            assertTrue(wand.isSimilar(granted));
            var binding = FoliaPlacementUse.forTool(wand);
            assertNotNull(binding);
            assertSame(binding, FoliaPlacementUse.forTool(granted));
            assertSame(binding, FoliaPlacementUse.forTool(full));
            var imitation = ItemStack.of(Material.ECHO_SHARD);
            imitation.editMeta(meta -> meta.setItemModel(wand.getItemMeta().getItemModel()));
            assertNull(FoliaPlacementUse.forTool(imitation));
            granted.editPersistentDataContainer(tags -> tags.set(new NamespacedKey(plugin, "item/version"),
                    PersistentDataType.INTEGER, Integer.MAX_VALUE));
            assertNull(FoliaPlacementUse.forTool(granted));
            assertThrows(IllegalArgumentException.class, () -> items.create(DUSK_BELL_WAND, 65));
            var limit = wands.messages.format("item.teaneko.dusk_bell_wand.limit", Map.of("limit", 3));
            assertTrue(limit.contains("3"));
            assertTrue(wand.getItemMeta().lore().stream()
                    .anyMatch(line -> line instanceof TextComponent text && text.content().equals(limit)));
            assertEquals(new NamespacedKey("teaneko", "tools/dusk_bell_wand"), wand.getItemMeta().getItemModel());
            assertTrue(entry.matches(0, items.create(bell, 1)));
            assertFalse(entry.matches(0, items.create(lily, 1)));
            assertFalse(entry.matches(0, ItemStack.of(Material.PAPER)));
            for (int slot = 1; slot <= 2; slot++) {
                assertTrue(entry.matches(slot, ItemStack.of(Material.STICK)));
                assertFalse(entry.matches(slot, wand));
            }
        } finally {
            tool.close();
            recipes.close();
            items.close();
        }
    }
}
