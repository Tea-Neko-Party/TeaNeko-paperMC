package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopPlots.Admission.ACCEPTED;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopPlots.Admission.LIMIT;

/**
 * 从停服核对实际能扫描到的记录入口回读空机，验证无库存机器仍保留占位与归属。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
final class MachineShellRecoveryTest {
    /** 旧机壳的空记录须在新目录中唯一登记，恢复时不能凭空生成方向或许可。 */
    @Test
    void legacyTransporterKeepsItsClaimWithoutGainingASupplyPermit() {
        var type = new NamespacedKey("teaneko", "transporter");
        var pos = new FoliaBlockPosition(UUID.randomUUID(), 3, 64, 4);
        var ref = new MachineRef(pos, type, UUID.randomUUID(), UUID.randomUUID());
        IWorkshopRecords legacyShell = () -> Set.of(type);
        var old = new WorkshopCodec(List.of(legacyShell)).initial(ref);
        try (var context = new GenericApplicationContext()) {
            var scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AssignableTypeFilter(IWorkshopRecords.class));
            var workshop = WorkshopCodec.class.getPackageName();
            scanner.scan(workshop + ".machine", workshop + ".logistics");
            context.refresh();
            var codec = new WorkshopCodec(List.copyOf(context.getBeansOfType(IWorkshopRecords.class).values()));
            var restored = codec.decode(ref.instanceId().toString(), old.raw());
            assertEquals(old, restored);
            assertTrue(restored.fields().isEmpty());
            assertTrue(codec.removable(restored));
            var plots = new WorkshopPlots();
            assertTrue(plots.restore(restored.ref()));
            assertEquals(new WorkshopPlots.Claim(ref.instanceId(), ref.ownerId(), type), plots.claim(pos));
        }
    }

    @Test
    void coldRecordsKeepIdentityAndClaimWithoutConsumingProductivePlanterSlots() {
        try (var context = new GenericApplicationContext()) {
            var scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AssignableTypeFilter(IWorkshopRecords.class));
            scanner.scan(WorkshopCodec.class.getPackageName() + ".machine");
            context.refresh();
            var shells = context.getBean(IWorkshopRecords.class);
            var codec = new WorkshopCodec(List.of(shells));
            var world = UUID.randomUUID();
            var owner = UUID.randomUUID();
            var plots = new WorkshopPlots();
            assertFalse(shells.machines().isEmpty());
            int height = 64;
            for (var key : shells.machines()) {
                var pos = new FoliaBlockPosition(world, 3, height++, 4);
                var ref = new MachineRef(pos, key, UUID.randomUUID(), owner);
                var row = codec.initial(ref);
                assertEquals(Map.of(), row.fields());
                var restored = codec.decode(ref.instanceId().toString(), row.raw());
                assertEquals(row, restored);
                assertTrue(codec.removable(restored));
                assertTrue(plots.restore(restored.ref()));
                assertFalse(plots.restore(restored.ref()));
                assertEquals(new WorkshopPlots.Claim(ref.instanceId(), owner, key), plots.claim(pos));
                assertThrows(IllegalStateException.class, () -> codec.encode(ref, 2, Map.of("stock", 1)));
            }
            for (int x = 4; x <= 6; x++) {
                var claim = new WorkshopPlots.Claim(UUID.randomUUID(), owner, PlanterTier.BASIC.key());
                assertEquals(x == 6 ? LIMIT : ACCEPTED, plots.reserve(new FoliaBlockPosition(world, x, 64, 4), claim));
            }
        }
    }
}
