package org.zexnocs.teaneko.core.esc;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 从事件入口验证组件快照、声明冲突和多系统协作。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
class EscPipelineTest {
    private static final EscComponent<Integer> LEVEL = new EscComponent<>("sample:level", Integer.class);
    private static final EscComponent<String> NAME = new EscComponent<>("sample:name", String.class);

    /**
     * 两个实例可共享一份组件，事件只读当前快照。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    private record Sample(String id, EscComponents components) implements IEscEntity<String> {
    }

    @Test
    void aNewSnapshotNeverChangesTheSourceAndEquivalentValuesCanBeGrouped() {
        var empty = new EscComponents();
        var original = empty.with(NAME, "甲").with(LEVEL, 3);
        var updated = original.with(LEVEL, 4).without(NAME);
        assertTrue(empty.find(LEVEL).isEmpty());
        assertThrows(NoSuchElementException.class, () -> empty.require(LEVEL));
        assertEquals(3, original.require(LEVEL));
        assertEquals("甲", original.find(NAME).orElseThrow());
        assertEquals(4, updated.require(LEVEL));
        assertFalse(updated.has(NAME));
        assertEquals(List.of("sample:level", "sample:name"),
                original.entries().stream().map(entry -> entry.component().id()).toList());
        assertThrows(UnsupportedOperationException.class, () -> original.entries().clear());
        var equivalent = new EscComponents(new EscComponents.Entry<>(LEVEL, 4));
        assertEquals(updated, equivalent);
        assertEquals(1, new HashSet<>(List.of(updated, equivalent)).size());
    }

    @Test
    void duplicateKeysAndAccidentalRedeclarationsCannotShareData() {
        var duplicate = new EscComponent<>("sample:level", Integer.class);
        var wrongType = new EscComponent<>("sample:level", String.class);
        var value = new EscComponents.Entry<>(LEVEL, 1);
        var snapshot = new EscComponents(value);
        assertThrows(IllegalArgumentException.class, () -> new EscComponents(value, value));
        assertThrows(IllegalArgumentException.class, () -> snapshot.find(duplicate));
        assertThrows(IllegalArgumentException.class, () -> snapshot.with(wrongType, "一"));
        assertThrows(IllegalArgumentException.class, () -> snapshot.without(duplicate));
        assertThrows(IllegalArgumentException.class, () -> new EscComponent<>("level", Integer.class));
        assertThrows(IllegalArgumentException.class, () -> new EscComponent<>("sample:level", int.class));
        var first = new EscSystem<Sample, Integer, Integer>("sample:a", 0, Set.of(LEVEL),
                (entity, bonus, current) -> current + bonus);
        var second = new EscSystem<Sample, Integer, Integer>("sample:b", 0, Set.of(duplicate),
                (entity, bonus, current) -> current - bonus);
        assertThrows(IllegalArgumentException.class, () -> new EscPipeline<>(List.of(first, second)));
        assertThrows(IllegalArgumentException.class, () -> new EscPipeline<>(List.of(first, first)));
    }

    @Test
    void schedulesOnlyMatchingSystemsByPriorityThenIdAndFreezesTheRegistration() {
        var required = new HashSet<EscComponent<?>>(Set.of(LEVEL, NAME));
        var systems = new ArrayList<EscSystem<Sample, String, String>>();
        systems.add(new EscSystem<>("sample:b", 0, required,
                (entity, event, current) -> current + entity.components().require(NAME)));
        systems.add(new EscSystem<>("sample:a", 0, Set.of(LEVEL),
                (entity, event, current) -> current + entity.components().require(LEVEL)));
        systems.add(new EscSystem<>("sample:z", 10, Set.of(),
                (entity, event, current) -> current + entity.id() + event));
        var pipeline = new EscPipeline<>(systems);
        required.clear();
        systems.clear();
        var components = new EscComponents().with(LEVEL, 2);
        assertEquals("第甲组2", pipeline.run(new Sample("甲", components), "组", "第"));
        assertEquals("第乙组2号", pipeline.run(new Sample("乙", components.with(NAME, "号")), "组", "第"));
        assertEquals("第丙组", pipeline.run(new Sample("丙", components.without(LEVEL)), "组", "第"));
        assertEquals("原值", new EscPipeline<>(systems).run(new Sample("丁", components), "组", "原值"));
    }

    @Test
    void failuresStopTheEventAndNullResultsNameTheOffendingSystem() {
        var problem = new IllegalStateException("计算失败");
        var sample = new Sample("甲", new EscComponents());
        var broken = new EscSystem<Sample, String, Integer>("sample:broken", 2, Set.of(),
                (entity, event, value) -> {
                    throw problem;
                });
        var missing = new EscSystem<Sample, String, Integer>("sample:missing", 1, Set.of(),
                (entity, event, value) -> null);
        var pipeline = new EscPipeline<>(List.of(missing, broken));
        assertSame(problem, assertThrows(IllegalStateException.class, () -> pipeline.run(sample, "事件", 1)));
        var invalid = new EscPipeline<>(List.of(missing));
        var error = assertThrows(NullPointerException.class, () -> invalid.run(sample, "事件", 1));
        assertTrue(error.getMessage().contains("sample:missing"));
    }
}
