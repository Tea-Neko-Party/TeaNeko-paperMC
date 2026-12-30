package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.math.BigDecimal.ZERO;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.mockito.Mockito.*;

/**
 * 用同一真实区块字段装配并排的成熟供能株与空架，供授权和联合回读测试使用。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
abstract class PollenFixture {
    final CropBreeding rules = CropTestData.breeding();
    final CropBreeding breeding = spy(rules);
    final FoliaBlockService blocks = mock(FoliaBlockService.class);
    final FoliaBlockPersistence persistence = mock(FoliaBlockPersistence.class);
    final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    final FoliaStorageService storage = mock(FoliaStorageService.class);
    final ILogger logger = mock(ILogger.class);
    final CropField field = spy(new CropField(blocks, breeding, mock(CropVisuals.class), logger,
            mock(IFoliaPlayerExchange.class), execution));
    final PollenProof proof = new PollenProof(field, breeding, blocks, persistence, execution, storage, logger);
    final FoliaBlockInstance targetId = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    final FoliaBlockInstance sourceId = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(),
            Material.FARMLAND);
    final CropFieldState before = CropFieldState.rack(1);
    final CompletableFuture<Boolean> saved = new CompletableFuture<>();
    Supplier<? extends CompletionStage<Void>> drain;
    FoliaChunkDataFixture region;
    Block target;
    Block source;
    EmptyRack rack;
    CropFieldState original;
    CropFieldState spent;

    @BeforeAll
    static void registry() {
        FoliaMenuTypeFixture.initialize();
        var air = mock(BlockType.class);
        when(air.isAir()).thenReturn(true);
        doReturn(air).when(Registry.BLOCK).get(NamespacedKey.minecraft("air"));
    }

    @BeforeEach
    void prepare() {
        region = new FoliaChunkDataFixture(0, 0);
        target = region.block(6, 65, 5, Material.FARMLAND);
        source = region.block(5, 65, 5, Material.FARMLAND);
        var top = region.block(6, 66, 5, Material.LIGHT);
        var air = region.block(5, 66, 5, Material.AIR);
        var rackId = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT);
        rack = new EmptyRack(FoliaBlockPosition.capture(target), targetId, rackId, 1, 1);
        when(target.getRelative(BlockFace.UP)).thenReturn(top);
        when(source.getRelative(BlockFace.UP)).thenReturn(air);
        when(blocks.find(target)).thenReturn(Optional.of(targetId));
        when(blocks.find(top)).thenReturn(Optional.of(rackId));
        when(blocks.find(source)).thenReturn(Optional.of(sourceId));
        when(execution.runAtBlock(eq(rack.soil()), any())).thenAnswer(call -> {
            Consumer<Block> callback = call.getArgument(1);
            callback.accept(target);
            return completedFuture(null);
        });
        when(air.isEmpty()).thenReturn(true);
        when(storage.available()).thenReturn(true);
        doAnswer(call -> {
            drain = call.getArgument(1);
            return null;
        }).when(storage).registerDrain(eq(PollenProof.class), any(), any());
        proof.initialize(mock(JavaPlugin.class));

        var twin = breeding.species(NekoCrops.CAT_TAIL).initial();
        var wind = BigDecimal.valueOf(9.6);
        var order = BigDecimal.valueOf(2.4);
        var origin = new ElementOrigin(UUID.randomUUID(), UUID.randomUUID(), twin,
                List.of(wind, ZERO, ZERO, wind, order, order), BigDecimal.TWO, BigDecimal.TWO, ZERO, ZERO);
        var plant = new ElementPlant(origin, 5, origin.birth(), 4, twin.growthMillis(), ElementPlant.ALL, false,
                null, ElementHistory.EMPTY);
        var owner = UUID.randomUUID();
        original = CropFieldState.empty(0).planted(owner, plant);
        spent = original.planted(owner, plant.spendWind(ElementPlant.WIND_COST));
        field.state.write(target, targetId, CropData.field(before));
        field.state.write(source, sourceId, CropData.field(original));
    }

    @AfterEach
    void release() {
        proof.close();
        field.close();
        breeding.close();
        region.close();
    }
}
