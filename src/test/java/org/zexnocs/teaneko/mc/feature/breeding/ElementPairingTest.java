package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.ElementPairing.Choice;
import org.zexnocs.teaneko.mc.feature.breeding.ElementPairing.Parent;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static java.math.BigDecimal.ZERO;
import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 以同高相邻的两株四段实收校验按交前状态报价、定向替换抽签及带生命回交。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ElementPairingTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID world = UUID.randomUUID();
    private final CropStrain seed = new CropStrain(NekoCrops.CAT_TAIL, 0, 180, 4, 4, 3, Map.of());
    private final EmptyRack rack = new EmptyRack(new FoliaBlockPosition(world, 5, 65, 5),
            new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND),
            new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.LIGHT), 1, 1);
    private final FoliaBlockPosition west = new FoliaBlockPosition(world, 4, 65, 5);
    private final FoliaBlockPosition east = new FoliaBlockPosition(world, 6, 65, 5);

    private Parent parent(FoliaBlockPosition position, ElementPlant plant) {
        var field = new FoliaBlockInstance(NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND);
        return new Parent(position, field, owner, plant, 1);
    }

    /** 平原、主世界、叶和水源四段共收 60 倍倍率，按给定起存开段，报价不手填充盈比。 */
    private Parent grow(CropBreeding breeding, FoliaBlockPosition position, int capacity, int desired) {
        int initial = desired - Math.min(capacity, 100) * 60 / 100;
        var stock = ElementStock.received(Map.of("wind", initial / 2, "water", initial - initial / 2));
        var origin = new ElementOrigin(UUID.randomUUID(), null, seed, stock, BigDecimal.TWO, BigDecimal.TWO,
                ZERO, ZERO, UUID.randomUUID(), UUID.randomUUID(), (capacity - 60) / 5, 0, capacity, null);
        var rate = BigDecimal.valueOf(Math.min(capacity, 100), 2);
        var q = rate.multiply(BigDecimal.valueOf(4));
        var order = rate.multiply(BigDecimal.valueOf(3));
        var env = new ElementEnvironment(position, List.of(ZERO, ZERO, ZERO, q, ZERO, ZERO),
                List.of(ZERO, ZERO, ZERO, ZERO, order, ZERO), List.of(q, q, ZERO, ZERO, ZERO, ZERO));
        var plant = ElementPlant.initial(origin).start(0, env, breeding, owner, false, false, null)
                .settle(4 * seed.growthMillis(), null, true, owner);
        assertEquals(0, plant.stock().occupied().compareTo(BigDecimal.valueOf(desired)));
        return parent(position, plant);
    }

    /** 75 与 80、95 与 100 的跨档组合按低侧取整。80 档八成亲按实占折算。 */
    @ParameterizedTest
    @CsvSource({
            "75,80,75,75,1,0.65",
            "80,80,64,80,2,0.384",
            "85,85,85,85,2,0",
            "90,90,90,90,2,0",
            "95,100,95,95,2,0",
            "100,100,100,100,3,0.40",
            "200,200,200,200,3,0"
    })
    void previewPricesBeforeExpansionAndOnlyDirectsTheMiddleBand(int low, int high, int stored, int base,
                                                                 int price, double chance) {
        try (var breeding = CropTestData.breeding()) {
            var a = grow(breeding, west, low, stored);
            var b = grow(breeding, east, high, high);
            var wind = Map.of("wind", 1);
            var water = Map.of("water", 1);
            var plain = requireNonNull(ElementPairing.quote(new Choice(rack, a, b, wind, water, null, null)));
            assertEquals(base, plain.base());
            assertEquals(price, plain.cost());
            assertEquals(chance, plain.chance(), 1e-12);
            var dice = mock(RandomGenerator.class);
            when(dice.nextDouble()).thenReturn(0.99, 0.01);
            var same = ElementPairing.resolve(plain, UUID.randomUUID(), dice).child();
            assertEquals(base, same.origin().capacity());
            assertEquals(ElementStock.received(Map.of("wind", 1, "water", 1)), same.stock());
            var direction = new ElementDirection("wind", "water", false);
            var directed = ElementPairing.quote(new Choice(rack, a, b, wind, water, null, direction));
            if (base >= 85 && base <= 95) {
                assertNotNull(directed);
                var next = ElementPairing.resolve(directed, UUID.randomUUID(), dice).child();
                assertEquals(base + 5, next.origin().capacity());
                assertEquals(direction, next.origin().direction());
                assertEquals(price, directed.cost());
            } else {
                assertNull(directed);
                var next = ElementPairing.resolve(plain, UUID.randomUUID(), dice).child();
                assertEquals(Math.min(200, base + 5), next.origin().capacity());
            }
        }
    }

    /** 从封样初代起，先出生命 8，再以一代风 8、生命 1 回交，未升阶不能夹带生命。 */
    @Test
    void backcrossPaysBothParentsAndKeepsTheExtraLife() {
        try (var breeding = CropTestData.breeding()) {
            var basis = new CropLot.Basis("正式", "正式", "a".repeat(64), 1,
                    Map.of("GRAIN", 100), Map.of("FLUFF", 100), Map.of("GRAIN", 50, "FLUFF", 50));
            var q = BigDecimal.valueOf(24, 1);
            var earth = List.of(ZERO, ZERO, ZERO, q, ZERO, ZERO);
            var order = List.of(ZERO, ZERO, ZERO, ZERO, BigDecimal.valueOf(18, 1), ZERO);
            var sources = List.of(q, q, ZERO, ZERO, ZERO, ZERO);
            var left = new ElementEnvironment(west, earth, order, sources);
            var right = new ElementEnvironment(east, earth, order, sources);
            long end = 4 * seed.growthMillis();
            var a = parent(west, ElementPlant.initial(requireNonNull(ElementOrigin.derive(UUID.randomUUID(), seed, basis)))
                    .start(0, left, breeding, owner, false, false, null).settle(end, null, true, owner));
            var b = parent(east, ElementPlant.initial(requireNonNull(ElementOrigin.derive(UUID.randomUUID(), seed, basis)))
                    .start(0, right, breeding, owner, false, false, null).settle(end, null, true, owner));
            var water = Map.of("water", 8);
            var soil = Map.of("earth", 8);
            assertNull(ElementPairing.quote(new Choice(rack, a, a, water, soil, "life", null)));
            var first = requireNonNull(ElementPairing.quote(new Choice(rack, a, b, water, soil, "life", null)));
            var random = mock(RandomGenerator.class);
            when(random.nextDouble()).thenReturn(0.99);
            var life = ElementPairing.resolve(first, UUID.randomUUID(), random).child();
            assertEquals(ElementStock.received(Map.of("life", 8)), life.stock());
            var one = a.plant().retire(owner, life.origin().plantId(), water, false);
            var two = b.plant().retire(owner, life.origin().plantId(), soil, false);
            assertConserved(a, b, one, two, life);
            var source = new ElementEnvironment(west, earth, order, List.of(q, ZERO, ZERO, ZERO, ZERO, ZERO));
            var teacher = parent(west, life.start(end, source, breeding, owner, false, false, null)
                    .settle(2 * end, null, true, owner));
            var rested = new Parent(east, b.field(), owner,
                    two.start(end, right, breeding).settle(2 * end, null, true, owner), b.epoch());
            var paid = Map.of("wind", 8, "life", 1);
            assertNull(ElementPairing.quote(new Choice(rack, teacher, rested, paid, water, null, null)));
            var offer = requireNonNull(ElementPairing.quote(new Choice(rack, teacher, rested, paid, water, "tide", null)));
            var child = ElementPairing.resolve(offer, UUID.randomUUID(), random).child();
            assertEquals(2, child.origin().generation());
            assertEquals(1, child.origin().tier());
            assertEquals(ElementStock.received(Map.of("tide", 8, "life", 1)), child.stock());
            var main = teacher.plant().retire(owner, child.origin().plantId(), paid, false);
            var mate = rested.plant().retire(owner, child.origin().plantId(), water, false);
            assertTrue(main.spentLife(owner));
            assertFalse(mate.spentLife(owner));
            assertConserved(teacher, rested, main, mate, child);
        }
    }

    /** 核实际扣后两株及孩子的六项展开，不能拿报价中的结余替代真正的后像。 */
    private static void assertConserved(Parent first, Parent second, ElementPlant main, ElementPlant mate,
                                        ElementPlant child) {
        var a = first.plant().stock().expanded();
        var b = second.plant().stock().expanded();
        var left = main.stock().expanded();
        var right = mate.stock().expanded();
        var born = child.stock().expanded();
        for (int i = 0; i < 6; i++) {
            assertEquals(0, a.get(i).add(b.get(i)).compareTo(left.get(i).add(right.get(i)).add(born.get(i))),
                    ElementStock.BASE.get(i));
        }
    }
}
