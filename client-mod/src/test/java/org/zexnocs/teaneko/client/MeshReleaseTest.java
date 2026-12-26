package org.zexnocs.teaneko.client;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 渲染线程释放多批网格的同一套规则。某一层关闭失败时，不得跳过其余缓冲或重复释放。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class MeshReleaseTest {
    @Test
    void closesRemainingBatchesAndHandlesOnceAndRetainsFailureChain() {
        var batches = new LinkedHashMap<Integer, List<Integer>>();
        batches.put(1, new ArrayList<>(List.of(1, 2, 3)));
        batches.put(2, new ArrayList<>(List.of(4, 5)));
        var handles = List.copyOf(batches.values());
        var closed = new ArrayList<Integer>();
        var first = new IllegalStateException("第一个缓冲关闭失败");
        var second = new IllegalStateException("同一网格内还有失败");
        var third = new LinkageError("后续网格关闭失败");
        var error = assertThrows(IllegalStateException.class, () ->
                GpuMesh.releaseAll(batches.values(), batch -> GpuMesh.releaseAll(batch, handle -> {
                    closed.add(handle);
                    switch (handle) {
                        case 1 -> throw first;
                        case 2 -> throw second;
                        case 4 -> throw third;
                    }
                })));
        assertSame(first, error);
        assertArrayEquals(new Throwable[]{second, third}, error.getSuppressed());
        assertEquals(List.of(1, 2, 3, 4, 5), closed);
        assertTrue(batches.isEmpty());
        assertTrue(handles.stream().allMatch(List::isEmpty));
        GpuMesh.releaseAll(batches.values(), _ -> fail("已释放的网格不能再次关闭"));
    }
}
