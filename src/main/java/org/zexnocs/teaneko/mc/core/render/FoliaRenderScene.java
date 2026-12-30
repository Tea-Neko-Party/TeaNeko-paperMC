package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewSwing;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 保存各区块最后提交的外观。区块内的映射只由所属 Region 访问，跨域仅发布不可变记录。
 * 实物先于外观提交，渲染失败时下一次发布仍可使用现有快照恢复。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
final class FoliaRenderScene implements Listener, AutoCloseable {
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaBlockPosition, FoliaViewFrame>> chunks =
            new ConcurrentHashMap<>();
    private final AtomicLong revisions = new AtomicLong();
    private final IFoliaViewRenderer renderer;
    private volatile boolean closed;

    FoliaRenderScene(IFoliaViewRenderer renderer) {
        this.renderer = renderer;
    }

    /** 先验全组，再登记身份。实际发布可能触发实体生成事件，重入时必须能看到已接受的修订。 */
    void show(Block block, FoliaBlockView view, @Nullable FoliaViewSwing swing) {
        if (closed) {
            return;
        }
        var position = FoliaBlockPosition.capture(block);
        var chunk = FoliaViewChunk.of(position);
        var cells = chunks.get(chunk);
        var previous = cells == null ? null : cells.get(position);
        if (previous != null && previous.view().equals(view)) {
            renderer.show(block, previous, null);
            return;
        }
        var effect = view.detail() == null ? null : swing;
        renderer.validate(view, effect);
        var frame = new FoliaViewFrame(position, revisions.incrementAndGet(), view);
        if (previous != null && !previous.view().instance().equals(view.instance())) {
            renderer.label(previous, null);
        }
        chunks.computeIfAbsent(chunk, ignored -> new HashMap<>()).put(position, frame);
        renderer.show(block, frame, effect);
    }

    /** 私有信息不写入公开帧。已卸载、尚未显示或已替换的实例不能再发布标牌。 */
    void label(Block block, UUID instance, @Nullable FoliaPrivateLabel label) {
        var position = FoliaBlockPosition.capture(block);
        var cells = chunks.get(FoliaViewChunk.of(position));
        var frame = cells == null ? null : cells.get(position);
        if (!closed && frame != null && frame.view().instance().equals(instance)) {
            renderer.label(frame, label);
        }
    }

    /** 迟到的移除只匹配原放置实例，不能清理同一位置的下一次放置。 */
    void remove(Block block, UUID instance) {
        var position = FoliaBlockPosition.capture(block);
        var chunk = FoliaViewChunk.of(position);
        var cells = chunks.get(chunk);
        if (cells == null) {
            return;
        }
        var previous = cells.get(position);
        if (previous == null || !previous.view().instance().equals(instance)) {
            return;
        }
        cells.remove(position);
        if (cells.isEmpty()) {
            chunks.remove(chunk, cells);
        }
        renderer.label(previous, null);
        renderer.remove(block, previous, revisions.incrementAndGet());
    }

    /** 卸载后仅可通过实物恢复通知重建，旧的显示句柄不随区块保存。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onUnload(ChunkUnloadEvent event) {
        var chunk = event.getChunk();
        var key = new FoliaViewChunk(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        chunks.remove(key);
        renderer.unload(key);
    }

    /** 先注销世界事件，再释放展示与快照。 */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            HandlerList.unregisterAll(this);
            chunks.clear();
            renderer.close();
        }
    }
}
