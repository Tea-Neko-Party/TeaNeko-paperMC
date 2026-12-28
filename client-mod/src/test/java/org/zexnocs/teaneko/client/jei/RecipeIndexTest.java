package org.zexnocs.teaneko.client.jei;

import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.client.PreviewItems;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Registered;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Vanilla;
import org.zexnocs.teaneko.view.RecipeCatalog.Input;
import org.zexnocs.teaneko.view.RecipeCatalog.Output;
import org.zexnocs.teaneko.view.RecipeCatalog.Rule;
import org.zexnocs.teaneko.view.RecipeCatalog.Station;

import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static mezz.jei.api.recipe.RecipeIngredientRole.CRAFTING_STATION;
import static mezz.jei.api.recipe.RecipeIngredientRole.INPUT;
import static mezz.jei.api.recipe.RecipeIngredientRole.OUTPUT;
import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.client.jei.RecipeIndex.CRAFTING;
import static org.zexnocs.teaneko.client.jei.RecipeIndex.PROCESSING;

/**
 * 从 JEI 公开的焦点与目录更换入口验证同载体物品、工作站以及旧书签的授权边界。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
class RecipeIndexTest {
    private final RecipeIndex index = new RecipeIndex();
    private final Set<Object> sidebar = new HashSet<>();
    private final Set<Object> categories = new HashSet<>();
    // 不启动图形环境，仅记录 JEI 对外接口上实际收到的侧栏和分类更新。
    private final IJeiRuntime runtime = (IJeiRuntime) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{IJeiRuntime.class, IRecipeManager.class, IIngredientManager.class},
            (self, method, args) -> switch (method.getName()) {
                case "getIngredientManager", "getRecipeManager" -> self;
                case "hideRecipeCategory" -> categories.remove(args[0]);
                case "unhideRecipeCategory" -> categories.add(args[0]);
                case "addIngredientsAtRuntime" -> sidebar.addAll((Collection<?>) args[1]);
                case "removeIngredientsAtRuntime" -> sidebar.removeAll((Collection<?>) args[1]);
                case "refreshIngredientsAtRuntime" -> {
                    assertTrue(sidebar.containsAll((Collection<?>) args[1]));
                    yield null;
                }
                default -> throw new AssertionError(method);
            });

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void realStacksAndVanillaPaperHaveIndependentRecipesAndUsages() {
        var a = new Registered("teaneko:a", 1, "minecraft:paper", "种子甲", "", "");
        var b = new Registered("teaneko:b", 1, "minecraft:paper", "种子乙", "", "");
        var grinder = new Registered("teaneko:grinder", 1, "minecraft:glass", "磨碎机", "", "");
        var choices = new Input(1, true, List.of(0, 1));
        var craft = new Rule("teaneko:craft", Station.SHAPED, "", List.of("A A"), false,
                List.of(choices, choices), List.of(new Output(1, 3)), 0, 0);
        var process = new Rule("teaneko:process", Station.PROCESSING, grinder.key(), List.of(), false,
                List.of(new Input(2, true, List.of(2))), List.of(new Output(0, 1)), 0, 0);
        var catalog = new RecipeCatalog(List.of(a, b, new Vanilla("minecraft:paper"), grinder), List.of(craft, process));
        index.replace(runtime, catalog);
        var physical = PreviewItems.tagged(Items.PAPER, a.key(), 1);
        var first = new TeaIngredients.Entry(index.ingredients.identify(physical), 1);
        var second = new TeaIngredients.Entry(index.ingredients.identify(PreviewItems.tagged(Items.PAPER, b.key(), 1)), 1);
        assertNull(index.ingredients.identify(PreviewItems.tagged(Items.GLASS, a.key(), 1)));
        assertNull(index.ingredients.identify(PreviewItems.tagged(Items.PAPER, a.key(), 2)));
        assertNotEquals(first.uid(), second.uid());
        var use = new Focus<>(INPUT, TeaIngredients.TYPE, first);
        assertEquals(List.of(CRAFTING), index.getRecipeTypes(use));
        assertEquals(List.of(craft), index.getRecipes(CRAFTING, use));
        assertEquals(List.of(craft), index.getRecipes(CRAFTING, new Focus<>(INPUT, TeaIngredients.TYPE, second)));
        assertEquals(List.of(process), index.getRecipes(PROCESSING, new Focus<>(OUTPUT, TeaIngredients.TYPE, first)));
        assertTrue(index.getRecipes(PROCESSING, new Focus<>(OUTPUT, TeaIngredients.TYPE, second)).isEmpty());
        assertTrue(index.getRecipeTypes(new Focus<>(INPUT, VanillaTypes.ITEM_STACK, physical)).isEmpty());
        var incomplete = PreviewItems.tagged(Items.PAPER, "", 1);
        assertTrue(index.getRecipeTypes(new Focus<>(INPUT, VanillaTypes.ITEM_STACK, incomplete)).isEmpty());
        assertEquals(List.of(process), index.getRecipes(PROCESSING,
                new Focus<>(INPUT, VanillaTypes.ITEM_STACK, new ItemStack(Items.PAPER))));
        var held = PreviewItems.tagged(Items.GLASS, grinder.key(), 1);
        var machine = new TeaIngredients.Entry(index.ingredients.identify(held), 1);
        assertEquals(List.of(process), index.getRecipes(PROCESSING,
                new Focus<>(CRAFTING_STATION, TeaIngredients.TYPE, machine)));
        assertTrue(index.getRecipeTypes(new Focus<>(INPUT, TeaIngredients.TYPE, machine)).isEmpty());
        assertTrue(index.ingredients.getCheatItemStack(first).isEmpty());
    }

    @Test
    void sameIdsOnAnotherServerNeverRestoreOldFocusOrArtwork() {
        var recipe = new Rule("teaneko:seed", Station.SHAPELESS, "", List.of(), false,
                List.of(new Input(1, true, List.of(1))), List.of(new Output(0, 1)), 0, 0);
        var a = new Registered("teaneko:seed", 1, "minecraft:paper", "甲服种子", "teaneko:a", "");
        var b = new Registered(a.key(), 1, "minecraft:paper", "乙服种子", "teaneko:b", "");
        var physical = PreviewItems.tagged(Items.PAPER, a.key(), 1);
        index.replace(runtime, new RecipeCatalog(List.of(a, new Vanilla("minecraft:wheat")), List.of(recipe)));
        var first = new TeaIngredients.Entry(index.ingredients.identify(physical), 1);
        var oldFocus = new Focus<>(OUTPUT, TeaIngredients.TYPE, first);
        var codec = index.ingredients.codec;
        var bookmark = codec.encodeStart(JsonOps.INSTANCE, first).getOrThrow();
        assertEquals(new JsonPrimitive("teaneko:seed|1|minecraft:paper"), bookmark);
        assertEquals(Set.of(CRAFTING), categories);
        assertEquals(Set.of(first), sidebar);
        index.replace(runtime, null);
        assertNull(index.ingredients.identify(physical));
        assertTrue(sidebar.isEmpty());
        assertTrue(categories.isEmpty());
        assertTrue(index.getRecipes(CRAFTING).isEmpty());
        // JEI 可能在断开后才保存，下一次启动只在请求目录之前反序列化一次。
        assertEquals(bookmark, codec.encodeStart(JsonOps.INSTANCE, first).getOrThrow());
        var restored = codec.parse(JsonOps.INSTANCE, bookmark).getOrThrow();
        var history = new Focus<>(OUTPUT, TeaIngredients.TYPE, restored);
        assertTrue(index.getRecipeTypes(history).isEmpty());
        assertEquals(RecipeText.label("unknown"), index.ingredients.getDisplayName(restored));
        assertEquals(bookmark, codec.encodeStart(JsonOps.INSTANCE, restored).getOrThrow());
        var updated = new Rule(recipe.id(), Station.PROCESSING, "", List.of(), false,
                List.of(), List.of(new Output(0, 4)), 0, 0);
        index.replace(runtime, new RecipeCatalog(List.of(b), List.of(updated)));
        assertTrue(index.getRecipeTypes(oldFocus).isEmpty());
        assertNull(index.catalogFor(recipe));
        assertEquals(RecipeText.label("unknown"), index.ingredients.getDisplayName(first));
        assertEquals(b.name(), index.ingredients.getDisplayName(restored));
        assertEquals(Set.of(new TeaIngredients.Entry(b, 1)), sidebar);
        assertEquals(Set.of(PROCESSING), categories);
        assertEquals(List.of(updated), index.getRecipes(PROCESSING, history));
        index.replace(runtime, null);
        assertTrue(index.getRecipeTypes(history).isEmpty());
        var tooltip = index.ingredients.getTooltip(restored, TooltipFlag.Default.NORMAL);
        assertEquals(List.of(RecipeText.label("unknown")), tooltip.stream().map(line -> line.getString()).toList());
        assertEquals(bookmark, codec.encodeStart(JsonOps.INSTANCE, restored).getOrThrow());
    }

    @Test
    void savedUsagesRequireTheSameKeyVersionAndMaterialAfterReload() {
        var entry = new Registered("teaneko:seed", 2, "minecraft:paper", "新种子", "", "");
        var recipe = new Rule("teaneko:grow", Station.SHAPELESS, "", List.of(), false,
                List.of(new Input(1, true, List.of(0))), List.of(new Output(1, 1)), 0, 0);
        var codec = index.ingredients.codec;
        var valid = new JsonPrimitive("teaneko:seed|2|minecraft:paper");
        var saved = codec.parse(JsonOps.INSTANCE, valid).getOrThrow();
        var normalized = index.ingredients.normalizeIngredient(index.ingredients.copyWithAmount(saved, 3));
        var usage = new Focus<>(INPUT, TeaIngredients.TYPE, normalized);
        var catalog = new RecipeCatalog(List.of(entry, new Vanilla("minecraft:wheat")), List.of(recipe));
        index.replace(runtime, catalog);
        assertEquals(List.of(recipe), index.getRecipes(CRAFTING, usage));
        for (var token : List.of("teaneko:seed|1|minecraft:paper", "teaneko:seed|2|minecraft:glass",
                "teaneko:other|2|minecraft:paper")) {
            var other = codec.parse(JsonOps.INSTANCE, new JsonPrimitive(token)).getOrThrow();
            assertTrue(index.getRecipeTypes(new Focus<>(INPUT, TeaIngredients.TYPE, other)).isEmpty());
            assertEquals(RecipeText.label("unknown"), index.ingredients.getDisplayName(other));
        }
        index.replace(runtime, null);
        assertTrue(index.getRecipeTypes(usage).isEmpty());
        index.replace(runtime, catalog);
        assertEquals(List.of(recipe), index.getRecipes(CRAFTING, usage));
        assertEquals(valid, codec.encodeStart(JsonOps.INSTANCE, normalized).getOrThrow());
    }

    @Test
    void missingAndAnonymousSlotsPersistOnlyAnUnsearchablePlaceholder() {
        var paper = new Vanilla("minecraft:paper");
        var recipe = new Rule("teaneko:paper", Station.SHAPELESS, "", List.of(), false,
                List.of(new Input(1, true, List.of(0))), List.of(new Output(0, 1)), 0, 0);
        index.replace(runtime, new RecipeCatalog(List.of(paper), List.of(recipe)));
        var codec = index.ingredients.codec;
        var token = new JsonPrimitive("?");
        for (var entry : List.of(new TeaIngredients.Entry(paper, 3), new TeaIngredients.Entry(null, 7))) {
            assertEquals(token, codec.encodeStart(JsonOps.INSTANCE, entry).getOrThrow());
        }
        // 换到支持该原版物品的版本后，旧占位依然不能触发原版配方或用途。
        var restored = codec.parse(JsonOps.INSTANCE, token).getOrThrow();
        assertEquals(RecipeText.label("unknown"), index.ingredients.getDisplayName(restored));
        assertEquals(1, index.ingredients.getAmount(restored));
        assertEquals(token, codec.encodeStart(JsonOps.INSTANCE, restored).getOrThrow());
        for (var role : List.of(INPUT, OUTPUT)) {
            assertTrue(index.getRecipeTypes(new Focus<>(role, TeaIngredients.TYPE, restored)).isEmpty());
            assertEquals(List.of(CRAFTING), index.getRecipeTypes(
                    new Focus<>(role, VanillaTypes.ITEM_STACK, new ItemStack(Items.PAPER))));
        }
    }

    @Test
    void malformedReferencesCannotBecomeBookmarks() {
        var codec = index.ingredients.codec;
        for (var token : List.of("?minecraft:paper", "seed|1|minecraft:paper", "teaneko:seed|0|minecraft:paper",
                "teaneko:seed|2147483648|minecraft:paper", "teaneko:seed|1|minecraft:paper|附加",
                "teaneko:seed|1|minecraft:", "teaneko:" + "x".repeat(249) + "|1|minecraft:paper")) {
            assertTrue(codec.parse(JsonOps.INSTANCE, new JsonPrimitive(token)).isError(), token);
        }
    }

    /**
     * 两版公开接口的查询参数，不启动 JEI 窗口。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Focus<T>(RecipeIngredientRole role, IIngredientType<T> type, T ingredient)
            implements IFocus<T>, ITypedIngredient<T> {
        @Override
        public ITypedIngredient<T> getTypedValue() {
            return this;
        }

        @Override
        public RecipeIngredientRole getRole() {
            return role;
        }

        @Override
        public <V> Optional<IFocus<V>> checkedCast(IIngredientType<V> target) {
            return target.castIngredient(ingredient).map(value -> new Focus<>(role, target, value));
        }

        @Override
        public IIngredientType<T> getType() {
            return type;
        }

        @Override
        public T getIngredient() {
            return ingredient;
        }

        @Override
        public ITypedIngredient<T> normalize(IIngredientHelper<T> helper) {
            return new Focus<>(role, type, helper.normalizeIngredient(ingredient));
        }
    }
}
