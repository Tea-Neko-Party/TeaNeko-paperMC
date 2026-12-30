package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static java.math.BigDecimal.ZERO;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.breeding.CropTestData.LABELS;

/**
 * 从实点空架、依次选亲到确认报价，检查成交入口收到的芽珀原槽及组件。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ElementParentsTest extends PollenFixture {
    private final IFoliaItemDefinition amber = mock(IFoliaItemDefinition.class);
    private final FoliaItemService items = new FoliaItemService(() -> List.of(amber));
    private Map<Integer, FoliaMenuButton> buttons = Map.of();
    private AutoCloseable watching;

    @AfterEach
    void closeMenu() throws Exception {
        if (watching != null) {
            watching.close();
        }
        items.close();
    }

    /** 前槽改名一粒不够付两粒。满包付一粒时，前槽整组无法腾位。两种情况都应只选后槽。 */
    @ParameterizedTest
    @CsvSource({"80,2,1,false", "60,1,64,true"})
    void confirmBindsOnlyTheOrdinaryPayableSlot(int capacity, int cost, int earlier, boolean full) throws Exception {
        var world = region.chunk.getWorld();
        var mate = region.block(7, 65, 5, Material.FARMLAND);
        var mateId = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND);
        var air = region.chunk.getBlock(5, 66, 5);
        when(mate.getRelative(BlockFace.UP)).thenReturn(air);
        when(blocks.find(mate)).thenReturn(Optional.of(mateId));
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            var block = region.chunk.getBlock(call.getArgument(0), call.getArgument(1), call.getArgument(2));
            return block == null ? air : block;
        });
        var owner = original.owner();
        var seed = original.element().origin().seed();
        for (var soil : List.of(source, mate)) {
            var stock = ElementStock.received(Map.of("wind", 8, "water", 8));
            var origin = new ElementOrigin(UUID.randomUUID(), null, seed, stock, BigDecimal.TWO, BigDecimal.TWO,
                    ZERO, ZERO, UUID.randomUUID(), UUID.randomUUID(), 4, 0, capacity, null);
            var q = BigDecimal.valueOf(capacity * 4L, 2);
            var env = new ElementEnvironment(FoliaBlockPosition.capture(soil), ElementEnvironment.NONE,
                    ElementEnvironment.NONE, List.of(q, q, ZERO, ZERO, ZERO, ZERO));
            var plant = ElementPlant.initial(origin).start(0, env, breeding, owner, false, false, null)
                    .settle(4 * seed.growthMillis(), null, true, owner);
            field.state.write(soil, soil == source ? sourceId : mateId,
                    CropData.field(CropFieldState.empty(0).planted(owner, plant)));
        }
        var player = mock(Player.class);
        var inventory = mock(PlayerInventory.class);
        var players = mock(FoliaPlayerDirectory.class);
        var actor = new FoliaOnlinePlayerRef(owner, "种植者", UUID.randomUUID());
        when(players.referenceOf(player)).thenReturn(actor);
        when(player.getUniqueId()).thenReturn(owner);
        when(player.getWorld()).thenReturn(world);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.isValid()).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(player.getEyeLocation()).thenReturn(new Location(world, 6.5, 67, 5.5));
        var range = mock(AttributeInstance.class);
        when(range.getValue()).thenReturn(4.5);
        when(player.getAttribute(any())).thenReturn(range);
        when(execution.runForPlayer(eq(actor), any())).thenReturn(completedFuture(null));
        var actions = new FoliaMenuActionFixture(player, actor, UUID.randomUUID());
        var menus = FoliaMenuActionFixture.menus();
        var session = mock(FoliaMenuSession.class);
        when(session.id()).thenReturn(actions.session());
        when(menus.openSession(eq(actor), eq(""), any())).thenReturn(completedFuture(session));
        when(menus.watchForViewer(eq(actor), eq(actions.session()), isNull(), any(), any())).thenAnswer(call -> {
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            Function<Player, Map<Integer, FoliaMenuButton>> draw = call.getArgument(4);
            watching = subscribe.apply(() -> buttons = draw.apply(player));
            buttons = draw.apply(player);
            return completedFuture(null);
        });
        var generation = mock(ElementGeneration.class);
        when(generation.confirm(eq(player), any(), anyMap())).thenReturn(completedFuture(Outcome.COMMITTED));
        var parents = new ElementParents(field, breeding, generation, mock(ElementSupply.class), mock(PollenLoans.class),
                blocks, players, menus, execution, items, LABELS, logger);
        var stacks = new FoliaItemStackFixture();
        doReturn(mock(ItemType.class)).when(Registry.ITEM).get(Material.PAPER.getKey());
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            var plugin = mock(JavaPlugin.class);
            when(plugin.namespace()).thenReturn("teanekomc");
            when(amber.key()).thenReturn(CropSamples.AMBER);
            when(amber.version()).thenReturn(1);
            when(amber.createStack()).thenAnswer(call -> ItemStack.of(Material.PAPER));
            items.initialize(plugin);
            var empty = stacks.stack(Material.AIR, 0, new HashMap<>());
            when(inventory.getItemInMainHand()).thenReturn(empty);
            var current = field.emptyRack(player, target, System.currentTimeMillis());
            assertNotNull(current);
            actions.click(Map.of(0, parents.entry(player, current)), 0, ClickType.LEFT);
            assertTrue(parents.choose(player, source, sourceId));
            assertTrue(parents.choose(player, mate, mateId));

            var first = items.create(CropSamples.AMBER, earlier);
            var later = items.create(CropSamples.AMBER, cost);
            if (full) {
                var filler = stacks.stack(Material.STONE, 64, new HashMap<>());
                when(inventory.getItem(anyInt())).thenReturn(filler);
            } else {
                first.editMeta(meta -> meta.displayName(Component.text("留作纪念")));
                assertFalse(first.isSimilar(later));
            }
            when(inventory.getItem(1)).thenReturn(first);
            when(inventory.getItem(8)).thenReturn(later);
            actions.click(buttons, 10, ClickType.LEFT);
            actions.click(buttons, 7, ClickType.LEFT);
            actions.click(buttons, 11, ClickType.LEFT);
            actions.click(buttons, 22, ClickType.LEFT);
            ArgumentCaptor<ElementPairing.Quote> offered = ArgumentCaptor.captor();
            ArgumentCaptor<Map<Integer, ItemStack>> paid = ArgumentCaptor.captor();
            verify(generation).confirm(eq(player), offered.capture(), paid.capture());
            assertEquals(cost, offered.getValue().cost());
            assertEquals(Set.of(8), paid.getValue().keySet());
            var submitted = paid.getValue().get(8);
            assertNotSame(later, submitted);
            assertTrue(later.isSimilar(submitted));
            assertEquals(cost, submitted.getAmount());
        } finally {
            parents.close();
        }
    }
}
