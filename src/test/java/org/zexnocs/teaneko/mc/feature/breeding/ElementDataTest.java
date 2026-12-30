package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static java.math.BigDecimal.ZERO;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 从真实段首快照和借粉抽签出发，验证田块、携带与定收保存的身份和数量。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ElementDataTest {
    /** 按旧定收六版格式独立构造的双尾麦，规则摘要特意与在用配置不同。 */
    private static final String HARVEST =
            "BgEAAAAAAAAAAP////////////////////8BAQAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAHgAAAAAAAq7mAAAAAAAA"
                    + "Aq8EAAAAAAA1qfgAAwAQdGVhbmVrbzpjYXRfdGFpbAQEAwAAAAC0AAAAAAAAAAAAAAAAAAoDABZ0ZWFuZWtvOndo"
                    + "ZWF0X3NlZWRsaW5nBAUCAAAAAHgAAAAAAAgAAAAAAAAAFAMAGnRlYW5la286ZGFuZGVsaW9uX3NlZWRsaW5nBQIE"
                    + "AAAAAGQAAAAAAEASAAAAAAAAQAwAAAAAAABACAAAAAAAAAMAEHRlYW5la286Y2F0X3RhaWwEBAMAAAAAtAAAAAAA"
                    + "AAAAAAAAAAAAAAAAAAAAAgAAAAAAAAAAAAAAAAAAAAMAAAAAAAKvBAAAAAAAAAAAAAECAAEDABB0ZWFuZWtvOmNh"
                    + "dF90YWlsBAQDAAAAALQAAAAAAAIAFk1DLTEuMTMuMC1leHRlbnNpb24tMzUACG9mZmljaWFsAEAwMDAwMDAwMDAw"
                    + "MDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwAAAAAQAHcGVyY2Vu"
                    + "dAEABUdSQUlOZAEABUZMVUZGZAIABUZMVUZGMgAFR1JBSU4y";

    @Test
    void inFieldAndCarriedSnapshotsRetainTheSamePlantAndFrozenSegment() {
        try (var breeding = CropTestData.breeding()) {
            var record = CropData.field(Base64.getDecoder().decode(HARVEST), breeding, 0);
            var lot = record.harvest();
            assertEquals(1, CropData.selection("crop-harvest/1|1|" + HARVEST,
                    Base64.getEncoder().encodeToString(CropData.field(record)), lot));
            var origin = ElementOrigin.derive(lot.id(), lot.groups().keySet().iterator().next(), lot.rules());
            assertNotNull(origin);
            var order = new BigDecimal("2.400000");
            var owner = UUID.randomUUID();
            var env = new ElementEnvironment(new FoliaBlockPosition(UUID.randomUUID(), 1, 65, 1),
                    List.of(ZERO, ZERO, ZERO, order, ZERO, ZERO),
                    List.of(ZERO, ZERO, ZERO, ZERO, BigDecimal.valueOf(1.8), ZERO),
                    List.of(order, order, ZERO, ZERO, ZERO, ZERO));
            var plant = ElementPlant.initial(origin).start(100, env, breeding, owner, false, false, null)
                    .withAbsorbMask(1).withPauseAfter(true);
            var field = CropFieldState.empty(0).planted(owner, plant);
            var restored = CropData.field(CropData.field(field), breeding, 200);
            assertEquals(field, restored);
            assertThrows(IllegalArgumentException.class, () -> CropFieldState.rack(0).planted(owner, plant));
            assertThrows(IllegalStateException.class, () -> restored.planted(UUID.randomUUID(), plant));

            var paused = restored.element().settle(plant.running().endsAt(), null, true, owner);
            assertEquals(0, order.compareTo(paused.stored().get(1)));
            var bytes = CropData.element(paused);
            assertEquals(paused, CropData.element(bytes, breeding));
            assertThrows(IllegalArgumentException.class,
                    () -> CropData.element(Arrays.copyOf(bytes, bytes.length - 1), breeding));
        }
    }

    @Test
    void backcrossRetainsBothActualParentsAfterReorderingAndHarvest() {
        try (var breeding = CropTestData.breeding()) {
            var wheat = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
            var twin = breeding.species(NekoCrops.CAT_TAIL).initial();
            var near = CropParent.borrow(1, 0, wheat, 10, UUID.randomUUID(), UUID.randomUUID());
            var far = CropParent.borrow(-2, -1, twin, 20, UUID.randomUUID(), UUID.randomUUID());
            var random = mock(RandomGenerator.class);
            // 近亲先传入，跨阶配对以高阶远亲为左亲，跳过新物种后返高亲。
            when(random.nextDouble()).thenReturn(0.0, 0.9, 0.0, 0.5);
            var child = breeding.detect(List.of(near, far), 1, random, breeding.snapshot());
            assertNotNull(child);
            assertEquals(twin.species(), child.strain().species());
            var plant = CropPlant.start(breeding.species(twin.species()), child.strain(), 30, child.pedigree());
            var field = CropFieldState.rack(0).planted(plant);
            var restored = CropData.field(CropData.field(field), breeding, 40).plant().stopped();
            assertTrue(CropSamples.eligible(restored, breeding.snapshot(), restored.matureAt()));
            assertEquals(far, restored.pedigree().first());
            assertEquals(near, restored.pedigree().second());
            assertEquals(-2, restored.pedigree().first().dx());
            assertEquals(-1, restored.pedigree().first().dz());
            assertThrows(IllegalArgumentException.class, () -> new CropParent(far.slot(), twin, 20));

            var rules = breeding.snapshot().config();
            var target = rules.species().get(twin.species());
            var basis = new CropLot.Basis(rules.release(), rules.channel(), rules.rulesSha256(), target.tier(),
                    target.pollen(), rules.species().get(wheat.species()).pollen(), target.target());
            var lot = new CropLot(UUID.randomUUID(), UUID.randomUUID(), restored.matureAt(), 0, false,
                    new CropHarvest(1, 1, List.of()), Map.of(restored.strain(), 1), basis, true);
            var fixed = new CropFieldState(true, 0, -1, -1, restored, lot);
            var original = CropData.field(fixed);
            var encoded = Base64.getEncoder().encodeToString(original);
            var receipt = CropData.receipt(encoded, 1);
            var loaded = CropData.field(original, breeding, 0);
            assertEquals(fixed, loaded);
            assertEquals(1, CropData.selection(receipt, Base64.getEncoder().encodeToString(CropData.field(loaded)),
                    loaded.harvest()));
        }
    }
}
