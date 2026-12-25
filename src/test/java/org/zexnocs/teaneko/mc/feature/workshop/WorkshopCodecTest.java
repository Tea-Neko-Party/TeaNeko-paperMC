package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;

/**
 * 加载离线核对使用的业务记录声明，区分缺少生产快照的盆和首次尚未定品的空仓。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class WorkshopCodecTest {
    @Test
    void missingGrowthCannotBeWrittenOrRecoveredAsAnEmptyPlanter() {
        try (var context = new GenericApplicationContext()) {
            var scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AssignableTypeFilter(IWorkshopRecords.class));
            scanner.scan(WorkshopCodec.class.getPackageName());
            context.refresh();
            var codec = new WorkshopCodec(List.copyOf(context.getBeansOfType(IWorkshopRecords.class).values()));
            var position = new FoliaBlockPosition(UUID.randomUUID(), 4, 64, 3);
            var planter = new MachineRef(position, new NamespacedKey("teaneko", "planter"),
                    UUID.randomUUID(), UUID.randomUUID());
            String id = planter.instanceId().toString();
            var empty = codec.initial(planter);
            var state = assertInstanceOf(PlanterCycle.State.class, empty.fields().get("growth"));
            assertTrue(codec.removable(empty));
            assertEquals(empty, codec.decode(id, empty.raw()));
            assertThrows(IllegalStateException.class, () -> codec.encode(planter, 1, Map.of()));

            var body = JSON.readTree(empty.raw());
            var fields = assertInstanceOf(ObjectNode.class, body.path("fields"));
            fields.remove("growth");
            var missing = assertThrows(IllegalStateException.class,
                    () -> codec.decode(id, JSON.writeValueAsString(body)));
            assertTrue(missing.getMessage().contains(id + "/growth"));
            fields.putNull("growth");
            assertThrows(IllegalStateException.class, () -> codec.decode(id, JSON.writeValueAsString(body)));

            var sample = new StackSample(1, "AQ==", 64);
            var installed = new PlanterCycle.State(1, 1, state.random(), 0, PlanterCycle.Status.IDLE,
                    null, null, false, PlanterCycle.Module.WEEDER, sample, false, false, 1, 0, null, 0, null, 0);
            var after = codec.encode(planter, 2, Map.of("growth", installed));
            assertFalse(codec.removable(after));
            var owner = planter.ownerId();
            var plan = new Transfer.Plan("player:" + owner, List.of(new Transfer.Slot(3, sample, 1, null, 0)), 1);
            IntFunction<WorkshopJournal.Changes> install = revision -> {
                var request = WorkshopRequest.of(UUID.randomUUID(), "planter.PUT_PLUGIN", Integer.toString(revision),
                        "0", "LEFT", "3", "1", "1", sample.encoded(), "64");
                var identity = new WorkshopJournal.Identity(owner, owner, planter.instanceId(), false, request);
                return new WorkshopJournal.Changes(identity, Map.of(id, empty.raw()), Map.of(id, after.raw()), null);
            };
            codec.verify(install.apply(1), plan);
            assertThrows(IllegalStateException.class, () -> codec.verify(install.apply(2), plan));

            var silo = new MachineRef(position, new NamespacedKey("teaneko", "silo"),
                    UUID.randomUUID(), planter.ownerId());
            var unassigned = codec.initial(silo);
            assertTrue(unassigned.fields().isEmpty());
            assertTrue(codec.removable(unassigned));
            assertEquals(unassigned, codec.decode(silo.instanceId().toString(), unassigned.raw()));
        }
    }

    /** 新机型只声明记录。缺失必填库存时，恢复不得再次调用初值工厂。 */
    @Test
    void newInventoryDeclaresItsFactoryAndEmptyCheckOnceAndDoesNotImplicitlyAllowTransfers() {
        var type = new NamespacedKey("test", "buffer");
        var position = new FoliaBlockPosition(UUID.randomUUID(), 29, 51, -9);
        var ref = new MachineRef(position, type, UUID.randomUUID(), UUID.randomUUID());
        var created = new AtomicInteger();
        var format = new IWorkshopRecords() {
            @Override
            public Set<NamespacedKey> machines() {
                return Set.of(type);
            }

            @Override
            public Map<String, Field<?>> fields(NamespacedKey machine) {
                return Map.of("buffer", Field.inventory(Integer.class, () -> {
                    created.incrementAndGet();
                    return 0;
                }, count -> count == 0), "growth", Field.setting(String.class));
            }
        };
        var codec = new WorkshopCodec(List.of(format));
        codec.checkMachines(Set.of(type));
        var empty = codec.initial(ref);
        assertTrue(codec.removable(empty));
        var full = codec.encode(ref, 2, Map.of("buffer", 1, "growth", "蓝色"));
        var id = ref.instanceId().toString();
        assertFalse(codec.removable(full));
        assertEquals(full, codec.decode(id, full.raw()));
        assertEquals(Integer.class, codec.inventoryType(type, "buffer"));
        assertNull(codec.inventoryType(type, "growth"));
        var broken = JSON.readTree(full.raw());
        assertInstanceOf(ObjectNode.class, broken.path("fields")).remove("buffer");
        assertThrows(IllegalStateException.class, () -> codec.decode(id, JSON.writeValueAsString(broken)));
        assertEquals(1, created.get());
        var owner = ref.ownerId();
        var request = WorkshopRequest.of(UUID.randomUUID(), "withdraw");
        var identity = new WorkshopJournal.Identity(owner, owner, ref.instanceId(), false, request);
        var next = codec.encode(ref, 3, Map.of("buffer", 0, "growth", "蓝色"));
        var changes = new WorkshopJournal.Changes(identity, Map.of(id, full.raw()), Map.of(id, next.raw()), null);
        var sample = new StackSample(1, "AQ==", 64);
        var plan = new Transfer.Plan("player:" + owner, List.of(new Transfer.Slot(1, null, 0, sample, 1)), 1);
        assertFalse(format.matchesSource(ref.instanceId(), ref.instanceId(), 2, request));
        assertFalse(format.matchesTransfer("buffer", 1, 0, plan, request));
        assertFalse(codec.supports(changes, plan));
        assertThrows(IllegalStateException.class, () -> codec.verify(changes, plan));
    }

    @Test
    void missingMachineAndConflictingContributionsFailBeforeUse() {
        var type = new NamespacedKey("test", "single");
        IWorkshopRecords empty = () -> Set.of(type);
        var codec = new WorkshopCodec(List.of(empty));
        var unknown = new NamespacedKey("test", "missing");
        assertThrows(IllegalStateException.class, () -> codec.checkMachines(Set.of(type, unknown)));
        assertThrows(IllegalStateException.class, () -> codec.checkMachines(Set.of()));
        var ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 1), unknown,
                UUID.randomUUID(), UUID.randomUUID());
        assertThrows(IllegalStateException.class, () -> codec.initial(ref));
        assertThrows(IllegalStateException.class, () -> new WorkshopCodec(List.of(empty, empty)));
        var attached = new IWorkshopRecords() {
            @Override
            public Set<NamespacedKey> machines() {
                return Set.of();
            }

            @Override
            public Map<String, Field<?>> fields(NamespacedKey machine) {
                return Map.of("link", Field.setting(UUID.class));
            }
        };
        assertThrows(IllegalStateException.class, () -> new WorkshopCodec(List.of(empty, attached, attached)));
    }
}
