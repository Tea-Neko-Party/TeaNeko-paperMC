package org.zexnocs.teaneko.mc.feature.breeding;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.BlockType;
import org.bukkit.block.data.type.Farmland;
import org.bukkit.block.data.type.Light;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;
import static org.zexnocs.teaneko.mc.feature.breeding.CropExtensionFixture.LEVEL;
import static org.zexnocs.teaneko.mc.feature.breeding.CropExtensionFixture.LOCUS;

/**
 * 在模拟区域内通过真实物品注册、育种田回调、区块字段和库存提交走完施肥、两类收获和复种。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
class BreedingFieldTest {
    private final NekoCrops crops = new NekoCrops(CropTestData.LABELS);
    private final CropBreeding breeding = new CropBreeding(List.of(crops, new CropExtensionFixture()));
    private final FoliaItemService items = new FoliaItemService(catalog(crops));
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private final FoliaBlockService blocks = mock(FoliaBlockService.class);
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaMenuService menus = mock(FoliaMenuService.class);
    private Component windowTitle;
    private AutoCloseable watching;
    private Runnable pending;
    private CompletableFuture<Void> deadline;
    private Consumer<Player> elapsed;
    private final CropVisuals visuals = mock(CropVisuals.class);
    private final ILogger logger = mock(ILogger.class);
    private final CropField field = new CropField(blocks, breeding, visuals, logger);
    private final LegacyCropRacks legacy = new LegacyCropRacks(blocks, breeding, field, execution, logger);
    private final BreedingField bed = new BreedingField(field, breeding, items, blocks, execution, menus, logger, legacy, CropTestData.LABELS);
    private final CropRack support = new CropRack(blocks, field, legacy, execution, bed, CropTestData.LABELS);
    private final CropEvents.Handler events =
            new CropEvents.Handler(items, blocks, bed, field, execution, logger, breeding, CropTestData.LABELS);
    private final Player player = mock(Player.class);
    private final PlayerInventory inventory = mock(PlayerInventory.class);
    private final ItemStack[] slots = new ItemStack[36];
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家", UUID.randomUUID());
    private final FoliaMenuActionFixture actions = new FoliaMenuActionFixture(player, reference, UUID.randomUUID());
    private final Farmland soil = mock(Farmland.class);
    private final Map<Block, FoliaBlockInstance> placed = new HashMap<>();
    private Map<Integer, FoliaMenuButton> buttons;
    private FoliaChunkDataFixture region;
    private MockedStatic<ItemStack> factory;
    private Block center;
    private Block wheat;
    private Block flower;

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        var gates = Set.of(Material.OAK_FENCE_GATE, Material.BAMBOO_FENCE_GATE, Material.CRIMSON_FENCE_GATE,
                Material.WARPED_FENCE_GATE, Material.POPLAR_FENCE_GATE);
        var item = mock(ItemType.class);
        for (var material : gates) {
            doReturn(item).when(Registry.ITEM).get(material.getKey());
        }
        for (var material : List.of(Material.GUNPOWDER, Material.BONE_MEAL, Material.SUGAR, Material.PAPER,
                Material.WHEAT_SEEDS, Material.DANDELION, Material.TORCHFLOWER_SEEDS, Material.WHEAT)) {
            doReturn(item).when(Registry.ITEM).get(material.getKey());
        }
        try (var bukkit = mockStatic(Bukkit.class)) {
            var tag = new Tag<Material>() {
                @Override
                public boolean isTagged(Material material) {
                    return gates.contains(material);
                }

                @Override
                public Set<Material> getValues() {
                    return gates;
                }

                @Override
                public NamespacedKey getKey() {
                    return NamespacedKey.minecraft("fence_gates");
                }
            };
            bukkit.when(() -> Bukkit.getTag(Tag.REGISTRY_ITEMS, tag.getKey(), Material.class)).thenReturn(tag);
            assertSame(tag, Tag.ITEMS_FENCE_GATES);
        }
        var type = mock(BlockType.class);
        for (var name : List.of("stone", "oak_fence_gate", "dandelion")) {
            doReturn(type).when(Registry.BLOCK).get(NamespacedKey.minecraft(name));
        }
    }

    @BeforeEach
    void prepare() {
        region = new FoliaChunkDataFixture(0, 0);
        var world = region.chunk.getWorld();
        var air = mock(Block.class);
        when(air.getType()).thenReturn(Material.AIR);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            int y = call.getArgument(1);
            if (y != 65) {
                return air;
            }
            Block at = region.chunk.getBlock(call.getArgument(0), y, call.getArgument(2));
            return at == null ? air : at;
        });
        when(blocks.find(any())).thenAnswer(call -> Optional.ofNullable(placed.get(call.getArgument(0, Block.class))));
        when(blocks.wakeAfter(any(), any(), anyLong())).thenReturn(CompletableFuture.completedFuture(null));
        when(blocks.attach(any(), eq(NekoCrops.FIELD), isNull())).thenAnswer(call -> {
            Block block = call.getArgument(0);
            var instance = new FoliaBlockInstance(bed.key(), UUID.randomUUID(), bed.carrier());
            assertNull(placed.putIfAbsent(block, instance));
            try {
                bed.onPlaced(block, instance, null);
            } catch (RuntimeException failure) {
                placed.remove(block);
                throw failure;
            }
            return instance;
        });
        when(blocks.detach(any(), any())).thenAnswer(call -> {
            Block block = call.getArgument(0);
            var instance = placed.remove(block);
            if (instance != null) {
                if (instance.type().equals(NekoCrops.FIELD)) {
                    bed.onRemoved(block, instance, call.getArgument(1));
                } else {
                    support.onRemoved(block, instance, call.getArgument(1));
                }
            }
            return Optional.ofNullable(instance);
        });
        when(soil.getMoisture()).thenReturn(7);
        when(player.getName()).thenReturn(reference.name());
        when(player.getUniqueId()).thenReturn(reference.uuid());
        when(player.getWorld()).thenReturn(world);
        when(player.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(inventory.getStorageContents()).thenAnswer(call -> slots.clone());
        var empty = stacks.stack(Material.AIR, 0, new HashMap<>());
        when(inventory.getItemInMainHand()).thenAnswer(call -> slots[0] == null ? empty : slots[0]);
        doAnswer(call -> {
            slots[call.getArgument(0, Integer.class)] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), nullable(ItemStack.class));
        when(execution.visitOwnedPlayer(any(), any())).thenAnswer(call -> {
            BiConsumer<FoliaOnlinePlayerRef, Player> action = call.getArgument(1);
            action.accept(reference, player);
            return true;
        });
        when(execution.visitLoadedBlock(eq(world), any(), any())).thenAnswer(call -> {
            FoliaBlockPosition position = call.getArgument(1);
            Consumer<Block> action = call.getArgument(2);
            action.accept(world.getBlockAt(position.x(), position.y(), position.z()));
            return true;
        });
        when(execution.runForPlayerLater(eq(reference), anyLong(), any())).thenAnswer(call -> {
            assertTrue(call.getArgument(1, Long.class) > 0);
            deadline = new CompletableFuture<>();
            elapsed = call.getArgument(2);
            return deadline;
        });
        var session = mock(FoliaMenuSession.class);
        when(session.id()).thenReturn(actions.session());
        when(menus.openSession(eq(reference), eq(""), any())).thenAnswer(call -> {
            Function<Player, ?> render = call.getArgument(2);
            var menu = assertInstanceOf(FoliaMenu.class, render.apply(player));
            assertEquals(3, menu.rows());
            windowTitle = menu.title();
            buttons = menu.buttons();
            return CompletableFuture.completedFuture(session);
        });
        when(menus.watchForViewer(eq(reference), eq(actions.session()), isNull(), any(), any())).thenAnswer(call -> {
            if (watching != null) {
                watching.close();
            }
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            Function<Player, Map<Integer, FoliaMenuButton>> render = call.getArgument(4);
            pending = null;
            watching = subscribe.apply(() -> pending = () -> buttons = render.apply(player));
            buttons = render.apply(player);
            return CompletableFuture.completedFuture(null);
        });
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> stacks.restore(call.getArgument(0)));
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        factory.when(() -> ItemStack.of(any(Material.class), anyInt()))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), call.getArgument(1), new HashMap<>()));
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        items.initialize(plugin);
        center = place(6, 6);
        wheat = place(5, 5);
        flower = place(7, 7);
    }

    @AfterEach
    void release() throws Exception {
        if (watching != null) {
            watching.close();
        }
        field.close();
        items.close();
        if (factory != null) {
            factory.close();
        }
        region.close();
    }

    private Block ordinary(int x, int z) {
        var block = region.block(x, 65, z, Material.FARMLAND);
        var air = mock(Material.class);
        when(air.isAir()).thenReturn(true);
        var above = region.block(x, 66, z, air);
        when(above.isEmpty()).thenAnswer(call -> above.getType() == air);
        when(block.getBlockData()).thenReturn(soil);
        when(block.getRelative(BlockFace.UP)).thenReturn(above);
        when(above.getRelative(BlockFace.DOWN)).thenReturn(block);
        return block;
    }

    private Block place(int x, int z) {
        var block = ordinary(x, z);
        blocks.attach(block, NekoCrops.FIELD, null);
        return block;
    }

    private CropFieldState state(Block block) {
        return field.read(block, placed.get(block));
    }

    private void interact(Block block, boolean sneaking) {
        assertTrue(bed.onInteract(block, placed.get(block), new FoliaBlockInteraction(reference, sneaking)));
    }

    /** 从玩家左键事件进入，验证原版破坏已被拦截。 */
    private void leftClick(Block block) {
        var click = mock(PlayerInteractEvent.class);
        when(click.getClickedBlock()).thenReturn(block);
        when(click.getPlayer()).thenReturn(player);
        when(click.getAction()).thenReturn(Action.LEFT_CLICK_BLOCK);
        when(click.getHand()).thenReturn(EquipmentSlot.HAND);
        events.interact(click);
        verify(click).setCancelled(true);
    }

    private List<String> tooltip(int slot) {
        var meta = actions.icon(buttons, slot).getItemMeta();
        var result = new ArrayList<String>();
        result.add(assertInstanceOf(TextComponent.class, meta.itemName()).content());
        var lore = meta.lore();
        if (lore != null) {
            lore.forEach(line -> result.add(assertInstanceOf(TextComponent.class, line).content()));
        }
        return result;
    }

    /** 写入一株有确切播种时间的作物，测试无需等待真实时间。 */
    private void sow(Block block, CropStrain strain, long time) {
        long sequence = (long) block.getX() << 32 | Integer.toUnsignedLong(block.getZ());
        var plant = new CropPlant(new UUID(sequence, sequence), strain, time, null, strain.growthMillis(), 0, time, 0, 0, strain);
        field.change(block, placed.get(block), state(block), CropFieldState.empty(time).planted(plant),
                new FoliaInventoryChanges(), time);
    }

    private void pollinate(long time) {
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), time);
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), time);
        var instance = placed.get(center);
        field.change(center, instance, state(center), CropFieldState.rack(time),
                new FoliaInventoryChanges(), time);
        field.settle(center, instance, state(center), time + 117_231, CropField.Update.WAKE);
    }

    /** 用真实检测流程固定一株未成熟的自然子代，避免测试依赖现实时间内随机出苗。 */
    private void hatch(long time) {
        pollinate(time);
        var plot = state(center);
        var parents = new ArrayList<CropParent>();
        field.neighbors(center, plot.pollenDue()).forEach((index, plant) ->
                parents.add(new CropParent(index, plant.strain(), plant.matureAt())));
        var window = PollenWindow.calculate(plot, parents, plot.pollenDue(), breeding, mock(RandomGenerator.class));
        var birth = window.state().plant();
        var plant = new CropPlant(new UUID(1, 1), birth.strain(), birth.plantedAt(), birth.pedigree(),
                birth.duration(), 0, birth.plantedAt(), 0, 0, birth.strain());
        field.change(center, placed.get(center), plot, plot.planted(plant), new FoliaInventoryChanges(), plot.pollenDue());
    }

    private CropStrain decode(ItemStack stack) {
        var bytes = stack.getPersistentDataContainer().get(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY);
        assertNotNull(bytes);
        return CropData.seed(bytes, items.keyOf(stack).orElseThrow(), breeding);
    }

    @Test
    void removingAnUnloadedLegacyFieldDoesNotMigrateAfterItsIdentityWasDetached() {
        var previous = placed.get(center);
        var data = new FoliaBlockState<>(blocks, new NamespacedKey("teaneko", "crop/field"),
                PersistentDataType.BYTE_ARRAY);
        var bytes = Base64.getDecoder().decode("AgAAAAAAAAAAAP//////////AQAAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAFnRlYW5la286d2hl"
                + "YXRfc2VlZGxpbmcEBgQAC0dHIHl5IFJSIHR0AAAAAQAHdGlsbGVycwQ=");
        data.write(center, previous, bytes);
        assertEquals(previous, blocks.detach(center, FoliaBlockRemoval.PROGRAMMATIC).orElseThrow());
        assertTrue(data.read(center, previous).isEmpty());
        verify(visuals).remove(center, previous);
        var replacement = blocks.attach(center, NekoCrops.FIELD, null);
        assertNotEquals(previous.instanceId(), replacement.instanceId());
        assertNull(state(center).plant());
        assertTrue(data.read(center, previous).isEmpty());
    }

    @Test
    void placingAndRestoringAnEmptyFieldBothRenderThePersistedState() {
        var instance = placed.get(center);
        var empty = state(center);
        assertNull(empty.plant());
        assertFalse(empty.supported());
        verify(visuals).render(eq(center), eq(instance), eq(empty), anyLong(), eq(false));

        bed.onLoaded(center, instance);
        verify(visuals, times(2)).render(eq(center), eq(instance), eq(empty), anyLong(), eq(false));
        assertEquals(empty, state(center));
    }

    @Test
    void displayedAndHarvestedVariantsUseTheRegisteredModelsAndKeepTheSameIdentity() {
        for (var definition : crops.items()) {
            if (!(definition instanceof ICropSeedItem seed)) {
                continue;
            }
            var type = breeding.species(seed.key());
            var initial = type.initial();
            var binding = seed.getClass().getDeclaredAnnotation(FoliaItemModel.class);
            assertEquals(type.model(initial).asString(), binding.value());
            assertEquals(8, binding.stages());
            assertFalse(binding.stageTemplate().isEmpty());
            var other = new CropStrain(initial.species(), 0, initial.baseSeconds(), 5, 5, 5,
                    Map.of(type.legacyTrait(), 1));
            assertArrayEquals(new String[]{type.model(other).asString()}, binding.variants());
            var stack = ICropSeedItem.create(items, type, other, 2, CropTestData.LABELS);
            verify(stack.getItemMeta()).setItemModel(type.model(other));
            assertEquals(other, decode(stack));
            assertEquals(2, stack.getAmount());
        }
    }

    @Test
    void rackUsesVanillaGatesAndRegisteredFertilizerInBothRecipeIndexes() {
        var recipes = new FoliaRecipeService(catalog(crops), items);
        try {
            recipes.initialize(mock(JavaPlugin.class));
            assertEquals(Set.of(NekoCrops.FERTILIZER, NekoCrops.RACK), recipes.entries().keySet());
            assertEquals(Map.of(NekoCrops.FERTILIZER, "supplies", NekoCrops.RACK, "supplies",
                    new NamespacedKey("teaneko", "wheat_seedling"), "seeds",
                    new NamespacedKey("teaneko", "dandelion_seedling"), "seeds",
                    NekoCrops.CAT_TAIL, "seeds", NekoCrops.CAT_TAIL_EAR, "products"), items.recipeCategories());
            var rack = recipes.entries().get(NekoCrops.RACK);
            var rule = assertInstanceOf(FoliaStationRecipe.class, rack.recipe());
            assertEquals(FoliaStationRecipe.Station.SHAPELESS, rule.station());
            assertEquals(2, rule.inputs().size());
            var output = rule.outputs().getFirst();
            assertEquals(1, output.getAmount());
            assertEquals(NekoCrops.RACK, items.keyOf(output).orElseThrow());
            assertEquals(List.of(rack), recipes.producing(new IFoliaRecipeItem.Registered(NekoCrops.RACK)));
            assertEquals(List.of(rack), recipes.using(new IFoliaRecipeItem.Registered(NekoCrops.FERTILIZER)));
            assertEquals(Tag.ITEMS_FENCE_GATES.getValues().size(), rack.examples(0).size());
            for (var gate : Tag.ITEMS_FENCE_GATES.getValues()) {
                assertTrue(rack.matches(0, ItemStack.of(gate)));
                assertEquals(List.of(rack), recipes.using(new IFoliaRecipeItem.Vanilla(gate)));
            }
            assertFalse(rack.matches(0, output));
            assertFalse(rack.matches(0, ItemStack.of(Material.OAK_FENCE)));
            assertFalse(rack.matches(0, ItemStack.of(Material.STICK)));
            assertTrue(rack.matches(1, items.create(NekoCrops.FERTILIZER, 1)));
            assertFalse(rack.matches(1, ItemStack.of(Material.SUGAR)));
        } finally {
            recipes.close();
        }
    }

    @Test
    void shapelessFertilizerCreatesThreeFieldsAndTheThirdCanReceivePollen() {
        var recipe = crops.recipes(items).stream()
                .filter(rule -> rule.id().equals(NekoCrops.FERTILIZER)).findFirst().orElseThrow();
        assertEquals(FoliaStationRecipe.Station.SHAPELESS, recipe.station());
        assertEquals(2, recipe.inputs().size());
        slots[0] = recipe.outputs().getFirst();
        assertEquals(3, slots[0].getAmount());
        assertEquals(NekoCrops.FERTILIZER, items.keyOf(slots[0]).orElseThrow());
        assertTrue(items.keys().contains(NekoCrops.RACK));
        center = ordinary(11, 11);
        wheat = ordinary(11, 10);
        flower = ordinary(10, 10);
        when(soil.getMoisture()).thenReturn(0);
        bed.fertilize(center, player);
        assertEquals(2, slots[0].getAmount());
        bed.fertilize(center, player);
        assertEquals(2, slots[0].getAmount());
        bed.fertilize(wheat, player);
        when(soil.getMoisture()).thenReturn(7);
        bed.fertilize(flower, player);
        assertNull(slots[0]);
        assertNull(state(center).plant());
        slots[0] = stacks.stack(Material.WHEAT_SEEDS, 2, new HashMap<>());
        interact(wheat, false);
        assertEquals(1, slots[0].getAmount());
        assertEquals(4, state(wheat).plant().strain().growth());
        slots[0] = stacks.stack(Material.DANDELION, 1, new HashMap<>());
        interact(flower, false);
        assertNull(slots[0]);
        assertEquals(5, state(flower).plant().strain().growth());
        verify(blocks, never()).wakeAfter(eq(center), eq(placed.get(center)), anyLong());
        assertEquals(-1, state(center).pollenSince());
        interact(flower, false);
        assertNotNull(state(flower).plant());
    }

    @Test
    void twoRacksInTheHandbookSquareStartIndependentWindowsWithTheSameParents() {
        var west = place(10, 10);
        var east = place(11, 10);
        var first = place(11, 11);
        var second = place(10, 11);
        sow(west, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        sow(east, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        for (var plot : List.of(first, second)) {
            field.change(plot, placed.get(plot), state(plot), CropFieldState.rack(0), new FoliaInventoryChanges(), 0);
        }
        for (var plot : List.of(first, second)) {
            field.settle(plot, placed.get(plot), state(plot), 118_000, CropField.Update.RESTORE);
            assertEquals(117_231, state(plot).pollenSince());
            assertEquals(127_231, state(plot).pollenDue());
        }
        field.change(first, placed.get(first), state(first), CropFieldState.empty(119_000),
                new FoliaInventoryChanges(), 119_000);
        assertEquals(-1, state(first).pollenSince());
        assertEquals(127_231, state(second).pollenDue());
    }

    @Test
    void restoringMatureParentsRecomputesTheWindowWithoutReplayingTrails() {
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        var instance = placed.get(center);
        field.change(center, instance, state(center), CropFieldState.rack(0), new FoliaInventoryChanges(), 0);
        field.settle(wheat, placed.get(wheat), state(wheat), 126_000, CropField.Update.RESTORE);
        field.settle(center, instance, state(center), 126_000, CropField.Update.RESTORE);
        assertEquals(117_231, state(center).pollenSince());
        verify(visuals, never()).pollen(eq(center), any());
    }

    @Test
    void timersProduceOnePlantAcrossLoadsAndHarvestRetainsTheActualStrain() {
        hatch(0);
        var instance = placed.get(center);
        verify(visuals).pollen(eq(center), argThat(list -> list.size() == 2));
        var birth = state(center).plant();
        assertNotNull(birth);
        assertEquals(NekoCrops.CAT_TAIL, birth.strain().species());
        assertEquals(0, birth.pedigree().baseline().potential());
        assertEquals(127_231, birth.plantedAt());
        assertEquals(127_231 + birth.strain().growthMillis(), birth.matureAt());
        bed.onLoaded(center, instance);
        bed.onLoaded(center, instance);
        assertEquals(birth.id(), state(center).plant().id());
        assertEquals(birth.matureAt(), state(center).plant().matureAt());
        assertEquals(birth.pedigree(), state(center).plant().pedigree());
        var drops = bed.drops(center, instance, () -> fail("育种田没有同键放置物。"));
        assertEquals(3, drops.size());
        assertEquals(1, drops.getFirst().getAmount());
        assertEquals(birth.strain(), decode(drops.get(1)));
        assertEquals(NekoCrops.CAT_TAIL_EAR, items.keyOf(drops.getLast()).orElseThrow());
        assertFalse(drops.getLast().getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        leftClick(center);
        assertEquals(drops.get(1).getAmount(), slots[0].getAmount());
        assertTrue(slots[0].getAmount() == 2 || slots[0].getAmount() == 3);
        assertEquals(drops.getLast().getAmount(), slots[1].getAmount());
        assertTrue(drops.getLast().isSimilar(slots[1]));
        assertTrue(slots[1].getAmount() == 1 || slots[1].getAmount() == 2);
        assertEquals(birth.strain(), decode(slots[0]));
        assertTrue(state(center).supported());
        assertNull(state(center).plant());
        assertTrue(state(center).pollenSince() > birth.matureAt());
        assertNotNull(state(wheat).plant());
        assertNotNull(state(flower).plant());
        var next = place(11, 11);
        interact(next, false);
        assertEquals(drops.get(1).getAmount() - 1, slots[0].getAmount());
        assertEquals(birth.strain(), state(next).plant().strain());
        assertNull(state(next).plant().pedigree());
    }

    @Test
    void deniedItemsAndInvalidStrainsDoNotConsumeOrPlantAnything() {
        slots[0] = items.create(NekoCrops.CAT_TAIL, 1);
        bed.onInteract(center, placed.get(center), new FoliaBlockInteraction(reference, false, false));
        assertNull(state(center).plant());
        slots[0].editPersistentDataContainer(data -> data.set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY,
                new byte[]{99}));
        interact(center, false);
        assertNull(state(center).plant());
        assertEquals(1, slots[0].getAmount());
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
        verify(center.getWorld(), never()).playSound(any(Location.class), nullable(Sound.class),
                eq(SoundCategory.BLOCKS), anyFloat(), anyFloat());
    }

    @Test
    void harvestingAfterTheDeadlineCannotEraseTheChildWhenTheRegionWakeIsLate() {
        long start = System.currentTimeMillis() - 900_000;
        pollinate(start);
        leftClick(wheat);
        var child = state(center).plant();
        assertNotNull(child);
        assertTrue(child.plantedAt() >= start + 127_231 && child.plantedAt() <= System.currentTimeMillis());
        assertEquals(0, (child.plantedAt() - start - 127_231) % 10_000);
        assertNotNull(child.pedigree());
        bed.onWake(center, placed.get(center));
        assertEquals(child, state(center).plant());
    }

    @Test
    void disassemblyStopsWaitingButDoesNotChangeAnExistingChild() {
        long start = System.currentTimeMillis() - 119_000;
        pollinate(start);
        var instance = placed.remove(wheat);
        bed.onRemoved(wheat, instance, FoliaBlockRemoval.PLAYER_BREAK);
        assertEquals(-1, state(center).pollenSince());
        verify(blocks, atLeastOnce()).cancelWake(center, placed.get(center));
        wheat = place(5, 5);
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), start + 200_000);
        field.settle(center, placed.get(center), state(center), start + 1_200_000, CropField.Update.CHANGE);
        var child = state(center).plant();
        assertNotNull(child);
        assertTrue(child.plantedAt() >= start + 327_231);
        assertEquals(0, (child.plantedAt() - start - 327_231) % 10_000);
        var other = placed.remove(flower);
        bed.onRemoved(flower, other, FoliaBlockRemoval.PLAYER_BREAK);
        assertEquals(child, state(center).plant());
    }

    @Test
    void packetLinesUseRealLimitsAndStableTraitOrderWithSingleLevelNumbersOmitted() {
        var type = breeding.species(NekoCrops.CAT_TAIL);
        var strain = new CropStrain(NekoCrops.CAT_TAIL, 3, 171, 12, 16, 18, Map.of("spring", 2, "reserve", 1));
        var stack = ICropSeedItem.create(items, type, strain, 2, CropTestData.LABELS);
        var meta = stack.getItemMeta();
        assertEquals(Component.text("双尾麦种子", TextColor.color(0xFFDB91)), meta.itemName());
        var lines = meta.lore();
        assertNotNull(lines);
        assertEquals(List.of("一粒麦子，偏要长两条尾巴。", "潜力 3 级 · 单项上限 20",
                        "生长 12　产量 16　抗性 18", "⭑ 保种", "◆ 回弹 2"),
                lines.stream().map(line -> assertInstanceOf(TextComponent.class, line).content()).toList());
        assertTrue(lines.stream().allMatch(line ->
                line.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE));
        assertEquals(TextColor.color(0xFFDA32), lines.get(3).color());
        assertEquals(TextColor.color(0x66ECFF), lines.get(4).color());
        assertEquals(3, items.create(NekoCrops.CAT_TAIL, 1).getItemMeta().lore().size());
        assertEquals(List.of("legacy", "limit"),
                CropTestData.LABELS.traits(new CropStrain(NekoCrops.CAT_TAIL, 0, 180, 2, 4, 2,
                        Map.of("limit", 2, "legacy", 1))));
        assertEquals(strain, decode(stack));
    }

    @Test
    void currentMarkerDoesNotHideOldTextAndRefreshPreservesPlayerNamesAndProductStacking() {
        var custom = Component.text("留给小花的");
        var strain = new CropStrain(NekoCrops.CAT_TAIL, 3, 189, 10, 12, 9, Map.of("spring", 2));
        slots[0] = ICropSeedItem.create(items, breeding.species(NekoCrops.CAT_TAIL), strain, 2, CropTestData.LABELS);
        slots[1] = items.create(NekoCrops.RACK, 4);
        slots[2] = items.create(NekoCrops.CAT_TAIL_EAR, 8);
        slots[3] = items.create(NekoCrops.FERTILIZER, 6);
        for (int slot = 0; slot <= 3; slot++) {
            slots[slot].editMeta(meta -> meta.lore(List.of(Component.text("原说明"))));
        }
        slots[0].editMeta(meta -> meta.displayName(custom));
        slots[1].editMeta(meta -> meta.itemName(Component.text("杂交架")));
        when(inventory.getContents()).thenAnswer(call -> slots.clone());
        var login = mock(PlayerJoinEvent.class);
        when(login.getPlayer()).thenReturn(player);
        events.onJoin(login);
        events.onJoin(login);
        verify(inventory, times(4)).setItem(anyInt(), any());
        assertEquals(custom, slots[0].getItemMeta().displayName());
        assertEquals(2, slots[0].getAmount());
        assertEquals(strain, decode(slots[0]));
        assertEquals(4, slots[0].getItemMeta().lore().size());
        assertEquals(Component.text("作物架", CropTestData.LABELS.name), slots[1].getItemMeta().itemName());
        assertEquals(4, slots[1].getAmount());
        assertEquals(8, slots[2].getAmount());
        assertEquals(6, slots[3].getAmount());
        for (int slot = 1; slot <= 3; slot++) {
            var stack = slots[slot];
            assertEquals(2, stack.getItemMeta().lore().size());
            assertTrue(stack.isSimilar(items.create(items.keyOf(stack).orElseThrow(), 1)));
        }
    }

    @Test
    void corruptOldSeedsAndCurrentProductsAreNeverConvertedOnJoin() {
        var damaged = items.create(NekoCrops.CAT_TAIL, 2);
        when(damaged.getPersistentDataContainer().has(ICropSeedItem.DISPLAY)).thenReturn(false);
        damaged.editPersistentDataContainer(data ->
                data.set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY, new byte[]{99}));
        var product = items.create(NekoCrops.CAT_TAIL_EAR, 6);
        when(damaged.getItemMeta().itemName()).thenReturn(Component.text("猫尾穗"));
        slots[0] = damaged;
        slots[1] = product;
        when(inventory.getContents()).thenReturn(slots);
        var login = mock(PlayerJoinEvent.class);
        when(login.getPlayer()).thenReturn(player);
        events.onJoin(login);
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
        verify(logger).error(eq("育种田"), contains("旧种子"), isA(IllegalArgumentException.class));
        assertSame(damaged, slots[0]);
        assertSame(product, slots[1]);
    }

    // 三份品系字节由 MC-1.3.0 的 CropData.seed 直接导出，包含携带隐性基因的非初始品系。
    @ParameterizedTest
    @CsvSource({
            "wheat_seedling,小麦种苗,育种小麦种子,"
                    + "AQAWdGVhbmVrbzp3aGVhdF9zZWVkbGluZwQGBAALR0cgeXkgUlIgdHQAAAABAAd0aWxsZXJzBA==",
            "dandelion_seedling,蒲公英种苗,蒲公英种子,"
                    + "AQAadGVhbmVrbzpkYW5kZWxpb25fc2VlZGxpbmcGCAYAC2dnIFlZIHJyIFR0AAAAAQAFZmx1ZmYI",
            "cat_tail,猫尾穗,双尾麦种子,AQAQdGVhbmVrbzpjYXRfdGFpbAYEBQALR2cgWXkgUnIgVHQAAAABAAZzcHJpbmcG"
    })
    void oldSeedLabelsUpdateOnceWithoutChangingStrainOrQuantity(
            String id, String oldLabel, String label, String encoded) {
        var key = new NamespacedKey("teaneko", id);
        var old = items.create(key, 2);
        when(old.getPersistentDataContainer().has(ICropSeedItem.DISPLAY)).thenReturn(false);
        byte[] bytes = Base64.getDecoder().decode(encoded);
        old.editPersistentDataContainer(data -> data.set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY, bytes));
        var strain = decode(old);
        when(old.getItemMeta().itemName()).thenReturn(Component.text(oldLabel, NamedTextColor.GOLD));
        slots[0] = old;
        when(inventory.getContents()).thenAnswer(call -> slots.clone());
        var login = mock(PlayerJoinEvent.class);
        when(login.getPlayer()).thenReturn(player);
        events.onJoin(login);
        var refreshed = slots[0];
        assertNotSame(old, refreshed);
        verify(refreshed.getItemMeta()).itemName(Component.text(label, CropTestData.LABELS.name));
        assertEquals(2, refreshed.getAmount());
        assertEquals(key, items.keyOf(refreshed).orElseThrow());
        assertArrayEquals(bytes, refreshed.getPersistentDataContainer()
                .get(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY));
        when(refreshed.getItemMeta().itemName()).thenReturn(Component.text(label, CropTestData.LABELS.name));
        events.onJoin(login);
        assertSame(refreshed, slots[0]);
        interact(center, false);
        interact(wheat, false);
        assertNull(slots[0]);
        assertEquals(strain, state(center).plant().strain());
        assertEquals(strain, state(wheat).plant().strain());
    }

    @Test
    void movingOldEarsIntoInventoryRefreshesOnlyTheCurrentSlot() {
        var old = items.create(NekoCrops.CAT_TAIL, 2);
        when(old.getPersistentDataContainer().has(ICropSeedItem.DISPLAY)).thenReturn(false);
        when(old.getItemMeta().itemName()).thenReturn(Component.text("猫尾穗", NamedTextColor.GOLD));
        slots[8] = old;
        when(inventory.getSize()).thenReturn(slots.length);
        when(inventory.getItem(8)).thenAnswer(call -> slots[8]);
        var change = mock(PlayerInventorySlotChangeEvent.class);
        var incoming = stacks.stack(Material.PAPER, 2, new HashMap<>());
        when(change.getNewItemStack()).thenReturn(incoming);
        when(change.getPlayer()).thenReturn(player);
        when(change.getSlot()).thenReturn(8);
        events.onSlotChange(change);
        assertEquals(decode(old), decode(slots[8]));
        verify(slots[8].getItemMeta()).itemName(Component.text("双尾麦种子", CropTestData.LABELS.name));
        slots[8] = items.create(NekoCrops.CAT_TAIL_EAR, 2);
        events.onSlotChange(change);
        verify(inventory).setItem(eq(8), any());
        verify(inventory, never()).getContents();
        assertEquals(NekoCrops.CAT_TAIL_EAR, items.keyOf(slots[8]).orElseThrow());
    }

    @Test
    void stageWakeSkipsExpiredStagesAndDoesNotRecalculatePollen() {
        var instance = placed.get(center);
        sow(center, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        verify(blocks).wakeAfter(center, instance, 335L);
        var immature = state(center);
        clearInvocations(blocks, visuals);
        field.settle(center, instance, immature, 65_000L, CropField.Update.WAKE);
        assertEquals(55, immature.plant().percent(65_000L));
        assertEquals(53, immature.plant().secondsLeft(65_000L));
        verify(blocks).wakeAfter(center, instance, 40L);
        verify(blocks, never()).find(wheat);
        verify(blocks, never()).find(flower);
        verify(visuals).render(center, instance, immature, 65_000L, true);
        assertEquals(immature, state(center));
    }

    @Test
    void immatureCropShowsProgressAndBothPreviewsWithoutGivingAnyHarvest() {
        sow(center, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), System.currentTimeMillis());
        var before = state(center);
        leftClick(center);
        verify(player).sendActionBar(argThat((Component message) -> message instanceof TextComponent line
                && line.content().startsWith("小麦 · 预计还需")));
        interact(center, true);
        assertTrue(buttons.keySet().containsAll(List.of(5, 6, 10, 13, 14, 15, 17)));
        assertEquals(1, bed.drops(center, placed.get(center), () -> fail("育种田没有放置物。")).size());
        assertEquals(before, state(center));
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
    }

    @ParameterizedTest
    @CsvSource({"0, 1, 1", "2, 0, 1", "3, 2, 1", "4096, 0, 2", "4097, 1, 2", "4104, 2, 2"})
    void independentProductAndBothSeedRollsSurviveReloadAndBreaking(long id, int seeds, int ears) {
        var strain = new CropStrain(NekoCrops.CAT_TAIL, 21, 180, 6, 100, 200, Map.of("locked", 1));
        var plant = new CropPlant(new UUID(0, id), strain, 0, null, strain.growthMillis(), 0, 0, 0, 0, strain);
        var instance = placed.get(center);
        field.change(center, instance, state(center), CropFieldState.empty(0).planted(plant),
                new FoliaInventoryChanges(), 0);
        var drops = bed.drops(center, instance, () -> fail("育种田没有放置物。"));
        assertEquals(ears, drops.getLast().getAmount());
        assertEquals(seeds == 0 ? 2 : 3, drops.size());
        if (seeds > 0) {
            assertEquals(seeds, drops.get(1).getAmount());
        }
        bed.onLoaded(center, instance);
        leftClick(center);
        if (seeds > 0) {
            assertEquals(seeds, slots[0].getAmount());
            assertEquals(strain, decode(slots[0]));
        }
        var product = slots[seeds == 0 ? 0 : 1];
        assertEquals(ears, product.getAmount());
        assertEquals(NekoCrops.CAT_TAIL_EAR, items.keyOf(product).orElseThrow());
        assertFalse(product.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
    }

    @ParameterizedTest
    @CsvSource({"WHEAT_SEEDS, WHEAT, 2", "DANDELION, DANDELION, 2"})
    void vanillaProductsJoinExistingStacksAndOnlySeedsPreserveTheSelectedStrain(
            Material starter, Material product, int count) {
        var initial = breeding.starter(starter).orElseThrow();
        var strain = new CropStrain(initial.species(), 1, initial.baseSeconds(), 8, 1, 7, Map.of("locked", 1));
        slots[1] = stacks.stack(product, 63, new HashMap<>());
        for (int slot = 2; slot < slots.length; slot++) {
            slots[slot] = stacks.stack(Material.STICK, 64, new HashMap<>());
        }
        sow(center, strain, 0);
        leftClick(center);
        assertNull(state(center).plant());
        assertEquals(count, slots[0].getAmount());
        assertEquals(strain, decode(slots[0]));
        assertEquals(64, slots[1].getAmount());
        assertEquals(product, slots[1].getType());
        assertFalse(items.hasIdentity(slots[1]));
        assertFalse(slots[1].getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        if (product == Material.DANDELION) {
            slots[0] = slots[1];
            slots[1] = null;
            interact(center, false);
            assertEquals(initial, state(center).plant().strain());
            assertEquals(63, slots[0].getAmount());
        }
    }

    @Test
    void failedInventoryWriteRestoresTheSameCropAndLetsThePlayerRetry() {
        var strain = breeding.species(NekoCrops.CAT_TAIL).initial();
        sow(center, strain, 0);
        var prior = state(center);
        var expected = bed.drops(center, placed.get(center), () -> fail("育种田没有放置物。"));
        var first = new AtomicBoolean(true);
        doAnswer(call -> {
            slots[1] = call.getArgument(1);
            if (first.getAndSet(false)) {
                throw new IllegalStateException("背包写入失败");
            }
            return null;
        }).when(inventory).setItem(eq(1), nullable(ItemStack.class));
        assertThrows(IllegalStateException.class, () -> leftClick(center));
        assertEquals(prior, state(center));
        assertNull(slots[0]);
        assertNull(slots[1]);
        bed.onLoaded(center, placed.get(center));
        leftClick(center);
        assertEquals(strain, decode(slots[0]));
        assertEquals(expected.get(1).getAmount(), slots[0].getAmount());
        assertEquals(expected.get(2).getAmount(), slots[1].getAmount());
        assertNull(state(center).plant());
    }

    @Test
    void spaceForSeedsButNotForTheProductLeavesTheCropAndInventoryUntouched() {
        var strain = breeding.species(NekoCrops.CAT_TAIL).initial();
        sow(center, strain, 0);
        var prior = state(center);
        for (int i = 1; i < slots.length; i++) {
            slots[i] = stacks.stack(Material.STICK, 1, new HashMap<>());
        }
        leftClick(center);
        assertEquals(prior, state(center));
        assertNull(slots[0]);
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
    }

    @Test
    void distinctSeedComponentsSurviveFullInventoryReloadAndResowingWithoutChangingTheProduct() {
        var parent = breeding.starter(Material.WHEAT_SEEDS).orElseThrow()
                .with(LEVEL, 10).with(LOCUS, CropGenes.Pair.CARRIER);
        sow(center, parent, 0);
        var prior = state(center);
        var drops = bed.drops(center, placed.get(center), () -> fail("育种田没有放置物。"));
        assertEquals(4, drops.size());
        var first = decode(drops.get(1));
        assertEquals(1, drops.get(1).getAmount());
        assertTrue(first.components().require(LEVEL) > 10);
        assertEquals(CropGenes.Pair.CARRIER, first.components().require(LOCUS));
        verify(drops.get(1).getItemMeta()).lore(argThat(lines -> lines != null && lines.stream()
                .anyMatch(line -> line instanceof TextComponent text
                        && text.content().equals(LEVEL.describe(first.components())))));
        assertEquals(parent, decode(drops.get(2)));
        assertEquals(1, drops.get(2).getAmount());
        assertEquals(Material.WHEAT, drops.get(3).getType());

        for (int i = 2; i < slots.length; i++) {
            slots[i] = stacks.stack(Material.STICK, 1, new HashMap<>());
        }
        leftClick(center);
        assertEquals(prior, state(center));
        assertNull(slots[0]);
        assertNull(slots[1]);
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));

        bed.onLoaded(center, placed.get(center));
        slots[2] = null;
        leftClick(center);
        assertNull(state(center).plant());
        assertEquals(first, decode(slots[0]));
        assertEquals(parent, decode(slots[1]));
        assertEquals(drops.get(2).getAmount(), slots[1].getAmount());
        assertEquals(drops.get(3).getAmount(), slots[2].getAmount());
        assertEquals(Material.WHEAT, slots[2].getType());
        assertFalse(slots[2].getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        interact(center, false);
        assertEquals(first, state(center).plant().strain());
        assertNull(slots[0]);
    }

    @Test
    void matchingSeedStacksMergeButAHiddenDifferenceKeepsThemSeparate() {
        var carrier = breeding.species(NekoCrops.CAT_TAIL).initial();
        var pure = new CropStrain(carrier.species(), 0, 189, 4, 4, 3, Map.of());
        sow(center, pure, 0);
        slots[1] = items.create(carrier.species(), 1);
        leftClick(center);
        assertEquals(1, slots[1].getAmount());
        assertEquals(pure, decode(slots[0]));
        int seeds = slots[0].getAmount();
        int ears = slots[2].getAmount();
        slots[3] = slots[0];
        slots[0] = null;
        sow(center, pure, 0);
        leftClick(center);
        assertTrue(slots[3].getAmount() >= seeds + 2 && slots[3].getAmount() <= seeds + 3);
        assertTrue(slots[2].getAmount() >= ears + 1 && slots[2].getAmount() <= ears + 2);
        assertEquals(1, slots[1].getAmount());
        assertNull(slots[0]);
        ears = slots[2].getAmount();
        sow(center, carrier, 0);
        leftClick(center);
        assertTrue(slots[1].getAmount() >= 3);
        assertTrue(slots[2].getAmount() > ears);
        assertFalse(slots[2].getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        assertNull(slots[0]);
        ears = slots[2].getAmount();
        var curled = new CropStrain(carrier.species(), 1, 180, 6, 1, 4, Map.of("spring", 3));
        sow(center, curled, 0);
        leftClick(center);
        assertEquals(curled, decode(slots[0]));
        assertEquals(ears + 1, slots[2].getAmount());
        slots[4] = slots[0];
        slots[0] = slots[2];
        slots[2] = null;
        interact(center, false);
        assertNull(state(center).plant());
        assertEquals(NekoCrops.CAT_TAIL_EAR, items.keyOf(slots[0]).orElseThrow());
    }

    @Test
    void ordinaryPollenShowsAllCandidatesAndExactGroupedRatesWithoutOpeningAnotherWindow() throws Exception {
        pollinate(System.currentTimeMillis() - 119_000);
        slots[0] = items.create(NekoCrops.CAT_TAIL, 1);
        interact(center, true);
        assertTrue(buttons.keySet().containsAll(List.of(10, 13, 14, 15, 22, 23, 24, 26)));
        assertFalse(buttons.containsKey(5));
        assertEquals("小麦 · 每次检测 20%", tooltip(13).getFirst());
        assertEquals("蒲公英 · 每次检测 20%", tooltip(15).getFirst());
        assertEquals(List.of("双尾麦 · 每次检测 10%", "出苗后占 20%", "潜力 0 级 · 单项上限 5",
                "新物种本轮不能突破", "双尾麦中卷尾 4%"), tooltip(14));
        assertEquals(List.of("生长基准 5 点", "3 种苗共用 · 封顶前", "升40.6%　平20.3%　降39.1%"), tooltip(22));
        assertTrue(tooltip(10).contains("无苗 50%"));
        var original = buttons;
        for (int slot : List.of(13, 14, 15, 22, 23, 24)) {
            actions.click(buttons, slot, ClickType.LEFT);
            assertSame(original, buttons);
        }
        verify(player, never()).closeInventory();
        assertEquals(1, slots[0].getAmount());
        assertNull(state(center).plant());
    }

    /** 真实配对取数，在刚搭架后的首次检测前观察。 */
    private void inspectPair(int low, int high) {
        var base = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        int upper = high == 21 ? 200 : high == 10 ? 90 : 80;
        var first = low == 0 ? base : new CropStrain(base.species(), low, 120, 60, 59, 57, Map.of());
        var second = new CropStrain(base.species(), high, 120, upper, upper - 1, upper - 3, Map.of());
        sow(wheat, first, 0);
        sow(flower, second, 0);
        long time = System.currentTimeMillis();
        field.change(center, placed.get(center), state(center), CropFieldState.rack(time),
                new FoliaInventoryChanges(), time);
        interact(center, true);
        assertTrue(buttons.keySet().containsAll(List.of(5, 10, 14, 22, 23, 24)));
        assertFalse(buttons.containsKey(4));
        assertFalse(buttons.containsKey(6));
    }

    @Test
    void twoCommonLevelsKeepTheirOwnBaselinesAndRareMaximum() {
        inspectPair(0, 9);
        assertEquals(List.of("小麦潜力 · 3～4级占98.88%", "4 级　59.33%　上限 30",
                "3 级　39.55%　上限 20", "最高 8 级 · 1/200 万"), tooltip(5));
        assertTrue(tooltip(14).contains("潜力 0～8 级 · 上格看分布"));
        assertTrue(tooltip(14).contains("未追平高亲本，本轮不能突破"));
        assertEquals("4级 → 15点　3级 → 11点", tooltip(22).get(1));
        assertTrue(tooltip(22).getLast().startsWith("升32.3%"));
        assertTrue(tooltip(23).getLast().startsWith("升32.4%"));
    }

    @Test
    void oneCommonLevelDoesNotHideTheOtherLevels() {
        inspectPair(0, 10);
        assertTrue(tooltip(5).get(1).startsWith("4 级　98.83%"));
        assertEquals("其余等级合计 1.17%", tooltip(5).get(2));
        assertTrue(tooltip(5).getLast().startsWith("最高 9 级 · "));
        assertTrue(tooltip(22).get(1).startsWith("潜力 4 级 → "));
    }

    @Test
    void threeLikelyLevelsUseTheSameOrderOnAllThreeAxes() {
        inspectPair(7, 9);
        assertEquals(4, tooltip(5).size());
        assertTrue(tooltip(5).get(1).startsWith("8 级"));
        assertTrue(tooltip(5).get(2).startsWith("9 级"));
        assertTrue(tooltip(5).get(3).startsWith("7 级　16.17%"));
        for (int slot : List.of(22, 23, 24)) {
            assertTrue(tooltip(slot).get(1).matches("8级→.+　9级→.+　7级→.+"));
            assertEquals(4, tooltip(slot).size());
        }
    }

    @Test
    void widestGapKeepsTheSmallestNonZeroChanceReadable() {
        inspectPair(0, 21);
        assertEquals(4, tooltip(5).size());
        assertTrue(tooltip(5).getLast().matches("最高 20 级 · (约 )?1/.+"));
        assertTrue(tooltip(14).contains("潜力 0～20 级 · 上格看分布"));
    }

    @Test
    void aFullInventoryAndASecondViewerCannotDuplicateTheSameRipePlant() throws Exception {
        standNearCenter();
        var strain = new CropStrain(NekoCrops.CAT_TAIL, 21, 180, 6, 100, 200, Map.of("locked", 1));
        sow(center, strain, 0);
        var original = state(center).plant();
        interact(center, false);
        var first = buttons;
        interact(center, false);
        var second = buttons;
        java.util.Arrays.fill(slots, stacks.stack(Material.STONE, 64, new HashMap<>()));
        actions.click(first, 17, ClickType.LEFT);
        assertEquals(original.id(), state(center).plant().id());
        java.util.Arrays.fill(slots, null);
        actions.click(second, 17, ClickType.LEFT);
        assertNull(state(center).plant());
        assertEquals(strain, decode(slots[0]));
        assertEquals(1, slots[0].getAmount());
        assertEquals(NekoCrops.CAT_TAIL_EAR, items.keyOf(slots[1]).orElseThrow());
        assertEquals(1, slots[1].getAmount());
        actions.click(first, 17, ClickType.LEFT);
        leftClick(center);
        assertEquals(1, slots[0].getAmount());
        assertEquals(1, slots[1].getAmount());
        assertNull(slots[2]);
    }

    @Test
    void dismountRequiresTheSameRackAndFreeSpaceAndKeepsItsChild() throws Exception {
        standNearCenter();
        hatch(System.currentTimeMillis() - 175_000);
        var gate = center.getRelative(BlockFace.UP);
        when(gate.getType()).thenReturn(Material.LIGHT);
        var first = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        var second = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        placed.put(gate, first);
        var child = state(center).plant();
        interact(center, true);
        placed.put(gate, second);
        actions.click(buttons, 26, ClickType.LEFT);
        assertEquals(second, placed.get(gate));
        assertNull(slots[0]);
        java.util.Arrays.fill(slots, stacks.stack(Material.PAPER, 64, new HashMap<>()));
        interact(center, true);
        actions.click(buttons, 26, ClickType.LEFT);
        assertTrue(state(center).supported());
        assertEquals(second, placed.get(gate));
        slots[0] = null;
        interact(center, true);
        actions.click(buttons, 26, ClickType.LEFT);
        verify(gate).setType(Material.AIR, false);
        assertNull(placed.get(gate));
        assertFalse(state(center).supported());
        assertEquals(child.id(), state(center).plant().id());
        assertEquals(NekoCrops.RACK, items.keyOf(slots[0]).orElseThrow());
        assertEquals(1, slots[0].getAmount());
    }

    @Test
    void handSownSeedlingCannotBeDestroyedAfterPermissionLossOrMaturation() throws Exception {
        standNearCenter();
        long start = System.currentTimeMillis();
        sow(center, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), start);
        interact(center, true);
        var plant = state(center).plant();
        actions.click(buttons, 17, ClickType.LEFT);
        when(player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        actions.click(buttons, 8, ClickType.LEFT);
        assertEquals(plant.id(), state(center).plant().id());
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        interact(center, false);
        actions.click(buttons, 17, ClickType.LEFT);
        // 以相同实例标识还原已经跨过成熟时刻的存档，专门验证状态复核。
        sow(center, plant.strain(), 0);
        assertEquals(plant.id(), state(center).plant().id());
        actions.click(buttons, 8, ClickType.LEFT);
        assertEquals(plant.id(), state(center).plant().id());
        assertNull(slots[0]);
    }

    @Test
    void multipleParentsProduceOneReadOnlyBagPerSpeciesInDeclarationOrder() {
        when(menus.hasMenuResources(player)).thenReturn(true);
        long time = System.currentTimeMillis() - 119_000;
        pollinate(time);
        sow(place(5, 7), breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), time);
        sow(place(7, 5), breeding.starter(Material.DANDELION).orElseThrow(), time);
        interact(center, false);
        assertTrue(tooltip(13).getFirst().startsWith("小麦"));
        assertTrue(tooltip(14).getFirst().startsWith("双尾麦"));
        assertTrue(tooltip(15).getFirst().startsWith("蒲公英"));
        assertTrue(tooltip(10).stream().anyMatch(line -> line.startsWith("供粉 4 株")));
        var axes = List.of("hourglass", "basket", "shield");
        for (int index = 0; index < axes.size(); index++) {
            var meta = actions.icon(buttons, 22 + index).getItemMeta();
            assertEquals(new NamespacedKey("teaneko", "crops/journal/" + axes.get(index)), meta.getItemModel());
            assertFalse(meta.hasCustomModelDataComponent());
        }
        assertNull(state(center).plant());
        assertNull(slots[0]);
    }

    @Test
    void liveInspectionKeepsTheSameIntentAcrossNeighborChangesAndWithdrawsItAtMaturity() throws Exception {
        var strain = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        interact(center, true);
        assertNull(deadline);
        sow(place(12, 12), strain, 0);
        assertNull(pending);
        sow(wheat, strain, 0);
        assertNotNull(pending);
        pending.run();
        assertTrue(tooltip(0).getFirst().contains("小麦"));
        assertNull(deadline);
        sow(center, strain, System.currentTimeMillis());
        pending.run();
        assertTrue(tooltip(7).getFirst().contains("%"));
        var first = deadline;
        clearInvocations(execution);
        elapsed.accept(player);
        pending.run();
        verify(execution, never()).visitLoadedBlock(any(), any(), any());
        assertTrue(first.isCancelled());
        var previous = deadline;
        actions.click(buttons, 17, ClickType.LEFT);
        assertTrue(previous.isCancelled());
        assertFalse(deadline.isDone());
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        pending.run();
        assertTrue(tooltip(20).getFirst().contains("蒲公英"));
        assertTrue(buttons.containsKey(8));
        actions.click(buttons, 17, ClickType.LEFT);
        assertFalse(buttons.containsKey(8));
        assertTrue(tooltip(20).getFirst().contains("蒲公英"));
        actions.click(buttons, 17, ClickType.LEFT);
        assertTrue(buttons.containsKey(8));
        sow(center, strain, 0);
        pending.run();
        assertFalse(buttons.containsKey(8));
        assertTrue(tooltip(7).getFirst().contains("成熟"));
        assertTrue(deadline.isCancelled());
        blocks.detach(center, FoliaBlockRemoval.PROGRAMMATIC);
        assertThrows(java.util.concurrent.CancellationException.class, pending::run);
        verify(player).closeInventory();
    }

    @Test
    void freshSeedlingAtSameSiteNeverInheritsAnotherPlantsConfirmation() throws Exception {
        var type = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        long now = System.currentTimeMillis();
        sow(center, type, now);
        interact(center, true);
        actions.click(buttons, 17, ClickType.LEFT);
        assertTrue(buttons.containsKey(8));
        var replacement = CropPlant.start(breeding.species(type.species()), type, now, null);
        field.change(center, placed.get(center), state(center), CropFieldState.empty(now).planted(replacement),
                new FoliaInventoryChanges(), now);
        pending.run();
        assertFalse(buttons.containsKey(8));
        assertTrue(buttons.containsKey(17));
        assertEquals(replacement.id(), state(center).plant().id());
    }

    @Test
    void visibleDeadlinesAdvanceAcrossExactSecondsPercentagesAndPollinationBoundaries() {
        var strain = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var plant = new CropPlant(UUID.randomUUID(), strain, 0L, null, 12_345L, 0, 0, 0, 0, strain);
        assertEquals(124L, plant.nextProgressAt(0, true));
        assertEquals(345L, plant.nextProgressAt(0, false));
        assertEquals(1_345L, plant.nextProgressAt(345, false));
        assertEquals(12_345L, plant.nextProgressAt(12_344L, true));
        assertEquals(Long.MAX_VALUE, plant.nextProgressAt(12_345L, true));
        var slowed = plant.affected(2, 1_000);
        for (long now = 1_000L; now < slowed.matureAt(); now += 137L) {
            long next = slowed.nextProgressAt(now, true);
            assertTrue(next > now && next <= slowed.matureAt());
            assertTrue(slowed.percent(next) > slowed.percent(now) || slowed.secondsLeft(next) < slowed.secondsLeft(now));
            assertEquals(slowed.secondsLeft(now), slowed.secondsLeft(next - 1));
            assertEquals(slowed.percent(now), slowed.percent(next - 1));
        }
        var risk = weed(wheat, 2, 100_000);
        assertEquals(100_000, risk.nextProgressAt(99_999, true));
        assertEquals(Long.MAX_VALUE, risk.nextProgressAt(100_000, false));
        var rack = new CropFieldState(true, 0, 13_000, 23_000, null);
        var ready = Map.of(0, plant.stopped(), 1, plant.stopped());
        var panel = new CropInspection(breeding, items, new CropJournal(false, CropTestData.LABELS), rack, ready,
                22_000, null, (viewer, action) -> fail(), (click, action) -> fail());
        assertEquals(23_000L, panel.nextChangeAt());
        var due = new CropInspection(breeding, items, panel.journal(), rack, ready, 23_000, null,
                panel.modify(), panel.navigate());
        assertEquals(Long.MAX_VALUE, due.nextChangeAt());
    }

    @Test
    void plainAndTexturedMenusUseTheSameSlotsAndSeparateThePlantFromItsPacket() {
        var strain = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var type = breeding.species(strain.species());
        sow(center, strain, System.currentTimeMillis());
        interact(center, false);
        var plain = buttons.keySet();
        assertEquals(Component.text("田间观察"), windowTitle);
        assertTrue(tooltip(10).getFirst().startsWith("本田"));
        assertEquals(Material.WHEAT_SEEDS, actions.icon(buttons, 10).getType());
        assertNull(actions.icon(buttons, 10).getItemMeta().getItemModel());
        assertTrue(plain.containsAll(List.of(5, 6, 10, 13, 14, 15, 17)));
        assertFalse(plain.contains(24));
        assertFalse(plain.contains(26));
        when(menus.hasMenuResources(player)).thenReturn(true);
        interact(center, true);
        assertEquals(plain, buttons.keySet());
        var background = windowTitle.children().getFirst();
        assertEquals("teaneko:menu/field_inspection", background.font().asString());
        assertEquals("田间观察", assertInstanceOf(TextComponent.class, windowTitle.children().getLast()).content());
        assertTrue(buttons.containsKey(7));
        assertFalse(buttons.containsKey(8));
        assertFalse(buttons.containsKey(16));
        assertFalse(buttons.containsKey(25));
        assertEquals(type.model(strain), actions.icon(buttons, 6).getItemMeta().getItemModel());
        assertEquals(new NamespacedKey("teaneko", "menu/crops/wheat_seedling/5/focus"),
                actions.icon(buttons, 10).getItemMeta().getItemModel());
        assertFalse(tooltip(10).getFirst().startsWith("本田"));
        assertEquals(Material.WHEAT, actions.icon(buttons, 5).getType());
        assertNull(slots[0]);
        assertEquals(strain, state(center).plant().strain());
    }

    @Test
    void threeStatsKeepVanillaFallbackAndWriteEachDecimalPlaceOnlyForTheLoadedPack() {
        var wheatId = breeding.starter(Material.WHEAT_SEEDS).orElseThrow().species();
        var strain = new CropStrain(wheatId, 21, 120, 100, 127, 200, Map.of());
        sow(center, strain, 0);
        interact(center, false);
        var fallback = buttons;
        var names = List.of("生长 100", "产量 127", "抗性 200");
        var materials = List.of(Material.CLOCK, Material.CHEST, Material.SHIELD);
        var textures = List.of("hourglass", "basket", "shield");
        var numbers = List.of(List.of(0f, 0f, 1f), List.of(7f, 2f, 1f), List.of(0f, 0f, 2f));

        when(menus.hasMenuResources(player)).thenReturn(true);
        interact(center, true);
        assertEquals(fallback.keySet(), buttons.keySet());
        for (int index = 0; index < 3; index++) {
            int slot = index + 13;
            var plain = actions.icon(fallback, slot);
            var numbered = actions.icon(buttons, slot);
            assertEquals(materials.get(index), plain.getType());
            assertEquals(1, plain.getAmount());
            assertFalse(plain.getItemMeta().hasItemModel());
            assertFalse(plain.getItemMeta().hasCustomModelDataComponent());
            assertEquals(Material.PAPER, numbered.getType());
            assertEquals(1, numbered.getAmount());
            var meta = numbered.getItemMeta();
            assertEquals(new NamespacedKey("teaneko", "menu/crops/journal/" + textures.get(index) + "/number"),
                    meta.getItemModel());
            assertEquals(numbers.get(index), meta.getCustomModelDataComponent().getFloats());
            assertEquals(names.get(index), tooltip(slot).getFirst());
            assertEquals(plain.getItemMeta().itemName(), meta.itemName());
            assertEquals(plain.getItemMeta().lore(), meta.lore());
        }

        when(menus.hasMenuResources(player)).thenReturn(false);
        interact(center, false);
        assertEquals(Material.SHIELD, actions.icon(buttons, 15).getType());
        assertFalse(actions.icon(buttons, 15).getItemMeta().hasCustomModelDataComponent());
        assertEquals(strain, state(center).plant().strain());
        assertNull(slots[0]);
    }

    @Test
    void clearingOnlyAppliesToTheSelectedYoungPlantAndRequiresAReachableField() throws Exception {
        long start = System.currentTimeMillis() - 175_000;
        hatch(start);
        var gate = center.getRelative(BlockFace.UP);
        when(gate.getType()).thenReturn(Material.OAK_FENCE_GATE);
        placed.put(gate, new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.OAK_FENCE_GATE));
        var instance = placed.get(center);
        bed.onWake(center, instance);
        var first = state(center).plant();
        assertNotNull(first);
        var eye = standNearCenter();
        interact(center, true);
        assertTrue(buttons.keySet().containsAll(List.of(6, 10, 15, 17, 24, 26)));
        var before = buttons;
        actions.click(before, 17, ClickType.RIGHT);
        assertFalse(buttons.containsKey(8));
        assertEquals(first, state(center).plant());
        actions.click(before, 17, ClickType.LEFT);
        assertTrue(buttons.containsKey(8));
        assertEquals(actions.icon(before, 10).getType(), actions.icon(buttons, 10).getType());
        actions.click(buttons, 26, ClickType.LEFT);
        assertTrue(state(center).supported());
        actions.click(buttons, 17, ClickType.LEFT);
        assertFalse(buttons.containsKey(8));
        actions.click(before, 17, ClickType.LEFT);
        var pending = buttons;
        eye.add(10, 0, 0);
        actions.click(pending, 8, ClickType.LEFT);
        assertEquals(first, state(center).plant());
        eye.subtract(10, 0, 0);
        actions.click(pending, 8, ClickType.LEFT);
        assertNull(state(center).plant());
        assertTrue(state(center).supported());
        assertTrue(state(center).pollenDue() > state(center).pollenSince());
        assertNull(slots[0]);
        long now = System.currentTimeMillis();
        var replacement = CropPlant.start(breeding.species(first.strain().species()), first.strain(), now, first.pedigree());
        var newState = state(center).planted(replacement);
        field.change(center, instance, state(center), newState, new FoliaInventoryChanges(), now);
        actions.click(pending, 8, ClickType.LEFT);
        assertEquals(replacement, state(center).plant());
    }

    private Location standNearCenter() {
        var reach = mock(AttributeInstance.class);
        when(reach.getValue()).thenReturn(4.5);
        when(player.getAttribute(any())).thenReturn(reach);
        var eye = center.getLocation().add(0.5, 1, 0.5);
        when(player.getEyeLocation()).thenReturn(eye);
        when(execution.visitLoadedBlock(eq(region.chunk.getWorld()), any(), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(2);
            action.accept(center);
            return true;
        });
        return eye;
    }

    @Test
    void onlyAuthorizedEmptyFarmlandConsumesFertilizerAndInventoryFailureRollsBack() {
        var ground = ordinary(10, 11);
        var interaction = mock(PlayerInteractEvent.class);
        slots[0] = items.create(NekoCrops.FERTILIZER, 3);
        when(interaction.getPlayer()).thenReturn(player);
        when(interaction.getClickedBlock()).thenReturn(ground);
        when(interaction.getHand()).thenReturn(EquipmentSlot.HAND);
        when(interaction.getItem()).thenReturn(slots[0]);
        when(interaction.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(interaction.useInteractedBlock()).thenReturn(Event.Result.DENY);
        events.interact(interaction);
        when(interaction.useInteractedBlock()).thenReturn(Event.Result.DEFAULT);
        when(interaction.useItemInHand()).thenReturn(Event.Result.DENY);
        events.interact(interaction);
        when(interaction.useItemInHand()).thenReturn(Event.Result.DEFAULT);
        when(player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        events.interact(interaction);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var above = ground.getRelative(BlockFace.UP);
        var air = above.getType();
        var occupied = mock(Material.class);
        when(above.getType()).thenReturn(occupied);
        events.interact(interaction);
        when(above.getType()).thenReturn(air);
        when(ground.getType()).thenReturn(Material.DIRT);
        events.interact(interaction);
        when(ground.getType()).thenReturn(Material.FARMLAND);
        assertEquals(3, slots[0].getAmount());
        verify(blocks, never()).attach(eq(ground), any(), any());
        doThrow(new IllegalStateException("背包写入失败")).doAnswer(call -> {
            slots[0] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(eq(0), any());
        assertThrows(IllegalStateException.class, () -> bed.fertilize(ground, player));
        assertFalse(placed.containsKey(ground));
        assertEquals(3, slots[0].getAmount());
        verify(ground.getWorld(), never()).playSound(any(Location.class), nullable(Sound.class),
                eq(SoundCategory.BLOCKS), anyFloat(), anyFloat());
        events.interact(interaction);
        assertTrue(placed.containsKey(ground));
        assertEquals(2, slots[0].getAmount());
        events.interact(interaction);
        assertEquals(2, slots[0].getAmount());
        verify(ground.getWorld()).playSound(ground.getLocation().add(0.5, 15.0 / 16, 0.5),
                Sound.ITEM_BONE_MEAL_USE, SoundCategory.BLOCKS, 0.75f, 0.9f);
    }

    @Test
    void handSowingRequiresDisassemblyAndCannotOverwriteANaturalChild() {
        pollinate(System.currentTimeMillis() - 119_000);
        assertTrue(state(center).pollenSince() >= 0);
        slots[0] = stacks.stack(Material.WHEAT_SEEDS, 2, new HashMap<>());
        interact(center, false);
        assertNull(state(center).plant());
        assertEquals(2, slots[0].getAmount());
        field.dismount(center, placed.get(center), System.currentTimeMillis());
        interact(center, false);
        assertNull(state(center).plant().pedigree());
        assertEquals(-1, state(center).pollenSince());
        assertEquals(1, slots[0].getAmount());
        bed.onWake(center, placed.get(center));
        assertNull(state(center).plant().pedigree());
        bed.onLoaded(center, placed.get(center));
        verify(center.getWorld()).playSound(center.getLocation().add(0.5, 15.0 / 16, 0.5),
                Sound.ITEM_CROP_PLANT, SoundCategory.BLOCKS, 0.75f, 1.0f);
        interact(center, true);
        assertTrue(buttons.containsKey(17));

        center = place(10, 10);
        wheat = place(10, 9);
        flower = place(9, 9);
        hatch(System.currentTimeMillis() - 180_000);
        interact(center, false);
        assertEquals(NekoCrops.CAT_TAIL, state(center).plant().strain().species());
        assertNotNull(state(center).plant().pedigree());
        assertEquals(1, slots[0].getAmount());
    }

    @Test
    void restoringTheEmptyFieldChecksReachIdentityAndDoesNotRefundFertilizer() throws Exception {
        var eye = standNearCenter();
        interact(center, true);
        assertTrue(buttons.keySet().containsAll(List.of(10, 13, 15, 26)));
        assertEquals(Material.IRON_HOE, actions.icon(buttons, 26).getType());
        var before = buttons;
        actions.click(before, 26, ClickType.RIGHT);
        assertFalse(buttons.containsKey(8));
        actions.click(before, 26, ClickType.LEFT);
        assertTrue(buttons.containsKey(8));
        actions.click(buttons, 26, ClickType.LEFT);
        assertFalse(buttons.containsKey(8));
        actions.click(before, 26, ClickType.LEFT);
        var pending = buttons;
        assertTrue(placed.containsKey(center));
        eye.add(9, 0, 0);
        actions.click(pending, 8, ClickType.LEFT);
        assertTrue(placed.containsKey(center));
        eye.subtract(9, 0, 0);
        var instance = placed.get(center);
        actions.click(pending, 8, ClickType.LEFT);
        assertFalse(placed.containsKey(center));
        verify(center.getWorld()).playSound(center.getLocation().add(0.5, 15.0 / 16, 0.5),
                Sound.ITEM_HOE_TILL, SoundCategory.BLOCKS, 0.75f, 1.0f);
        assertEquals(Material.FARMLAND, center.getType());
        assertNull(slots[0]);
        verify(visuals).remove(center, instance);
        var replacement = blocks.attach(center, bed.key(), null);
        actions.click(pending, 8, ClickType.LEFT);
        assertEquals(replacement, placed.get(center));
        interact(center, true);
        actions.click(buttons, 26, ClickType.LEFT);
        var emptyView = buttons;
        sow(center, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), System.currentTimeMillis());
        actions.click(emptyView, 8, ClickType.LEFT);
        assertNotNull(state(center).plant());
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
    }

    @Test
    void supportStartsPollinationCannotStackAndDisassemblyRetainsTheChild() throws Exception {
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        slots[0] = items.create(NekoCrops.RACK, 1);
        assertFalse(bed.onInteract(center, placed.get(center), new FoliaBlockInteraction(reference, false)));
        var gate = center.getRelative(BlockFace.UP);
        assertNull(support.placementProblem(gate));
        var abovePlant = wheat.getRelative(BlockFace.UP);
        assertNotNull(support.placementProblem(abovePlant));
        when(gate.getType()).thenReturn(Material.OAK_FENCE_GATE);
        var anchor = mock(Light.class);
        when(Bukkit.createBlockData(Material.LIGHT)).thenReturn(anchor);
        assertSame(anchor, support.installedData(gate, null));
        verify(anchor).setLevel(0);
        when(gate.getType()).thenReturn(Material.LIGHT);
        var instance = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        placed.put(gate, instance);
        support.onPlaced(gate, instance, slots[0]);
        var mounted = state(center);
        support.onLoaded(gate, instance);
        assertEquals(mounted, state(center));
        assertTrue(state(center).supported());
        interact(center, true);
        assertTrue(buttons.keySet().containsAll(List.of(10, 13, 14, 15, 24, 26)));
        assertTrue(buttons.containsKey(23));
        actions.click(buttons, 14, ClickType.LEFT);
        verify(player, never()).closeInventory();
        assertTrue(state(center).supported());
        assertTrue(state(center).pollenSince() >= 0);
        assertEquals(10_000, state(center).pollenDue() - state(center).pollenSince());
        assertNotNull(support.placementProblem(gate));
        assertTrue(support.onInteract(gate, instance, new FoliaBlockInteraction(reference, false)));
        assertTrue(buttons.containsKey(26));
        field.settle(center, placed.get(center), state(center), System.currentTimeMillis() + 900_000,
                CropField.Update.CHANGE);
        var child = state(center).plant();
        assertNotNull(child);
        assertEquals(-1, state(center).pollenSince());
        assertEquals(1, support.drops(gate, instance, () -> slots[0]).size());
        placed.remove(gate);
        support.onRemoved(gate, instance, FoliaBlockRemoval.PLAYER_BREAK);
        assertFalse(state(center).supported());
        assertEquals(-1, state(center).pollenSince());
        assertEquals(child, state(center).plant());
    }

    @Test
    void buildingBlocksPassThroughOnEmptyAndPlantedFieldsEvenWhenSneaking() {
        var stack = stacks.stack(Material.STONE, 8, new HashMap<>());
        slots[0] = stack;
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), System.currentTimeMillis());
        var plant = state(wheat).plant();
        for (var target : List.of(center, wheat)) {
            for (boolean sneaking : List.of(false, true)) {
                assertFalse(bed.onInteract(target, placed.get(target), new FoliaBlockInteraction(reference, sneaking)));
            }
        }
        assertSame(stack, slots[0]);
        assertEquals(8, stack.getAmount());
        assertEquals(plant, state(wheat).plant());
        assertNull(state(center).plant());
        assertNull(buttons);
        assertTrue(bed.onInteract(center, placed.get(center), new FoliaBlockInteraction(reference, false, false)));
    }

    @Test
    void onlyTheActualPlacementTargetCanRejectCoveringAnExistingPlant() {
        var stack = stacks.stack(Material.STONE, 8, new HashMap<>());
        var event = mock(BlockPlaceEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getItemInHand()).thenReturn(stack);
        var above = center.getRelative(BlockFace.UP);
        when(above.getType()).thenReturn(Material.STONE);
        when(event.getBlockPlaced()).thenReturn(above);
        events.above(event);
        verify(event, never()).setCancelled(true);
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), System.currentTimeMillis());
        var occupied = wheat.getRelative(BlockFace.UP);
        when(occupied.getType()).thenReturn(Material.STONE);
        when(event.getBlockPlaced()).thenReturn(occupied);
        events.above(event);
        verify(event).setCancelled(true);
        assertNotNull(state(wheat).plant());
    }

    @Test
    void plainBuildingBlockNeverStartsAPollenClockAndKeepsTheSoilIdentity() {
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        var instance = placed.get(center);
        var above = center.getRelative(BlockFace.UP);
        var air = above.getType();
        when(above.getType()).thenReturn(Material.STONE);
        var event = mock(BlockPlaceEvent.class);
        when(event.getBlockPlaced()).thenReturn(above);
        var stone = stacks.stack(Material.STONE, 1, new HashMap<>());
        when(event.getItemInHand()).thenReturn(stone);
        events.above(event);
        verify(event, never()).setCancelled(true);
        slots[0] = stacks.stack(Material.DANDELION, 1, new HashMap<>());
        interact(center, false);
        assertEquals(1, slots[0].getAmount());
        bed.onLoaded(center, instance);
        when(above.getType()).thenReturn(air);
        field.settle(center, instance, state(center), System.currentTimeMillis() + 180_000, CropField.Update.WAKE);
        assertEquals(-1, state(center).pollenSince());
        assertNull(state(center).plant());
        assertEquals(instance, placed.get(center));
    }

    @Test
    void aMultiBlockPlacementCannotBuryARackSeedling() {
        hatch(System.currentTimeMillis() - 180_000);
        var before = state(center);
        var first = mock(BlockState.class);
        var second = mock(BlockState.class);
        var other = ordinary(12, 12).getRelative(BlockFace.UP);
        var above = center.getRelative(BlockFace.UP);
        var air = above.getType();
        when(above.getType()).thenReturn(Material.STONE);
        when(first.getBlock()).thenReturn(other);
        when(second.getBlock()).thenReturn(above);
        var event = mock(BlockMultiPlaceEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getReplacedBlockStates()).thenReturn(List.of(first, second));
        var stone = stacks.stack(Material.STONE, 1, new HashMap<>());
        when(event.getItemInHand()).thenReturn(stone);
        events.above(event);
        verify(event).setCancelled(true);
        assertEquals(before, state(center));
        when(above.getType()).thenReturn(air);
        bed.onWake(center, placed.get(center));
        assertEquals(NekoCrops.CAT_TAIL, state(center).plant().strain().species());
    }

    @Test
    void aVanillaGateDoesNotLockTheFieldLikeARegisteredRack() {
        var gate = center.getRelative(BlockFace.UP);
        when(gate.getType()).thenReturn(Material.OAK_FENCE_GATE);
        var event = mock(BlockPlaceEvent.class);
        var hand = stacks.stack(Material.OAK_FENCE_GATE, 1, new HashMap<>());
        when(event.getItemInHand()).thenReturn(hand);
        when(event.getBlockPlaced()).thenReturn(gate);
        events.above(event);
        verify(event, never()).setCancelled(true);
        var breaking = mock(BlockBreakEvent.class);
        when(breaking.getBlock()).thenReturn(center);
        when(breaking.getPlayer()).thenReturn(player);
        events.breakSoil(breaking);
        verify(breaking, never()).setCancelled(true);
        placed.put(gate, new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.OAK_FENCE_GATE));
        events.breakSoil(breaking);
        verify(breaking).setCancelled(true);
    }

    @Test
    void onlyManagedSoilResistsDryingTramplingAndVanillaPlantingFromAnotherFace() {
        var ordinary = ordinary(12, 12);
        var fade = mock(BlockFadeEvent.class);
        var dirt = mock(BlockState.class);
        when(dirt.getType()).thenReturn(Material.DIRT);
        when(fade.getNewState()).thenReturn(dirt);
        when(fade.getBlock()).thenReturn(ordinary, center);
        events.dry(fade);
        verify(fade, never()).setCancelled(true);
        events.dry(fade);
        verify(fade).setCancelled(true);
        var change = mock(EntityChangeBlockEvent.class);
        when(change.getBlock()).thenReturn(ordinary, center);
        when(change.getTo()).thenReturn(Material.DIRT);
        events.trample(change);
        verify(change, never()).setCancelled(true);
        events.trample(change);
        verify(change).setCancelled(true);
        var place = mock(BlockPlaceEvent.class);
        when(place.getPlayer()).thenReturn(player);
        var seeds = stacks.stack(Material.WHEAT_SEEDS, 1, new HashMap<>());
        when(place.getItemInHand()).thenReturn(seeds);
        var plain = ordinary.getRelative(BlockFace.UP);
        var managed = center.getRelative(BlockFace.UP);
        when(plain.getType()).thenReturn(Material.WHEAT);
        when(managed.getType()).thenReturn(Material.WHEAT);
        when(place.getBlockPlaced()).thenReturn(plain, managed);
        events.above(place);
        verify(place, never()).setCancelled(true);
        events.above(place);
        verify(place).setCancelled(true);
    }

    /** 建立已经抽定的风险株，触发时刻使用实际生长曲线的半程。 */
    private CropPlant weed(Block block, int grade, long at) {
        var initial = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var strain = new CropStrain(initial.species(), 21, 120, 200, 200, 200, Map.of("tillers", 3, "reserve", 1));
        long start = at - strain.growthMillis() / 2;
        var plant = new CropPlant(new UUID(5, grade), strain, start, null, strain.growthMillis(), grade, start, 0, 0, strain);
        field.change(block, placed.get(block), state(block), CropFieldState.empty(start).planted(plant),
                new FoliaInventoryChanges(), start);
        return plant;
    }

    @Test
    void weedsApplyOnlyDuringTheirStrongestIntervalsAndDoNotSlowMaturePlants() {
        var initial = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var healthy = new CropStrain(initial.species(), 11, 120, 100, 100, 100, Map.of());
        long start = 100_000;
        sow(center, healthy, start);
        assertEquals(start + 84_000, state(center).plant().matureAt());
        var first = weed(wheat, 1, start + 20_000);
        var second = weed(flower, 3, start + 40_000);
        assertEquals(0, first.weed(start + 19_999));
        assertEquals(1, first.weed(start + 20_000));
        assertEquals(Long.MAX_VALUE, second.matureAt());
        field.settle(wheat, placed.get(wheat), state(wheat), start + 20_000, CropField.Update.WAKE);
        assertEquals(1, state(center).plant().pressure());
        field.settle(flower, placed.get(flower), state(flower), start + 40_000, CropField.Update.WAKE);
        assertEquals(3, state(center).plant().pressure());
        assertEquals(35_000 * 20, state(center).plant().units());
        long removal = start + 60_000;
        field.change(flower, placed.get(flower), state(flower), CropFieldState.empty(removal),
                new FoliaInventoryChanges(), removal);
        assertEquals(1, state(center).plant().pressure());
        field.change(wheat, placed.get(wheat), state(wheat), CropFieldState.empty(removal),
                new FoliaInventoryChanges(), removal);
        assertEquals(0, state(center).plant().pressure());
        assertEquals(start + 104_000, state(center).plant().matureAt());
        assertEquals(7, state(center).plant().stage(start + 104_000));
        weed(flower, 3, start + 120_000);
        field.settle(flower, placed.get(flower), state(flower), start + 121_000, CropField.Update.WAKE);
        assertEquals(start + 104_000, state(center).plant().matureAt());
    }

    @Test
    void restoredWeedsApplyAtHalfGrowthEvenWhenTheHealthyFieldLoadsFirst() {
        var strain = new CropStrain(breeding.starter(Material.WHEAT_SEEDS).orElseThrow().species(),
                11, 120, 100, 100, 100, Map.of());
        sow(center, strain, 100_000);
        weed(wheat, 1, 120_000);
        weed(flower, 3, 140_000);
        field.settle(center, placed.get(center), state(center), 180_000, CropField.Update.RESTORE);
        var loaded = state(center).plant();
        assertEquals(3, loaded.pressure());
        assertEquals(140_000, loaded.since());
        assertEquals(336_000, loaded.matureAt());
        field.settle(center, placed.get(center), state(center), 280_000, CropField.Update.RESTORE);
        assertEquals(loaded, state(center).plant());
    }

    @Test
    void anEarlierWeedCanDelayAnotherWeedBeforeItReachesTheHealthyPlant() {
        var strain = new CropStrain(breeding.starter(Material.WHEAT_SEEDS).orElseThrow().species(),
                11, 120, 100, 100, 100, Map.of());
        sow(center, strain, 100_000);
        var corner = place(4, 4);
        weed(corner, 1, 120_000);
        weed(wheat, 3, 140_000);
        field.settle(center, placed.get(center), state(center), 180_000, CropField.Update.RESTORE);
        var expected = 120_000 + Math.ceilDiv(20_000 * 4, 3);
        assertEquals(expected, state(center).plant().since());
        assertEquals(expected + (184_000 - expected) * 4, state(center).plant().matureAt());
        field.settle(wheat, placed.get(wheat), state(wheat), 180_000, CropField.Update.RESTORE);
        field.settle(corner, placed.get(corner), state(corner), 180_000, CropField.Update.RESTORE);
        assertEquals(expected, state(wheat).plant().weedAt());
        assertEquals(expected, state(center).plant().since());
    }

    @ParameterizedTest
    @CsvSource({"120000,145000,200000", "140000,140000,140000"})
    void reorderingAndSimultaneousHalfwayEventsNeverApplyPressureRetroactively(
            long first, long last, long expectedMiddle) {
        var far = place(4, 4);
        weed(far, 3, first);
        weed(wheat, 1, 140_000);
        weed(center, 2, last);
        var loaded = field.settle(center, placed.get(center), state(center), 160_000, CropField.Update.RESTORE);
        assertEquals(last, loaded.plant().weedAt());
        field.settle(wheat, placed.get(wheat), state(wheat), 220_000, CropField.Update.RESTORE);
        assertEquals(expectedMiddle, state(wheat).plant().weedAt());
        field.settle(far, placed.get(far), state(far), 220_000, CropField.Update.RESTORE);
        assertEquals(last, state(center).plant().weedAt());
        assertEquals(expectedMiddle, state(wheat).plant().weedAt());
    }

    @Test
    void aRackRestoredFirstCannotTakePollenFromAnImmatureSlowedParent() {
        var strain = new CropStrain(breeding.starter(Material.WHEAT_SEEDS).orElseThrow().species(),
                11, 120, 100, 100, 100, Map.of());
        sow(wheat, strain, 100_000);
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        var far = place(4, 4);
        weed(far, 3, 120_000);
        var rack = placed.get(center);
        field.change(center, rack, state(center), CropFieldState.rack(110_000),
                new FoliaInventoryChanges(), 110_000);
        var early = field.settle(center, rack, state(center), 185_000, CropField.Update.RESTORE);
        assertNull(early.plant());
        assertEquals(-1, early.pollenSince());
        var ready = field.settle(center, rack, early, 376_000, CropField.Update.WAKE);
        assertEquals(376_000, ready.pollenSince());
        assertEquals(386_000, ready.pollenDue());
    }

    @Test
    void removingAWeedAfterALongAbsencePreservesItsEffectOnTheChildAlreadyBornInARack() {
        pollinate(0);
        var source = place(7, 5);
        weed(source, 3, 120_000);
        long removed = 2_000_000;
        field.change(source, placed.get(source), state(source), CropFieldState.empty(removed),
                new FoliaInventoryChanges(), removed);
        var child = state(center).plant();
        assertNotNull(child);
        assertTrue(child.plantedAt() >= 127_231);
        assertEquals(child.plantedAt() + child.duration() * 4, child.matureAt());
        field.settle(center, placed.get(center), state(center), removed, CropField.Update.RESTORE);
        assertEquals(child, state(center).plant());
    }

    @ParameterizedTest
    @CsvSource({"0,false", "2,false", "2,true"})
    void interactingWithTheRackUsesOnePlantAndOnlyDismantlingRemovesTheSupport(int weed, boolean dismantle) {
        hatch(0);
        var gate = center.getRelative(BlockFace.UP);
        var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.OAK_FENCE_GATE);
        placed.put(gate, rack);
        var original = state(center);
        var plant = original.plant();
        if (weed > 0) {
            var strain = new CropStrain(plant.strain().species(), 21, 180, 200, 200, 200, Map.of("spring", 1));
            long start = plant.plantedAt();
            plant = new CropPlant(plant.id(), strain, start, plant.pedigree(), strain.growthMillis(), weed, start, 0, 0, strain);
            field.change(center, placed.get(center), original, original.planted(plant), new FoliaInventoryChanges(), start);
        }
        if (dismantle) {
            placed.remove(gate);
            support.onRemoved(gate, rack, FoliaBlockRemoval.PLAYER_BREAK);
            assertNull(slots[0]);
            assertFalse(state(center).supported());
            assertEquals(plant.id(), state(center).plant().id());
            assertEquals(plant.weedAt(), state(center).plant().weedAt());
            assertEquals(plant.strain(), state(center).plant().strain());
            return;
        }
        assertTrue(support.onInteract(gate, rack, new FoliaBlockInteraction(reference, false)));
        assertTrue(buttons.containsKey(17));
        assertNull(slots[0]);
        when(gate.getType()).thenReturn(Material.OAK_FENCE_GATE);
        leftClick(gate);
        assertEquals(weed > 0 ? plant.degraded() : plant.strain(), decode(slots[0]));
        if (weed > 0) {
            assertNull(slots[1]);
        } else {
            assertEquals(NekoCrops.CAT_TAIL_EAR, items.keyOf(slots[1]).orElseThrow());
        }
        assertTrue(state(center).supported());
        assertNull(state(center).plant());
        assertTrue(state(center).pollenSince() > plant.plantedAt());
        assertEquals(rack, placed.get(gate));
    }

    @Test
    void deniedLeftClickAndFullInventoryDoNotRerollAWeedAndSuccessKeepsTheField() {
        var weed = weed(center, 1, 60_000);
        var target = placed.get(center);
        var drops = bed.drops(center, target, () -> fail("育种田没有同名物品。"));
        assertEquals(2, drops.size());
        var expected = decode(drops.get(1));
        assertEquals(10, expected.potential());
        assertEquals(90, expected.growth());
        assertEquals(90, expected.resistance());
        assertEquals(90, expected.yield());
        var event = mock(PlayerInteractEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getClickedBlock()).thenReturn(center);
        when(event.getAction()).thenReturn(Action.LEFT_CLICK_BLOCK);
        when(event.getHand()).thenReturn(EquipmentSlot.HAND);
        when(event.useInteractedBlock()).thenReturn(Event.Result.DENY, Event.Result.DEFAULT);
        events.interact(event);
        assertEquals(weed.id(), state(center).plant().id());
        assertEquals(weed.weedAt(), state(center).plant().weedAt());
        verify(event, never()).setCancelled(true);
        var full = slots.clone();
        java.util.Arrays.fill(full, stacks.stack(Material.STONE, 64, new HashMap<>()));
        when(inventory.getStorageContents()).thenReturn(full);
        leftClick(center);
        assertEquals(weed.id(), state(center).plant().id());
        assertEquals(weed.weedAt(), state(center).plant().weedAt());
        bed.onLoaded(center, target);
        when(inventory.getStorageContents()).thenAnswer(call -> slots.clone());
        events.interact(event);
        verify(event).setCancelled(true);
        assertEquals(expected, decode(slots[0]));
        assertEquals(1, slots[0].getAmount());
        assertNull(slots[1]);
        assertNull(state(center).plant());
        assertEquals(target, placed.get(center));
    }

    @Test
    void onlyTheFirstSuccessfulPlantShowsTheNewControls() {
        var key = new NamespacedKey("teaneko", "crop/first_plant");
        var data = player.getPersistentDataContainer();
        var shown = new AtomicBoolean();
        when(data.has(key)).thenAnswer(call -> shown.get());
        doAnswer(call -> {
            shown.set(true);
            return null;
        }).when(data).set(key, PersistentDataType.BOOLEAN, true);
        interact(wheat, false);
        assertFalse(shown.get());
        slots[0] = stacks.stack(Material.WHEAT_SEEDS, 2, new HashMap<>());
        interact(wheat, false);
        assertTrue(shown.get());
        interact(flower, false);
        verify(data).set(key, PersistentDataType.BOOLEAN, true);
        verify(player).sendActionBar(Component.text(CropTestData.LABELS.field("guide.harvest"),
                CropTestData.LABELS.action));
        assertNotNull(state(wheat).plant());
        assertNotNull(state(flower).plant());
    }

    @Test
    void firstSeedHintOnlyRunsOnceForOrdinaryWheatSeeds() {
        var data = mock(PersistentDataContainer.class);
        var shown = new AtomicBoolean();
        when(player.getPersistentDataContainer()).thenReturn(data);
        when(data.has(any(NamespacedKey.class))).thenAnswer(call -> shown.get());
        doAnswer(call -> {
            shown.set(true);
            return null;
        }).when(data).set(any(), eq(PersistentDataType.BOOLEAN), eq(true));
        var entity = mock(Item.class);
        var event = mock(EntityPickupItemEvent.class);
        when(event.getEntity()).thenReturn(player);
        when(event.getItem()).thenReturn(entity);
        var ordinary = stacks.stack(Material.WHEAT_SEEDS, 1, new HashMap<>());
        var other = items.create(NekoCrops.CAT_TAIL, 1);
        when(entity.getItemStack()).thenReturn(other, ordinary);
        events.show(event);
        assertFalse(shown.get());
        events.show(event);
        events.show(event);
        assertTrue(shown.get());
        verify(player).discoverRecipe(NekoCrops.FERTILIZER);
        verify(player).discoverRecipe(NekoCrops.RACK);
        verify(player).sendActionBar(argThat((Component message) -> message instanceof TextComponent text
                && text.content().contains(CropTestData.LABELS.messages.text("guide.teaneko.recipe"))));
    }
}
