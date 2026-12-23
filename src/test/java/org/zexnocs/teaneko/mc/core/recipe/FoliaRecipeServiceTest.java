package org.zexnocs.teaneko.mc.core.recipe;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.recipe.api.*;

import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;

/**
 * 通过配方提供器、计划与提交入口验证候选分配、催化剂保留和完整库存事务。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
class FoliaRecipeServiceTest {
    private static final NamespacedKey SCOPE = new NamespacedKey("example", "processing");
    private final FoliaItemService items = mock(FoliaItemService.class);
    private final Map<ItemStack, String> metadata = new IdentityHashMap<>();
    private final List<FoliaRecipeService> services = new ArrayList<>();
    private final Material firstMaterial = material("第一原料");
    private final Material secondMaterial = material("第二原料");
    private final Material resultMaterial = material("产物");
    private MockedStatic<ItemStack> factory;

    @BeforeEach
    void open() {
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class))).thenAnswer(call -> stack(call.getArgument(0), 1, null));
        when(items.hasIdentity(any())).thenAnswer(call -> metadata.get(call.getArgument(0)) != null);
        when(items.keyOf(any())).thenAnswer(call -> Optional.ofNullable(metadata.get(call.getArgument(0)))
                .map(value -> new NamespacedKey("example", value)));
        when(items.create(any(), eq(1))).thenAnswer(call ->
                stack(firstMaterial, 1, call.getArgument(0, NamespacedKey.class).getKey()));
    }

    @AfterEach
    void close() {
        services.forEach(FoliaRecipeService::close);
        factory.close();
    }

    @Test
    void reallocatesOverlappingCandidatesAndKeepsReservedCatalyst() {
        var broad = FoliaIngredientMatchers.anyOf(FoliaIngredientMatchers.plain(firstMaterial),
                FoliaIngredientMatchers.plain(secondMaterial));
        var recipe = recipe("overlap", List.of(new FoliaIngredient(broad, 3, true),
                new FoliaIngredient(FoliaIngredientMatchers.plain(firstMaterial), 2, false)),
                stack(resultMaterial, 2, null));
        var service = service(recipe);
        var input = FoliaInventorySlots.storage(inventory(stack(firstMaterial, 2, null),
                stack(secondMaterial, 1, null), stack(secondMaterial, 2, null)));
        var output = FoliaInventorySlots.storage(inventory((ItemStack) null));

        var plan = service.plan(SCOPE, input, output).orElseThrow();
        assertEquals(List.of(0, 1, 2), plan.consumedAmounts());
        assertEquals(1, input.inventory().getItem(1).getAmount());
        assertTrue(service.commit(plan, input, output));
        assertEquals(2, input.inventory().getItem(0).getAmount());
        assertNull(input.inventory().getItem(1));
        assertNull(input.inventory().getItem(2));
        assertEquals(2, output.inventory().getItem(0).getAmount());
        assertThrows(IllegalStateException.class, () -> service.commit(plan, input, output));
    }

    @Test
    void rejectsInsufficientCatalystAndCompleteOutputCapacityWithoutTouchingInventory() {
        var recipe = recipe("capacity", List.of(
                new FoliaIngredient(FoliaIngredientMatchers.plain(firstMaterial), 1, true),
                new FoliaIngredient(FoliaIngredientMatchers.plain(firstMaterial), 2, false)),
                stack(resultMaterial, 1, null), stack(secondMaterial, 1, null));
        var service = service(recipe);
        var input = FoliaInventorySlots.storage(inventory(stack(firstMaterial, 2, null)));
        var output = FoliaInventorySlots.storage(inventory((ItemStack) null));
        assertTrue(service.plan(SCOPE, input, output).isEmpty());
        input.inventory().setItem(0, stack(firstMaterial, 3, null));
        clearInvocations(input.inventory(), output.inventory());
        assertTrue(service.plan(SCOPE, input, output).isEmpty());
        verify(input.inventory(), never()).setItem(anyInt(), any());
        verify(output.inventory(), never()).setItem(anyInt(), any());
    }

    @Test
    void customIdentityUsesDedicatedIngredientAndPreservesExactOutputData() {
        var custom = new NamespacedKey("example", "seed");
        var recipe = recipe("identity", List.of(
                new FoliaIngredient(FoliaIngredientMatchers.plain(firstMaterial), 1, true),
                new FoliaIngredient(FoliaIngredientMatchers.custom(custom), 2, true)),
                stack(resultMaterial, 1, "offspring"));
        var service = service(recipe);
        var input = FoliaInventorySlots.storage(inventory(stack(firstMaterial, 3, "seed")));
        var output = FoliaInventorySlots.storage(inventory((ItemStack) null));
        assertTrue(service.plan(SCOPE, input, output).isEmpty());
        var mixed = FoliaInventorySlots.storage(inventory(stack(firstMaterial, 2, "seed"),
                stack(firstMaterial, 1, null)));
        var plan = service.plan(SCOPE, mixed, output).orElseThrow();
        assertTrue(service.commit(plan, mixed, output));
        assertEquals("offspring", metadata.get(output.inventory().getItem(0)));
        verify(items).definitionVersion(custom);
    }

    @Test
    void mixedDeclarationsShareOneReverseIndexAndKeepMachinesInTheirOwnScope() {
        var custom = new NamespacedKey("example", "seed");
        var product = new IFoliaRecipeItem.Registered(new NamespacedKey("example", "harvest"));
        var registered = new IFoliaRecipeItem.Registered(custom);
        var input = FoliaIngredientMatchers.custom(custom);
        var alternatives = FoliaIngredientMatchers.anyOf(input, FoliaIngredientMatchers.material(firstMaterial));
        var result = stack(resultMaterial, 2, "harvest");
        var process = recipe("b_machine", List.of(new FoliaIngredient(alternatives, 1, true),
                new FoliaIngredient(input, 5, false)), result, result);
        var station = FoliaStationRecipe.shapeless(new NamespacedKey("example", "a_mix"), result, input, input);
        IFoliaRecipeProvider provider = ignored -> List.of(process, station);
        var module = mock(IFoliaContentModule.class);
        when(module.key()).thenReturn(new NamespacedKey("example", "module"));
        doReturn(List.of(FoliaStationRecipe.stonecutting(new NamespacedKey("example", "c_cut"), result, input)))
                .when(module).recipes(items);
        var service = new FoliaRecipeService(catalog(provider, module), items);
        services.add(service);
        service.initialize(mock(JavaPlugin.class));
        result.setAmount(50);
        var uses = service.using(registered);
        assertEquals(3, uses.size());
        assertEquals(uses, service.producing(product));
        assertEquals(List.of("a_mix", "b_machine", "c_cut"),
                uses.stream().map(entry -> entry.recipe().id().getKey()).toList());
        assertTrue(service.producing(registered).isEmpty());
        assertTrue(service.using(product).isEmpty());
        var carrier = new IFoliaRecipeItem.Vanilla(firstMaterial);
        assertEquals(List.of(carrier), service.vanillaItems());
        assertEquals(List.of(process), service.using(carrier).stream().map(FoliaRecipeEntry::recipe).toList());
        assertTrue(service.producing(carrier).isEmpty());
        assertEquals(List.of(process), service.recipes(SCOPE));
        assertTrue(service.find(station.id()).isEmpty());
        assertEquals(process, service.find(process.id()).orElseThrow());
        assertEquals(2, uses.getFirst().recipe().outputs().getFirst().getAmount());
        assertEquals(2, uses.get(1).examples(0).size());
        uses.get(1).examples(0).getFirst().setAmount(12);
        assertEquals(1, uses.get(1).examples(0).getFirst().getAmount());
        assertFalse(uses.get(1).recipe().inputs().get(1).consumed());
        assertThrows(UnsupportedOperationException.class, uses::clear);
        assertThrows(UnsupportedOperationException.class, () -> service.entries().clear());
        service.close();
        assertThrows(IllegalStateException.class, () -> service.using(registered));
    }

    @Test
    void rejectsDuplicateIdentifiersAcrossWorkstationsAndInvalidStationDeclarations() {
        var result = stack(resultMaterial, 1, null);
        var material = FoliaIngredientMatchers.material(firstMaterial);
        var machine = recipe("same", List.of(new FoliaIngredient(material, 1, true)), result);
        var id = machine.id();
        var mixed = FoliaStationRecipe.shapeless(id, result, material);
        IFoliaRecipeProvider both = ignored -> List.of(machine, mixed);
        var service = new FoliaRecipeService(catalog(both), items);
        services.add(service);
        assertThrows(IllegalArgumentException.class, () -> service.initialize(mock(JavaPlugin.class)));
        assertThrows(IllegalStateException.class, service::entries);
        assertThrows(IllegalArgumentException.class, () -> FoliaStationRecipe.shapeless(id, result));
        assertThrows(IllegalArgumentException.class, () -> FoliaStationRecipe.shaped(id, result,
                Map.of('A', material), "AB"));
        assertThrows(IllegalArgumentException.class, () -> FoliaStationRecipe.shaped(id, result,
                Map.of('A', material), "A ", "A "));
        assertThrows(IllegalArgumentException.class, () -> FoliaStationRecipe.cooking(id,
                FoliaStationRecipe.Station.SMOKER, result, material, Float.NaN, 1));
        assertThrows(IllegalArgumentException.class, () -> FoliaStationRecipe.cooking(id,
                FoliaStationRecipe.Station.STONECUTTER, result, material, 0, 10));
    }

    @Test
    void broadMachinePredicatesCannotConsumeAnUndeclaredSpecialIdentity() {
        IFoliaIngredientMatcher broad = (stack, registry) -> stack.getType() == firstMaterial;
        var service = service(recipe("broad", List.of(new FoliaIngredient(broad, 1, true)),
                stack(resultMaterial, 1, null)));
        var input = FoliaInventorySlots.storage(inventory(stack(firstMaterial, 1, "seed")));
        var output = FoliaInventorySlots.storage(inventory((ItemStack) null));
        assertTrue(service.plan(SCOPE, input, output).isEmpty());
        input.inventory().setItem(0, stack(firstMaterial, 1, null));
        assertTrue(service.plan(SCOPE, input, output).isPresent());
    }

    @Test
    void detectsInPlaceCatalystChangesAndHonorsExplicitSlotsWithinOneInventory() {
        var ingredient = stack(firstMaterial, 2, null);
        var catalyst = stack(secondMaterial, 1, null);
        var container = inventory(ingredient, catalyst, stack(resultMaterial, 5, null), null);
        var input = FoliaInventorySlots.of(container, 0, 1);
        var output = FoliaInventorySlots.of(container, 3);
        var service = service(recipe("slots",
                List.of(new FoliaIngredient(FoliaIngredientMatchers.exact(ingredient), 1, true),
                        new FoliaIngredient(FoliaIngredientMatchers.plain(secondMaterial), 1, false)),
                stack(resultMaterial, 1, null)));
        var plan = service.plan(SCOPE, input, output).orElseThrow();
        catalyst.setAmount(2);
        assertFalse(service.commit(plan, input, output));
        assertEquals(2, ingredient.getAmount());
        assertNull(container.getItem(3));
        assertEquals(5, container.getItem(2).getAmount());
        assertTrue(service.commit(service.plan(SCOPE, input, output).orElseThrow(), input, output));
        assertEquals(1, container.getItem(0).getAmount());
        assertEquals(2, container.getItem(1).getAmount());
        assertThrows(IllegalArgumentException.class,
                () -> service.plan(SCOPE, input, FoliaInventorySlots.of(container, 1, 3)));
    }

    @Test
    void fillsCompatibleStacksBeforeEmptySlotsAndKeepsProductMetadata() {
        var service = service(recipe("merge",
                List.of(new FoliaIngredient(FoliaIngredientMatchers.plain(firstMaterial), 1, true)),
                stack(resultMaterial, 4, "custom"), stack(resultMaterial, 3, null)));
        var input = FoliaInventorySlots.storage(inventory(stack(firstMaterial, 1, null)));
        var output = FoliaInventorySlots.storage(inventory(null, stack(resultMaterial, 62, "custom"),
                stack(resultMaterial, 61, null)));
        var plan = service.plan(SCOPE, input, output).orElseThrow();
        assertNull(output.inventory().getItem(0));
        assertTrue(service.commit(plan, input, output));
        assertNull(input.inventory().getItem(0));
        assertEquals(2, output.inventory().getItem(0).getAmount());
        assertEquals("custom", metadata.get(output.inventory().getItem(0)));
        assertEquals(64, output.inventory().getItem(1).getAmount());
        assertEquals("custom", metadata.get(output.inventory().getItem(1)));
        assertEquals(64, output.inventory().getItem(2).getAmount());
        assertNull(metadata.get(output.inventory().getItem(2)));
    }

    @Test
    void failedOutputWriteRestoresAllTouchedSlots() {
        var service = service(recipe("rollback",
                List.of(new FoliaIngredient(FoliaIngredientMatchers.plain(firstMaterial), 1, true)),
                stack(resultMaterial, 2, null)));
        var input = FoliaInventorySlots.storage(inventory(stack(firstMaterial, 2, null)));
        var output = FoliaInventorySlots.storage(inventory((ItemStack) null));
        var plan = service.plan(SCOPE, input, output).orElseThrow();
        var failure = new IllegalStateException("输出写入失败");
        doAnswer(call -> {
            if (call.getArgument(1) != null) {
                throw failure;
            }
            return null;
        }).when(output.inventory()).setItem(anyInt(), any());
        assertSame(failure, assertThrows(IllegalStateException.class, () -> service.commit(plan, input, output)));
        assertEquals(2, input.inventory().getItem(0).getAmount());
        assertNull(output.inventory().getItem(0));
        assertThrows(IllegalStateException.class, () -> service.commit(plan, input, output));
    }

    @Test
    void providerCannotWaitOnTheRegistrationLockOrPublishAfterShutdown() {
        var provider = mock(IFoliaRecipeProvider.class);
        var service = new FoliaRecipeService(catalog(provider), items);
        services.add(service);
        var plugin = mock(JavaPlugin.class);
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            doAnswer(invocation -> {
                worker.submit(service::close).get(2, TimeUnit.SECONDS);
                return List.of();
            }).doReturn(List.of()).when(provider).recipes(items);
            assertThrows(IllegalStateException.class, () -> service.initialize(plugin));
            assertThrows(IllegalStateException.class, () -> service.recipes(SCOPE));
            service.initialize(plugin);
            assertTrue(service.recipes(SCOPE).isEmpty());
        }
    }

    @Test
    void publishesCompleteRegistryAndInvalidatesOldPlansAfterClose() {
        var declared = new ArrayList<>(List.of(recipe("registered",
                List.of(new FoliaIngredient(FoliaIngredientMatchers.plain(firstMaterial), 1, true)),
                stack(resultMaterial, 1, null))));
        IFoliaRecipeProvider provider = ignored -> declared;
        var service = new FoliaRecipeService(catalog(provider), items);
        services.add(service);
        assertThrows(IllegalStateException.class, () -> service.recipes(SCOPE));
        service.initialize(mock(JavaPlugin.class));
        var input = FoliaInventorySlots.storage(inventory(stack(firstMaterial, 2, null)));
        var output = FoliaInventorySlots.storage(inventory((ItemStack) null));
        var plan = service.plan(SCOPE, input, output).orElseThrow();
        declared.add(declared.getFirst());
        assertThrows(IllegalArgumentException.class, () -> service.initialize(mock(JavaPlugin.class)));
        assertEquals(1, service.recipes(SCOPE).size());
        assertTrue(service.recipes(new NamespacedKey("example", "other")).isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> service.recipes(SCOPE).clear());
        service.close();
        assertThrows(IllegalStateException.class, () -> service.commit(plan, input, output));
        declared.removeLast();
        service.initialize(mock(JavaPlugin.class));
        assertThrows(IllegalStateException.class, () -> service.commit(plan, input, output));
    }

    private FoliaRecipeService service(FoliaProcessingRecipe recipe) {
        IFoliaRecipeProvider provider = ignored -> List.of(recipe);
        var service = new FoliaRecipeService(catalog(provider), items);
        services.add(service);
        service.initialize(mock(JavaPlugin.class));
        return service;
    }

    private static FoliaProcessingRecipe recipe(String name, List<FoliaIngredient> inputs, ItemStack... products) {
        return new FoliaProcessingRecipe(new NamespacedKey("example", name), SCOPE, inputs, List.of(products));
    }

    private static Material material(String name) {
        var material = mock(Material.class, name);
        when(material.isItem()).thenReturn(true);
        return material;
    }

    private ItemStack stack(Material material, int initialAmount, String data) {
        var stack = mock(ItemStack.class);
        var amount = new AtomicInteger(initialAmount);
        metadata.put(stack, data);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenAnswer(call -> amount.get());
        when(stack.isEmpty()).thenAnswer(call -> amount.get() <= 0);
        when(stack.getMaxStackSize()).thenReturn(64);
        when(stack.isSimilar(any())).thenAnswer(call -> {
            ItemStack other = call.getArgument(0);
            return other != null && other.getType() == material
                    && Objects.equals(data, metadata.get(other));
        });
        doAnswer(call -> {
            amount.set(call.getArgument(0));
            return null;
        }).when(stack).setAmount(anyInt());
        when(stack.clone()).thenAnswer(call -> stack(material, amount.get(), data));
        when(stack.asQuantity(anyInt())).thenAnswer(call -> stack(material, call.getArgument(0), data));
        return stack;
    }

    private static Inventory inventory(ItemStack... contents) {
        var inventory = mock(Inventory.class);
        when(inventory.getSize()).thenReturn(contents.length);
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(inventory.getStorageContents()).thenAnswer(call -> contents.clone());
        when(inventory.getItem(anyInt())).thenAnswer(call -> contents[call.getArgument(0, Integer.class)]);
        doAnswer(call -> {
            contents[call.getArgument(0, Integer.class)] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), any());
        return inventory;
    }
}
