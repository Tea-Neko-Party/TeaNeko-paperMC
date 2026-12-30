package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从真实田档冻结一份。已知终态不能再次申请工坊写票，未知只能等原号核定。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ElementSupplyTest extends PollenFixture {
    private final ElementSupply.IReceipts receipts = mock(ElementSupply.IReceipts.class);
    private final FoliaBlockInstance furnace = new FoliaBlockInstance(new NamespacedKey("teaneko", "smelter"),
            UUID.randomUUID(), Material.GLASS);
    private final UUID id = UUID.randomUUID();
    private ElementSupply supply;
    private Block machine;
    private ElementSupply.Source chosen;
    private List<String> arguments;

    @BeforeEach
    void prepareSupply() {
        var seed = original.element().origin();
        var born = ElementStock.received(Map.of("furnace", 8));
        var plant = new ElementOrigin(UUID.randomUUID(), null, seed.seed(), born, seed.heat(), seed.wet(),
                seed.heatPair(), seed.wetPair(), UUID.randomUUID(), UUID.randomUUID(), 9, 3, 100, null);
        var reserved = new ElementStock(born.loose(), born.compounds(), Map.of("furnace", 7));
        var grown = new ElementPlant(plant, 7, reserved, 4, seed.seed().growthMillis(), ElementPlant.ALL, false,
                null, ElementHistory.EMPTY);
        field.state.write(source, sourceId, CropData.field(CropFieldState.empty(0).planted(original.owner(), grown)));
        machine = region.block(4, 65, 4, Material.GLASS);
        when(blocks.find(machine)).thenReturn(Optional.of(furnace));
        var world = machine.getWorld();
        var air = region.block(3, 65, 3, Material.AIR);
        when(world.getBlockAt(anyInt(), eq(65), anyInt())).thenAnswer(call ->
                call.getArgument(0, Integer.class) == 5 && call.getArgument(2, Integer.class) == 5 ? source : air);
        when(execution.runAtBlock(eq(FoliaBlockPosition.capture(source)), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            try {
                action.accept(source);
                return completedFuture(null);
            } catch (RuntimeException failure) {
                return failedFuture(failure);
            }
        });
        when(persistence.checkpointPair(any(), eq(sourceId), isNull(), eq(Material.AIR), any(), any(),
                eq(ElementDebit.MARKER), anyString())).thenAnswer(call -> {
            assertArrayEquals(field.state.read(source, sourceId).orElseThrow(), call.getArgument(5, byte[].class));
            assertEquals(ElementDebit.MARKER.read(region.chunk, call.getArgument(0)).orElseThrow(), call.getArgument(7));
            return completedFuture(true);
        });
        supply = new ElementSupply(field, breeding, blocks, persistence, execution, storage,
                new ObjectProvider<>() {
                    @Override
                    public ElementSupply.IReceipts getObject() {
                        return receipts;
                    }
                }, logger);
        doAnswer(call -> {
            drain = call.getArgument(1);
            return null;
        }).when(storage).registerDrain(eq(ElementSupply.class), any(), any());
        supply.initialize(mock(JavaPlugin.class));
        chosen = supply.candidates(machine, original.owner(), "furnace").getFirst();
        assertEquals(1, chosen.available());
        arguments = List.of("3", "furnace", sourceId.instanceId().toString(), plant.plantId().toString(), "1");
        assertTrue(supply.freeze(machine, furnace.instanceId(), original.owner(), "furnace", chosen, id, arguments)
                .toCompletableFuture().join());
        assertTrue(supply.valid(machine, furnace.instanceId(), id, chosen));
        assertTrue(field.busy(source, sourceId));
        assertTrue(supply.candidates(machine, original.owner(), "furnace").isEmpty());
    }

    @AfterEach
    void closeSupply() {
        if (supply != null) {
            supply.close();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void knownOutcomeSettlesWithoutRequestingAnotherWorkshopTicket(boolean paid) {
        supply.settle(chosen, id, paid).toCompletableFuture().join();
        assertFalse(field.busy(source, sourceId));
        var stock = field.read(source, sourceId).element().stock();
        assertEquals(paid ? 7 : 8, stock.compounds().get("furnace"));
        assertEquals(7, stock.reserves().get("furnace"));
        verify(receipts, never()).committed(any(), any(), any(), any());
    }

    @Test
    void synchronousRegionRejectionClosesTheDrainTicketAndKeepsTheMarker() {
        var closing = new IllegalStateException("持区执行已关闭。");
        doThrow(closing).when(execution).runAtBlock(eq(chosen.soil()), any());
        var complete = drain.get().toCompletableFuture();
        assertFalse(complete.isDone());
        var failure = assertThrows(CompletionException.class,
                () -> supply.settle(chosen, id, true).toCompletableFuture().join());
        assertSame(closing, failure.getCause());
        assertTrue(complete.isCompletedExceptionally());
        assertTrue(ElementDebit.pending(source));
    }

    @Test
    void uncertainOutcomeKeepsOriginalUntilRecoveredByExactReceipt() {
        assertThrows(CompletionException.class, () -> supply.settle(chosen, id, null).toCompletableFuture().join());
        assertTrue(ElementDebit.pending(source));
        assertEquals(8, field.read(source, sourceId).element().stock().compounds().get("furnace"));
        when(receipts.committed(original.owner(), furnace.instanceId(), id, arguments)).thenReturn(completedFuture(true));
        supply.recover(source, sourceId);
        assertFalse(ElementDebit.pending(source));
        assertEquals(7, field.read(source, sourceId).element().stock().compounds().get("furnace"));
        verify(receipts).changed(furnace.instanceId());
    }
}
