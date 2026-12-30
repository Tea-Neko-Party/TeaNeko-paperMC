package org.zexnocs.teaneko.mc.feature.breeding;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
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
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Farmland;
import org.bukkit.block.data.type.Light;
import org.bukkit.damage.DamageSource;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.loot.LootTable;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;
import static org.zexnocs.teaneko.mc.feature.breeding.CropExtensionFixture.LEVEL;
import static org.zexnocs.teaneko.mc.feature.breeding.CropExtensionFixture.LOCUS;

/**
 * 在模拟区域内通过真实物品注册、育种田回调、区块字段和库存提交走完施肥、两类收获和复种。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
class BreedingFieldTest {
    private static final NamespacedKey SPIDER_ORCHID = new NamespacedKey("teaneko", "spider_orchid");
    private final NekoCrops crops = new NekoCrops(CropTestData.LABELS);
    private final CropBreeding breeding = new CropBreeding(List.of(crops, new CropExtensionFixture()));
    private final FoliaItemService items = new FoliaItemService(catalog(crops, new ElementSeedItem(CropTestData.LABELS)));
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
    private final IFoliaPlayerExchange exchange = mock(IFoliaPlayerExchange.class);
    private final FoliaBlockPersistence saves = mock(FoliaBlockPersistence.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final FoliaStorageService storage = mock(FoliaStorageService.class);
    private final Map<UUID, String> receipts = new HashMap<>();
    private final ArrayDeque<CompletableFuture<Boolean>> proofs = new ArrayDeque<>();
    private final List<String> markers = new ArrayList<>();
    private final CropField field = new CropField(blocks, breeding, visuals, logger, exchange, execution);
    private final LegacyCropRacks legacy = new LegacyCropRacks(blocks, breeding, field, execution, logger);
    private final CropSamples samples = mock(CropSamples.class);
    private final CropSampleMenu sampleMenu = mock(CropSampleMenu.class);
    private final CropRackTransfers racks = new CropRackTransfers(field, breeding, blocks, saves, execution, players,
            storage, exchange, items, CropTestData.LABELS, logger);
    private final ElementPractice practice = mock(ElementPractice.class);
    private final ElementGeneration generation = mock(ElementGeneration.class);
    private final ElementSupply supply = mock(ElementSupply.class);
    private final ElementParents parents = mock(ElementParents.class);
    private final ElementTransfers moves = new ElementTransfers(field, breeding, blocks, saves, execution, players,
            storage, exchange, items, CropTestData.LABELS, logger, practice, supply);
    private final ElementPracticeMenu practiceMenu = new ElementPracticeMenu(field, moves, generation, practice,
            menus, execution, players, blocks, items, CropTestData.LABELS, logger);
    private final PollenLoans loans = mock(PollenLoans.class);
    private final PollenProof pollenProof = mock(PollenProof.class);
    private final ElementFieldMenu elements = new ElementFieldMenu(field, moves, loans, breeding, menus,
            execution, players, blocks, items, CropTestData.LABELS, logger, supply,
            mock(ElementStockMenu.class), practiceMenu);
    private final BreedingField bed = new BreedingField(field, breeding, items, blocks, execution, menus, logger,
            legacy, CropTestData.LABELS, samples, racks, moves, elements, pollenProof, loans, sampleMenu,
            generation, supply, practiceMenu, parents);
    private final CropRack support = new CropRack(blocks, field, legacy, execution, bed, CropTestData.LABELS);
    private final CropEvents.Handler events =
            new CropEvents.Handler(items, blocks, bed, field, execution, logger, breeding,
                    CropTestData.LABELS, crops.products);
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
        for (var material : List.of(Material.GUNPOWDER, Material.BONE_MEAL, Material.SUGAR, Material.PAPER, Material.CLOCK,
                Material.WHEAT_SEEDS, Material.DANDELION, Material.TORCHFLOWER_SEEDS, Material.WHEAT,
                Material.BEETROOT_SEEDS, Material.PUMPKIN_SEEDS, Material.MELON_SEEDS, Material.CARROT,
                Material.POTATO, Material.BEETROOT, Material.PUMPKIN, Material.MELON_SLICE, Material.MOSS_CARPET,
                Material.OXEYE_DAISY, Material.PINK_TULIP, Material.ROTTEN_FLESH, Material.LEATHER, Material.SLIME_BALL,
                Material.INK_SAC, Material.GLOW_INK_SAC, Material.GLASS, Material.TINTED_GLASS,
                Material.GHAST_TEAR, Material.BLAZE_POWDER, Material.WRITABLE_BOOK, Material.ENCHANTED_BOOK,
                Material.POISONOUS_POTATO, Material.BAKED_POTATO, Material.GOLDEN_CARROT, Material.MELON,
                Material.MOSS_BLOCK, Material.VINE, Material.FERMENTED_SPIDER_EYE, Material.SPIDER_EYE)) {
            doReturn(item).when(Registry.ITEM).get(material.getKey());
        }
        for (var row : HybridFile.bundled().species().values()) {
            var binding = row.binding();
            var product = binding.product();
            if (product != null) {
                Stream.of(binding.starter(), binding.menuFallback(), product.menuFallback(),
                                product.kind().equals("vanilla") ? product.id() : null)
                        .filter(Objects::nonNull).distinct()
                        .forEach(key -> doReturn(item).when(Registry.ITEM).get(key));
            }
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
        for (var name : List.of("stone", "oak_fence_gate", "dandelion", "pumpkin", "melon", "moss_block", "vine")) {
            doReturn(type).when(Registry.BLOCK).get(NamespacedKey.minecraft(name));
        }
    }

    @BeforeEach
    void prepare() {
        when(practice.status(any())).thenReturn(ElementPractice.Status.NONE);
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
        when(player.isOnline()).thenReturn(true);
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
        moves.close();
        racks.close();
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
        var window = PollenWindow.calculate(plot, parents, plot.pollenDue(), breeding, breeding.snapshot(),
                mock(RandomGenerator.class));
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
            var declaration = HybridFile.bundled().species().get(seed.key());
            assertEquals(declaration.tier(), type.tier());
            assertEquals(declaration.model().asString(), binding.value());
            assertEquals(HybridFile.bundled().labels().get(seed.key()), type.name());
            assertEquals(type.model(initial).asString(), binding.value());
            assertEquals(8, binding.stages());
            assertFalse(binding.stageTemplate().isEmpty());
            if (type.traits().plants().isEmpty()) {
                assertEquals("standard", declaration.binding().kind());
                assertEquals("teaneko:crops/" + declaration.binding().shape(), binding.stageTemplate());
                assertArrayEquals(new String[]{type.form().curledModel().asString()}, binding.variants());
                assertEquals(initial, decode(items.create(seed.key(), 1)));
                continue;
            }
            var other = new CropStrain(initial.species(), 0, initial.baseSeconds(), 5, 5, 5,
                    Map.of(type.traits().plants().getFirst().id(), 1));
            assertArrayEquals(new String[]{type.model(other).asString()}, binding.variants());
            var stack = ICropSeedItem.create(items, type, other, 2, CropTestData.LABELS);
            verify(stack.getItemMeta()).setItemModel(type.model(other));
            assertEquals(other, decode(stack));
            assertEquals(2, stack.getAmount());
        }
    }

    @Test
    void configuredPacketsKeepTheirIdentityAndProductsNeverCarryStrains() {
        crops.validateProducts(items);
        for (var row : HybridFile.bundled().species().values()) {
            var type = breeding.species(row.id());
            var seed = items.create(row.id(), 1);
            assertEquals(type.initial(), decode(seed));
            assertEquals("seeds", items.recipeCategories().get(row.id()));
            var product = type.product().factory().apply(items, 1);
            assertFalse(product.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
            var output = row.binding().product();
            if (output == null) {
                continue;
            }
            if (output.kind().equals("vanilla")) {
                assertFalse(items.hasIdentity(product));
                assertEquals(output.id(), product.getType().getKey());
            } else {
                assertEquals(output.id(), items.keyOf(product).orElseThrow());
                if (output.kind().equals("paper")) {
                    assertEquals("products", items.recipeCategories().get(output.id()));
                    assertEquals(HybridFile.bundled().labels().get(output.id()), type.product().name());
                }
            }
        }
    }

    @Test
    void rackUsesVanillaGatesAndRegisteredFertilizerInBothRecipeIndexes() {
        var recipes = new FoliaRecipeService(catalog(crops), items);
        try {
            recipes.initialize(mock(JavaPlugin.class));
            assertEquals(Set.of(NekoCrops.FERTILIZER, NekoCrops.RACK,
                    new NamespacedKey("teaneko", "spider_orchid_seed"),
                    new NamespacedKey("teaneko", "night_dew_leather"),
                    new NamespacedKey("teaneko", "gel_bead_slime_ball"),
                    new NamespacedKey("teaneko", "lamp_spore_glow_ink_sac"),
                    new NamespacedKey("teaneko", "sun_mirror_tinted_glass")), recipes.entries().keySet());
            var categories = new HashMap<NamespacedKey, String>();
            categories.put(NekoCrops.FERTILIZER, "supplies");
            categories.put(NekoCrops.RACK, "supplies");
            breeding.seedKeys().forEach(key -> categories.put(key, "seeds"));
            crops.products.forEach(key -> categories.put(key, "products"));
            assertEquals(2 + breeding.seedKeys().size() + crops.products.size(), categories.size());
            assertEquals(categories, items.recipeCategories());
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
    void guideShowsOnlyAvailableTraitsAndDistinguishesHybridAndFixedStartingStats() {
        var volumes = new CropTutorial(breeding, CropTestData.LABELS).volumes();
        assertEquals(3, volumes.size());
        var basics = volumes.getFirst().chapters();
        assertTrue(basics.stream().anyMatch(page -> page.body().contains("合计每次有 10% 机会")));
        var traits = volumes.get(1).chapters();
        var plants = volumes.get(2).chapters();
        assertEquals(breeding.seedKeys().size(), plants.size());
        for (var key : breeding.seedKeys()) {
            var type = breeding.species(key);
            String title = type.name() + " · " + type.tier() + " 阶";
            var plant = plants.stream().filter(page -> title.equals(page.title())).findFirst().orElseThrow();
            assertTrue(plant.body().contains("复种用" + type.seedName()));
            assertTrue(plant.body().contains("产物为" + type.product().name()));
            if (type.traits().plants().isEmpty()) {
                assertFalse(plant.body().contains(type.form().normal() + " → " + type.form().curled()), title);
            } else {
                String trait = CropTestData.LABELS.traitName(type.traits().plants().getFirst().id());
                String forms = type.form().normal() + " → " + type.form().curled();
                assertTrue(plant.body().contains(forms + "（" + trait + "）"));
                assertTrue(traits.stream().anyMatch(page -> page.title().equals(type.name() + " · " + trait)
                        && page.body().contains(forms)), title);
            }
            if (key.equals(NekoCrops.MOSS_SEED)) {
                assertTrue(plant.body().contains("击败普通僵尸"));
                assertTrue(plant.body().contains("基础 160 秒\n生长 3 产量 3 抗性 5"));
            }
            var initial = type.initial();
            boolean crafted = key.equals(SPIDER_ORCHID);
            if (crafted) {
                assertTrue(plant.body().contains("工作台"));
                assertTrue(plant.body().contains("猫尾穗"));
                assertTrue(plant.body().contains("发酵蜘蛛眼"));
                assertFalse(plant.body().contains("可浮动"));
                assertFalse(plant.body().contains("三项由亲本决定"));
            }
            String stats = type.tier() == 0 || type.starter() != null || crafted
                    ? " 秒\n生长 " + initial.growth() + " 产量 " + initial.yield() + " 抗性 " + initial.resistance()
                    : " 秒，可浮动\n三项由亲本决定";
            assertTrue(plant.body().contains("基础 " + initial.baseSeconds() + stats), title);
        }
        for (var volume : volumes) {
            for (var page : volume.chapters()) {
                for (var hidden : List.of("血统", "吻合度", "阈值", "纺线花", "嫁接", "留桩")) {
                    assertFalse(page.body().contains(hidden), page.title());
                }
            }
        }
    }

    @Test
    void workbenchMakesOnePlantableSpiderOrchidPacketFromUnrenamedMaterials() {
        var recipes = new FoliaRecipeService(catalog(crops), items);
        try {
            recipes.initialize(mock(JavaPlugin.class));
            var binding = HybridFile.bundled().species().get(SPIDER_ORCHID).binding();
            var entry = recipes.entries().get(Objects.requireNonNull(binding.firstRecipe()));
            var rule = assertInstanceOf(FoliaStationRecipe.class, entry.recipe());
            assertEquals(FoliaStationRecipe.Station.SHAPELESS, rule.station());
            assertTrue(rule.requiresWorkbench());
            assertEquals(2, rule.inputs().size());
            assertEquals(List.of(entry), recipes.producing(new IFoliaRecipeItem.Registered(SPIDER_ORCHID)));
            assertTrue(recipes.using(new IFoliaRecipeItem.Registered(NekoCrops.CAT_TAIL_EAR)).contains(entry));
            assertTrue(recipes.using(new IFoliaRecipeItem.Vanilla(Material.FERMENTED_SPIDER_EYE)).contains(entry));

            var ear = items.create(NekoCrops.CAT_TAIL_EAR, 2);
            var eye = ItemStack.of(Material.FERMENTED_SPIDER_EYE, 2);
            assertTrue(entry.matches(0, ear));
            assertTrue(entry.matches(1, eye));
            // MC-1.4.0 的旧穗使用金色物品名和旧说明。箱内原物没有经过背包刷新也应可用。
            var oldEar = ear.clone();
            oldEar.editMeta(meta -> {
                meta.itemName(Component.text("猫尾穗", NamedTextColor.GOLD));
                meta.lore(List.of(Component.text("成熟的双尾麦，空手右键收获。", NamedTextColor.GRAY),
                        Component.text("加工材料，可跨品系合堆，不能播种。", NamedTextColor.AQUA),
                        Component.text("复种请使用双尾麦种子。", NamedTextColor.GREEN)));
            });
            assertTrue(entry.matches(0, oldEar));
            assertFalse(entry.matches(0, items.create(NekoCrops.CAT_TAIL, 1)));
            assertFalse(entry.matches(1, ItemStack.of(Material.SPIDER_EYE)));
            var imitation = ItemStack.of(Material.PAPER);
            imitation.editMeta(meta -> meta.displayName(ear.getItemMeta().itemName()));
            assertFalse(entry.matches(0, imitation));
            ear.editMeta(meta -> meta.displayName(Component.text("留种")));
            eye.editMeta(meta -> meta.displayName(Component.text("留种")));
            assertFalse(entry.matches(0, ear));
            assertFalse(entry.matches(1, eye));
            assertEquals(2, ear.getAmount());
            assertEquals(2, eye.getAmount());

            var packet = rule.outputs().getFirst();
            assertEquals(1, packet.getAmount());
            assertEquals(Component.text("蜘蛛种子", CropTestData.LABELS.name), packet.getItemMeta().itemName());
            slots[0] = packet;
            interact(center, false);
            assertNull(slots[0]);
            var plant = state(center).plant();
            assertEquals(new CropStrain(SPIDER_ORCHID, 0, 240, 2, 3, 5, Map.of()), plant.strain());
            var type = breeding.species(plant.strain().species());
            assertEquals("蛛瞳兰", type.name());
            assertEquals("梦丝茧", type.product().name());
            assertEquals("枚", type.product().unit());
        } finally {
            recipes.close();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "candlecap, lamp_spore, sun_mirror, INK_SAC, GLOW_INK_SAC, lamp_spore_glow_ink_sac",
            "mirror_sunflower, sun_mirror, lamp_spore, GLASS, TINTED_GLASS, sun_mirror_tinted_glass"
    })
    void lightingRecipesUseTwoSeparateRealHarvestsAndOnePlainBase(
            String species, String product, String other, Material base, Material output, String id) {
        var recipes = new FoliaRecipeService(catalog(crops), items);
        try {
            recipes.initialize(mock(JavaPlugin.class));
            var entry = recipes.entries().get(new NamespacedKey("teaneko", id));
            var rule = assertInstanceOf(FoliaStationRecipe.class, entry.recipe());
            assertEquals(FoliaStationRecipe.Station.SHAPELESS, rule.station());
            assertFalse(rule.requiresWorkbench());
            assertEquals(0, rule.patternVersion());
            assertEquals(3, rule.inputs().size());
            var key = new NamespacedKey("teaneko", product);
            var harvest = breeding.species(new NamespacedKey("teaneko", species)).product().factory().apply(items, 4);
            assertEquals(key, items.keyOf(harvest).orElseThrow());
            var plain = ItemStack.of(base, 4);
            var named = plain.clone();
            assertTrue(named.editMeta(meta -> meta.displayName(Component.text("自用"))));
            var wrongHarvest = items.create(new NamespacedKey("teaneko", other), 1);
            int harvestSlots = 0;
            for (int slot = 0; slot < rule.inputs().size(); slot++) {
                boolean acceptsHarvest = entry.matches(slot, harvest);
                assertNotEquals(acceptsHarvest, entry.matches(slot, plain));
                if (acceptsHarvest) {
                    harvestSlots++;
                }
                assertFalse(entry.matches(slot, wrongHarvest));
                assertFalse(entry.matches(slot, named));
            }
            assertEquals(2, harvestSlots);
            assertEquals(1, rule.outputs().size());
            var result = rule.outputs().getFirst();
            assertEquals(1, result.getAmount());
            assertTrue(ItemStack.of(output).isSimilar(result));
            assertFalse(items.hasIdentity(result));
            assertEquals(List.of(entry), recipes.using(new IFoliaRecipeItem.Registered(key)));
            assertEquals(List.of(entry), recipes.using(new IFoliaRecipeItem.Vanilla(base)));
            assertEquals(List.of(entry), recipes.producing(new IFoliaRecipeItem.Vanilla(output)));
        } finally {
            recipes.close();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "night_dew_leather, night_dew, LEATHER, 1, 4",
            "gel_bead_slime_ball, gel_bead, SLIME_BALL, 4, 0"
    })
    void workbenchConversionsRequireSeparateRegisteredIngredientsAndProduceVanillaItems(
            String recipe, String ingredient, Material output, int customCount, int fleshCount) {
        var recipes = new FoliaRecipeService(catalog(crops), items);
        try {
            recipes.initialize(mock(JavaPlugin.class));
            var key = new NamespacedKey("teaneko", ingredient);
            var entry = recipes.entries().get(new NamespacedKey("teaneko", recipe));
            var rule = assertInstanceOf(FoliaStationRecipe.class, entry.recipe());
            assertEquals(FoliaStationRecipe.Station.SHAPELESS, rule.station());
            assertTrue(rule.requiresWorkbench());
            assertEquals(customCount + fleshCount, rule.inputs().size());
            assertEquals(1, rule.outputs().size());
            var result = rule.outputs().getFirst();
            assertEquals(output, result.getType());
            assertEquals(1, result.getAmount());
            assertFalse(items.hasIdentity(result));
            assertEquals(List.of(entry), recipes.producing(new IFoliaRecipeItem.Vanilla(output)));
            assertEquals(List.of(entry), recipes.using(new IFoliaRecipeItem.Registered(key)));
            var custom = items.create(key, 1);
            var flesh = ItemStack.of(Material.ROTTEN_FLESH);
            var paper = ItemStack.of(Material.PAPER);
            var renamed = paper.clone();
            var name = custom.getItemMeta().itemName();
            assertNotNull(name);
            assertTrue(renamed.editMeta(meta -> meta.displayName(name)));
            var rejected = new ArrayList<>(List.of(paper, renamed, items.create(NekoCrops.MOSS_SEED, 1),
                    items.create(new NamespacedKey("teaneko", "gel_flower"), 1)));
            for (var other : crops.products) {
                if (!other.equals(key)) {
                    rejected.add(items.create(other, 1));
                }
            }
            for (int slot = 0; slot < rule.inputs().size(); slot++) {
                assertEquals(slot < customCount, entry.matches(slot, custom));
                assertEquals(slot >= customCount, entry.matches(slot, flesh));
                for (var stack : rejected) {
                    assertFalse(entry.matches(slot, stack));
                }
            }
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
        var before = CropData.field(state(center));
        for (boolean textured : List.of(false, true)) {
            when(menus.hasMenuResources(player)).thenReturn(textured);
            interact(center, true);
            assertEquals(CropTestData.LABELS.field("sample.eligible"), tooltip(24).getLast());
        }
        assertArrayEquals(before, CropData.field(state(center)));
        assertNull(slots[0]);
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
        interact(next, true);
        assertEquals(CropTestData.LABELS.field("sample.noRecord"), tooltip(10).getLast());
        assertFalse(buttons.containsKey(24));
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

    @ParameterizedTest
    @CsvSource({
            "WHEAT_SEEDS, wheat_seedling, 120, 4, 5, 2",
            "DANDELION, dandelion_seedling, 100, 5, 2, 4",
            "BEETROOT_SEEDS, beetroot_seedling, 120, 3, 5, 3",
            "PUMPKIN_SEEDS, pumpkin_seedling, 160, 2, 5, 4",
            "MELON_SEEDS, melon_seedling, 140, 4, 4, 3",
            "CARROT, carrot_seedling, 100, 5, 3, 3",
            "POTATO, potato_seedling, 120, 3, 4, 4"
    })
    void vanillaStarterConsumesOneAndCreatesOnlyTheStartingStrain(
            Material material, String id, int seconds, int growth, int yield, int resistance) {
        slots[0] = ItemStack.of(material, 2);
        interact(center, false);
        assertEquals(1, slots[0].getAmount());
        var expected = new CropStrain(new NamespacedKey("teaneko", id), 0, seconds, growth, yield, resistance, Map.of());
        var plant = state(center).plant();
        assertEquals(expected, plant.strain());
        assertEquals(expected.growthMillis(), plant.duration());
        assertNull(plant.pedigree());
        assertNull(state(wheat).plant());
        assertNull(state(flower).plant());
    }

    @Test
    void ordinaryLookalikesAndHarvestedMaterialsCannotReplacePackets() {
        var rejected = new ArrayList<ItemStack>();
        for (var material : List.of(Material.POISONOUS_POTATO, Material.BAKED_POTATO, Material.GOLDEN_CARROT,
                Material.PUMPKIN, Material.MELON, Material.MELON_SLICE, Material.WHEAT, Material.BEETROOT,
                Material.MOSS_BLOCK, Material.MOSS_CARPET, Material.VINE, Material.PAPER,
                Material.FERMENTED_SPIDER_EYE)) {
            rejected.add(ItemStack.of(material, 2));
        }
        crops.products.forEach(key -> rejected.add(items.create(key, 2)));
        for (var stack : rejected) {
            slots[0] = stack;
            // 原版方块可继续交给建造流程，只核对育种田没有吞物或播种。
            bed.onInteract(center, placed.get(center), new FoliaBlockInteraction(reference, false));
            assertNull(state(center).plant());
            assertSame(stack, slots[0]);
            assertEquals(2, stack.getAmount());
        }
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {152, 168})
    void droppedMossPacketRejectsHybridTimingWithoutConsumingIt(int seconds) {
        var altered = new CropStrain(NekoCrops.MOSS_SEED, 0, seconds, 3, 3, 5, Map.of());
        slots[0] = items.create(NekoCrops.MOSS_SEED, 1);
        slots[0].editPersistentDataContainer(data ->
                data.set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY, CropData.seed(altered)));
        interact(center, false);
        assertNull(state(center).plant());
        assertEquals(1, slots[0].getAmount());
        assertThrows(IllegalArgumentException.class, () -> decode(slots[0]));
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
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
        for (var stack : List.of(slots[0], slots[2], slots[3])) {
            stack.editMeta(meta -> meta.lore(List.of(Component.text("原说明"))));
        }
        slots[0].editMeta(meta -> meta.displayName(custom));
        // 上一版的架子只改了名称，说明、模型和身份都与当前物品相同。
        slots[1].editMeta(meta -> meta.itemName(Component.text("作物架", CropTestData.LABELS.name)));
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
        assertEquals(NekoCrops.RACK, items.keyOf(slots[1]).orElseThrow());
        assertEquals(Component.text("杂交架", CropTestData.LABELS.name), slots[1].getItemMeta().itemName());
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

    /** 新增同模板种袋与已登记种袋走同一套落苗、收获和复种断言，每个样例使用独立田块。 */
    static Stream<Arguments> standardHarvests() {
        return HybridFile.bundled().species().values().stream().filter(row -> row.binding().kind().equals("standard"))
                .map(row -> {
                    var product = Objects.requireNonNull(row.binding().product());
                    String output = product.kind().equals("vanilla")
                            ? product.id().getKey().toUpperCase(Locale.ROOT) : product.id().asString();
                    return Arguments.of(row.id().asString(), Objects.requireNonNull(row.binding().initial()).seconds(),
                            output);
                });
    }

    @ParameterizedTest
    @MethodSource("standardHarvests")
    @CsvSource({
            "wheat_seedling, 120, WHEAT",
            "dandelion_seedling, 100, DANDELION",
            "beetroot_seedling, 120, BEETROOT",
            "pumpkin_seedling, 160, PUMPKIN",
            "melon_seedling, 140, MELON_SLICE",
            "carrot_seedling, 100, CARROT",
            "potato_seedling, 120, POTATO",
            "night_moss, 160, teaneko:night_dew",
            "cat_tail, 171, teaneko:cat_tail_ear",
            "fire_wheat, 210, teaneko:fire_ear",
            "bone_daisy, 189, teaneko:bone_tuft",
            "gel_flower, 190, teaneko:gel_bead"
    })
    void allCropsKeepTheirSelectedPacketAndReturnTheCorrectOrdinaryProduct(String id, int seconds, String output) {
        var key = id.contains(":") ? Objects.requireNonNull(NamespacedKey.fromString(id))
                : new NamespacedKey("teaneko", id);
        var strain = new CropStrain(key, 1, seconds, 8, 1, 7, Map.of("locked", 1, "reserve", 1));
        sow(center, strain, 0);
        bed.onLoaded(center, placed.get(center));
        leftClick(center);
        assertNull(state(center).plant());
        assertEquals(2, slots[0].getAmount());
        assertEquals(strain, decode(slots[0]));
        var product = slots[1];
        assertEquals(1, product.getAmount());
        assertFalse(product.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        if (output.contains(":")) {
            assertEquals(output, items.keyOf(product).orElseThrow().asString());
        } else {
            assertEquals(Material.valueOf(output), product.getType());
            assertFalse(items.hasIdentity(product));
        }
        interact(center, false);
        assertEquals(strain, state(center).plant().strain());
        assertEquals(1, slots[0].getAmount());
        if (product.getType() == breeding.species(key).starter()) {
            slots[1] = slots[0];
            slots[0] = product;
            interact(wheat, false);
            assertNull(slots[0]);
            assertEquals(strain, decode(slots[1]));
            assertEquals(breeding.species(key).initial(), state(wheat).plant().strain());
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
    void ordinaryPollenLetsPlayersChooseOneSeedEvenWhenBaselinesAreIdentical() throws Exception {
        pollinate(System.currentTimeMillis() - 119_000);
        slots[0] = items.create(NekoCrops.CAT_TAIL, 1);
        interact(center, true);
        assertTrue(buttons.keySet().containsAll(List.of(10, 13, 14, 15, 22, 23, 24, 26)));
        assertFalse(buttons.containsKey(5));
        assertEquals("候选种苗 · 第 1/4 页", tooltip(8).getFirst());
        assertEquals("小麦 · 每次检测 18.96%", tooltip(13).getFirst());
        assertEquals("蒲公英 · 每次检测 18.96%", tooltip(14).getFirst());
        assertEquals(List.of("双尾麦 · 每次检测 10%", "出苗后占 20%", "潜力 0 级 · 单项上限 5",
                "新物种本轮不能突破", "双尾麦中卷尾 4%", "左键查看这种苗的三项基准"), tooltip(15));
        assertEquals(List.of("生长基准 5 点", "小麦 · 封顶前", "升40.6%　平20.3%　降39.1%"), tooltip(22));
        assertTrue(tooltip(10).contains("无苗 50%"));
        var original = buttons;
        actions.click(buttons, 15, ClickType.RIGHT);
        assertSame(original, buttons);
        assertNull(pending);
        choose(15, ClickType.LEFT);
        assertEquals("已选中 · 下方三项对应此种", tooltip(15).getLast());
        assertEquals(List.of("生长基准 5 点", "双尾麦 · 封顶前", "升40.6%　平20.3%　降39.1%"), tooltip(22));
        for (int slot : List.of(22, 23, 24)) {
            assertEquals("双尾麦 · 封顶前", tooltip(slot).get(1));
            actions.click(buttons, slot, ClickType.LEFT);
            assertNull(pending);
        }
        elapsed.accept(player);
        pending.run();
        assertEquals("双尾麦 · 封顶前", tooltip(24).get(1));
        verify(menus, times(1)).watchForViewer(eq(reference), eq(actions.session()), isNull(), any(), any());
        verify(player, never()).closeInventory();
        assertEquals(1, slots[0].getAmount());
        assertNull(state(center).plant());
    }

    @Test
    void selectedMutationExcludesReturnsFromPairsContainingTheTarget() throws Exception {
        var starter = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var traits = new CropStrain.Traits(Map.of("mutable", 3));
        sow(wheat, new CropStrain(starter.species(), starter.components().with(CropStrain.TRAITS, traits)), 0);
        sow(flower, breeding.starter(Material.BEETROOT_SEEDS).orElseThrow(), 0);
        sow(place(5, 7), breeding.species(NekoCrops.FIRE_SEED).initial(), 0);
        long now = System.currentTimeMillis();
        field.change(center, placed.get(center), state(center), CropFieldState.rack(now),
                new FoliaInventoryChanges(), now);
        interact(center, true);
        assertTrue(tooltip(15).getFirst().startsWith("火绒麦 · "));
        assertFalse(tooltip(15).stream().anyMatch(line -> line.contains("突变机会")));
        choose(15, ClickType.LEFT);
        // 仅小麦和甜菜配对时火绒麦来自突变，P4 的每检读数各占整架三分之一。
        assertTrue(tooltip(15).contains("易变Ⅲ最多使突变机会提高 30%。"));
        assertTrue(tooltip(15).contains("本种每次检测的突变机会：1.091667% → 1.170749%"));
    }

    @Test
    void mixedPairsShowActualMutationWithoutAssigningOneLevelToTheRack() throws Exception {
        var starter = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var traits = new CropStrain.Traits(Map.of("mutable", 3));
        sow(wheat, new CropStrain(starter.species(), starter.components().with(CropStrain.TRAITS, traits)), 0);
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        var tail = breeding.species(NekoCrops.CAT_TAIL).initial();
        var cultivation = new CropStrain.Cultivation(3, tail.baseSeconds());
        sow(place(5, 7), new CropStrain(tail.species(), tail.components().with(CropStrain.CULTIVATION, cultivation)), 0);
        long now = System.currentTimeMillis();
        field.change(center, placed.get(center), state(center), CropFieldState.rack(now),
                new FoliaInventoryChanges(), now);
        interact(center, true);
        choose(15, ClickType.LEFT);
        assertTrue(tooltip(15).contains("已达上限，易变不再提高突变机会。"));
        // M5 中三对都可突变出火绒麦，只有含小麦的两对带易变。
        choose(8, ClickType.LEFT);
        choose(15, ClickType.LEFT);
        assertTrue(tooltip(15).getFirst().startsWith("火绒麦 · "));
        assertTrue(tooltip(15).contains("本种每次检测的突变机会：0.17575% → 0.219414%"));
        assertFalse(tooltip(15).stream().anyMatch(line -> line.contains("最多使突变机会提高")));
    }

    @Test
    void sameSpeciesForecastAndGuideFollowTheSameRulesAcrossReloads() throws Exception {
        var tutorial = new CropTutorial(breeding, CropTestData.LABELS);
        var initial = tutorial.volumes().getFirst().chapters().get(6);
        assertTrue(initial.body().contains("同种配对也能出新种"));
        var starter = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        sow(wheat, starter, 0);
        sow(flower, starter, 0);
        long now = System.currentTimeMillis();
        field.change(center, placed.get(center), state(center), CropFieldState.rack(now),
                new FoliaInventoryChanges(), now);
        interact(center, true);
        assertEquals("出苗 50% · 共 11 种候选", tooltip(10).get(3));
        assertEquals("小麦 · 每次检测 49.46%", tooltip(13).getFirst());
        assertEquals("双尾麦 · 每次检测 0.12%", tooltip(14).getFirst());
        assertEquals("出苗后占 0.24%", tooltip(14).get(1));
        assertTrue(tooltip(14).contains("新物种本轮不能突破"));
        choose(8, ClickType.LEFT);
        // 两项显示值相同，暮铃兰的实际机会较高，应排在先登记的镜盘葵之前。
        assertEquals("暮铃兰 · 每次检测 0.04%", tooltip(14).getFirst());
        assertEquals("镜盘葵 · 每次检测 0.04%", tooltip(15).getFirst());
        choose(8, ClickType.LEFT);
        choose(8, ClickType.LEFT);
        assertEquals("候选种苗 · 第 4/4 页", tooltip(8).getFirst());

        var current = breeding.snapshot();
        var previous = current.prepare(JsonMapper.builder().build().writeValueAsBytes(HybridBaseline.legacyForCurrentBindings()));
        breeding.publish(current, previous);
        pending.run();
        assertFalse(buttons.containsKey(8));
        assertEquals("小麦 · 每次检测 50%", tooltip(14).getFirst());
        var legacy = tutorial.volumes().getFirst().chapters().get(6);
        assertEquals(initial.title(), legacy.title());
        assertEquals(initial.illustration(), legacy.illustration());
        assertEquals(CropTestData.LABELS.messages.text("guide.teaneko.improve.legacy.body"), legacy.body());

        var bundled = Files.readAllBytes(Path.of("src/main/resources", HybridConfig.RESOURCE));
        breeding.publish(previous, previous.prepare(bundled));
        pending.run();
        assertEquals("候选种苗 · 第 1/4 页", tooltip(8).getFirst());
        assertEquals("双尾麦 · 每次检测 0.12%", tooltip(14).getFirst());
        assertEquals(initial, tutorial.volumes().getFirst().chapters().get(6));
    }

    @Test
    void sameSpeciesMutationRetainsBothParentsAndShowsHybridOrigin() {
        var starter = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var other = new CropStrain(starter.species(), 0, 120, 5, 5, 2, Map.of());
        var parents = List.of(new CropParent(0, starter, 0), new CropParent(8, other, 0));
        long now = System.currentTimeMillis();
        var child = PollenWindow.calculate(CropFieldState.rack(now - 10_000), parents, now,
                breeding, breeding.snapshot(), mock(RandomGenerator.class)).state();
        assertNotEquals(starter.species(), child.plant().strain().species());
        field.change(center, placed.get(center), state(center), child, new FoliaInventoryChanges(), now);
        interact(center, true);
        assertTrue(tooltip(10).getFirst().contains(" · 杂交 · "));
        assertTrue(tooltip(24).contains("小麦 × 小麦"));
        assertEquals(CropTestData.LABELS.field("sample.sameSpecies"), tooltip(24).getLast());
    }

    @Test
    void oldChildKeepsItsBirthAcrossMaturityDismantlingNeighborChangesAndRuleReload() throws Exception {
        standNearCenter();
        hatch(0);
        // 刚出苗时累计进度为零，在旧版四分之一毫秒和现版二十分之一毫秒中编码一致。
        var bytes = CropData.field(state(center));
        bytes[0] = 4;
        var old = CropData.field(bytes, breeding, 0);
        var mature = old.plant().matureAt();
        var labels = CropTestData.LABELS;
        var panel = new CropInspection(breeding, new CropJournal(false, labels, items), old, Map.of(), mature - 1,
                breeding.snapshot(), new CropPrediction.Selection(() -> fail()), null,
                (viewer, action) -> fail(), (click, action) -> fail());
        buttons = panel.layout().buttons();
        assertEquals(labels.field("sample.growing"), tooltip(24).getLast());
        assertEquals(mature, panel.nextChangeAt());
        var instance = placed.get(center);
        field.change(center, instance, state(center), old, new FoliaInventoryChanges(), mature);
        interact(center, true);
        var original = tooltip(24);
        assertEquals(labels.field("sample.eligible"), original.getLast());
        field.dismount(center, instance, mature);
        sow(flower, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), mature);
        pending.run();
        assertFalse(buttons.containsKey(26));
        assertEquals(original, tooltip(24));

        actions.click(buttons, 16, ClickType.LEFT);
        var confirmation = buttons;
        assertTrue(confirmation.containsKey(8));
        verifyNoInteractions(samples);
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        actions.click(confirmation, 8, ClickType.LEFT);
        verifyNoInteractions(samples);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var before = breeding.snapshot();
        var mapper = JsonMapper.builder().build();
        var rules = mapper.readTree(Files.readAllBytes(Path.of("src/main/resources", HybridConfig.RESOURCE)));
        ((ObjectNode) rules.at("/rules/formula")).put("q", 0);
        var next = before.prepare(mapper.writeValueAsBytes(rules));
        pending = null;
        breeding.publish(before, next);
        assertNotNull(pending);
        // 即使玩家在刷新抵达前确认，也必须拒绝旧规则。
        actions.click(confirmation, 8, ClickType.LEFT);
        verifyNoInteractions(samples);
        pending.run();
        assertEquals(original, tooltip(24));
        assertFalse(buttons.containsKey(8));
        assertNull(state(center).harvest());
        pending = null;
        assertThrows(IllegalArgumentException.class, () -> next.prepare(new byte[]{'{'}));
        assertSame(next, breeding.snapshot());
        assertNull(pending);
        assertEquals(original, tooltip(24));
        assertEquals(old.plant().pedigree(), state(center).plant().pedigree());
    }

    /** 用同一对真实亲本和固定植株标识判产。扩展只改变第一粒，能区分母株和两组子粒。 */
    private CropLot fixHarvest(long id, int seeds) throws Exception {
        standNearCenter();
        hatch(0);
        var instance = placed.get(center);
        var child = state(center).plant();
        var strain = new CropStrain(NekoCrops.CAT_TAIL, 21, 180, 6, 100, 200, Map.of("locked", 1))
                .with(LEVEL, 10);
        var plant = new CropPlant(new UUID(0, id), strain, child.plantedAt(), child.pedigree(),
                strain.growthMillis(), 0, child.plantedAt(), 0, 0, strain).stopped();
        var plot = CropFieldState.empty(0).planted(plant);
        field.change(center, instance, state(center), plot, new FoliaInventoryChanges(), plant.matureAt());
        when(execution.runForPlayer(eq(reference), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            action.accept(player);
            return CompletableFuture.completedFuture(null);
        });
        var fixed = new CompletableFuture<CropSamples.Result>();
        var rules = breeding.snapshot();
        when(samples.fix(any(), any(), any(), any(), any(), any(), anyMap(), anyLong(), anyBoolean()))
                .thenReturn(fixed);
        interact(center, true);
        var original = buttons;
        actions.click(buttons, 16, ClickType.LEFT);
        actions.click(buttons, 8, ClickType.LEFT);
        actions.click(buttons, 8, ClickType.LEFT);
        var result = new CropHarvest(1, seeds, List.of());
        ArgumentCaptor<Map<CropStrain, Integer>> groups = ArgumentCaptor.captor();
        verify(samples).fix(eq(player), eq(center), eq(instance), eq(plot), same(rules), eq(result),
                groups.capture(), eq(0L), eq(false));
        assertFalse(buttons.containsKey(25));
        assertNull(slots[0]);

        var config = rules.config();
        var parents = plant.pedigree();
        var type = config.species().get(strain.species());
        var basis = new CropLot.Basis(config.release(), config.channel(), config.rulesSha256(), type.tier(),
                config.species().get(parents.first().strain().species()).pollen(),
                config.species().get(parents.second().strain().species()).pollen(), type.target());
        var lot = new CropLot(UUID.randomUUID(), instance.instanceId(), plant.matureAt(), 0, false,
                result, groups.getValue(), basis, true);
        field.freeze(center, instance, new CropFieldState(false, 0, -1, -1, plant, lot));
        if (seeds > 1) {
            // 定收回读前重新查看，不能提前看到产量、种粒或领取按钮。
            interact(center, true);
            var labels = CropTestData.LABELS;
            assertEquals(List.of(labels.field("focus", Map.of("name", labels.field("sample.busy")))), tooltip(10));
            assertTrue(Collections.disjoint(buttons.keySet(), List.of(5, 13, 14, 17, 25)));
        }
        field.published(FoliaBlockPosition.capture(center), lot.id());
        fixed.complete(CropSamples.Result.OK);
        assertNotNull(pending);
        pending.run();
        assertTrue(buttons.containsKey(25));
        actions.click(original, 17, ClickType.LEFT);
        assertEquals(lot, state(center).harvest());
        assertNull(slots[0]);
        return lot;
    }

    @Test
    void rackInspectionOmitsTheFixedParentEvenWhileThePlantIsStillVisible() throws Exception {
        var lot = fixHarvest(3, 2);
        var adjacent = place(6, 7);
        long now = System.currentTimeMillis();
        field.change(adjacent, placed.get(adjacent), state(adjacent), CropFieldState.rack(now),
                new FoliaInventoryChanges(), now);
        interact(adjacent, true);
        assertTrue(tooltip(10).contains(CropTestData.LABELS.field("wait.count", Map.of("current", 1, "missing", 1))));
        assertEquals(lot, state(center).harvest());
    }

    @Test
    void selectedOffspringSurvivesAFullBagAndOrdinaryLeftClickReopensTheSameLot() throws Exception {
        var lot = fixHarvest(3, 2);
        var groups = List.copyOf(lot.groups().keySet());
        var first = groups.getFirst();
        assertTrue(first.components().require(LEVEL) > 10);
        assertTrue(tooltip(13).contains(LEVEL.describe(first.components())));
        var second = groups.get(1);
        assertEquals(state(center).plant().strain(), second);
        var instance = placed.get(center);
        when(samples.collect(player, center, instance, lot.id(), second, false))
                .thenReturn(CompletableFuture.completedFuture(CropSamples.Result.FULL));
        actions.click(buttons, 13, ClickType.LEFT);
        actions.click(buttons, 26, ClickType.LEFT);
        actions.click(buttons, 14, ClickType.LEFT);
        actions.click(buttons, 17, ClickType.LEFT);
        verify(samples).collect(player, center, instance, lot.id(), second, false);
        verify(player).sendMessage(CropTestData.LABELS.field("sample.full"));
        var breaking = mock(BlockBreakEvent.class);
        when(breaking.getBlock()).thenReturn(center);
        when(breaking.getPlayer()).thenReturn(player);
        events.breakSoil(breaking);
        verify(breaking).setCancelled(true);
        leftClick(center);
        assertEquals(lot, state(center).harvest());
        assertNull(slots[0]);
        when(samples.collect(player, center, instance, lot.id(), null, false))
                .thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        actions.click(buttons, 25, ClickType.LEFT);
        verify(samples).collect(player, center, instance, lot.id(), null, false);
        verifyNoMoreInteractions(samples);
    }

    @Test
    void sealingTheOnlySeedRequiresASeparateConfirmation() throws Exception {
        var lot = fixHarvest(0, 1);
        var seed = lot.groups().keySet().iterator().next();
        assertNotEquals(state(center).plant().strain(), seed);
        actions.click(buttons, 13, ClickType.LEFT);
        actions.click(buttons, 17, ClickType.LEFT);
        verifyNoMoreInteractions(samples);
        assertTrue(tooltip(8).contains(CropTestData.LABELS.field("sample.last")));
        var instance = placed.get(center);
        when(samples.collect(player, center, instance, lot.id(), seed, true))
                .thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        actions.click(buttons, 8, ClickType.LEFT);
        verify(samples).collect(player, center, instance, lot.id(), seed, true);
    }

    @Test
    void aSeedlessHarvestCanOnlyBeCollectedAsOrdinaryProduce() throws Exception {
        var lot = fixHarvest(2, 0);
        assertFalse(buttons.containsKey(13));
        assertFalse(buttons.containsKey(17));
        var instance = placed.get(center);
        when(samples.collect(player, center, instance, lot.id(), null, false))
                .thenReturn(CompletableFuture.completedFuture(CropSamples.Result.OK));
        actions.click(buttons, 25, ClickType.LEFT);
        verify(samples).collect(player, center, instance, lot.id(), null, false);
    }

    @ParameterizedTest
    @CsvSource({
            "cat_tail, wheat_seedling, cat_tail, eligible",
            "cat_tail, wheat_seedling, wheat_seedling, lowTier",
            "test_crop, wheat_seedling, cat_tail, unavailable",
            "cat_tail, wheat_seedling, test_crop, unavailable"
    })
    void birthChecksActualBackcrossChildAndRequiresRuleData(String first, String second, String child, String reason) {
        var sample = breeding.species(NekoCrops.CAT_TAIL);
        var extra = new CropSpecies(new CropStrain(new NamespacedKey("teaneko", "test_crop"),
                0, 120, 4, 4, 3, Map.of()), "试种", "试种袋", 1, 1, null, sample.product(), sample.form(), null,
                strain -> 0, strain -> 0, List.of());
        ICropFamily extension = () -> List.of(extra);
        try (var extended = new CropBreeding(List.of(crops, extension))) {
            var a = extended.species(new NamespacedKey("teaneko", first)).initial();
            var b = extended.species(new NamespacedKey("teaneko", second)).initial();
            var type = extended.species(new NamespacedKey("teaneko", child));
            var birth = new CropPedigree(new CropParent(0, a, 0), new CropParent(8, b, 0),
                    (a.growth() + b.growth()) / 2.0, (a.yield() + b.yield()) / 2.0,
                    (a.resistance() + b.resistance()) / 2.0, type.initial());
            var plant = CropPlant.start(type, type.initial(), 0, birth);
            var bytes = CropData.field(CropFieldState.empty(0).planted(plant));
            var plot = CropData.field(bytes, extended, plant.matureAt());
            var labels = CropTestData.LABELS;
            var panel = new CropInspection(extended, new CropJournal(true, labels, items), plot, Map.of(),
                    plant.matureAt(), extended.snapshot(), new CropPrediction.Selection(() -> fail()), null,
                    (viewer, action) -> fail(), (click, action) -> fail());
            buttons = panel.layout().buttons();
            assertEquals(labels.field("sample." + reason), tooltip(24).getLast());
            assertEquals(reason.equals("eligible"), buttons.containsKey(16));
        }
    }

    @Test
    void openPredictionFollowsPublicationWithoutReadingTheFieldAgainAndDropsObsoleteClicks() throws Exception {
        pollinate(System.currentTimeMillis() - 119_000);
        interact(center, true);
        choose(15, ClickType.LEFT);
        var original = buttons;
        var before = breeding.snapshot();
        var mapper = JsonMapper.builder().build();
        var rules = mapper.readTree(Files.readAllBytes(Path.of("src/main/resources", HybridConfig.RESOURCE)));
        var formula = (ObjectNode) rules.get("rules").get("formula");
        formula.put("r", 0.25);
        var reduced = before.prepare(mapper.writeValueAsBytes(rules));
        clearInvocations(execution);
        pending = null;
        breeding.publish(before, reduced);
        assertNotNull(pending);
        pending.run();
        verify(execution, never()).visitLoadedBlock(any(), any(), any());
        assertEquals("双尾麦 · 每次检测 5%", tooltip(15).getFirst());
        assertEquals("已选中 · 下方三项对应此种", tooltip(15).getLast());
        assertTrue(tooltip(10).contains("无苗 75%"));
        pending = null;
        actions.click(original, 13, ClickType.LEFT);
        assertNull(pending);
        assertThrows(IllegalArgumentException.class, () -> reduced.prepare(new byte[]{'{'}));
        assertSame(reduced, breeding.snapshot());
        assertNull(pending);
        assertEquals("双尾麦 · 封顶前", tooltip(22).get(1));

        formula.put("q", 0);
        var parentsOnly = reduced.prepare(mapper.writeValueAsBytes(rules));
        breeding.publish(reduced, parentsOnly);
        pending.run();
        assertEquals("小麦 · 封顶前", tooltip(22).get(1));
        formula.put("r", 0);
        var empty = parentsOnly.prepare(mapper.writeValueAsBytes(rules));
        breeding.publish(parentsOnly, empty);
        pending.run();
        assertTrue(tooltip(10).contains("无苗 100%"));
        assertFalse(buttons.containsKey(22));
        watching.close();
        watching = null;
        pending = null;
        breeding.publish(empty, empty.prepare(Files.readAllBytes(Path.of("src/main/resources", HybridConfig.RESOURCE))));
        assertNull(pending);
        verify(menus, times(1)).watchForViewer(eq(reference), eq(actions.session()), isNull(), any(), any());
        verify(player, never()).closeInventory();
    }

    @Test
    void removalSettlesBeforeAndAfterWithTheGenerationCapturedAtTheOuterBoundary() throws Exception {
        pollinate(0);
        var before = breeding.snapshot();
        var mapper = JsonMapper.builder().build();
        var input = mapper.readTree(Files.readAllBytes(Path.of("src/main/resources", HybridConfig.RESOURCE)));
        ((ObjectNode) input.get("rules").get("formula")).put("r", 0);
        var next = before.prepare(mapper.writeValueAsBytes(input));
        var snapshots = new ArrayList<HybridSnapshot>();
        var counts = new ArrayList<Integer>();
        try (var calculations = mockStatic(PollenWindow.class, invocation -> invocation.callRealMethod())) {
            // 两次真实窗口计算之间发布候选，观察移除前后的评分代和亲本个数。
            calculations.when(() -> PollenWindow.calculate(any(), anyList(), anyLong(), same(breeding),
                    any(), any())).thenAnswer(call -> {
                snapshots.add(call.getArgument(4));
                counts.add(call.<List<CropParent>>getArgument(1).size());
                var window = call.callRealMethod();
                if (snapshots.size() == 1) {
                    breeding.publish(before, next);
                }
                return window;
            });
            long now = state(center).pollenDue() - 1;
            field.change(wheat, placed.get(wheat), state(wheat), CropFieldState.empty(now),
                    new FoliaInventoryChanges(), now);
        }
        assertEquals(List.of(before, before), snapshots);
        assertEquals(List.of(2, 1), counts);
        assertSame(next, breeding.snapshot());
        assertEquals(-1, state(center).pollenSince());
    }

    /** 通过当前按钮触发订阅刷新，空操作、关闭或另开窗口均不能冒充翻页。 */
    private void choose(int slot, ClickType click) throws Exception {
        pending = null;
        actions.click(buttons, slot, click);
        assertNotNull(pending);
        pending.run();
        pending = null;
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
        assertTrue(buttons.keySet().containsAll(List.of(4, 8, 10, 13, 22, 23, 24)));
        assertFalse(buttons.containsKey(5));
        assertFalse(buttons.containsKey(6));
    }

    @Test
    void twoCommonLevelsKeepTheirOwnBaselinesAndRareMaximum() {
        inspectPair(0, 9);
        assertEquals(List.of("小麦潜力 · 3～4级占98.88%", "4 级　59.33%　上限 30",
                "3 级　39.55%　上限 20", "最高 8 级 · 1/200 万"), tooltip(4));
        assertTrue(tooltip(13).contains("潜力 0～8 级 · 上格看分布"));
        assertTrue(tooltip(13).contains("未追平高亲本，本轮不能突破"));
        assertEquals("4级 → 15点　3级 → 11点", tooltip(22).get(1));
        assertTrue(tooltip(22).getLast().startsWith("升32.3%"));
        assertTrue(tooltip(23).getLast().startsWith("升32.4%"));
    }

    @Test
    void oneCommonLevelDoesNotHideTheOtherLevels() {
        inspectPair(0, 10);
        assertTrue(tooltip(4).get(1).startsWith("4 级　98.83%"));
        assertEquals("其余等级合计 1.17%", tooltip(4).get(2));
        assertTrue(tooltip(4).getLast().startsWith("最高 9 级 · "));
        assertTrue(tooltip(22).get(1).startsWith("潜力 4 级 → "));
    }

    @Test
    void threeLikelyLevelsUseTheSameOrderOnAllThreeAxes() {
        inspectPair(7, 9);
        assertEquals(4, tooltip(4).size());
        assertTrue(tooltip(4).get(1).startsWith("8 级"));
        assertTrue(tooltip(4).get(2).startsWith("9 级"));
        assertTrue(tooltip(4).get(3).startsWith("7 级　16.17%"));
        for (int slot : List.of(22, 23, 24)) {
            assertTrue(tooltip(slot).get(1).matches("8级→.+　9级→.+　7级→.+"));
            assertEquals(4, tooltip(slot).size());
        }
    }

    @Test
    void widestGapKeepsTheSmallestNonZeroChanceReadable() {
        inspectPair(0, 21);
        assertEquals(4, tooltip(4).size());
        assertTrue(tooltip(4).getLast().matches("最高 20 级 · (约 )?1/.+"));
        assertTrue(tooltip(13).contains("潜力 0～20 级 · 上格看分布"));
    }

    @Test
    void aFullInventoryAndASecondViewerCannotDuplicateTheSameRipePlant() throws Exception {
        standNearCenter();
        var strain = new CropStrain(NekoCrops.CAT_TAIL, 21, 180, 6, 100, 200, Map.of("locked", 1));
        sow(center, strain, 0);
        var original = state(center).plant();
        interact(center, false);
        var first = buttons;
        java.util.Arrays.fill(slots, stacks.stack(Material.STONE, 64, new HashMap<>()));
        actions.click(first, 17, ClickType.LEFT);
        assertEquals(original.id(), state(center).plant().id());
        java.util.Arrays.fill(slots, null);
        interact(center, false);
        var second = buttons;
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

    /** 区块里的实际字节和待办保留在同一个夹具中，只替代跨域调度、存盘完成信号和玩家票据目录。 */
    private void prepareRackTransfers() {
        standNearCenter();
        when(storage.available()).thenReturn(true);
        when(player.isValid()).thenReturn(true);
        when(players.referenceOf(player)).thenReturn(reference);
        when(inventory.getItem(0)).thenAnswer(call -> slots[0]);
        when(exchange.ready()).thenReturn(true);
        when(exchange.restored()).thenReturn(CompletableFuture.completedFuture(null));
        when(exchange.committed(any())).thenAnswer(call -> Optional.ofNullable(receipts.get(call.getArgument(0))));
        when(execution.supplyForPlayer(eq(reference), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            return CompletableFuture.completedFuture(action.apply(player));
        });
        when(execution.runForPlayer(eq(reference), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            action.accept(player);
            return CompletableFuture.completedFuture(null);
        });
        var position = FoliaBlockPosition.capture(center);
        when(execution.runAtBlock(eq(position), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            action.accept(center);
            return CompletableFuture.completedFuture(null);
        });
        var gate = center.getRelative(BlockFace.UP);
        var air = mock(BlockData.class);
        when(air.getMaterial()).thenReturn(Material.AIR);
        when(air.getAsString()).thenReturn("minecraft:air");
        when(air.clone()).thenReturn(air);
        when(Bukkit.createBlockData("minecraft:air")).thenReturn(air);
        doAnswer(call -> {
            doReturn(Material.AIR).when(gate).getType();
            doReturn(air).when(gate).getBlockData();
            doReturn(true).when(gate).isEmpty();
            return null;
        }).when(gate).setBlockData(air, false);
        when(saves.checkpointPair(eq(position), eq(placed.get(center)), nullable(FoliaBlockInstance.class),
                any(Material.class), any(), any(), any(), anyString())).thenAnswer(call -> {
            assertEquals(placed.get(gate), call.getArgument(2));
            assertEquals(gate.getType(), call.getArgument(3));
            FoliaBlockField<byte[]> state = call.getArgument(4);
            assertArrayEquals(state.read(region.chunk, position).orElseThrow(), call.getArgument(5, byte[].class));
            FoliaBlockField<String> marker = call.getArgument(6);
            String value = marker.read(region.chunk, position).orElseThrow();
            assertEquals(value, call.getArgument(7));
            markers.add(value);
            return proofs.isEmpty() ? CompletableFuture.completedFuture(true) : proofs.remove();
        });
        racks.initialize(mock(JavaPlugin.class));
    }

    /** 模拟平台已通过原生许可，完成上格载体和身份登记，把完整原槽交给真实预留入口。 */
    private FoliaBlockInstance reserveRack() {
        var gate = center.getRelative(BlockFace.UP);
        var original = mock(BlockState.class);
        var air = Bukkit.createBlockData("minecraft:air");
        when(original.getBlockData()).thenReturn(air);
        var event = new BlockPlaceEvent(gate, original, center, slots[0], player, true, EquipmentSlot.HAND);
        when(gate.getType()).thenReturn(Material.LIGHT);
        var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        assertNull(placed.put(gate, rack));
        support.reserve(event, rack, 0, slots[0]);
        return rack;
    }

    @Test
    void unopenedPlayerLedgerLeavesBothCellsAndInventoryUnchanged() throws Exception {
        prepareRackTransfers();
        when(exchange.ready()).thenReturn(false);
        assertEquals(CropTestData.LABELS.field("guide.unsafe"), support.paymentProblem());
        hatch(System.currentTimeMillis() - 175_000);
        var gate = center.getRelative(BlockFace.UP);
        var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        placed.put(gate, rack);
        when(gate.getType()).thenReturn(Material.LIGHT);
        interact(center, true);
        actions.click(buttons, 26, ClickType.LEFT);
        verify(player).sendMessage(CropTestData.LABELS.field("guide.invalidCrop"));
        assertSame(rack, placed.get(gate));
        assertTrue(state(center).supported());
        assertNull(slots[0]);
        assertTrue(markers.isEmpty());
    }

    /** 第三秒申请拆架，满包拒绝后再实际收走亲本。只有一直够两亲的窗口应沿用旧期限。 */
    @ParameterizedTest
    @ValueSource(ints = {2, 7, 10, 11})
    void pendingEmptyRackBlocksParentHarvestAndBreakingUntilFullInventoryReleasesIt(int matureSecond) throws Exception {
        prepareRackTransfers();
        long start = System.currentTimeMillis() - 3_000;
        var strain = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        long mature = start + matureSecond * 1_000L;
        sow(place(5, 7), strain, mature - strain.growthMillis());
        pollinate(start - 117_231);
        var gate = center.getRelative(BlockFace.UP);
        when(gate.getType()).thenReturn(Material.LIGHT);
        placed.put(gate, new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT));
        when(exchange.exchange(eq(player), eq(reference), any(), anyString(), eq(-1), isNull(), anyList(), any()))
                .thenReturn(CompletableFuture.completedFuture(Outcome.FULL));
        var proof = new CompletableFuture<Boolean>();
        var rejected = new CompletableFuture<Boolean>();
        proofs.add(proof);
        proofs.add(rejected);
        interact(center, true);
        actions.click(buttons, 26, ClickType.LEFT);
        assertTrue(CropRackTicket.pending(center));
        assertEquals(start + 10_000, state(center).pollenDue());

        var other = mock(Player.class);
        var basket = mock(PlayerInventory.class);
        when(other.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(other.getInventory()).thenReturn(basket);
        when(basket.getMaxStackSize()).thenReturn(64);
        when(basket.getStorageContents()).thenReturn(new ItemStack[36]);
        var parent = state(wheat).plant();
        bed.leftClick(other, wheat, placed.get(wheat));
        assertEquals(parent, state(wheat).plant());
        verify(basket, never()).setItem(anyInt(), nullable(ItemStack.class));
        var breaking = mock(BlockBreakEvent.class);
        when(breaking.getPlayer()).thenReturn(other);
        when(breaking.getBlock()).thenReturn(wheat);
        events.breakSoil(breaking);
        verify(breaking).setCancelled(true);

        proof.complete(true);
        assertTrue(CropRackTicket.pending(center));
        bed.leftClick(other, wheat, placed.get(wheat));
        assertEquals(parent, state(wheat).plant());
        rejected.complete(true);
        assertFalse(CropRackTicket.pending(center));
        assertTrue(state(center).supported());
        assertEquals(start + 10_000, state(center).pollenDue());
        bed.leftClick(other, wheat, placed.get(wheat));
        assertNull(state(wheat).plant());
        verify(basket, atLeastOnce()).setItem(anyInt(), any(ItemStack.class));
        if (matureSecond == 2) {
            assertEquals(start + 10_000, state(center).pollenDue());
        } else {
            assertEquals(-1, state(center).pollenSince());
            var resumed = field.settle(center, placed.get(center), state(center), start + 11_000, CropField.Update.WAKE);
            assertEquals(mature + 10_000, resumed.pollenDue());
        }
    }

    /** 模拟首证已存、玩家未付即中断。第十一秒恢复时应兑现留下的两亲在第十秒的检测。 */
    @Test
    void unpaidEmptyRackRestoresTheDueCheckWithBothParentsAfterInterruptedRemoval() throws Exception {
        prepareRackTransfers();
        pollinate(System.currentTimeMillis() - 117_231 - 11_000);
        long due = state(center).pollenDue();
        var gate = center.getRelative(BlockFace.UP);
        var soil = placed.get(center);
        var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        when(gate.getType()).thenReturn(Material.LIGHT);
        placed.put(gate, rack);
        var ticket = CropRackTicket.create(center, soil, rack, player.getUniqueId(), "minecraft:air",
                -1, items.create(NekoCrops.RACK, 1), -1, null, false, field.state.read(center, soil).orElseThrow());
        CropRackTicket.MARKER.write(region.chunk, ticket.position(), ticket.payload());
        var explosion = mock(EntityExplodeEvent.class);
        var unrelated = ordinary(12, 12);
        var affected = new ArrayList<>(List.of(wheat, flower, unrelated));
        when(explosion.blockList()).thenReturn(affected);
        events.explode(explosion);
        assertEquals(List.of(unrelated), affected);
        assertArrayEquals(ticket.before(), field.state.read(center, soil).orElseThrow());
        racks.close();
        field.close();

        try (var loaded = new CropField(blocks, breeding, visuals, logger, exchange, execution)) {
            var transfers = new CropRackTransfers(loaded, breeding, blocks, saves, execution, players,
                    storage, exchange, items, CropTestData.LABELS, logger);
            var recovered = new BreedingField(loaded, breeding, items, blocks, execution, menus, logger,
                    legacy, CropTestData.LABELS, samples, transfers, moves, elements, pollenProof, loans, sampleMenu,
                    generation, supply, practiceMenu, parents);
            try {
                transfers.initialize(mock(JavaPlugin.class));
                recovered.onLoaded(center, soil);
                assertFalse(CropRackTicket.pending(center));
                assertEquals(rack, placed.get(gate));
                var restored = loaded.read(center, soil);
                assertEquals(due, restored.plant() == null ? restored.pollenSince() : restored.plant().plantedAt());
                verify(exchange, never()).exchange(any(), any(), any(), any(), anyInt(), any(), anyList(), any());
            } finally {
                transfers.close();
            }
        }
    }

    @Test
    void dismountRequiresTheSameRackAndFreeSpaceAndKeepsItsChild() throws Exception {
        prepareRackTransfers();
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
        assertTrue(markers.isEmpty());
        when(exchange.exchange(eq(player), eq(reference), any(), anyString(), eq(-1), isNull(), anyList(), any()))
                .thenAnswer(call -> {
                    Predicate<Player> authorized = call.getArgument(7);
                    assertTrue(authorized.test(player));
                    assertTrue(CropRackTicket.pending(center));
                    if (slots[0] != null) {
                        return CompletableFuture.completedFuture(Outcome.FULL);
                    }
                    List<ItemStack> output = call.getArgument(6);
                    assertEquals(1, output.size());
                    assertNull(receipts.putIfAbsent(call.getArgument(2), call.getArgument(3)));
                    slots[0] = output.getFirst();
                    return CompletableFuture.completedFuture(Outcome.COMMITTED);
                });
        java.util.Arrays.fill(slots, stacks.stack(Material.PAPER, 64, new HashMap<>()));
        interact(center, true);
        actions.click(buttons, 26, ClickType.LEFT);
        assertTrue(state(center).supported());
        assertEquals(second, placed.get(gate));
        assertFalse(CropRackTicket.pending(center));
        assertTrue(receipts.isEmpty());
        slots[0] = null;
        var reserved = new CompletableFuture<Boolean>();
        proofs.add(reserved);
        interact(center, true);
        actions.click(buttons, 26, ClickType.LEFT);
        assertTrue(CropRackTicket.pending(center));
        assertNull(slots[0]);
        var original = markers.getLast();
        actions.click(buttons, 26, ClickType.LEFT);
        assertEquals(original, markers.getLast());
        reserved.complete(true);
        assertEquals(List.of(original), List.copyOf(receipts.values()));
        assertFalse(CropRackTicket.pending(center));
        assertEquals(Material.AIR, gate.getType());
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

    /** 固定八株起步亲本，实际候选仍由本次装配和本次生效的规则决定。 */
    private List<Block> openEightParents(long now) {
        var neighbors = List.of(wheat, place(6, 5), place(7, 5), place(5, 6), place(7, 6),
                place(5, 7), place(6, 7), flower);
        var starters = breeding.seedKeys().stream().filter(HybridBaseline.ids()::contains)
                .map(breeding::species).filter(type -> type.tier() == 0).toList();
        assertEquals(neighbors.size(), starters.size());
        for (int i = 0; i < neighbors.size(); i++) {
            sow(neighbors.get(i), starters.get(i).initial(), 0);
        }
        field.change(center, placed.get(center), state(center), CropFieldState.rack(now),
                new FoliaInventoryChanges(), now);
        interact(center, true);
        return neighbors;
    }

    @Test
    void eachAvailableBagFollowsTheCurrentForecastAcrossAllPages() throws Exception {
        var neighbors = openEightParents(System.currentTimeMillis());
        var parents = new ArrayList<CropParent>();
        for (int i = 0; i < neighbors.size(); i++) {
            var plant = state(neighbors.get(i)).plant();
            parents.add(new CropParent(i < 4 ? i : i + 1, plant.strain(), plant.matureAt()));
        }
        var forecast = breeding.forecast(parents);
        var keys = breeding.seedKeys().stream().filter(forecast::containsKey)
                .sorted(Comparator.comparingDouble((NamespacedKey key) -> forecast.get(key).perCheck()).reversed())
                .toList();
        assertEquals(forecast.size(), keys.size());
        var labels = CropTestData.LABELS;
        double total = keys.stream().mapToDouble(key -> forecast.get(key).perCheck()).sum();
        var summary = "出苗 " + labels.odds(total) + " · 共 " + keys.size() + " 种候选";
        assertEquals(summary, tooltip(10).get(2));
        int pages = Math.ceilDiv(keys.size(), 3);
        for (int page = 0; page < pages; page++) {
            if (page > 0) {
                choose(8, ClickType.LEFT);
            }
            assertEquals("候选种苗 · 第 " + (page + 1) + "/" + pages + " 页", tooltip(8).getFirst());
            var columns = switch (keys.size() - 3 * page) {
                case 1 -> List.of(14);
                case 2 -> List.of(13, 15);
                default -> List.of(13, 14, 15);
            };
            for (int slot : List.of(13, 14, 15)) {
                assertEquals(columns.contains(slot), buttons.containsKey(slot));
            }
            for (int i = 0; i < columns.size(); i++) {
                int slot = columns.get(i);
                if (i > 0) {
                    choose(slot, ClickType.LEFT);
                }
                var key = keys.get(3 * page + i);
                var name = breeding.species(key).name();
                var odds = forecast.get(key);
                var bag = tooltip(slot);
                assertEquals(name + " · 每次检测 " + labels.odds(odds.perCheck()), bag.getFirst());
                assertEquals("出苗后占 " + labels.odds(odds.chance()), bag.get(1));
                assertEquals("已选中 · 下方三项对应此种", bag.getLast());
                assertEquals(name + " · 封顶前", tooltip(24).get(1));
                assertEquals(summary, tooltip(10).get(2));
            }
        }
    }

    @Test
    void eightParentsKeepAllTwelveOddsAcrossPagesAndOnlyShowSelectedBaselines() throws Exception {
        HybridBaseline.restore(breeding);
        long now = System.currentTimeMillis();
        var neighbors = openEightParents(now);

        // 八种起始品系的 28 对等权。条件占比由未舍入的每检概率除以总出苗率 50%。
        var names = List.of("小麦", "双尾麦", "蒲公英", "甜菜", "南瓜", "西瓜", "胡萝卜", "马铃薯",
                "夜苔", "火绒麦", "骨绒菊", "凝胶花");
        var rates = List.of("5.76%", "0.95%", "5.49%", "5.81%", "5.84%", "6.1%", "5.93%", "5.85%",
                "6.05%", "0.83%", "0.7%", "0.7%");
        var shares = List.of("11.53%", "1.9%", "10.98%", "11.62%", "11.67%", "12.2%", "11.85%", "11.69%",
                "12.1%", "1.66%", "1.4%", "1.4%");
        var baselines = List.of("3", "3～4", "3～5", "3～4", "3～5", "3～4", "3～4", "3～5", "3～5", "3～4", "4", "4～5");
        var summary = tooltip(10);
        assertTrue(summary.get(1).startsWith("供粉 8 株"));
        assertEquals("出苗 50% · 共 12 种候选", summary.get(2));
        assertEquals("无苗 50%", summary.getLast());
        assertTrue(names.stream().noneMatch(name -> summary.stream().anyMatch(line -> line.contains(name))));
        for (int index = 0; index < names.size(); index++) {
            int column = index % 3;
            if (index > 0) {
                choose(column == 0 ? 8 : 13 + column, ClickType.LEFT);
            }
            String name = names.get(index);
            assertEquals("候选种苗 · 第 " + (index / 3 + 1) + "/4 页", tooltip(8).getFirst());
            var bag = tooltip(13 + column);
            assertEquals(name + " · 每次检测 " + rates.get(index), bag.getFirst());
            assertEquals("出苗后占 " + shares.get(index), bag.get(1));
            assertEquals("已选中 · 下方三项对应此种", bag.getLast());
            assertEquals(1, bag.stream().filter(line -> line.contains("每次检测")).count());
            assertEquals("抗性基准 " + baselines.get(index) + " 点", tooltip(24).getFirst());
            for (int slot : List.of(22, 23, 24)) {
                assertEquals(3, tooltip(slot).size());
                assertEquals(name + " · 封顶前", tooltip(slot).get(1));
            }
            assertEquals(summary.get(2), tooltip(10).get(2));
        }
        choose(8, ClickType.LEFT);
        assertEquals("小麦 · 封顶前", tooltip(24).get(1));
        choose(8, ClickType.RIGHT);
        assertTrue(tooltip(15).getFirst().startsWith("凝胶花"));
        choose(14, ClickType.LEFT);

        // 小麦退出后候选向前挪一格，选择仍跟着骨绒菊。已无该物种时才回到首项。
        field.change(wheat, placed.get(wheat), state(wheat), CropFieldState.empty(now), new FoliaInventoryChanges(), now);
        pending.run();
        assertEquals("骨绒菊 · 封顶前", tooltip(24).get(1));
        assertTrue(tooltip(13).getFirst().startsWith("骨绒菊"));
        assertTrue(tooltip(15).getFirst().startsWith("凝胶花"));
        assertFalse(buttons.containsKey(14));
        for (int i = 1; i < neighbors.size(); i++) {
            sow(neighbors.get(i), breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        }
        pending.run();
        assertFalse(buttons.containsKey(8));
        assertEquals("小麦 · 封顶前", tooltip(24).get(1));
        assertFalse(buttons.containsKey(13));
        assertFalse(buttons.containsKey(15));
        assertNull(slots[0]);
        assertNull(state(center).plant());
    }

    @Test
    void twoNewTargetsKeepTheFourthCandidateCenteredAndResetAfterPollinationStops() throws Exception {
        HybridBaseline.restore(breeding);
        var pumpkin = breeding.starter(Material.PUMPKIN_SEEDS).orElseThrow();
        var fire = breeding.species(new NamespacedKey("teaneko", "fire_wheat")).initial();
        sow(wheat, pumpkin, 0);
        sow(flower, fire, 0);
        long now = System.currentTimeMillis();
        field.change(center, placed.get(center), state(center), CropFieldState.rack(now),
                new FoliaInventoryChanges(), now);
        interact(center, true);
        assertEquals("双尾麦 · 每次检测 1.6%", tooltip(13).getFirst());
        assertEquals("出苗 50% · 共 4 种候选", tooltip(10).get(3));
        choose(8, ClickType.RIGHT);
        assertEquals("候选种苗 · 第 2/2 页", tooltip(8).getFirst());
        assertFalse(buttons.containsKey(13));
        assertFalse(buttons.containsKey(15));
        assertEquals("骨绒菊 · 每次检测 " + CropTestData.LABELS.odds(0.00675), tooltip(14).getFirst());
        assertEquals("出苗后占 1.35%", tooltip(14).get(1));
        assertEquals("骨绒菊 · 封顶前", tooltip(24).get(1));

        field.change(flower, placed.get(flower), state(flower), CropFieldState.empty(now),
                new FoliaInventoryChanges(), now);
        pending.run();
        assertFalse(buttons.containsKey(8));
        assertFalse(buttons.containsKey(24));
        assertTrue(tooltip(10).stream().noneMatch(line -> line.contains("南瓜") || line.contains("火绒麦")));
        assertTrue(tooltip(0).getFirst().contains("南瓜"));
        sow(flower, fire, 0);
        pending.run();
        assertEquals("双尾麦 · 封顶前", tooltip(24).get(1));
        assertEquals("候选种苗 · 第 1/2 页", tooltip(8).getFirst());
    }

    @Test
    void multiplePotentialLevelsAndAllThreeAxesStayWithTheSameBag() throws Exception {
        var base = breeding.starter(Material.DANDELION).orElseThrow();
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        sow(flower, new CropStrain(base.species(), 9, base.baseSeconds(), 80, 79, 77, Map.of()), 0);
        long now = System.currentTimeMillis();
        field.change(center, placed.get(center), state(center), CropFieldState.rack(now),
                new FoliaInventoryChanges(), now);
        interact(center, true);
        assertTrue(tooltip(4).getFirst().startsWith("小麦"));
        assertTrue(tooltip(5).getFirst().startsWith("蒲公英"));
        assertFalse(buttons.containsKey(6));
        for (int slot : List.of(22, 23, 24)) {
            assertTrue(tooltip(slot).getFirst().startsWith("小麦 · "));
            assertEquals(4, tooltip(slot).size());
        }
        choose(15, ClickType.LEFT);
        assertEquals("双尾麦 · 封顶前", tooltip(24).get(1));
        assertEquals(3, tooltip(24).size());
        choose(14, ClickType.LEFT);
        for (int slot : List.of(22, 23, 24)) {
            assertTrue(tooltip(slot).getFirst().startsWith("蒲公英 · "));
            assertTrue(tooltip(slot).get(1).startsWith("4级 → "));
            assertEquals(4, tooltip(slot).size());
        }
    }

    @Test
    void addingThirteenEligibleSpeciesOnlyAddsPagesAndNeverRecalculatesOnSelection() throws Exception {
        var sample = breeding.species(NekoCrops.CAT_TAIL);
        var extra = IntStream.rangeClosed(1, 13).mapToObj(i -> new CropSpecies(
                new CropStrain(new NamespacedKey("test", "new_" + i), 0, 120, 4, 4, 3, Map.of()),
                "试种" + i, "试种袋" + i, 1, 1, null, sample.product(), sample.form(), null,
                strain -> 0, strain -> 0, List.of())).toList();
        var left = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var right = breeding.starter(Material.DANDELION).orElseThrow();
        var extended = spy(new CropBreeding(List.of(crops, new ICropFamily() {
            @Override
            public List<CropSpecies> species() {
                return extra;
            }

            @Override
            public List<CropCross> crosses() {
                // 零吻合度仍有探索机会，按未舍入机会排序后最后一页只剩第十三种。
                return extra.stream().map(type -> new CropCross(left.species(), right.species(),
                        type.initial().species(), null, (a, b) -> 0)).toList();
            }
        })));
        var labels = CropTestData.LABELS;
        var original = new CropTutorial(breeding, labels).volumes();
        var updated = new CropTutorial(extended, labels).volumes();
        var chapters = updated.getFirst().chapters();
        assertEquals(original.getFirst().chapters().size(), chapters.size());
        var firstPair = extended.forecast(List.of(new CropParent(0, left, 0), new CropParent(1, right, 0)));
        var twin = firstPair.get(NekoCrops.CAT_TAIL);
        for (int i = 0; i < chapters.size(); i++) {
            var page = chapters.get(i);
            if (page.illustration().equals("timing")) {
                assertTrue(page.body().contains("双尾麦占 " + labels.odds(twin.chance())));
                assertTrue(page.body().contains("合计每次有 " + labels.odds(twin.perCheck()) + " 机会"));
                assertFalse(page.body().contains("试种"));
            } else {
                assertEquals(original.getFirst().chapters().get(i), page);
            }
        }
        assertEquals(original.get(1), updated.get(1));
        assertTrue(updated.get(2).chapters().containsAll(original.get(2).chapters()));
        assertEquals(original.get(2).chapters().size() + extra.size(), updated.get(2).chapters().size());
        clearInvocations(extended);

        sow(wheat, left, 0);
        sow(flower, right, 0);
        var changed = new AtomicBoolean();
        var panel = new CropInspection(extended, new CropJournal(true, labels, items),
                new CropFieldState(true, 0, 120_000, 130_000, null),
                Map.of(0, state(wheat).plant(), 8, state(flower).plant()), 120_000,
                extended.snapshot(), new CropPrediction.Selection(() -> changed.set(true)), null,
                (viewer, action) -> fail(), (click, action) -> fail());
        buttons = panel.layout().buttons();
        assertEquals("候选种苗 · 第 1/9 页", tooltip(8).getFirst());
        assertEquals("出苗 50% · 共 25 种候选", tooltip(10).get(3));
        assertEquals(6, tooltip(10).size());
        assertEquals(3, tooltip(24).size());
        assertTrue(tooltip(13).size() <= 6);
        actions.click(buttons, 8, ClickType.RIGHT);
        assertTrue(changed.get());
        buttons = panel.layout().buttons();
        assertEquals("候选种苗 · 第 9/9 页", tooltip(8).getFirst());
        assertTrue(tooltip(14).getFirst().startsWith("试种13 · "));
        assertEquals("试种13 · 封顶前", tooltip(24).get(1));
        assertEquals(3, tooltip(24).size());
        assertTrue(tooltip(14).size() <= 6);
        assertTrue(tooltip(10).stream().noneMatch(line -> line.contains("试种")));
        var current = extended.snapshot();
        verify(extended, times(1)).forecast(anyList(), same(current));
    }

    @Test
    void repeatedParentsContributeEachPhysicalPairToTheRankedForecast() {
        when(menus.hasMenuResources(player)).thenReturn(true);
        long time = System.currentTimeMillis() - 119_000;
        pollinate(time);
        sow(place(5, 7), breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), time);
        sow(place(7, 5), breeding.starter(Material.DANDELION).orElseThrow(), time);
        interact(center, false);
        // 四对异种和两对同种分别结算后等权合并。
        assertEquals("小麦 · 每次检测 20.89%", tooltip(13).getFirst());
        assertEquals("蒲公英 · 每次检测 20.88%", tooltip(14).getFirst());
        assertEquals("双尾麦 · 每次检测 6.71%", tooltip(15).getFirst());
        assertEquals("出苗后占 13.41%", tooltip(15).get(1));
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
    void shearsDistinguishRealBreakthroughFromInheritanceAndLegacyConversion() throws Exception {
        var old = CropData.legacyRack(Base64.getDecoder().decode(CropTestData.LEGACY_CHILD), breeding, 174_000);
        var baseline = old.plant().pedigree().baseline();
        var converted = old.plant().strain();
        assertEquals(0, baseline.potential());
        assertEquals(1, converted.potential());
        var labels = CropTestData.LABELS;
        buttons = new CropInspection(breeding, new CropJournal(false, labels, items), old, Map.of(),
                old.plant().plantedAt(), breeding.snapshot(), new CropPrediction.Selection(() -> fail()), null,
                (viewer, action) -> fail(), (click, action) -> fail()).layout().buttons();
        var ordinary = tooltip(17);
        assertEquals(List.of(labels.field("action.loss"), labels.field("action.keepField"), labels.field("action.ask")),
                ordinary.subList(1, ordinary.size()));

        // 两组旧品系各自授粉，第一株从上限突破，第二株直接继承，终值相同。
        long now = System.currentTimeMillis();
        var children = new ArrayList<CropPlant>();
        for (var parent : List.of(baseline, converted)) {
            var parents = List.of(new CropParent(0, parent, 0), new CropParent(8, parent, 0));
            var random = mock(RandomGenerator.class);
            double high = Math.nextDown(1.0);
            when(random.nextDouble()).thenReturn(0.0, 0.9, 0.0, high, high, high, 0.0, 0.0, 0.5);
            var child = PollenWindow.calculate(CropFieldState.rack(now - 10_000), parents, now,
                    breeding, breeding.snapshot(), random).state().plant();
            assertEquals(parent.potential(), child.pedigree().baseline().potential());
            assertEquals(1, child.strain().potential());
            children.add(child);
        }

        standNearCenter();
        var plot = CropFieldState.empty(now);
        field.change(center, placed.get(center), state(center), plot.planted(children.getFirst()),
                new FoliaInventoryChanges(), now);
        interact(center, true);
        var expected = new ArrayList<>(ordinary);
        expected.add(2, "本次突破 · 潜力 0 → 1");
        assertEquals(expected, tooltip(17));
        actions.click(buttons, 17, ClickType.LEFT);
        var confirmation = buttons;
        assertTrue(confirmation.containsKey(8));
        var inherited = children.getLast();
        field.change(center, placed.get(center), state(center), plot.planted(inherited),
                new FoliaInventoryChanges(), now);
        pending.run();
        assertEquals(ordinary, tooltip(17));
        assertFalse(buttons.containsKey(8));
        actions.click(confirmation, 8, ClickType.LEFT);
        assertEquals(inherited.id(), state(center).plant().id());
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
        var panel = new CropInspection(breeding, new CropJournal(false, CropTestData.LABELS, items), rack, ready,
                22_000, breeding.snapshot(), new CropPrediction.Selection(() -> fail()), null,
                (viewer, action) -> fail(), (click, action) -> fail());
        assertEquals(23_000L, panel.nextChangeAt());
        var due = new CropInspection(breeding, panel.journal(), rack, ready, 23_000, panel.rules(),
                panel.selection(), null, panel.modify(), panel.navigate());
        assertEquals(Long.MAX_VALUE, due.nextChangeAt());
    }

    @ParameterizedTest
    @CsvSource({
            "night_moss, MOSS_CARPET, GHAST_TEAR",
            "cat_tail, TORCHFLOWER_SEEDS, WHEAT",
            "fire_wheat, WHEAT_SEEDS, BLAZE_POWDER",
            "bone_daisy, OXEYE_DAISY, BONE_MEAL",
            "gel_flower, PINK_TULIP, SLIME_BALL"
    })
    void plainFieldUsesTheRegisteredFallbackWithoutCopyingStrainData(String id, Material plant, Material product) {
        var strain = breeding.species(new NamespacedKey("teaneko", id)).initial();
        sow(center, strain, System.currentTimeMillis());
        interact(center, false);
        for (int slot : List.of(6, 10)) {
            var icon = actions.icon(buttons, slot);
            assertEquals(plant.getKey(), icon.getItemMeta().getItemModel());
            assertFalse(items.hasIdentity(icon));
            assertFalse(icon.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        }
        assertEquals(product.getKey(), items.menuFallback(actions.icon(buttons, 5)).orElseThrow());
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
        actions.click(buttons, 17, ClickType.LEFT);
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

    /** 实际主手种入、修改吸收并暂停。满包保留原株，成立的取回票能续段，旧票不能重复种入。 */
    @Test
    void elementMenuKeepsTheSamePlantAcrossPauseTakeAndReplant() throws Exception {
        prepareRackTransfers();
        moves.initialize(mock(JavaPlugin.class));
        var seed = new CropStrain(NekoCrops.CAT_TAIL, 0, 180, 4, 4, 3, Map.of());
        var origin = new ElementOrigin(UUID.randomUUID(), UUID.randomUUID(), seed,
                Stream.of("9.6", "0", "0", "9.6", "2.4", "2.4").map(BigDecimal::new).toList(),
                BigDecimal.TWO, BigDecimal.TWO, BigDecimal.ZERO, BigDecimal.ZERO);
        var first = ElementPlant.initial(origin);
        var carry = ElementTicket.redemption(origin.sampleId());
        receipts.put(carry, ElementTicket.birth(first, 1, "a".repeat(64)));
        var original = ElementSeedItem.create(items, CropTestData.LABELS, breeding, carry, first);
        slots[0] = original;
        when(exchange.debit(eq(player), eq(reference), any(), anyString(), eq(0), any(), any())).thenAnswer(call -> {
            Predicate<Player> authorized = call.getArgument(6);
            assertTrue(authorized.test(player));
            assertTrue(slots[0].isSimilar(call.getArgument(5)));
            assertNull(receipts.putIfAbsent(call.getArgument(2), call.getArgument(3)));
            slots[0] = null;
            return CompletableFuture.completedFuture(Outcome.COMMITTED);
        });
        when(exchange.exchange(eq(player), eq(reference), any(), anyString(), eq(-1), isNull(), anyList(), any()))
                .thenReturn(CompletableFuture.completedFuture(Outcome.FULL)).thenAnswer(call -> {
                    Predicate<Player> authorized = call.getArgument(7);
                    assertTrue(authorized.test(player));
                    List<ItemStack> outputs = call.getArgument(6);
                    assertNull(receipts.putIfAbsent(call.getArgument(2), call.getArgument(3)));
                    slots[0] = outputs.getFirst();
                    return CompletableFuture.completedFuture(Outcome.COMMITTED);
                });
        var instance = placed.get(center);
        try (var environment = mockStatic(ElementEnvironment.class)) {
            var supply = new ElementEnvironment(FoliaBlockPosition.capture(center),
                    Stream.of("0", "0", "0", "2.4", "0", "0").map(BigDecimal::new).toList(),
                    Stream.of("0", "0", "0", "0", "1.8", "0").map(BigDecimal::new).toList(),
                    Stream.of("2.4", "2.4", "0", "0", "0", "0").map(BigDecimal::new).toList());
            environment.when(() -> ElementEnvironment.capture(center, origin)).thenReturn(supply);
            assertTrue(rightClick(center, player, reference, failure -> fail(failure),
                    () -> when(player.isValid()).thenReturn(false)));
            assertSame(original, slots[0]);
            assertNull(state(center).element());
            when(player.isValid()).thenReturn(true);
            assertTrue(rightClick(center, player, reference, failure -> fail(failure), () -> {}));
            assertNull(slots[0]);
            assertFalse(field.canCover(center, instance));
            assertTrue(bed.drops(center, instance, () -> fail("噬元种不产普通收获。")).isEmpty());
            assertEquals(reference.uuid(), state(center).owner());
            assertEquals(origin, state(center).element().origin());
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            interact(center, false);
            verify(player).sendMessage(CropTestData.LABELS.field("initial.owner"));
            assertNull(buttons);
            when(player.getUniqueId()).thenReturn(reference.uuid());
            assertTrue(rightClick(center, player, reference, failure -> fail(failure), () -> {}));
            choose(11, ClickType.LEFT);
            assertTrue(tooltip(11).contains(CropTestData.LABELS.field("initial.off")));
            choose(19, ClickType.LEFT);
            var root = state(center);
            var paused = field.settle(center, instance, root, root.element().running().endsAt(), CropField.Update.WAKE);
            assertNull(paused.element().running());
            assertEquals(new BigDecimal("2.4"), paused.element().stored().get(1));
            pending.run();
            choose(25, ClickType.LEFT);
            actions.click(buttons, 22, ClickType.LEFT);
            verify(player).sendMessage(CropTestData.LABELS.field("initial.bagFull"));
            assertEquals(paused, state(center));
            assertTrue(rightClick(center, player, reference, failure -> fail(failure), () -> {}));
            choose(25, ClickType.LEFT);
            actions.click(buttons, 22, ClickType.LEFT);
            var moved = slots[0];
            assertNotNull(ElementSeedItem.id(items, moved));
            assertNull(state(center).element());
            slots[0] = original;
            assertTrue(rightClick(center, player, reference, failure -> fail(failure), () -> {}));
            assertNull(state(center).element());
            slots[0] = moved;
            assertTrue(rightClick(center, player, reference, failure -> fail(failure), () -> {}));
            var resumed = state(center).element();
            assertEquals(origin, resumed.origin());
            assertEquals(1, resumed.completed());
            assertEquals(paused.element().stored(), resumed.stored());
            assertEquals(BigDecimal.ZERO, resumed.income().get(1));
            assertNull(slots[0]);
        }
    }

    /** 原生确认前有其他监听器改变现场时，铲子仍须按最终状态裁定。 */
    private boolean tryShovel(Block block, Runnable beforeDecision) {
        return rightClick(block, player, reference, failure -> fail(failure), beforeDecision);
    }

    /** 按真实主手事件先登记候选，等其余监听器返回后，才尝试提交。 */
    private boolean rightClick(Block block, Player actor, FoliaOnlinePlayerRef source,
                               Consumer<RuntimeException> report, Runnable beforeDecision) {
        var packet = new FoliaPlacementUse.Interaction();
        var event = new PlayerInteractEvent(actor, Action.RIGHT_CLICK_BLOCK, actor.getInventory().getItemInMainHand(),
                block, BlockFace.UP, EquipmentSlot.HAND);
        var input = new FoliaBlockInteraction(source, actor.isSneaking());
        return packet.scope().call(() -> {
            boolean immediate = FoliaPlacementUse.Interaction.dispatch(event, report,
                    () -> bed.onInteract(block, placed.get(block), input));
            if (!packet.requested(event)) {
                return false;
            }
            assertFalse(immediate);
            beforeDecision.run();
            return packet.commit(event);
        });
    }

    @ParameterizedTest
    @EnumSource(value = Material.class, names = ".*_SHOVEL", mode = EnumSource.Mode.MATCH_ALL)
    void shovelRestoresOnlyTheClickedFieldWithoutOpeningAMenuOrDamagingTheTool(Material material) {
        standNearCenter();
        var original = placed.get(center);
        var neighbor = placed.get(wheat);
        var above = center.getRelative(BlockFace.UP);
        var shovel = ItemStack.of(material);
        var meta = mock(Damageable.class);
        when(meta.displayName()).thenReturn(Component.text("锄禾"));
        when(meta.hasEnchants()).thenReturn(true);
        when(meta.getDamage()).thenReturn(7);
        when(shovel.getItemMeta()).thenReturn(meta);
        slots[0] = shovel;
        assertTrue(tryShovel(center, () -> {
            assertSame(original, placed.get(center));
            assertNull(buttons);
        }));
        assertFalse(placed.containsKey(center));
        assertSame(neighbor, placed.get(wheat));
        assertEquals(Material.FARMLAND, center.getType());
        assertSame(soil, center.getBlockData());
        assertTrue(above.isEmpty());
        assertNull(buttons);
        verify(player, never()).closeInventory();
        verify(visuals).remove(center, original);
        verify(center.getWorld()).playSound(center.getLocation().add(0.5, 15.0 / 16, 0.5),
                Sound.ITEM_HOE_TILL, SoundCategory.BLOCKS, 0.75f, 1.0f);
        verify(player).sendActionBar(Component.text(CropTestData.LABELS.field("guide.restored"), NamedTextColor.GREEN));
        assertSame(shovel, slots[0]);
        assertEquals(1, shovel.getAmount());
        assertEquals(7, meta.getDamage());
        verify(shovel, never()).damage(anyInt(), any());
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
        verify(center.getWorld(), never()).dropItemNaturally(any(), any());
    }

    @Test
    void shovelPreservesThePanelAndRequiresAnAuthorizedOrdinaryMainHand() throws Exception {
        standNearCenter();
        var original = placed.get(center);
        var shovel = ItemStack.of(Material.IRON_SHOVEL);
        slots[0] = shovel;
        interact(center, false);
        assertTrue(buttons.containsKey(26));
        assertFalse(buttons.containsKey(8));
        when(player.isSneaking()).thenReturn(true);
        assertFalse(tryShovel(center, () -> fail("潜行时应保留面板")));
        actions.click(buttons, 26, ClickType.LEFT);
        assertTrue(buttons.containsKey(8));
        when(player.isSneaking()).thenReturn(false);
        when(inventory.getItemInOffHand()).thenReturn(shovel);
        slots[0] = null;
        assertFalse(tryShovel(center, () -> fail("副手不能触发还田")));
        assertFalse(buttons.containsKey(8));
        slots[0] = items.create(NekoCrops.FERTILIZER, 1);
        when(slots[0].getType()).thenReturn(Material.IRON_SHOVEL);
        assertFalse(tryShovel(center, () -> fail("项目物品不能按载体还田")));
        slots[0] = shovel;
        assertTrue(bed.onInteract(center, original, new FoliaBlockInteraction(reference, false, false)));
        for (var mode : List.of(GameMode.ADVENTURE, GameMode.SPECTATOR)) {
            when(player.getGameMode()).thenReturn(mode);
            assertFalse(tryShovel(center, () -> fail("当前游戏模式不允许修改田块")));
        }
        assertSame(original, placed.get(center));
        verify(blocks, never()).detach(any(), any());
    }

    @Test
    void shovelCannotHarvestUprootDismantleOrRemoveCoveredFields() {
        long now = System.currentTimeMillis();
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), now);
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        weed(center, 2, now - 1_000);
        slots[0] = ItemStack.of(Material.DIAMOND_SHOVEL);
        for (var target : List.of(wheat, flower, center)) {
            var plant = state(target).plant();
            assertFalse(tryShovel(target, () -> fail("不能用铲移除植株或杂草")));
            assertEquals(plant.id(), state(target).plant().id());
            assertNotNull(buttons);
        }
        var waiting = place(9, 9);
        var rack = waiting.getRelative(BlockFace.UP);
        when(rack.getType()).thenReturn(Material.LIGHT);
        var supportId = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        placed.put(rack, supportId);
        support.onPlaced(rack, supportId, items.create(NekoCrops.RACK, 1));
        assertFalse(tryShovel(waiting, () -> fail("空架仍占用田块")));
        assertTrue(state(waiting).supported());
        assertSame(supportId, placed.get(rack));
        var covered = place(10, 10);
        var roof = covered.getRelative(BlockFace.UP);
        when(roof.getType()).thenReturn(Material.STONE);
        assertFalse(tryShovel(covered, () -> fail("田上有覆盖物")));
        assertEquals(Material.STONE, roof.getType());
        verify(blocks, never()).detach(any(), any());
        verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
    }

    @Test
    void shovelRechecksReachOwnershipAndChangesBeforeTheFinalDecision() {
        var eye = standNearCenter();
        var original = placed.get(center);
        slots[0] = ItemStack.of(Material.WOODEN_SHOVEL);
        assertFalse(tryShovel(center, () -> eye.add(9, 0, 0)));
        eye.subtract(9, 0, 0);
        assertFalse(tryShovel(center, () -> when(player.getGameMode()).thenReturn(GameMode.ADVENTURE)));
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var above = center.getRelative(BlockFace.UP);
        var air = above.getType();
        assertFalse(tryShovel(center, () -> when(above.getType()).thenReturn(Material.STONE)));
        when(above.getType()).thenReturn(air);
        assertFalse(tryShovel(center, () ->
                sow(center, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), System.currentTimeMillis())));
        assertNotNull(state(center).plant());
        assertSame(original, placed.get(center));
        verify(blocks, never()).detach(any(), any());
        verify(player, never()).sendActionBar(any(Component.class));
    }

    @Test
    void shovelAbandonsLostOwnershipUnloadedChunksAndChangedPlayers() {
        standNearCenter();
        var original = placed.get(center);
        var world = center.getWorld();
        var shovel = ItemStack.of(Material.IRON_SHOVEL);
        var hoe = ItemStack.of(Material.IRON_HOE);
        slots[0] = shovel;
        assertFalse(tryShovel(center, () -> when(player.isOnline()).thenReturn(false)));
        when(player.isOnline()).thenReturn(true);
        assertFalse(tryShovel(center, () -> when(player.isSneaking()).thenReturn(true)));
        when(player.isSneaking()).thenReturn(false);
        assertFalse(tryShovel(center, () -> slots[0] = hoe));
        slots[0] = shovel;
        assertFalse(tryShovel(center, () -> when(Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(false)));
        when(Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
        verify(execution, never()).visitLoadedBlock(any(), any(), any());
        assertFalse(tryShovel(center, () -> doReturn(false).when(execution).visitLoadedBlock(eq(world), any(), any())));
        verify(player).sendMessage(CropTestData.LABELS.field("guide.unloaded"));
        assertSame(original, placed.get(center));
        verify(blocks, never()).detach(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"读取现场", "解除身份", "成功提示"})
    void shovelFailureStopsThisClickWithoutRetryOrRollback(String stage) {
        standNearCenter();
        slots[0] = ItemStack.of(Material.COPPER_SHOVEL);
        var failure = new IllegalStateException(stage);
        var reported = new ArrayList<RuntimeException>();
        clearInvocations(blocks);
        assertTrue(rightClick(center, player, reference, reported::add, () -> {
            switch (stage) {
                case "读取现场" -> doThrow(failure).when(execution).visitLoadedBlock(any(), any(), any());
                case "解除身份" -> doThrow(failure).when(blocks).detach(center, FoliaBlockRemoval.PROGRAMMATIC);
                case "成功提示" -> doThrow(failure).when(player).sendActionBar(any(Component.class));
            }
        }));
        assertEquals(List.of(failure), reported);
        assertEquals(!stage.equals("成功提示"), placed.containsKey(center));
        verify(blocks, times(stage.equals("读取现场") ? 0 : 1)).detach(center, FoliaBlockRemoval.PROGRAMMATIC);
        verify(blocks, never()).attach(any(), any(), any());
    }

    @Test
    void aLateRackBlocksTheShovelAndTwoClicksCannotConsumeTheSameEmptyField() throws Exception {
        standNearCenter();
        slots[0] = ItemStack.of(Material.GOLDEN_SHOVEL);
        var above = center.getRelative(BlockFace.UP);
        var air = above.getType();
        var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        assertFalse(tryShovel(center, () -> {
            when(above.getType()).thenReturn(Material.LIGHT);
            placed.put(above, rack);
            support.onPlaced(above, rack, items.create(NekoCrops.RACK, 1));
        }));
        assertSame(rack, placed.get(above));
        assertTrue(state(center).supported());
        blocks.detach(above, FoliaBlockRemoval.PROGRAMMATIC);
        when(above.getType()).thenReturn(air);
        interact(center, true);
        actions.click(buttons, 26, ClickType.LEFT);
        var stale = buttons;
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        var other = mock(Player.class);
        var otherRef = new FoliaOnlinePlayerRef(UUID.randomUUID(), "另一位玩家");
        var tools = mock(PlayerInventory.class);
        doReturn(ItemStack.of(Material.STONE_SHOVEL)).when(tools).getItemInMainHand();
        when(other.getInventory()).thenReturn(tools);
        when(other.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(other.isOnline()).thenReturn(true);
        doReturn(player.getWorld()).when(other).getWorld();
        doReturn(player.getEyeLocation()).when(other).getEyeLocation();
        var reach = mock(AttributeInstance.class);
        when(reach.getValue()).thenReturn(4.5);
        when(other.getAttribute(any())).thenReturn(reach);
        doAnswer(call -> {
            BiConsumer<FoliaOnlinePlayerRef, Player> visit = call.getArgument(1);
            visit.accept(otherRef, other);
            return true;
        }).when(execution).visitOwnedPlayer(eq(otherRef), any());
        assertFalse(rightClick(center, other, otherRef, failure -> fail(failure), () -> {
            assertTrue(tryShovel(center, () -> assertTrue(placed.containsKey(center))));
        }));
        verify(other, never()).sendActionBar(any(Component.class));
        assertFalse(placed.containsKey(center));
        var replacement = blocks.attach(center, bed.key(), null);
        actions.click(stale, 8, ClickType.LEFT);
        assertSame(replacement, placed.get(center));
        verify(blocks).detach(center, FoliaBlockRemoval.PROGRAMMATIC);
        verify(player).sendActionBar(Component.text(CropTestData.LABELS.field("guide.restored"), NamedTextColor.GREEN));
        verify(center.getWorld()).playSound(any(Location.class), eq(Sound.ITEM_HOE_TILL),
                eq(SoundCategory.BLOCKS), anyFloat(), anyFloat());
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
        actions.click(buttons, 26, ClickType.LEFT);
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

    /** 原格回读期间改换手上整叠，即使仍是杂交架，也不得从新叠扣件或启用旧架。 */
    @Test
    void changedStackBeforeRackProofRestoresTheOriginalBlockWithoutDebit() {
        prepareRackTransfers();
        var gate = center.getRelative(BlockFace.UP);
        var before = state(center);
        var proof = new CompletableFuture<Boolean>();
        proofs.add(proof);
        slots[0] = items.create(NekoCrops.RACK, 2);
        reserveRack();
        assertTrue(CropRackTicket.pending(center));
        var replacement = items.create(NekoCrops.RACK, 1);
        slots[0] = replacement;
        proof.complete(true);
        verify(exchange, never()).debit(any(), any(), any(), any(), anyInt(), any(), any());
        assertFalse(CropRackTicket.pending(center));
        assertEquals(before, state(center));
        assertEquals(Material.AIR, gate.getType());
        assertNull(placed.get(gate));
        assertSame(replacement, slots[0]);
    }

    /** 从已接管、玩家结果未知的原票读回，在第一次恢复写出后像后再次卸载。重启只核实，不重扣或重发。 */
    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void coldRackRecoveryUsesTheOriginalReceiptAndRechecksTheSameAfterImage(boolean removing, boolean paid)
            throws Exception {
        prepareRackTransfers();
        var gate = center.getRelative(BlockFace.UP);
        var soil = placed.get(center);
        var pos = FoliaBlockPosition.capture(center);
        var unknown = CompletableFuture.completedFuture(Outcome.UNCERTAIN);
        FoliaBlockInstance rack;
        if (removing) {
            hatch(System.currentTimeMillis() - 175_000);
            when(gate.getType()).thenReturn(Material.LIGHT);
            rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
            placed.put(gate, rack);
            when(exchange.exchange(eq(player), eq(reference), any(), anyString(), eq(-1), isNull(), anyList(), any()))
                    .thenReturn(unknown);
            interact(center, true);
            actions.click(buttons, 26, ClickType.LEFT);
        } else {
            slots[0] = items.create(NekoCrops.RACK, 1);
            when(exchange.debit(eq(player), eq(reference), any(), anyString(), eq(0), any(), any())).thenReturn(unknown);
            rack = reserveRack();
        }
        assertTrue(CropRackTicket.pending(center));
        var before = state(center);
        var ticket = CropRackTicket.parse(pos, soil, markers.getFirst());
        assertEquals(removing, before.supported());
        assertEquals(rack, ticket.rack());
        racks.close();
        field.close();
        clearInvocations(exchange);

        // 玩家档与票据目录先恢复，区块只读同号原文。第二次回载必须沿用第一次已写入的结案时间。
        if (paid) {
            receipts.put(ticket.id(), ticket.payload());
            slots[0] = removing ? items.create(NekoCrops.RACK, 1) : null;
        }
        proofs.add(CompletableFuture.completedFuture(false));
        boolean keep = removing != paid;
        for (int load = 0; load < 2; load++) {
            var ready = new CompletableFuture<Void>();
            when(exchange.restored()).thenReturn(ready);
            when(exchange.ready()).thenReturn(false);
            try (var restored = new CropField(blocks, breeding, visuals, logger, exchange, execution)) {
                var transfers = new CropRackTransfers(restored, breeding, blocks, saves, execution, players,
                        storage, exchange, items, CropTestData.LABELS, logger);
                var recovered = new BreedingField(restored, breeding, items, blocks, execution, menus, logger,
                        legacy, CropTestData.LABELS, samples, transfers, moves, elements, pollenProof, loans, sampleMenu,
                        generation, supply, practiceMenu, parents);
                try {
                    recovered.onLoaded(center, soil);
                    transfers.initialize(mock(JavaPlugin.class));
                    assertTrue(CropRackTicket.pending(center));
                    assertEquals(load + 1, markers.size());
                    when(exchange.ready()).thenReturn(true);
                    ready.complete(null);
                    assertEquals(load == 0, CropRackTicket.pending(center));
                    assertEquals(keep, restored.read(center, soil).supported());
                    assertEquals(keep ? rack : null, placed.get(gate));
                    assertEquals(keep ? Material.LIGHT : Material.AIR, gate.getType());
                    if (removing) {
                        assertEquals(before.plant().id(), restored.read(center, soil).plant().id());
                    }
                } finally {
                    transfers.close();
                }
            }
        }
        assertEquals(3, markers.size());
        assertEquals(markers.get(1), markers.get(2));
        assertEquals(keep, slots[0] == null);
        verify(exchange, never()).debit(any(), any(), any(), any(), anyInt(), any(), any());
        verify(exchange, never()).exchange(any(), any(), any(), any(), anyInt(), any(), anyList(), any());
    }

    @Test
    void supportStartsPollinationOnlyAfterDebitAndAfterImageProof() throws Exception {
        prepareRackTransfers();
        sow(wheat, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        sow(flower, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        slots[0] = items.create(NekoCrops.RACK, 2);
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
        var original = new CompletableFuture<Boolean>();
        var after = new CompletableFuture<Boolean>();
        proofs.add(original);
        proofs.add(after);
        var result = new CompletableFuture<Outcome>();
        when(exchange.debit(eq(player), eq(reference), any(), anyString(), eq(0), any(), any())).thenReturn(result);
        var instance = reserveRack();
        assertTrue(CropRackTicket.pending(center));
        assertFalse(state(center).supported());
        assertNotNull(support.placementProblem(gate));
        support.onLoaded(gate, instance);
        verify(exchange, never()).debit(any(), any(), any(), any(), anyInt(), any(), any());
        original.complete(true);
        var ticket = CropRackTicket.parse(FoliaBlockPosition.capture(center), placed.get(center), markers.getFirst());
        ArgumentCaptor<Predicate<Player>> authorized = ArgumentCaptor.captor();
        verify(exchange).debit(eq(player), eq(reference), eq(ticket.id()), eq(ticket.payload()), eq(0), eq(slots[0]),
                authorized.capture());
        assertTrue(authorized.getValue().test(player));
        assertEquals(2, slots[0].getAmount());
        assertFalse(state(center).supported());
        slots[0] = items.create(NekoCrops.RACK, 1);
        receipts.put(ticket.id(), ticket.payload());
        result.complete(Outcome.COMMITTED);
        assertTrue(CropRackTicket.pending(center));
        bed.onWake(center, placed.get(center));
        interact(center, true);
        assertNull(buttons);
        assertEquals(-1, state(center).pollenSince());
        after.complete(true);
        assertFalse(CropRackTicket.pending(center));
        assertEquals(1, slots[0].getAmount());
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
        assertThrows(IllegalStateException.class, () -> support.drops(gate, instance, () -> slots[0]));
        assertEquals(instance, placed.get(gate));
        assertTrue(state(center).supported());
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
        if (weed > 0) {
            assertEquals(CropTestData.LABELS.field("sample.weed"), tooltip(10).getLast());
            assertFalse(buttons.containsKey(24));
        }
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
    void nightMossRollsOneIndependentTicketForEachValidKill() {
        var rolls = mock(RandomGenerator.class);
        for (int looting = 0; looting <= 3; looting++) {
            int tickets = 5 + looting * 2;
            when(rolls.nextInt(600)).thenReturn(tickets - 1, tickets);
            assertTrue(NekoCrops.dropsNightMoss(looting, rolls));
            assertFalse(NekoCrops.dropsNightMoss(looting, rolls));
        }
        verify(rolls, times(8)).nextInt(600);
    }

    @Test
    void ordinaryZombieRequiresPlayerCreditAndUsesTheActualLivingAttackerForLooting() {
        var death = mock(EntityDeathEvent.class);
        var zombie = mock(Zombie.class);
        var table = mock(LootTable.class);
        var source = mock(DamageSource.class);
        var actor = mock(LivingEntity.class);
        var equipment = mock(EntityEquipment.class);
        var sword = mock(ItemStack.class);
        var vanilla = ItemStack.of(Material.CARROT);
        var drops = new ArrayList<>(List.of(vanilla));
        when(death.getEntity()).thenReturn(zombie);
        when(death.getEntityType()).thenReturn(EntityType.ZOMBIE);
        when(death.getDrops()).thenReturn(drops);
        when(death.getDamageSource()).thenReturn(source);
        var world = region.chunk.getWorld();
        when(zombie.getWorld()).thenReturn(world);
        when(zombie.getLootTable()).thenReturn(table);
        when(table.getKey()).thenReturn(NamespacedKey.minecraft("entities/zombie"));
        try (var registry = mockStatic(RegistryAccess.class); var draws = mockStatic(NekoCrops.class)) {
            var access = mock(RegistryAccess.class);
            registry.when(RegistryAccess::registryAccess).thenReturn(access);
            Registry<Enchantment> enchantments = mock();
            when(access.getRegistry(RegistryKey.ENCHANTMENT)).thenReturn(enchantments);
            var enchantment = Enchantment.LOOTING;
            var mobDrops = GameRules.MOB_DROPS;
            when(world.getGameRuleValue(mobDrops)).thenReturn(true);
            when(source.getCausingEntity()).thenReturn(actor);
            when(Bukkit.isOwnedByCurrentRegion(actor)).thenReturn(true);
            when(actor.getEquipment()).thenReturn(equipment);
            when(equipment.getItemInMainHand()).thenReturn(sword);
            when(sword.getEnchantmentLevel(enchantment)).thenReturn(3);
            events.dropNightMoss(death);
            when(zombie.getKiller()).thenReturn(player);
            for (var type : List.of(EntityType.HUSK, EntityType.DROWNED, EntityType.ZOMBIE_VILLAGER)) {
                when(death.getEntityType()).thenReturn(type);
                events.dropNightMoss(death);
            }
            when(death.getEntityType()).thenReturn(EntityType.ZOMBIE);
            when(world.getGameRuleValue(mobDrops)).thenReturn(false);
            events.dropNightMoss(death);
            when(world.getGameRuleValue(mobDrops)).thenReturn(true);
            when(zombie.getLootTable()).thenReturn(null);
            events.dropNightMoss(death);
            when(zombie.getLootTable()).thenReturn(table);
            when(table.getKey()).thenReturn(NamespacedKey.minecraft("empty"));
            events.dropNightMoss(death);
            draws.verifyNoInteractions();
            when(table.getKey()).thenReturn(NamespacedKey.minecraft("entities/zombie"));
            draws.when(() -> NekoCrops.dropsNightMoss(eq(3), any())).thenReturn(true);
            events.dropNightMoss(death);
            draws.verify(() -> NekoCrops.dropsNightMoss(eq(3), any()));
            assertEquals(2, drops.size());
            assertSame(vanilla, drops.getFirst());
            assertEquals(1, drops.getLast().getAmount());
            assertEquals(breeding.species(NekoCrops.MOSS_SEED).initial(), decode(drops.getLast()));
            when(Bukkit.isOwnedByCurrentRegion(actor)).thenReturn(false);
            events.dropNightMoss(death);
            verify(actor).getEquipment();
            when(source.getCausingEntity()).thenReturn(null);
            events.dropNightMoss(death);
            draws.verify(() -> NekoCrops.dropsNightMoss(eq(0), any()), times(2));
            verify(player, never()).getEquipment();
            assertEquals(2, drops.size());
        }
    }

    @Test
    void firstMossHintChecksTheActualSlotAndKeepsTheOriginalSourceSeed() {
        var data = player.getPersistentDataContainer();
        var hint = new NamespacedKey("teaneko", "crop/first_night_moss");
        var change = mock(PlayerInventorySlotChangeEvent.class);
        var packet = items.create(NekoCrops.MOSS_SEED, 1);
        when(inventory.getSize()).thenReturn(slots.length);
        when(inventory.getItem(0)).thenAnswer(call -> slots[0]);
        when(change.getPlayer()).thenReturn(player);
        when(change.getSlot()).thenReturn(0);
        when(change.getNewItemStack()).thenReturn(packet);
        slots[0] = items.create(new NamespacedKey("teaneko", "night_dew"), 1);
        events.onSlotChange(change);
        verify(data, never()).set(eq(hint), any(), any());
        slots[0] = packet;
        events.onSlotChange(change);
        when(data.has(hint)).thenReturn(true);
        events.onSlotChange(change);
        verify(data).set(hint, PersistentDataType.BOOLEAN, true);
        verify(player).sendActionBar(argThat((Component message) -> message instanceof TextComponent text
                && text.content().contains("夜苔种子")));
        interact(center, false);
        assertNull(slots[0]);
        assertEquals(breeding.species(NekoCrops.MOSS_SEED).initial(), state(center).plant().strain());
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
