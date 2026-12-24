package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockType;
import org.bukkit.block.data.type.Gate;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockViews;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从改版前 MC-1.2.0 的 CropData.rack 直接导出的五份区块字段，独立于新版编码器。
 * 使用真实方块服务验证按区块恢复、放置实例切换、下一刻结算与再次启动。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.2.0
 * @version MC-1.5.0
 */
class LegacyCropRacksTest {
    private static final String EMPTY =
            "AQAAAAAAAAAAAP//////////AA==";
    private static final String POLLINATING =
            "AQEAAAAAAAAAAAAAAAAAAewwAA==";
    private static final String WHEAT =
            "AQAAAAAAAAAAAP//////////AQAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAWdGVhbmVrbzp3aGVhdF9zZWVkbGlu"
                    + "ZwQGBAALR0cgeXkgUlIgdHQAAAABAAd0aWxsZXJzBA==";
    private static final String FLOWER =
            "AQAAAAAAAAAAAP//////////AQAAAAAAAAAAAAAAAAAAAAIAAAAAAAAAAAAadGVhbmVrbzpkYW5kZWxpb25fc2Vl"
                    + "ZGxpbmcGBAYAC2dnIFlZIHJyIFRUAAAAAQAFZmx1ZmYG";
    private static final String CHILD =
            "AQEAAAAAAAAAAP//////////AQAAAAAAAAAAAAAAAAAAAAMAAAAAAAKnsAAQdGVhbmVrbzpjYXRfdGFpbAYEBQAL"
                    + "R2cgWXkgUnIgVHQAAAABAAZzcHJpbmcGAAAAAAAAAb1QABp0ZWFuZWtvOmRhbmRlbGlvbl9zZWVkbGluZwYEBgAL"
                    + "Z2cgWVkgcnIgVFQAAAABAAVmbHVmZgYBAAAAAAAB7DAAFnRlYW5la286d2hlYXRfc2VlZGxpbmcEBgQAC0dHIHl5"
                    + "IFJSIHR0AAAAAQAHdGlsbGVycwRAFAAAAAAAAEAUAAAAAAAAQBQAAAAAAAAAEHRlYW5la286Y2F0X3RhaWwFBQUA"
                    + "C0dnIFl5IFJyIFR0AAAAAQAGc3ByaW5nBQ==";
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final IFoliaBlockDeclarations definitions = mock(IFoliaBlockDeclarations.class);
    private final IFoliaItemRegistry items = mock(IFoliaItemRegistry.class);
    private final FoliaBlockService blocks = new FoliaBlockService(definitions, items, execution, mock(FoliaBlockViews.class));
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final ILogger logger = mock(ILogger.class);
    private final CropBreeding breeding = new CropBreeding(List.of(new NekoCrops()));
    private final CropVisuals visuals = mock(CropVisuals.class);
    private final CropField fields = new CropField(blocks, breeding, visuals, logger);
    private final LegacyCropRacks legacy = new LegacyCropRacks(blocks, breeding, fields, execution, logger);
    private final BreedingField bed = new BreedingField(fields, breeding, items,
            blocks, execution, mock(FoliaMenuService.class), logger, legacy);
    private final CropRack rack = new CropRack(blocks, fields, legacy, visuals, execution, bed);
    private final FoliaBlockField<String> identities = new FoliaBlockField<>(
            new NamespacedKey("teanekomc", "content/block"), PersistentDataType.STRING);
    private Consumer<Chunk> recover;
    private final List<Runnable> pending = new ArrayList<>();
    private final FoliaBlockState<byte[]> oldData = new FoliaBlockState<>(blocks,
            new NamespacedKey("teaneko", "crop/rack"), PersistentDataType.BYTE_ARRAY);
    private FoliaChunkDataFixture region;

    /** 为方块定义实际校验提供旧门和耕地的原生材质类型。 */
    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        var type = mock(BlockType.class);
        doReturn(type).when(Registry.BLOCK).get(NamespacedKey.minecraft("oak_fence_gate"));
        doReturn(type).when(Registry.BLOCK).get(NamespacedKey.minecraft("farmland"));
    }

    @BeforeEach
    void prepare() {
        region = new FoliaChunkDataFixture(0, 0);
        var world = region.chunk.getWorld();
        var air = mock(Block.class);
        when(air.getType()).thenReturn(Material.AIR);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            Block at = region.chunk.getBlock(call.getArgument(0), call.getArgument(1), call.getArgument(2));
            return at == null ? air : at;
        });
        var gate = mock(ItemStack.class);
        when(gate.getType()).thenReturn(Material.OAK_FENCE_GATE);
        when(items.create(NekoCrops.RACK, 1)).thenReturn(gate);
        when(definitions.blockDefinitions()).thenReturn(List.of(rack, bed));
        when(plugin.getName()).thenReturn("TeaNekoMC");
        when(plugin.namespace()).thenReturn("teanekomc");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        when(execution.forEachLoadedChunk(any())).thenAnswer(call -> {
            recover = call.getArgument(0);
            return CompletableFuture.completedFuture(null);
        });
        when(execution.runAtBlockLater(any(), eq(1L), any())).thenAnswer(call -> {
            Block soil = call.getArgument(0);
            Consumer<Block> action = call.getArgument(2);
            var done = new CompletableFuture<Void>();
            pending.add(() -> {
                action.accept(soil);
                done.complete(null);
            });
            return done;
        });
        blocks.initialize(plugin);
    }

    @AfterEach
    void release() {
        try {
            blocks.close();
        } finally {
            region.close();
        }
    }

    private Block old(int x, int z, String data) {
        var soil = region.block(x, 64, z, Material.FARMLAND);
        var gate = region.block(x, 65, z, Material.OAK_FENCE_GATE);
        when(gate.getRelative(BlockFace.DOWN)).thenReturn(soil);
        when(gate.isEmpty()).thenAnswer(call -> gate.getType() == Material.AIR);
        when(soil.getRelative(BlockFace.UP)).thenReturn(gate);
        for (var block : List.of(gate, soil)) {
            doAnswer(call -> {
                Material type = call.getArgument(0);
                when(block.getType()).thenReturn(type);
                return null;
            }).when(block).setType(any(), eq(false));
        }
        var old = new FoliaBlockInstance(rack.key(), UUID.randomUUID(), rack.carrier());
        installOldIdentity(gate, old);
        oldData.write(gate, old, Base64.getDecoder().decode(data));
        return gate;
    }

    /** 写入旧插件使用的原始身份，让恢复过程自行解析并分派对应定义。 */
    private void installOldIdentity(Block gate, FoliaBlockInstance instance) {
        identities.write(region.chunk, FoliaBlockPosition.capture(gate),
                "1|teaneko:crop_rack|" + instance.instanceId() + "|OAK_FENCE_GATE");
    }

    @Test
    void emptyDoubleRackRetainsItsArchiveAndParentsWithoutContinuingUnrackedPollination() {
        var center = old(6, 6, POLLINATING);
        var flower = old(5, 5, FLOWER);
        var wheat = old(6, 5, WHEAT);
        for (var gate : List.of(center, flower, wheat)) {
            var instance = blocks.find(gate).orElseThrow();
            byte[] original = oldData.read(gate, instance).orElseThrow();
            rack.onLoaded(gate, instance);
            assertEquals(Material.AIR, gate.getType());
            assertTrue(blocks.find(gate).isEmpty());
            assertArrayEquals(original, oldData.read(gate, instance).orElseThrow());
            var archive = new FoliaBlockField<>(new NamespacedKey("teaneko", "crop/archived_rack"),
                    PersistentDataType.STRING);
            assertEquals(instance.instanceId().toString(),
                    archive.read(region.chunk, FoliaBlockPosition.capture(gate)).orElseThrow());
        }
        var soil = center.getRelative(BlockFace.DOWN);
        var target = blocks.find(soil).orElseThrow();
        assertEquals(-1, fields.read(soil, target).pollenSince());
        pending.forEach(Runnable::run);
        assertNull(fields.read(soil, target).plant());
        assertEquals(2, fields.neighbors(soil, System.currentTimeMillis()).size());
        blocks.close();
        blocks.initialize(plugin);
        recover.accept(region.chunk);
        assertEquals(target, blocks.find(soil).orElseThrow());
        assertNull(fields.read(soil, target).plant());
        verifyNoInteractions(logger);
    }

    @Test
    void naturalChildRetainsIdentityGenesTimeAndBothParentsEvenAfterDrying() {
        var gate = old(5, 5, CHILD);
        var soil = gate.getRelative(BlockFace.DOWN);
        when(soil.getType()).thenReturn(Material.DIRT);
        recover.accept(region.chunk);
        pending.forEach(Runnable::run);
        assertEquals(Material.FARMLAND, soil.getType());
        var plant = fields.read(soil, blocks.find(soil).orElseThrow()).plant();
        assertNotNull(plant);
        assertEquals(new UUID(0, 3), plant.id());
        assertEquals(174_000, plant.plantedAt());
        assertEquals("Gg Yy Rr Tt", plant.strain().components().require(CropStrain.HISTORY).genes().notation());
        assertEquals(6, plant.strain().components().require(CropStrain.HISTORY).value());
        assertEquals(0, plant.strain().level("spring"));
        assertEquals(114_000, plant.pedigree().first().matureAt());
        assertEquals(126_000, plant.pedigree().second().matureAt());
        assertEquals(5, plant.pedigree().baseline().growth());
        verifyNoInteractions(logger);
    }

    @Test
    void emptySingleRackStartsFreshAndReplayingTheMigrationNeverOverwritesANewerField() {
        var gate = old(5, 5, EMPTY);
        var instance = blocks.find(gate).orElseThrow();
        var soil = gate.getRelative(BlockFace.DOWN);
        long start = System.currentTimeMillis();
        rack.onLoaded(gate, instance);
        var target = blocks.find(soil).orElseThrow();
        var plot = fields.read(soil, target);
        assertFalse(plot.supported());
        assertTrue(plot.emptySince() >= start);
        assertNull(plot.plant());
        // 后来放置的普通栅栏门即使材质相同，也不属于这个旧实例。
        when(gate.getType()).thenReturn(Material.OAK_FENCE_GATE);
        rack.onLoaded(gate, instance);
        assertEquals(Material.OAK_FENCE_GATE, gate.getType());
        assertTrue(blocks.find(gate).isEmpty());
        // 模拟地面已提交而上方旧身份尚未移除时重启。
        installOldIdentity(gate, instance);
        rack.onLoaded(gate, instance);
        pending.forEach(Runnable::run);
        assertEquals(target, blocks.find(soil).orElseThrow());
        assertEquals(plot, fields.read(soil, target));
        assertTrue(blocks.find(gate).isEmpty());
        verifyNoInteractions(logger);
    }

    @Test
    void placingANewSupportAtTheOldPositionKeepsTheArchiveAndDoesNotRestoreTheOldRack() {
        var gate = old(5, 5, EMPTY);
        var original = blocks.find(gate).orElseThrow();
        var soil = gate.getRelative(BlockFace.DOWN);
        byte[] bytes = oldData.read(gate, original).orElseThrow();
        assertThrows(IllegalStateException.class, () -> rack.drops(gate, original,
                () -> fail("待迁移的旧架不能生成返还物。")));
        recover.accept(region.chunk);
        pending.forEach(Runnable::run);
        var target = blocks.find(soil).orElseThrow();
        when(gate.getType()).thenReturn(Material.OAK_FENCE_GATE);
        var gateData = mock(Gate.class);
        when(gate.getBlockData()).thenReturn(gateData);
        when(gateData.getFacing()).thenReturn(BlockFace.SOUTH);
        var mounted = blocks.attach(gate, NekoCrops.RACK, null);
        assertNotEquals(original, mounted);
        assertTrue(fields.read(soil, target).supported());
        blocks.close();
        blocks.initialize(plugin);
        recover.accept(region.chunk);
        assertEquals(mounted, blocks.find(gate).orElseThrow());
        assertTrue(fields.read(soil, target).supported());
        assertTrue(oldData.read(gate, mounted).isEmpty());
        blocks.detach(gate, FoliaBlockRemoval.PLAYER_BREAK);
        assertFalse(fields.read(soil, target).supported());
        assertArrayEquals(bytes, oldData.read(gate, original).orElseThrow());
        var archive = new FoliaBlockField<>(new NamespacedKey("teaneko", "crop/archived_rack"),
                PersistentDataType.STRING);
        assertEquals(original.instanceId().toString(),
                archive.read(region.chunk, FoliaBlockPosition.capture(gate)).orElseThrow());
        verifyNoInteractions(logger);
    }

    @Test
    void corruptLegacyBytesAndReplacedGroundDoNotRemoveTheOriginalRack() {
        var gate = old(5, 5, CHILD);
        var soil = gate.getRelative(BlockFace.DOWN);
        var instance = blocks.find(gate).orElseThrow();
        when(soil.getType()).thenReturn(Material.STONE);
        assertThrows(IllegalStateException.class, () -> rack.onLoaded(gate, instance));
        when(soil.getType()).thenReturn(Material.DIRT);
        oldData.write(gate, instance, new byte[]{1, 0});
        assertThrows(IllegalArgumentException.class, () -> rack.onLoaded(gate, instance));
        assertEquals(Material.DIRT, soil.getType());
        assertEquals(Material.OAK_FENCE_GATE, gate.getType());
        assertEquals(instance, blocks.find(gate).orElseThrow());
        assertTrue(blocks.find(soil).isEmpty());
        assertArrayEquals(new byte[]{1, 0}, oldData.read(gate, instance).orElseThrow());
    }
}
