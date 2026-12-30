package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle;
import tools.jackson.databind.JsonNode;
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
 * 通过离线目录核对栽培盆旧档、库存与交付凭据，区分历史空壳、缺失库存和未定品的空仓。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
class WorkshopCodecTest {
    private static WorkshopCodec offlineCodec() {
        try (var context = new GenericApplicationContext()) {
            var scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AssignableTypeFilter(IWorkshopRecords.class));
            scanner.scan(WorkshopCodec.class.getPackageName());
            context.refresh();
            return new WorkshopCodec(List.copyOf(context.getBeansOfType(IWorkshopRecords.class).values()));
        }
    }

    @Test
    void missingGrowthCannotBeWrittenOrRecoveredAsAnEmptyPlanter() {
        var codec = offlineCodec();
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

    /**
     * 保留 MC-1.12.0 的字段和声明顺序，独立于新版写入器构造条件写前像。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private record LegacyBody(int version, FoliaBlockPosition position, String type, UUID instance, UUID owner,
                              long revision, Map<String, JsonNode> fields) {
    }

    /** 旧盆半程待药时已封存草害、收成与未耗用的药，重写不能插入新槽表或联收份数。 */
    @Test
    void basicPlanterRetainsItsFrozenV1RoundAndSupply() {
        var codec = offlineCodec();
        var position = new FoliaBlockPosition(UUID.randomUUID(), 4, 64, 3);
        var growth = JSON.readTree("""
                {"version":1,"at":150,"random":731,"rounds":4,"status":"WAIT_HERBICIDE",
                 "mother":{"original":{"format":1,"encoded":"AQ==","maxStackSize":64},
                           "species":"teaneko:cat_tail","data":"原品系","changed":false,
                           "product":{"format":1,"encoded":"Ag==","maxStackSize":64}},
                 "round":{"start":100,"duration":100,"fertilized":false,"extraYield":0.25,
                          "harvest":2,"risk":2,"damage":"退化品系","checked":false},
                 "stopAfterRound":false,"module":"WEEDER","plugin":{"format":1,"encoded":"Aw==","maxStackSize":64},
                 "waitFertilizer":false,"batch":false,"target":1,"remaining":0,
                 "supply":{"format":1,"encoded":"BA==","maxStackSize":64},"supplyCount":1,
                 "product":{"format":1,"encoded":"Ag==","maxStackSize":64},"productCount":3}
                """);
        var old = new LegacyBody(1, position, "teaneko:planter", UUID.randomUUID(), UUID.randomUUID(),
                11, Map.of("growth", growth));
        var raw = JSON.writeValueAsString(old);
        var restored = codec.decode(old.instance().toString(), raw);
        assertFalse(codec.removable(restored));
        var rewritten = codec.encode(restored.ref(), restored.revision(), restored.fields());
        assertEquals(JSON.readTree(raw), JSON.readTree(rewritten.raw()));
    }

    /** 同一机型的旧空壳可按原号拆回或启用一次，新档即使仍为首修订也必须含完整库存。 */
    @ParameterizedTest
    @EnumSource(value = PlanterTier.class, names = {"POWERED", "AUTO"})
    void onlyCanonicalV1ShellCanBecomeAnEmptyMultiSlotPlanter(PlanterTier tier) {
        var codec = offlineCodec();
        var position = new FoliaBlockPosition(UUID.randomUUID(), 4, 64, 3);
        var ref = new MachineRef(position, tier.key(), UUID.randomUUID(), UUID.randomUUID());
        var id = ref.instanceId().toString();
        var old = new LegacyBody(1, position, tier.key().asString(), ref.instanceId(), ref.ownerId(), 1, Map.of());
        var raw = JSON.writeValueAsString(old);
        var shell = codec.decode(id, raw);
        assertEquals(new MachineRecord(ref, 1, Map.of(), raw), shell);
        assertTrue(codec.removable(shell));
        assertEquals(shell, codec.recoverShell(ref));

        var active = codec.activateShell(shell);
        var cold = offlineCodec();
        var restored = cold.decode(id, active.raw());
        assertEquals(active, restored);
        assertEquals(ref, restored.ref());
        assertEquals(2, restored.revision());
        var state = assertInstanceOf(PlanterCycle.State.class, restored.fields().get("growth"));
        assertNotNull(state.installed());
        assertEquals(tier.slots(), state.installed().slots().size());
        assertTrue(cold.removable(restored));
        assertThrows(IllegalStateException.class, () -> cold.activateShell(restored));

        assertThrows(IllegalStateException.class, () -> cold.decode(id, raw + " "));
        var damaged = assertInstanceOf(ObjectNode.class, JSON.readTree(raw));
        damaged.put("revision", 2);
        assertThrows(IllegalStateException.class, () -> cold.decode(id, JSON.writeValueAsString(damaged)));
        damaged.put("revision", 1);
        var fields = assertInstanceOf(ObjectNode.class, damaged.path("fields"));
        fields.put("unknown", 1);
        assertThrows(IllegalStateException.class, () -> cold.decode(id, JSON.writeValueAsString(damaged)));
        fields.remove("unknown");
        fields.putNull("growth");
        assertThrows(IllegalStateException.class, () -> cold.decode(id, JSON.writeValueAsString(damaged)));

        var fresh = JSON.readTree(cold.initial(ref).raw());
        assertInstanceOf(ObjectNode.class, fresh.path("fields")).remove("growth");
        assertThrows(IllegalStateException.class, () -> cold.decode(id, JSON.writeValueAsString(fresh)));
        var other = tier == PlanterTier.AUTO ? PlanterTier.POWERED : PlanterTier.AUTO;
        var wrong = new MachineRef(position, other.key(), ref.instanceId(), ref.ownerId());
        assertThrows(IllegalStateException.class, () -> cold.encode(wrong, 2, restored.fields()));
        var crossed = assertInstanceOf(ObjectNode.class, JSON.readTree(active.raw()));
        crossed.put("type", other.key().asString());
        assertThrows(IllegalStateException.class, () -> cold.decode(id, JSON.writeValueAsString(crossed)));
    }

    /** 离线校验只放行实际装入第三槽的原票，不能用第二槽或旧单槽票据认领同一笔扣件。 */
    @Test
    void multiSlotReceiptMustNameTheChangedSocket() {
        var codec = offlineCodec();
        var position = new FoliaBlockPosition(UUID.randomUUID(), 4, 64, 3);
        var owner = UUID.randomUUID();
        var ref = new MachineRef(position, PlanterTier.AUTO.key(), UUID.randomUUID(), owner);
        var id = ref.instanceId().toString();
        var before = codec.initial(ref);
        var sample = new StackSample(1, "AQ==", 64);
        var body = assertInstanceOf(ObjectNode.class, JSON.readTree(before.raw()));
        body.put("revision", 2);
        var slots = body.path("fields").path("growth").path("installed").path("slots");
        var socket = assertInstanceOf(ObjectNode.class, slots.path(2));
        socket.put("module", "WEEDER");
        socket.set("plugin", JSON.valueToTree(sample));
        var after = JSON.writeValueAsString(body);
        assertFalse(codec.removable(codec.decode(id, after)));
        var plan = new Transfer.Plan("player:" + owner, List.of(new Transfer.Slot(3, sample, 1, null, 0)), 1);
        var operation = UUID.randomUUID();
        IntFunction<WorkshopJournal.Changes> install = index -> {
            var args = List.of("1", "0", "LEFT", "3", "1", "1", sample.encoded(), "64", Integer.toString(index));
            var request = new WorkshopRequest(operation, "planter.PUT_PLUGIN", index == 0 ? args.subList(0, 8) : args);
            var identity = new WorkshopJournal.Identity(owner, owner, ref.instanceId(), false, request);
            return new WorkshopJournal.Changes(identity, Map.of(id, before.raw()), Map.of(id, after), null);
        };
        codec.verify(install.apply(2), plan);
        assertThrows(IllegalStateException.class, () -> codec.verify(install.apply(1), plan));
        assertThrows(IllegalStateException.class, () -> codec.verify(install.apply(0), plan));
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
