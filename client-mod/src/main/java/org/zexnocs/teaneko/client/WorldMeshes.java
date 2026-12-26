package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 每轮世界订阅独占的网格缓存。客户端线程只提交有界任务并取走已完成结果。
 * 同一位置的新输入淘汰旧任务，即使卸载后旧任务才结束也不能复活旧网格。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.4.0
 * @version MC-1.8.0
 */
final class WorldMeshes implements AutoCloseable {
    private static final int MAX_PENDING = 24;
    private static final int FULL_MOTION_SQUARED = 12 * 12;
    private static final int STATIC_SQUARED = 18 * 18;

    /**
     * 原版光照引擎按节发布两种光照层。层引用变化时只复查该节内实际有外观的网格。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.6.0
     */
    private record Lighting(@Nullable DataLayer sky, @Nullable DataLayer block, Set<MeshTile> tiles) {
        static Lighting sample(ClientLevel level, SectionPos section, Set<MeshTile> tiles) {
            var light = level.getLightEngine();
            return new Lighting(light.getLayerListener(LightLayer.SKY).getDataLayerData(section),
                    light.getLayerListener(LightLayer.BLOCK).getDataLayerData(section), tiles);
        }
    }

    private final Map<SectionPos, Lighting> lighting = new HashMap<>();
    private long lastTick = Long.MIN_VALUE;
    private final MeshLibrary library;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("TeaNeko 世界网格").factory());
    private final Map<MeshTile, List<MeshTile.Part>> inputs = new HashMap<>();
    private final Map<MeshTile, CompletableFuture<MeshTile.Geometry>> tasks = new HashMap<>();
    private final Set<MeshTile> queued = new LinkedHashSet<>();
    private final Set<MeshTile> changes = new LinkedHashSet<>();
    private final Map<MeshTile, GpuMesh> live = new HashMap<>();
    private final List<Map.Entry<MeshTile, GpuMesh>> visible = new ArrayList<>();
    private final List<Map.Entry<MeshTile, GpuMesh>> blended = new ArrayList<>();
    private int maxIndices;
    private long builds;
    private long buildNanos;
    private long uploadNanos;
    private long bytes;
    private int parts;
    private int quads;
    private int distantParts;

    WorldMeshes(MeshLibrary library) {
        this.library = library;
    }

    /** 同一帧只采集最终状态。等待期间继续接受更新，不在渲染线程等待工作线程。 */
    boolean update(ClientLevel level, ViewState state) {
        changes.clear();
        state.drain().forEach((row, indices) -> {
            for (int i = indices.nextSetBit(0); i >= 0; i = indices.nextSetBit(i + 1)) {
                changes.add(MeshTile.of(row, i));
            }
        });
        if (level.getGameTime() != lastTick) {
            lastTick = level.getGameTime();
            lighting.replaceAll((section, previous) -> {
                var next = Lighting.sample(level, section, previous.tiles());
                if (previous.sky() != next.sky() || previous.block() != next.block()) {
                    for (var tile : next.tiles()) {
                        if (!changes.contains(tile)) {
                            capture(level, state, tile, next);
                        }
                    }
                }
                return next;
            });
        }
        for (var key : changes) {
            var section = SectionPos.of(key.x() >> 4, (key.y() + 1) >> 4, key.z() >> 4);
            var light = lighting.computeIfAbsent(section,
                    pos -> Lighting.sample(level, pos, new LinkedHashSet<>()));
            capture(level, state, key, light);
            if (light.tiles().isEmpty()) {
                lighting.remove(section);
            }
        }
        var pending = tasks.entrySet().iterator();
        while (pending.hasNext()) {
            var entry = pending.next();
            var task = entry.getValue();
            if (!task.isDone()) {
                continue;
            }
            pending.remove();
            var key = entry.getKey();
            if (queued.contains(key) || !inputs.containsKey(key)) {
                continue;
            }
            var geometry = task.getNow(null);
            long started = System.nanoTime();
            // 新输入到达时会先排除过期任务。两种绘制路径只读同一次成功上传对应的部件。
            var mesh = new GpuMesh(library, geometry);
            var previous = live.put(key, mesh);
            if (previous != null) {
                bytes -= previous.bytes;
                previous.close();
            }
            bytes += mesh.bytes;
            maxIndices = Math.max(maxIndices, mesh.indices);
            uploadNanos += System.nanoTime() - started;
            buildNanos += geometry.nanos();
            builds++;
        }
        var next = queued.iterator();
        while (next.hasNext() && tasks.size() < MAX_PENDING) {
            var key = next.next();
            if (tasks.containsKey(key)) {
                continue;
            }
            var parts = inputs.get(key);
            tasks.put(key, CompletableFuture.supplyAsync(() -> key.build(parts), worker));
            next.remove();
        }
        return !live.isEmpty() && queued.isEmpty() && tasks.isEmpty();
    }

    /** 不为相同的几何与光照重新排队。卸载时立即撤销旧缓冲，已出队的任务也无法重新发布。 */
    private void capture(ClientLevel level, ViewState state, MeshTile key, Lighting light) {
        var parts = key.capture(level, library, state.row(key.row()));
        if (parts.isEmpty()) {
            light.tiles().remove(key);
            inputs.remove(key);
            queued.remove(key);
            var old = live.remove(key);
            if (old != null) {
                bytes -= old.bytes;
                old.close();
            }
        } else if (!parts.equals(inputs.put(key, parts))) {
            light.tiles().add(key);
            queued.add(key);
        }
    }

    /**
     * 与原版地形使用相同的雾终点。环境雾按球面，视距雾按圆柱，整组完全被遮蔽后才剔除。
     * 直接按展示实体的距离裁剪会使同一网格的远半片田及其架子在雾前突然消失。
     */
    private static boolean hiddenByFog(CameraRenderState camera, AABB bounds) {
        var pos = camera.pos;
        double dx = Math.max(0, Math.max(bounds.minX - pos.x, pos.x - bounds.maxX));
        double dy = Math.max(0, Math.max(bounds.minY - pos.y, pos.y - bounds.maxY));
        double dz = Math.max(0, Math.max(bounds.minZ - pos.z, pos.z - bounds.maxZ));
        double horizontal = dx * dx + dz * dz;
        double view = camera.fogData.renderDistanceEnd;
        double environment = camera.fogData.environmentalEnd;
        return dy > view || horizontal > view * view || horizontal + dy * dy > environment * environment;
    }

    /** 两条通道按同一相机和已上传网格的实际包围盒裁剪。 */
    private void select(CameraRenderState camera) {
        visible.clear();
        blended.clear();
        parts = 0;
        quads = 0;
        distantParts = 0;
        for (var entry : live.entrySet()) {
            var mesh = entry.getValue();
            if (camera.cullFrustum.isVisible(mesh.bounds) && !hiddenByFog(camera, mesh.bounds)) {
                visible.add(entry);
                if (mesh.blended) {
                    blended.add(entry);
                }
                parts += mesh.parts.size();
                if (mesh.bounds.distanceToSqr(camera.pos) >= STATIC_SQUARED) {
                    distantParts += mesh.parts.size();
                }
            }
        }
    }

    /** 按最近处连续衰减，穿过距离边界时不重建网格，也不会重播已经结束的动作。 */
    private static float amplitude(CameraRenderState camera, GpuMesh mesh) {
        double distance = mesh.bounds.distanceToSqr(camera.pos);
        return Math.clamp((STATIC_SQUARED - (float) distance)
                / (STATIC_SQUARED - FULL_MOTION_SQUARED), 0f, 1f);
    }

    /**
     * 光影开启时沿用原版物品的提交树和深度处理。图层已在资源加载时烘焙，提交完成后
     * 不持有当帧上下文，也不会把 GPU 的普通顶点格式交给光影。坐标先减相机再转浮点数。
     */
    void submit(LevelRenderContext context) {
        var camera = context.levelState().cameraRenderState;
        select(camera);
        var stack = context.poseStack();
        long now = System.nanoTime();
        for (var entry : visible) {
            var tile = entry.getKey();
            var mesh = entry.getValue();
            float strength = amplitude(camera, mesh);
            for (var part : mesh.parts) {
                stack.pushPose();
                try {
                    stack.translate(tile.x() + part.x() - camera.pos.x, tile.y() - camera.pos.y,
                            tile.z() + part.z() - camera.pos.z);
                    var motion = part.motion();
                    if (motion != null && strength > 0 && now < motion.end()) {
                        var swing = new Matrix4f();
                        motion.rotate(swing, .5f, .5f, motion.angle(now) * strength);
                        stack.mulPose(swing);
                    }
                    quads += library.item(part.model()).submit(context, part.light());
                } finally {
                    stack.popPose();
                }
            }
        }
    }

    /** 无光影时直接复用已上传的顶点缓冲。无可见部件时不创建绘制通道。 */
    void draw(LevelTerrainRenderContext context) {
        CameraRenderState camera = context.levelState().cameraRenderState;
        select(camera);
        if (visible.isEmpty()) {
            return;
        }
        var transforms = RenderSystem.getModelViewStack();
        long now = System.nanoTime();
        MeshPass.render(context, maxIndices, pass -> {
            // 先写完整深度，再按相机距离从远到近绘制含半透明像素的部件。
            blended.sort((a, b) -> Double.compare(b.getValue().center.distanceToSqr(camera.pos),
                    a.getValue().center.distanceToSqr(camera.pos)));
            for (int i = 0; i < visible.size() + blended.size(); i++) {
                boolean transparent = i >= visible.size();
                var entry = transparent ? blended.get(i - visible.size()) : visible.get(i);
                var key = entry.getKey();
                transforms.pushMatrix();
                try {
                    transforms.translate((float) (key.x() - camera.pos.x), (float) (key.y() - camera.pos.y),
                            (float) (key.z() - camera.pos.z));
                    var mesh = entry.getValue();
                    quads += mesh.draw(pass, transparent, now, amplitude(camera, mesh));
                } finally {
                    transforms.popMatrix();
                }
            }
        });
    }

    /** @return 当前世界的累计工作量，显存只计本模块拥有的顶点缓冲 */
    String status(String template) {
        return template.replace("{width}", Integer.toString(MeshTile.WIDTH))
                .replace("{parts}", Integer.toString(parts))
                .replace("{distant}", Integer.toString(distantParts))
                .replace("{quads}", Integer.toString(quads))
                .replace("{tiles}", Integer.toString(live.size()))
                .replace("{memory}", String.format(Locale.ROOT, "%.2f", bytes / 1048576d))
                .replace("{builds}", Long.toString(builds))
                .replace("{buildTime}", String.format(Locale.ROOT, "%.2f", buildNanos / 1e6))
                .replace("{uploadTime}", String.format(Locale.ROOT, "%.2f", uploadNanos / 1e6));
    }

    /** 旧任务不回调客户端，终止后只会留下由虚拟机回收的普通数组。 */
    @Override
    public void close() {
        tasks.values().forEach(task -> task.cancel(false));
        worker.shutdownNow();
        tasks.clear();
        queued.clear();
        changes.clear();
        inputs.clear();
        lighting.clear();
        visible.clear();
        blended.clear();
        bytes = 0;
        parts = 0;
        quads = 0;
        distantParts = 0;
        maxIndices = 0;
        GpuMesh.releaseAll(live.values(), GpuMesh::close);
    }
}
