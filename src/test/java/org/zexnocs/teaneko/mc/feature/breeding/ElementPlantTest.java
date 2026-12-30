package org.zexnocs.teaneko.mc.feature.breeding;

import io.papermc.paper.InternalAPIBridge;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Leaves;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从双尾麦初代栽入到段末入账、移栽与续养，核对段首环境、暂停点和可用实存。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ElementPlantTest {
    private final UUID owner = UUID.randomUUID();
    private final FoliaBlockPosition first = new FoliaBlockPosition(UUID.randomUUID(), 1, 65, 2);
    private final FoliaBlockPosition second = new FoliaBlockPosition(first.worldId(), 2, 65, 2);
    private final CropStrain seed = new CropStrain(NekoCrops.CAT_TAIL, 0, 180, 4, 4, 3, Map.of());
    private final ElementOrigin origin = new ElementOrigin(UUID.randomUUID(), UUID.randomUUID(), seed,
            values("9.6 0 0 9.6 2.4 2.4"), BigDecimal.TWO, BigDecimal.TWO, BigDecimal.ZERO, BigDecimal.ZERO);

    private static List<BigDecimal> values(String vector) {
        return Arrays.stream(vector.split(" ")).map(BigDecimal::new).toList();
    }

    private static ElementEnvironment plains(FoliaBlockPosition soil, String neighbors) {
        return new ElementEnvironment(soil, values("0 0 0 2.4 0 0"), values("0 0 0 0 1.8 0"), values(neighbors));
    }

    private static void assertAmounts(String expected, List<BigDecimal> actual) {
        assertEquals(values(expected).stream().map(BigDecimal::stripTrailingZeros).toList(),
                actual.stream().map(BigDecimal::stripTrailingZeros).toList());
    }

    /** 从独立的一版首段原文恢复，不推断已冻结段的邻格。现场新采的第二段才归到本人。 */
    @Test
    void legacySegmentKeepsItsBytesAndOnlyNewSamplesGiveCredit() {
        var bytes = Base64.getDecoder().decode(
                "AQAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAACAwAQdGVhbmVrbzpjYXRfdGFpbAQEAwAAAAC0AAAAAAAAAzkuNgAB"
                        + "MAABMAADOS42AAMyLjQAAzIuNAABMgABMgABMAABMAAAAAAAAAABAAM5LjYAATAAATAAAzkuNgADMi40AAMyLjQAAAAA"
                        + "AAACruY/AgAAAAAAAAAKAAAAAAACrvAAAzIuNAADMi40AAEwAAMyLjQAAzEuOAABMD8=");
        try (var breeding = CropTestData.breeding()) {
            var legacy = CropData.element(bytes, breeding);
            assertArrayEquals(bytes, CropData.element(legacy));
            var next = legacy.settle(175_856, plains(first, "2.4 0 0 0 0 0"), false, owner);
            assertTrue(next.history().receipts().isEmpty());
            var saved = CropData.element(CropData.element(next), breeding);
            var paused = saved.withPauseAfter(true).settle(351_702, null, true, owner);
            assertEquals(List.of(first), paused.history().evidence().get(owner).fields());
            assertAmounts("14.4 2.4 0 14.4 6 2.4", paused.stored());
        }
    }

    /** 实传生命后移栽休养，子代试用只改落地一段。合后拆回的旧水不能抵第二处的本轮自产。 */
    @Test
    void teachAndPracticeUsePersonalReceiptsAcrossMoves() {
        try (var breeding = CropTestData.breeding()) {
            var mate = new ElementOrigin(UUID.randomUUID(), UUID.randomUUID(), seed, origin.innate(),
                    BigDecimal.TWO, BigDecimal.TWO, BigDecimal.ZERO, BigDecimal.ZERO);
            var teacher = ElementPlant.child(UUID.randomUUID(), origin, mate, 1, 60,
                    ElementStock.received(Map.of("life", 8)), null);
            long d = seed.growthMillis();
            var leaves = plains(first, "2.4 0 0 0 0 0");
            var water = plains(second, "0 2.4 0 0 0 0");
            var grown = teacher.start(0, leaves, breeding, owner, false, false, null)
                    .settle(4 * d, null, true, owner);
            var childId = UUID.randomUUID();
            var rest = grown.retire(owner, childId, Map.of("wind", 8, "life", 1), false)
                    .start(4 * d, leaves, breeding).withPauseAfter(true)
                    .settle(5 * d, null, true, owner);
            var moved = CropData.element(CropData.element(rest), breeding)
                    .start(0, water, breeding, owner, false, false, null).retime(6 * d);
            var third = moved.settle(8 * d, null, true, owner);
            assertTrue(third.history().resting());
            assertFalse(third.canTeach(owner));
            var ready = third.settle(9 * d, null, true, owner);
            assertTrue(ready.canTeach(owner));
            assertFalse(ready.canTeach(UUID.randomUUID()));
            assertEquals(childId, ready.history().evidence().get(owner).lifeChild());
            assertEquals(7, ready.stock().compounds().get("life"));

            var student = ElementPlant.child(childId, teacher.origin(), mate, 1, 60,
                    ElementStock.received(Map.of("tide", 8, "life", 1)), null);
            var amethyst = plains(first, "0 0 0 0 0 2.4");
            var paused = student.start(0, amethyst, breeding, owner, true, true, null)
                    .settle(d, amethyst, false, owner).withPauseAfter(true).settle(2 * d, null, true, owner);
            var shift = new ElementHistory.Shift("change", "water");
            assertFalse(paused.spentLife(owner));
            assertTrue(paused.history().shifts(owner, water, paused.absorbMask()).containsKey(shift));
            var resumed = paused.start(0, water, breeding, owner, false, false, shift);
            var mature = CropData.element(CropData.element(resumed), breeding).retime(3 * d)
                    .settle(5 * d, null, true, owner);
            assertAmounts("0 2.4 0 9.6 7.2 7.2", mature.stored());
            assertEquals(0, mature.history().receipts().get(2).local().get(5).signum());
            var payment = Map.of("water", 1, "change", 1);
            assertTrue(mature.learns(owner, payment));
            assertFalse(mature.learns(UUID.randomUUID(), payment));
            var fused = mature.withStock(requireNonNull(mature.stock().convert("life", 2, false, 1, 60)));
            var split = fused.withStock(requireNonNull(fused.stock().convert("life", 2, true, 1, 60)));
            assertEquals(mature.stock(), split.stock());
            assertFalse(split.learns(owner, payment));
            var trained = mature.retire(owner, UUID.randomUUID(), payment, true)
                    .start(5 * d, amethyst, breeding).withPauseAfter(true)
                    .settle(6 * d, null, true, owner);
            for (boolean use : List.of(true, false)) {
                var resumedRest = trained.start(6 * d, water, breeding, owner, false, false, use ? shift : null);
                assertTrue(resumedRest.history().resting());
                assertFalse(resumedRest.history().trial());
                assertFalse(resumedRest.history().practice());
                assertTrue(resumedRest.settle(9 * d, null, true, owner).mature());
            }
        }
    }

    /** 换水为岩浆、重载和随身等待均不能回改已冻结的段，成熟后不再补下一轮。 */
    @Test
    void moveAtScheduledPauseAndCatchUpOnlyThisRound() {
        try (var breeding = CropTestData.breeding()) {
            var water = plains(first, "2.4 2.4 0 0 0 0");
            var fire = plains(second, "2.4 0 2.4 0 0 0");
            var root = ElementPlant.initial(origin).start(0, water, breeding, owner, false, false, null);
            long duration = root.durationMillis();
            assertEquals(175_846, duration);
            assertEquals(1, root.stage(root.nextWake(0)));
            var leaf = root.settle(duration, water, false, owner).withPauseAfter(true);
            assertAmounts("12 2.4 0 12 4.2 2.4", leaf.stored());
            var loaded = CropData.element(CropData.element(leaf), breeding);
            var paused = loaded.settle(10 * duration, fire, true, owner);
            assertNull(paused.running());
            assertAmounts("14.4 4.8 0 14.4 6 2.4", paused.stored());
            assertSame(paused, paused.settle(11 * duration, fire, false, owner));
            var bud = paused.start(12 * duration, fire, breeding, owner, false, false, null);
            var bloom = bud.settle(13 * duration, fire, false, owner);
            assertEquals(6, bloom.stage(13 * duration));
            assertEquals(14 * duration, bloom.nextWake(13 * duration));
            var mature = bloom.settle(40 * duration, water, true, owner);
            assertEquals(7, mature.stage(40 * duration));
            assertAmounts("19.2 4.8 4.8 19.2 9.6 2.4", mature.stored());
            assertTrue(mature.full());
            assertSame(mature, mature.settle(50 * duration, water, true, owner));
        }
    }

    /** 改选从下一段起算，未知邻格不作零供给或离线时间。 */
    @Test
    void waitForNeighborsAndShareRemainingRoom() {
        try (var breeding = CropTestData.breeding()) {
            var water = plains(first, "2.4 2.4 0 0 0 0");
            var root = ElementPlant.initial(origin).start(0, water, breeding, owner, false, false, null).withAbsorbMask(1);
            long duration = root.durationMillis();
            var waiting = root.settle(duration, null, false, owner);
            var resumed = waiting.settle(8 * duration, water, false, owner);
            assertAmounts("12 2.4 0 12 4.2 2.4", resumed.stored());
            assertEquals(8 * duration, requireNonNull(resumed.running()).startedAt());
            var onlyWind = resumed.settle(20 * duration, null, true, owner);
            assertAmounts("19.2 2.4 0 12 4.2 2.4", onlyWind.stored());

            var full = ElementPlant.initial(origin).start(0, water, breeding, owner, false, false, null)
                    .settle(10 * duration, null, true, owner);
            assertAmounts("19.2 9.6 0 19.2 9.6 2.4", full.stored());
            var paid = full.spendWind(ElementPlant.WIND_COST);
            assertAmounts("16.8 9.6 0 19.2 9.6 2.4", paid.stored());
            var restored = paid.withAbsorbMask(1).start(11 * duration, water, breeding, owner, false, false, null)
                    .settle(15 * duration, null, true, owner);
            assertEquals(full.stored(), restored.stored());
        }
    }

    /** 空位三份时，序的余数最大，应收下最后的百万分之一，避免植株永远差一点才满储。 */
    @Test
    void lastMillionthFillsThePlant() {
        try (var breeding = CropTestData.breeding()) {
            var leaves = plains(first, "2.4 0 0 0 0 0");
            long duration = seed.growthMillis();
            var mature = ElementPlant.initial(origin).start(0, leaves, breeding, owner, false, false, null)
                    .settle(4 * duration, null, true, owner);
            var leaf = mature.start(4 * duration, leaves, breeding, owner, false, false, null)
                    .settle(5 * duration, leaves, false, owner);
            assertAmounts("1.090909 0 0 1.090909 0.818182 0", leaf.income());
            assertTrue(leaf.settle(6 * duration, leaves, false, owner).full());
        }
    }

    /** 互补度连续取均值后，群系供给可比邻格更细，不能留下永远分不出去的半个百万分之一。 */
    @Test
    void inheritedToleranceCanFillTheLastFractionOfRoom() {
        try (var breeding = CropTestData.breeding()) {
            var env = new ElementEnvironment(first, values("0 0 1.3390325 0 0 0"),
                    values("0 0 0 0 1.95 0"), values("2.6 0 0 0 0 0"));
            var child = new ElementOrigin(UUID.randomUUID(), null, seed,
                    ElementStock.received(Map.of("wind", 55, "water", 1)),
                    BigDecimal.TWO, BigDecimal.TWO, new BigDecimal("0.000025"), BigDecimal.ZERO,
                    origin.plantId(), UUID.randomUUID(), 2, 0, 65, null);
            var firstStage = ElementPlant.initial(child).start(0, env, breeding, owner, false, false, null)
                    .settle(seed.growthMillis(), env, false, owner);
            var saved = CropData.element(CropData.element(firstStage), breeding);
            assertEquals(firstStage, saved);
            var mature = saved.settle(4 * seed.growthMillis(), null, true, owner);
            assertTrue(mature.full());
        }
    }

    /** 先天无风且四段全收时只留缺额，续养仍要靠真正的风源补回。 */
    @Test
    void reserveOnlyWhatOneBorrowNeeds() {
        try (var breeding = CropTestData.breeding()) {
            var noWind = new ElementOrigin(UUID.randomUUID(), UUID.randomUUID(), seed,
                    values("0 9.6 0 9.6 2.4 2.4"), BigDecimal.ZERO, BigDecimal.valueOf(4),
                    BigDecimal.ZERO, BigDecimal.ZERO);
            var waterFire = plains(first, "0 2.4 2.4 0 0 0");
            long duration = seed.growthMillis();
            var root = ElementPlant.initial(noWind).start(0, waterFire, breeding, owner, false, false, null);
            assertFalse(root.reserved());
            var bloom = root.settle(3 * duration, null, true, owner);
            assertTrue(bloom.reserved());
            assertAmounts("0 1.76 1.76 1.76 1.32 0", bloom.income());
            var mature = bloom.settle(4 * duration, null, true, owner);
            assertFalse(mature.full());
            assertTrue(mature.reserved());
            assertFalse(root.withAbsorbMask(0).settle(4 * duration, null, true, owner).reserved());
            assertThrows(IllegalStateException.class, () -> mature.spendWind(ElementPlant.WIND_COST));
            var renewed = mature.withAbsorbMask(1).start(5 * duration,
                    plains(first, "2.4 2.4 0 0 0 0"), breeding, owner, false, false, null);
            assertAmounts("2.4 0 0 0 0 0", renewed.income());
            assertTrue(renewed.settle(9 * duration, null, true, owner).full());
        }
    }

    /** 实际走持区检查与方块读取。流水不计，重复叶子不增产，玄武岩压力只扣群系。 */
    @Test
    void sampleRealNeighborTypesAndBiomePressure() {
        FoliaMenuTypeFixture.initialize();
        try (var registries = mockStatic(RegistryAccess.class);
             var bridge = mockStatic(InternalAPIBridge.class);
             var region = new FoliaChunkDataFixture(0, 0);
             var breeding = CropTestData.breeding()) {
            var access = mock(RegistryAccess.class);
            registries.when(RegistryAccess::registryAccess).thenReturn(access);
            Registry<Biome> biomes = mock();
            when(access.getRegistry(RegistryKey.BIOME)).thenReturn(biomes);
            var internal = mock(InternalAPIBridge.class);
            bridge.when(InternalAPIBridge::get).thenReturn(internal);
            var biome = mock(Biome.class);
            when(biome.key()).thenReturn(Key.key("minecraft:plains"));
            var soil = region.block(2, 65, 2, Material.FARMLAND);
            when(soil.getBiome()).thenReturn(biome);
            var world = soil.getWorld();
            when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
            when(world.isChunkLoaded(0, 0)).thenReturn(true);
            when(world.getBlockAt(anyInt(), eq(65), anyInt())).thenAnswer(call ->
                    region.chunk.getBlock(call.getArgument(0), 65, call.getArgument(2)));
            for (int x = 1; x <= 3; x++) {
                region.block(x, 65, 1, Material.AIR);
                region.block(x, 65, 3, Material.AIR);
            }
            var leaves = mock(Leaves.class);
            when(region.block(1, 65, 2, Material.OAK_LEAVES).getBlockData()).thenReturn(leaves);
            when(region.block(1, 65, 1, Material.BIRCH_LEAVES).getBlockData()).thenReturn(leaves);
            var water = mock(Levelled.class);
            when(region.block(3, 65, 2, Material.WATER).getBlockData()).thenReturn(water);
            assertAmounts("2.4 2.4 0 2.4 1.8 0", ElementPlant.initial(origin).start(0,
                    requireNonNull(ElementEnvironment.capture(soil, origin)), breeding, owner, false, false, null).income());
            region.block(3, 65, 3, Material.AMETHYST_BLOCK);
            assertAmounts("1.6 1.6 0 2.4 1.8 1.6", ElementPlant.initial(origin).start(0,
                    requireNonNull(ElementEnvironment.capture(soil, origin)), breeding, owner, false, false, null).income());
            var mate = new ElementOrigin(UUID.randomUUID(), UUID.randomUUID(), seed, origin.innate(),
                    BigDecimal.TWO, BigDecimal.TWO, BigDecimal.ZERO, BigDecimal.ZERO);
            var child = ElementPlant.child(UUID.randomUUID(), origin, mate, 0, 95,
                    ElementStock.received(Map.of("wind", 1, "water", 1)), new ElementDirection("wind", "water", false));
            var env = requireNonNull(ElementEnvironment.capture(soil, child.origin()));
            var directed = child.start(0, env, breeding, owner, false, false, null);
            assertAmounts("1.688889 3.377777 0 3.8 2.85 2.533333", directed.income());
            var loaded = CropData.element(CropData.element(directed), breeding);
            var mature = loaded.settle(4 * seed.growthMillis(), null, true, owner);
            assertAmounts("10.288888 11.977776 0 15.2 11.4 10.133332", mature.stored());
            when(water.getLevel()).thenReturn(1);
            when(world.getEnvironment()).thenReturn(World.Environment.NETHER);
            when(biome.key()).thenReturn(Key.key("minecraft:basalt_deltas"));
            assertAmounts("2.4 0 1.836 0 0 2.4", ElementPlant.initial(origin).start(0,
                    requireNonNull(ElementEnvironment.capture(soil, origin)), breeding, owner, false, false, null).income());
            assertNull(ElementEnvironment.capture(region.block(0, 65, 0, Material.FARMLAND), origin));
        }
    }
}
