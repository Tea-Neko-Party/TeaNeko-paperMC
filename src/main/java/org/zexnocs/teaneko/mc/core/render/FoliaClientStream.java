package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.entity.Player;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewChange;
import org.zexnocs.teaneko.view.IViewPacket;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 一个登录代次、世界及资源版本下的单格订阅。只由玩家实体域推进。
 * 借用 Region 的不可变层作差分基准。原版组合边长和展示编号都不进入同步。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
final class FoliaClientStream {
    /**
     * 只记成功发送的层版本与快照引用，未变化的高度无需扫描格子。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    private record Sent(long sequence, Map<Integer, ViewCell> cells) {
    }

    private final Map<FoliaViewChunk, Map<Integer, Sent>> sent = new HashMap<>();
    private final Set<FoliaViewChunk> retired = new HashSet<>();
    private final FoliaClientChannel channel;
    private final long token = ThreadLocalRandom.current().nextLong();
    private long sequence;
    private long fenced = -1;
    private boolean active;
    private boolean outlines;

    FoliaClientStream(FoliaClientChannel channel, Player player, UUID world, long request) {
        this.channel = channel;
        channel.send(player, new IViewPacket.Begin(token, request, world));
    }

    boolean matches(IViewPacket request) {
        return token == request.token();
    }

    boolean active() {
        return active;
    }

    /** 本轮只取选框，迟到的 READY 不能将其提升为网格绘制。重新接管要重新协商。 */
    void outlinesOnly() {
        outlines = true;
        active = false;
    }

    boolean outlines() {
        return outlines;
    }

    boolean awaitingUpload() {
        return fenced >= 0 && !active && !outlines;
    }

    /** 等待确认时不继续发送。已撤销的订阅即使马上重进，也必须丢弃旧差分基准。 */
    void defer(Map<FoliaViewChunk, Boolean> changes) {
        changes.forEach((chunk, reset) -> {
            if (reset && sent.containsKey(chunk)) {
                retired.add(chunk);
            }
        });
    }

    /** 客户端核对完首批内容后按当前可见集合补齐准备期间的一切变化。 */
    void catchUp(Map<FoliaViewChunk, Boolean> pending) {
        sent.keySet().forEach(chunk -> pending.putIfAbsent(chunk, false));
        retired.forEach(chunk -> pending.put(chunk, true));
        retired.clear();
    }

    /** 首批构建期间若发生变更，需要等客户端对补齐后的网格再次确认。 */
    boolean prepared(Player player) {
        // 空世界没有可供上传的模型，首个实际可见区块到达时再启动准备屏障。
        if (sent.isEmpty()) {
            fenced = -1;
            return false;
        }
        if (fenced == sequence) {
            return true;
        }
        fenced = sequence;
        signal(player, IViewPacket.Action.FENCE);
        return false;
    }

    /** @param action 当前轮次的传输边界、接管或撤销 */
    void signal(Player player, IViewPacket.Action action) {
        channel.send(player, new IViewPacket.Signal(token, action));
        active = action == IViewPacket.Action.ACTIVATE;
    }

    /** 重订阅和纠偏都先清空该区块，禁止重放旧动画。 */
    void sync(Player player, FoliaViewChunk chunk, boolean visible, boolean reset) {
        var latest = visible ? channel.layers().snapshot(chunk) : Map.<Integer, Map<Integer, ViewCell>>of();
        if (reset || latest.isEmpty()) {
            if (sent.containsKey(chunk)) {
                channel.send(player, new IViewPacket.Forget(token, ++sequence, chunk.x(), chunk.z()));
                sent.remove(chunk);
            }
            if (latest.isEmpty()) {
                return;
            }
        }
        var known = sent.computeIfAbsent(chunk, ignored -> new HashMap<>());
        var heights = new HashSet<>(known.keySet());
        heights.addAll(latest.keySet());
        for (var y : heights) {
            var previous = known.get(y);
            var cells = latest.getOrDefault(y, Map.of());
            if (previous != null && previous.cells() == cells) {
                continue;
            }
            var changes = new HashMap<Integer, IViewChange>();
            var old = previous == null ? Map.<Integer, ViewCell>of() : previous.cells();
            old.forEach((index, cell) -> {
                if (!cells.containsKey(index)) {
                    changes.put(index, new ViewCell(cell.instance(), cell.revision(), -1, -1, cell.instance(), 0, 0));
                }
            });
            cells.forEach((index, cell) -> {
                var before = old.get(index);
                if (!cell.equals(before)) {
                    boolean replay = !active || previous == null
                            || before != null && before.revision() == cell.revision();
                    var next = replay ? cell.steady() : cell;
                    if (before != null && before.instance().equals(cell.instance()) && (cell.detail() < 0
                            || before.detail() >= 0 && before.part().equals(cell.part()))) {
                        changes.put(index, new IViewChange.Update(next.revision(), next.base(), next.detail(),
                                next.radians(), next.ticks(), next.extraA(), next.extraB()));
                    } else {
                        changes.put(index, next);
                    }
                }
            });
            if (!changes.isEmpty()) {
                long base = previous == null ? 0 : previous.sequence();
                channel.send(player, new IViewPacket.Layer(token, ++sequence, chunk.x(), y, chunk.z(), base, changes));
                if (cells.isEmpty()) {
                    known.remove(y);
                } else {
                    known.put(y, new Sent(sequence, cells));
                }
            }
        }
    }
}
