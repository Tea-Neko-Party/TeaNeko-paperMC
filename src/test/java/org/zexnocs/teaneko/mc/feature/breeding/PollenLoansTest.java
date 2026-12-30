package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence.Column;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.random.RandomGenerator;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从种植者选取两亲与目标架到实际点击确认，复核授粉截止时的真实子株、原株和同刻自然优先。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class PollenLoansTest extends PollenFixture {
    private final Player player = mock(Player.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final FoliaMenuSession session = mock(FoliaMenuSession.class);
    private final CompletableFuture<Void> closed = new CompletableFuture<>();
    private final CompletableFuture<Void> queued = new CompletableFuture<>();
    private final CompletableFuture<Consumer<Player>> visit = new CompletableFuture<>();
    private final FoliaBlockInstance localId = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    private final FoliaBlockInstance remoteId = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    private PollenLoans loans;
    private Block local;
    private Block remote;
    private Map<Integer, FoliaMenuButton> buttons;
    private long due;

    @BeforeEach
    void authorize() throws Exception {
        var world = region.chunk.getWorld();
        var air = region.chunk.getBlock(5, 66, 5);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            var cell = region.chunk.getBlock(call.getArgument(0), call.getArgument(1), call.getArgument(2));
            return cell == null ? air : cell;
        });
        when(blocks.wakeAfter(any(), any(), anyLong())).thenReturn(completedFuture(null));
        remote = parent(4, 5, remoteId, Material.DANDELION, 1);
        local = parent(7, 5, localId, Material.WHEAT_SEEDS, 1);
        when(target.getRelative(1, 0, 0)).thenReturn(local);

        var actor = new FoliaOnlinePlayerRef(original.owner(), "种植者", UUID.randomUUID());
        when(players.referenceOf(player)).thenReturn(actor);
        when(player.getUniqueId()).thenReturn(actor.uuid());
        when(player.getWorld()).thenReturn(world);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.isValid()).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(player.getEyeLocation()).thenReturn(new Location(world, 5.5, 67, 5.5));
        var range = mock(AttributeInstance.class);
        when(range.getValue()).thenReturn(4.5);
        when(player.getAttribute(any())).thenReturn(range);
        when(execution.runForPlayerLater(eq(actor), eq(1L), any())).thenAnswer(call -> {
            visit.complete(call.getArgument(2));
            return queued;
        });
        when(execution.runForPlayer(eq(actor), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            action.accept(player);
            return completedFuture(null);
        });
        var menus = FoliaMenuActionFixture.menus();
        when(session.closed()).thenReturn(closed);
        when(menus.openSession(eq(actor), eq(""), any())).thenAnswer(call -> {
            Function<Player, ?> render = call.getArgument(2);
            buttons = assertInstanceOf(FoliaMenu.class, render.apply(player)).buttons();
            return completedFuture(session);
        });
        loans = new PollenLoans(field, breeding, blocks, players, execution, menus, CropTestData.LABELS, proof, logger,
                mock(ElementSupply.class));
        loans.initialize(mock(JavaPlugin.class, RETURNS_DEEP_STUBS));
        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class);
             var clock = mockStatic(PollenWindow.class, CALLS_REAL_METHODS)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            // 只缩短本次借粉等待，普通双亲的计时和判断仍走生产逻辑。
            clock.when(() -> PollenWindow.interval(anyList(), anyLong(), same(breeding))).thenAnswer(call -> {
                due = call.getArgument(1, Long.class) + 1;
                return 1L;
            });
            loans.select(player, source, sourceId, original);
            assertTrue(loans.choose(player, remote, remote, remoteId));
            assertTrue(loans.choose(player, target, target, targetId));
            assertTrue(loans.choose(player, local, local, localId));
            assertFalse(loans.active(original.element().origin().plantId()));
            new FoliaMenuActionFixture(player, actor, UUID.randomUUID()).click(buttons, 6, ClickType.LEFT);
            closed.complete(null);
            assertTrue(loans.active(original.element().origin().plantId()));
        }
    }

    private Block parent(int x, int z, FoliaBlockInstance instance, Material starter, long plantedAt) {
        var block = region.block(x, 65, z, Material.FARMLAND);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        var seed = breeding.starter(starter).orElseThrow();
        var plant = CropPlant.start(breeding.species(seed.species()), seed, plantedAt, null);
        field.state.write(block, instance, CropData.field(CropFieldState.empty(0).planted(plant.stopped())));
        return block;
    }

    @AfterEach
    void stopLoans() {
        if (loans != null) {
            loans.close();
        }
        closed.complete(null);
        queued.complete(null);
    }

    @Test
    void oneDetectionPublishesOneSeedlingAndOneWindDebit() throws Exception {
        var random = mock(RandomGenerator.class);
        when(random.nextDouble()).thenReturn(0.0, 0.9, 0.5);
        doAnswer(call -> rules.detect(call.getArgument(0), 1, random, call.getArgument(3)))
                .when(breeding).detect(anyList(), eq(1L), any(), any());
        when(persistence.checkpointPair(any(Column.class), any(Column.class))).thenReturn(saved);
        var localPlant = field.read(local, localId).plant();
        var remotePlant = field.read(remote, remoteId).plant();
        field.current(target, targetId, due);
        // 玩家域延后一刻回调，仍由持有测试区块的线程执行现场核验。
        visit.thenApplyAsync(Function.identity(), CompletableFuture.delayedExecutor(50, TimeUnit.MILLISECONDS))
                .get(2, TimeUnit.SECONDS).accept(player);
        queued.complete(null);
        var snapshot = breeding.snapshot();
        verify(breeding).detect(anyList(), eq(1L), any(), same(snapshot));
        assertTrue(CropField.pollenPending(target));
        assertTrue(CropField.pollenPending(source));
        saved.complete(true);
        var birth = field.read(target, targetId).plant().pedigree();
        assertEquals(Set.of(localPlant.id(), remotePlant.id()), Set.of(birth.first().plantId(), birth.second().plantId()));
        assertEquals(spent, field.read(source, sourceId));
        assertEquals(localPlant, field.read(local, localId).plant());
        assertEquals(remotePlant, field.read(remote, remoteId).plant());
        assertFalse(loans.active(original.element().origin().plantId()));
    }

    @Test
    void identicalRemoteStrainWithAnotherPlantIdInvalidatesTheChoice() throws Exception {
        var previous = field.read(remote, remoteId).plant();
        var replacement = CropPlant.start(breeding.species(previous.strain().species()),
                previous.strain(), previous.plantedAt(), null).stopped();
        field.state.write(remote, remoteId, CropData.field(CropFieldState.empty(0).planted(replacement)));
        field.current(target, targetId, due);
        visit.get(1, TimeUnit.SECONDS).accept(player);
        assertFalse(loans.active(original.element().origin().plantId()));
        assertEquals(original, field.read(source, sourceId));
        assertNull(field.read(target, targetId).plant());
        verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
        verifyNoInteractions(persistence);
    }

    @Test
    void secondNaturalParentMaturingAtTheDeadlineWinsEvenBeforeTheQueuedCheck() throws Exception {
        var seed = breeding.starter(Material.DANDELION).orElseThrow();
        parent(6, 6, new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND),
                Material.DANDELION, due - seed.growthMillis());
        var waiting = field.current(target, targetId, due);
        assertEquals(due, waiting.pollenSince());
        assertFalse(loans.active(original.element().origin().plantId()));
        visit.get(1, TimeUnit.SECONDS).accept(player);
        assertEquals(original, field.read(source, sourceId));
        verify(breeding, never()).detect(anyList(), anyLong(), any(), any());
        verifyNoInteractions(persistence);
    }
}
