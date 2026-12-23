package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 验证方块字段的隔离、区块内恢复及先于 PDC 访问的执行域与加载边界。
 *
 * @author zExNocs
 * @date 2026/12/22
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaBlockFieldTest {
    private static final NamespacedKey TIME = new NamespacedKey("example", "time");
    private final FoliaBlockField<Long> field = new FoliaBlockField<>(TIME, PersistentDataType.LONG);

    @Test
    void isolatesNamespacesFieldPathsAndPositionsAcrossNewFieldDeclarations() {
        try (var fixture = new FoliaChunkDataFixture(-2, 1)) {
            var first = new FoliaBlockPosition(fixture.worldId, -17, -64, 16);
            var second = new FoliaBlockPosition(fixture.worldId, -32, 319, 31);
            var other = new FoliaBlockPosition(fixture.worldId, -18, -63, 17);
            var nested = new FoliaBlockField<>(new NamespacedKey("example", "data/time"), PersistentDataType.STRING);
            var foreign = new FoliaBlockField<>(new NamespacedKey("other", "time"), PersistentDataType.LONG);
            var chunk = fixture.chunk;
            assertTrue(field.read(chunk, first).isEmpty());
            assertFalse(field.remove(chunk, first));
            verify(fixture.data, never()).remove(any(NamespacedKey.class));
            field.write(chunk, first, 21L);
            field.write(chunk, first, 24L);
            field.write(chunk, second, 15L);
            nested.write(chunk, other, "有效");
            foreign.write(chunk, other, 12L);
            verify(fixture.data, never()).getKeys();

            var restored = new FoliaBlockField<>(TIME, PersistentDataType.LONG);
            assertEquals(Optional.of(24L), restored.read(chunk, first));
            assertEquals(Optional.of(15L), restored.read(chunk, second));
            Set<FoliaBlockPosition> positions = restored.positions(chunk);
            assertEquals(Set.of(first, second), positions);
            assertThrows(UnsupportedOperationException.class, positions::clear);
            assertTrue(restored.remove(chunk, first));
            assertEquals(Set.of(first, second), positions);
            assertEquals(Set.of(second), field.positions(chunk));
            assertEquals(Set.of(other), nested.positions(chunk));
            assertEquals(Set.of(other), foreign.positions(chunk));
            assertEquals(Optional.of("有效"), nested.read(chunk, other));
            assertEquals(Optional.of(12L), foreign.read(chunk, other));
        }
    }

    @Test
    void rejectsCoordinatesAndExecutionDomainsBeforeOpeningTheContainer() {
        try (var fixture = new FoliaChunkDataFixture(0, -1)) {
            var chunk = fixture.chunk;
            var position = new FoliaBlockPosition(fixture.worldId, 12, 0, -1);
            for (var invalid : Set.of(new FoliaBlockPosition(UUID.randomUUID(), 12, 0, -1),
                    new FoliaBlockPosition(fixture.worldId, 16, 0, -1),
                    new FoliaBlockPosition(fixture.worldId, 12, 320, -1),
                    new FoliaBlockPosition(fixture.worldId, 12, -65, -1))) {
                assertThrows(IllegalArgumentException.class, () -> field.write(chunk, invalid, 1L));
            }
            when(chunk.isLoaded()).thenReturn(false);
            assertThrows(IllegalStateException.class, () -> field.read(chunk, position));
            assertThrows(IllegalStateException.class, () -> field.positions(chunk));
            clearInvocations(chunk);
            fixture.ownership.when(() -> Bukkit.isOwnedByCurrentRegion(fixture.world, 0, -1)).thenReturn(false);
            assertThrows(IllegalStateException.class, () -> field.remove(chunk, position));
            verify(chunk, never()).isLoaded();
            verify(chunk, never()).getPersistentDataContainer();
            verifyNoInteractions(fixture.data);
        }
    }

    @Test
    void storedTypeErrorsPropagateWithoutRemovingTheOriginalValue() {
        try (var fixture = new FoliaChunkDataFixture(0, 0)) {
            var position = new FoliaBlockPosition(fixture.worldId, 1, 15, 1);
            field.write(fixture.chunk, position, 42L);
            var wrongType = new FoliaBlockField<>(TIME, PersistentDataType.STRING);
            assertThrows(IllegalArgumentException.class, () -> wrongType.read(fixture.chunk, position));
            assertEquals(Optional.of(42L), field.read(fixture.chunk, position));
        }
    }

    @Test
    void enumerationDistinguishesForeignPathsFromDamagedCoordinates() {
        try (var fixture = new FoliaChunkDataFixture(0, 0)) {
            var unrelated = new NamespacedKey("example", "block/abc/defghi/time");
            fixture.data.set(unrelated, PersistentDataType.STRING, "其他数据");
            assertTrue(field.positions(fixture.chunk).isEmpty());
            var invalid = new NamespacedKey("example", "block/gggggggggg/time");
            fixture.data.set(invalid, PersistentDataType.LONG, 13L);
            assertThrows(IllegalStateException.class, () -> field.positions(fixture.chunk));
            assertEquals("其他数据", fixture.data.get(unrelated, PersistentDataType.STRING));
            assertEquals(13L, fixture.data.get(invalid, PersistentDataType.LONG));
        }
    }
}
