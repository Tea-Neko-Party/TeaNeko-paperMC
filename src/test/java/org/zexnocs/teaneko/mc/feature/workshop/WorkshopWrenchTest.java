package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem.Registered;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem.Vanilla;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;

/**
 * 通过正式物品、配方图鉴和公开配方目录检查扳手身份、摆位及原料边界。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
class WorkshopWrenchTest {
    @Test
    void publicWorkbenchRecipeUsesPlainMaterialsAndProducesOnlyTheRegisteredTool(@TempDir Path directory) {
        FoliaMenuTypeFixture.initialize();
        for (var material : List.of(Material.STICK, Material.COPPER_INGOT, Material.ECHO_SHARD)) {
            doReturn(mock(ItemType.class)).when(Registry.ITEM).get(material.getKey());
        }
        var content = catalog(new WorkshopWrench(directory.toString()));
        var items = new FoliaItemService(content);
        var recipes = new FoliaRecipeService(content, items);
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            items.initialize(plugin);
            recipes.initialize(plugin);

            var key = new NamespacedKey("teaneko", "wrench");
            var entry = recipes.browse(new Registered(key)).producing().getFirst();
            var wrench = entry.recipe().outputs().getFirst();
            assertEquals(key, items.keyOf(wrench).orElseThrow());
            assertEquals(1, wrench.getAmount());
            assertTrue(wrench.isSimilar(items.create(key, 1)));
            var model = new NamespacedKey("teaneko", "tools/wrench");
            assertEquals(model, wrench.getItemMeta().getItemModel());
            var imitation = ItemStack.of(Material.ECHO_SHARD);
            imitation.editMeta(meta -> meta.setItemModel(model));
            assertTrue(items.keyOf(imitation).isEmpty());

            var publicRule = recipes.catalog().rules().getFirst();
            assertEquals(key.asString(), publicRule.id());
            assertTrue(publicRule.requiresWorkbench());
            assertEquals(List.of("S", "C"), publicRule.shape());
            for (int slot = 0; slot < 2; slot++) {
                var material = slot == 0 ? Material.STICK : Material.COPPER_INGOT;
                assertEquals(List.of(entry), recipes.using(new Vanilla(material)));
                var input = ItemStack.of(material);
                assertTrue(entry.matches(slot, input));
                assertFalse(entry.matches(1 - slot, input));
                input.editPersistentDataContainer(tags -> tags.set(new NamespacedKey(plugin, "item/type"),
                        PersistentDataType.STRING, key.asString()));
                assertFalse(entry.matches(slot, input));
            }
        } finally {
            recipes.close();
            items.close();
        }
    }
}
