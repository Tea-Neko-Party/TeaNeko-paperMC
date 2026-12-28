package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;
import org.zexnocs.teaneko.mc.feature.breeding.PlanterCropFixture;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubPatterns.Pattern;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.*;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.shapeless;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.PADDLE_WHEEL;

/**
 * 通过登记物品和配方服务检验公开资格、替代选择与重载后的样板有效性。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class HubRecipesTest {
    private static final NamespacedKey FERTILIZER = new NamespacedKey("teaneko", "nitrophosphate");
    private static final NamespacedKey RACK = new NamespacedKey("teaneko", "crop_rack");
    private static final NamespacedKey HIDDEN = new NamespacedKey("example", "private");
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final List<FoliaStationRecipe> provided = new ArrayList<>();
    private MockedStatic<ItemStack> factory;
    private FoliaItemService items;
    private FoliaRecipeService recipes;
    private HubRecipes hub;
    private LogisticsContent logistics;

    @BeforeAll
    static void registries() {
        LogisticsContentTest.registries();
        var type = mock(ItemType.class);
        for (var material : List.of(Material.WHEAT, Material.SUGAR, Material.OAK_FENCE_GATE,
                Material.BAMBOO_FENCE_GATE, Material.GUNPOWDER, Material.BONE_MEAL)) {
            doReturn(type).when(Registry.ITEM).get(material.getKey());
        }
    }

    /** 复用育种登记物与物流模块。测试配方单独提供两种门，不改写全局栅栏门标签。 */
    @BeforeEach
    void prepare(@TempDir Path directory) {
        var stacks = new FoliaItemStackFixture();
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> stacks.restore(call.getArgument(0)));
        when(plugin.namespace()).thenReturn("teanekomc");
        var hidden = mock(IFoliaItemDefinition.class);
        when(hidden.key()).thenReturn(HIDDEN);
        when(hidden.version()).thenReturn(1);
        when(hidden.createStack()).thenAnswer(call -> ItemStack.of(Material.SUGAR));
        logistics = new LogisticsContent(new LogisticsText(directory.toString()));
        var keys = Set.of(FERTILIZER, RACK, new NamespacedKey("teaneko", "cat_tail_ear"));
        var definitions = new ArrayList<>(PlanterCropFixture.ITEMS.stream()
                .filter(item -> keys.contains(item.key())).toList());
        definitions.addAll(logistics.items());
        definitions.add(hidden);
        items = new FoliaItemService(() -> definitions);
        items.initialize(plugin);
        IFoliaRecipeProvider provider = ignored -> provided;
        recipes = new FoliaRecipeService(catalog(provider), items);
        hub = new HubRecipes(recipes);
    }

    @AfterEach
    void close() {
        if (recipes != null) {
            recipes.close();
        }
        if (items != null) {
            items.close();
        }
        if (factory != null) {
            factory.close();
        }
    }

    @Test
    void offersOnlyPublicLicensedRecipesAndLocksTheSelectedGate() {
        provided.addAll(logistics.recipes(items));
        var gates = anyOf(material(Material.OAK_FENCE_GATE), material(Material.BAMBOO_FENCE_GATE));
        var rack = items.create(RACK, 1);
        provided.add(shapeless(RACK, rack, gates, custom(FERTILIZER)).allowPattern(1));
        provided.add(shapeless(FERTILIZER, items.create(FERTILIZER, 3),
                material(Material.GUNPOWDER), material(Material.BONE_MEAL)).allowPattern(1));
        provided.add(shapeless(HIDDEN, rack, gates).allowPattern(1));
        provided.add(shapeless(new NamespacedKey("example", "input"), rack,
                anyOf(gates, custom(HIDDEN))).allowPattern(1));
        provided.add(shapeless(new NamespacedKey("example", "output"), items.create(HIDDEN, 1),
                custom(FERTILIZER)).allowPattern(1));
        provided.add(shapeless(new NamespacedKey("example", "multiple"), rack, gates, gates).allowPattern(1));
        provided.add(shapeless(new NamespacedKey("example", "unlicensed"), rack, gates));
        recipes.initialize(plugin);

        var choices = hub.choices();
        assertTrue(recipes.entries().containsKey(PADDLE_WHEEL));
        assertEquals(List.of(RACK.asString(), RACK.asString(), FERTILIZER.asString()),
                choices.stream().map(Pattern::recipeId).toList());
        var oak = choices.getFirst();
        var bamboo = choices.get(1);
        var fertilizer = choices.getLast();
        assertEquals(3, fertilizer.amount());
        assertEquals(1, oak.amount());
        assertTrue(oak.output().item(1).isSimilar(rack));
        assertTrue(fertilizer.output().item(1).isSimilar(items.create(FERTILIZER, 1)));
        assertTrue(hub.permits(fertilizer, List.of(StackSample.of(ItemStack.of(Material.GUNPOWDER)),
                StackSample.of(ItemStack.of(Material.BONE_MEAL)))));
        assertTrue(hub.permits(oak, List.of(StackSample.of(ItemStack.of(Material.OAK_FENCE_GATE)),
                fertilizer.output())));
        assertTrue(hub.permits(bamboo, List.of(StackSample.of(ItemStack.of(Material.BAMBOO_FENCE_GATE)),
                fertilizer.output())));
        assertFalse(hub.permits(oak, bamboo.inputs()));
        assertFalse(hub.permits(oak, List.of(oak.output(), fertilizer.output())));
        var hidden = new Pattern(HIDDEN.asString(), 1, List.of(oak.inputs().getFirst()), oak.output(), 1);
        assertFalse(hub.permits(hidden, hidden.inputs()));

        var renamed = oak.inputs().getFirst().item(1);
        renamed.editMeta(meta -> meta.displayName(Component.text("保留")));
        assertTrue(recipes.entries().get(RACK).matches(0, renamed));
        var changed = List.of(StackSample.of(renamed), fertilizer.output());
        assertFalse(hub.permits(oak, changed));
        assertFalse(hub.permits(new Pattern(oak.recipeId(), 1, changed, oak.output(), 1), changed));
        assertFalse(hub.permits(new Pattern(oak.recipeId(), 1, oak.inputs(), oak.inputs().getFirst(), 1),
                oak.inputs()));
        var lost = new StackSample(1, "!", 64);
        assertFalse(hub.permits(new Pattern(oak.recipeId(), 1, oak.inputs(), lost, 1), oak.inputs()));
        assertFalse(hub.permits(oak, List.of(lost, fertilizer.output())));
    }

    @Test
    void revalidatesMatcherOutputVersionAndLicenseAfterPublication() {
        var matcher = mock(IFoliaIngredientMatcher.class);
        var gate = ItemStack.of(Material.OAK_FENCE_GATE);
        when(matcher.examples(items)).thenReturn(List.of(gate));
        when(matcher.matches(any(), eq(items))).thenReturn(true);
        var recipe = shapeless(RACK, items.create(RACK, 1), matcher, custom(FERTILIZER));
        var licensed = recipe.allowPattern(1);
        provided.add(licensed);
        recipes.initialize(plugin);
        var pattern = hub.choices().getFirst();
        assertTrue(hub.permits(pattern, pattern.inputs()));
        when(matcher.matches(any(), eq(items))).thenReturn(false);
        assertFalse(hub.permits(pattern, pattern.inputs()));
        when(matcher.matches(any(), eq(items))).thenReturn(true);
        for (var replacement : List.of(recipe.allowPattern(2), recipe,
                shapeless(RACK, items.create(RACK, 2), matcher, custom(FERTILIZER)).allowPattern(1),
                shapeless(RACK, items.create(RACK, 1), material(Material.BAMBOO_FENCE_GATE),
                        custom(FERTILIZER)).allowPattern(1))) {
            provided.set(0, replacement);
            recipes.initialize(plugin);
            assertFalse(hub.permits(pattern, pattern.inputs()));
        }
        provided.clear();
        recipes.initialize(plugin);
        assertFalse(hub.permits(pattern, pattern.inputs()));
    }

    @Test
    void workbenchAndPatternRestrictionsCannotOverrideEachOther() {
        var recipe = shapeless(RACK, items.create(RACK, 1), custom(FERTILIZER));
        var licensed = recipe.allowPattern(1);
        var manual = recipe.workbenchOnly();
        assertEquals(0, recipe.patternVersion());
        assertThrows(IllegalArgumentException.class, () -> recipe.allowPattern(0));
        assertThrows(IllegalStateException.class, licensed::workbenchOnly);
        assertThrows(IllegalStateException.class, () -> manual.allowPattern(1));
    }
}
