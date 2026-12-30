package org.zexnocs.teaneko.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 本地绘制范围。与服务端同步层、原版物品组合的粒度独立。
 * 定位、选模与取光在客户端线程完成。后台只接收模板和数字，绝不保留活世界或图集。
 *
 * @param x 网格西北角世界 X
 * @param y 所在高度
 * @param z 网格西北角世界 Z
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
record MeshTile(int x, int y, int z) {
    static final int WIDTH = 8;

    static MeshTile of(ViewState.Key row, int index) {
        int x = row.x() * 16 + (index & 15);
        int z = row.z() * 16 + (index >> 4);
        return new MeshTile(x & -WIDTH, row.y(), z & -WIDTH);
    }

    ViewState.Key row() {
        return new ViewState.Key(x >> 4, y, z >> 4);
    }

    /**
     * 单个部件在网格中的位置、局部光照与不可变模板。后台只拿目录索引，不接触客户端图层。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.4.0
     * @version MC-1.8.0
     */
    record Part(int x, int z, int light, int model, List<MeshLibrary.Template> templates,
                ViewState.@Nullable Motion motion) {
    }

    /**
     * 每种材质独立的顶点数组，交给渲染线程后构建线程不再持有。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Surface(int material, byte[] data, int indices, List<Span> moving) {
    }

    /**
     * 仅此段索引使用临时变换。归位后静态绘制一次覆盖整个材质，无需重建。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Span(int first, int count, float x, float z, ViewState.Motion motion) {
    }

    /**
     * 一批已合并的四边形、原始部件与实际包围盒，两个通道使用同一批构建完成的数据。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.4.0
     * @version MC-1.8.0
     */
    record Geometry(List<Surface> surfaces, AABB bounds, List<Part> parts, long nanos) {
    }

    /** 同格只取一次光，普通网格和光影物品按底座、中件、附属件的顺序共用这一批部件。 */
    List<Part> capture(ClientLevel level, MeshLibrary library, ViewState.@Nullable Row snapshot) {
        if (snapshot == null) {
            return List.of();
        }
        var parts = new ArrayList<Part>();
        var cells = snapshot.cells();
        long now = System.nanoTime();
        var pos = new BlockPos.MutableBlockPos();
        for (int row = 0; row < WIDTH; row++) {
            for (int col = 0; col < WIDTH; col++) {
                int index = ((z + row) & 15) * 16 + ((x + col) & 15);
                var cell = cells.get(index);
                if (cell == null) {
                    continue;
                }
                pos.set(x + col, y + 1, z + row);
                int light = LightCoordsUtil.getLightCoords(level, pos);
                parts.add(new Part(col, row, light, cell.base(), library.model(cell.base()), null));
                if (cell.detail() >= 0) {
                    var motion = snapshot.motions().get(index);
                    parts.add(new Part(col, row, light, cell.detail(), library.model(cell.detail()),
                            motion != null && motion.end() > now ? motion : null));
                    if (cell.extraA() >= 0) {
                        parts.add(new Part(col, row, light, cell.extraA(), library.model(cell.extraA()), null));
                    }
                    if (cell.extraB() >= 0) {
                        parts.add(new Part(col, row, light, cell.extraB(), library.model(cell.extraB()), null));
                    }
                }
            }
        }
        return List.copyOf(parts);
    }

    /**
     * 同一材质内按部件顺序预留位置。把摆动范围的计算与紧密的顶点复制分开。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    private static final class MaterialLayout {
        private final List<Span> moving = new ArrayList<>();
        private int bytes;
        private int indices;

        void reserve(Part part, MeshLibrary.Template template) {
            int size = template.vertices().limit();
            int count = size / template.stride() / 4 * 6;
            if (part.motion() != null) {
                moving.add(new Span(indices, count, part.x() + 0.5f, part.z() + 0.5f, part.motion()));
            }
            bytes = Math.addExact(bytes, size);
            indices = Math.addExact(indices, count);
        }
    }

    /** 后台按材质一次分配，合并模板边界时保留双精度世界坐标。 */
    Geometry build(List<Part> parts) {
        long started = System.nanoTime();
        var layouts = new HashMap<Integer, MaterialLayout>();
        double minX = 0;
        double minY = 0;
        double minZ = 0;
        double maxX = WIDTH;
        double maxY = 1;
        double maxZ = WIDTH;
        for (var part : parts) {
            for (var template : part.templates()) {
                var bounds = template.bounds();
                minX = Math.min(minX, bounds.minX + part.x());
                minY = Math.min(minY, bounds.minY);
                minZ = Math.min(minZ, bounds.minZ + part.z());
                maxX = Math.max(maxX, bounds.maxX + part.x());
                maxY = Math.max(maxY, bounds.maxY);
                maxZ = Math.max(maxZ, bounds.maxZ + part.z());
                layouts.computeIfAbsent(template.material(), _ -> new MaterialLayout()).reserve(part, template);
            }
        }
        var buffers = new HashMap<Integer, ByteBuffer>();
        layouts.forEach((id, layout) ->
                buffers.put(id, ByteBuffer.allocate(layout.bytes).order(ByteOrder.nativeOrder())));
        for (var part : parts) {
            for (var template : part.templates()) {
                template.append(buffers.get(template.material()), part.x(), part.z(), part.light());
            }
        }
        var surfaces = new ArrayList<Surface>(layouts.size());
        layouts.forEach((id, layout) -> surfaces.add(new Surface(id, buffers.get(id).array(), layout.indices,
                List.copyOf(layout.moving))));
        var bounds = new AABB(x + minX, y + minY, z + minZ, x + maxX, y + maxY, z + maxZ);
        return new Geometry(List.copyOf(surfaces), bounds, List.copyOf(parts), System.nanoTime() - started);
    }
}
