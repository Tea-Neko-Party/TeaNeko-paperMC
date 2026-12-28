package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import io.papermc.paper.registry.keys.tags.ItemTypeTagKeys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem.Registered;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem.Vanilla;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplyPermit;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplyRoute;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplySetting;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;

/**
 * 通过正式登记、配方编译和图鉴索引核对物流物品，按已存许可核对转运器外观。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
class LogisticsContentTest {
    private static final NamespacedKey EAR = new NamespacedKey("teaneko", "cat_tail_ear");
    private static final NamespacedKey SEED = new NamespacedKey("teaneko", "cat_tail");
    private static final List<Material> SIGNS = List.of(Material.OAK_SIGN, Material.BAMBOO_SIGN, Material.POPLAR_SIGN);

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        for (var material : List.of(Material.PAPER, Material.GLASS, Material.COPPER_INGOT, Material.REDSTONE,
                Material.IRON_NUGGET, Material.HOPPER, Material.DROPPER, Material.BARREL, Material.BOOK, Material.CHEST,
                Material.REDSTONE_TORCH, Material.COPPER_GRATE, Material.TRIPWIRE_HOOK, Material.COMPARATOR)) {
            var type = mock(ItemType.class);
            doReturn(type).when(Registry.ITEM).get(material.getKey());
        }
        var signs = SIGNS.stream().map(material -> {
            var type = mock(ItemType.class);
            when(type.getKey()).thenReturn(material.getKey());
            doReturn(type).when(Registry.ITEM).get(material.getKey());
            return type;
        }).toList();
        doReturn(signs).when(Registry.ITEM).getTagValues(ItemTypeTagKeys.SIGNS);
    }

    @Test
    void registersProductsAndProtectsTheirRecipes(@TempDir Path directory) {
        var labels = new LogisticsText(directory.toString());
        var content = catalog(new LogisticsContent(labels), crop(EAR), crop(SEED));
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
            verifyProducts(labels, items, recipes);
            verifyIngredients(items, recipes);
            var legacy = stacks.stack(Material.GLASS, 1, Map.of(
                    new NamespacedKey("teanekomc", "item/type"), "teaneko:transporter",
                    new NamespacedKey("teanekomc", "item/version"), 1));
            legacy.editMeta(meta -> {
                meta.setItemModel(new NamespacedKey("teaneko", "machines/transporter"));
                meta.lore(List.of(Component.text(labels.messages.text("item.teaneko.transporter.story")),
                        Component.text(labels.messages.text("item.teaneko.machine.unavailable"))));
            });
            assertEquals(TRANSPORTER, items.keyOf(legacy).orElseThrow());
            assertEquals(Material.HOPPER.getKey(), items.menuFallback(legacy).orElseThrow());
        } finally {
            recipes.close();
            items.close();
        }
    }

    /** 原稿送出端在正 X 轴，展示实体初始转半周，再应用视图的 Y 轴旋转。 */
    @ParameterizedTest
    @CsvSource({"1,0", "-1,0", "0,1", "0,-1"})
    void transporterOutletFacesTheAuthorizedReceiverEvenWhenPaused(int dx, int dz) {
        try (var workshop = new WorkshopFixture()) {
            var transporter = workshop.place(TRANSPORTER, 5, 5);
            var source = workshop.place(SILO, 5 - dx, 5 - dz);
            var target = workshop.place(new NamespacedKey("teaneko", "extractor"), 5 + dx, 5 + dz);
            var machine = new LogisticsBlock.TransporterBlock(workshop, mock(), workshop.settings);
            var instance = new FoliaBlockInstance(machine.key(), transporter.instanceId(), machine.carrier());
            var block = mock(Block.class);
            var unbound = machine.view(block, instance);
            assertEquals(NamespacedKey.fromString("teaneko:machines/transporter/block"), unbound.base());
            assertEquals(FoliaViewRotation.BACK, unbound.rotation());
            assertTrue(new NetworkRoutes(workshop, transporter).supplies(transporter).isEmpty());
            var route = new SupplyRoute(source, transporter, target, workshop.ear,
                    new NamespacedKey("teaneko", "extractor/cat_tail_ear"), 8, 0);
            var id = UUID.randomUUID();
            for (boolean enabled : List.of(true, false)) {
                var permit = new SupplyPermit(id, route, enabled);
                workshop.data.get(transporter).put(SupplySetting.KEY, SupplySetting.of(permit));
                var rotation = machine.view(block, instance).rotation();
                assertEquals(dx, -rotation.cos());
                assertEquals(dz, rotation.sin());
            }
            workshop.data.get(transporter).put(SupplySetting.KEY, SupplySetting.EMPTY);
            assertEquals(unbound, machine.view(block, instance));
        }
    }

    /** 以同样的纸质载体登记两种育种物品，防止仅凭材料通过配方。 */
    private static IFoliaItemDefinition crop(NamespacedKey key) {
        var item = mock(IFoliaItemDefinition.class);
        when(item.key()).thenReturn(key);
        when(item.version()).thenReturn(1);
        when(item.createStack()).thenAnswer(call -> ItemStack.of(Material.PAPER));
        return item;
    }

    private static void verifyProducts(LogisticsText labels, FoliaItemService items, FoliaRecipeService recipes) {
        var slots = Map.of(PADDLE_WHEEL, 9, REED, 8, SILO, 3, COLLECTOR, 3, TRANSPORTER, 2, HUB, 6);
        assertEquals(slots.keySet(), recipes.entries().keySet());
        assertEquals(slots.keySet(), items.modelCategories().keySet());
        for (var key : slots.keySet()) {
            var entry = recipes.entries().get(key);
            var rule = assertInstanceOf(FoliaStationRecipe.class, entry.recipe());
            assertEquals(FoliaStationRecipe.Station.SHAPELESS, rule.station());
            assertTrue(rule.requiresWorkbench());
            assertEquals(slots.get(key), rule.inputs().size());
            assertTrue(rule.inputs().stream().allMatch(input -> input.amount() == 1 && input.consumed()));
            assertEquals(List.of(entry), recipes.producing(new Registered(key)));
            var output = rule.outputs().getFirst();
            assertEquals(1, output.getAmount());
            assertEquals(key, items.keyOf(output).orElseThrow());
            assertEquals("neko_tech", items.modelCategories().get(key));
            boolean part = key.equals(PADDLE_WHEEL) || key.equals(REED);
            assertEquals(part ? "materials" : "machines", items.recipeCategories().get(key));
            assertEquals(part ? Material.PAPER : Material.GLASS, output.getType());
            var meta = output.getItemMeta();
            var path = (part ? "machines/parts/" : "machines/") + key.getKey();
            assertEquals(new NamespacedKey("teaneko", path), meta.getItemModel());
            assertEquals(labels.messages.text("item.teaneko." + key.getKey() + ".name"),
                    assertInstanceOf(TextComponent.class, meta.itemName()).content());
            assertEquals(key.equals(SILO) || key.equals(TRANSPORTER) ? 3 : 2, meta.lore().size());
            if (part) {
                assertEquals(labels.messages.text("item.teaneko." + key.getKey() + ".use"),
                        assertInstanceOf(TextComponent.class, meta.lore().getLast()).content());
            }
        }
        var capacity = items.create(SILO, 1).getItemMeta().lore().getLast();
        assertEquals(labels.messages.format("item.teaneko.silo.capacity", Map.of("stacks", 64)),
                assertInstanceOf(TextComponent.class, capacity).content());
    }

    private static void verifyIngredients(FoliaItemService items, FoliaRecipeService recipes) {
        var entries = recipes.entries();
        var ear = items.create(EAR, 1);
        var seed = items.create(SEED, 1);
        assertEquals(Set.of(entries.get(PADDLE_WHEEL), entries.get(REED), entries.get(SILO)),
                Set.copyOf(recipes.using(new Registered(EAR))));
        assertTrue(recipes.using(new Registered(SEED)).isEmpty());
        for (var cost : Map.of(PADDLE_WHEEL, 8, REED, 6, SILO, 1).entrySet()) {
            var recipe = entries.get(cost.getKey());
            for (int slot = 0; slot < cost.getValue(); slot++) {
                assertTrue(recipe.matches(slot, ear));
                assertFalse(recipe.matches(slot, seed));
                assertFalse(recipe.matches(slot, ItemStack.of(Material.PAPER)));
            }
        }
        assertTrue(entries.get(PADDLE_WHEEL).matches(8, ItemStack.of(Material.COPPER_INGOT)));
        assertTrue(entries.get(REED).matches(6, ItemStack.of(Material.REDSTONE)));
        assertTrue(entries.get(REED).matches(7, ItemStack.of(Material.IRON_NUGGET)));
        var collector = entries.get(COLLECTOR);
        var transporter = entries.get(TRANSPORTER);
        assertEquals(List.of(collector, transporter), recipes.using(new Registered(PADDLE_WHEEL)));
        assertEquals(List.of(transporter), recipes.browse(new Registered(TRANSPORTER)).producing());
        assertTrue(transporter.matches(0, items.create(PADDLE_WHEEL, 1)));
        assertFalse(transporter.matches(0, items.create(REED, 1)));
        var dropper = ItemStack.of(Material.DROPPER);
        assertTrue(transporter.matches(1, dropper));
        dropper.editMeta(meta -> meta.displayName(Component.text("保留")));
        assertFalse(transporter.matches(1, dropper));
        assertTrue(collector.matches(0, items.create(PADDLE_WHEEL, 1)));
        assertTrue(collector.matches(1, ItemStack.of(Material.HOPPER)));
        assertTrue(collector.matches(2, ItemStack.of(Material.BARREL)));
        var silo = entries.get(SILO);
        assertTrue(silo.matches(1, ItemStack.of(Material.BARREL)));
        for (var sign : SIGNS) {
            assertTrue(silo.matches(2, ItemStack.of(sign)));
            assertEquals(List.of(silo), recipes.using(new Vanilla(sign)));
        }
        assertFalse(silo.matches(2, ItemStack.of(Material.OAK_HANGING_SIGN)));
        var hub = entries.get(HUB);
        assertEquals(List.of(hub), recipes.using(new Registered(REED)));
        var reed = items.create(REED, 1);
        assertTrue(hub.matches(0, reed));
        assertTrue(hub.matches(1, reed));
        assertFalse(hub.matches(1, ear));
        assertTrue(hub.matches(2, ItemStack.of(Material.BOOK)));
        assertTrue(hub.matches(3, ItemStack.of(Material.CHEST)));
        assertTrue(hub.matches(4, ItemStack.of(Material.GLASS)));
        assertFalse(hub.matches(4, items.create(SILO, 1)));
        assertTrue(hub.matches(5, ItemStack.of(Material.REDSTONE_TORCH)));
    }
}
