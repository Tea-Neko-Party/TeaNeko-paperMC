package org.zexnocs.teaneko.view;

import java.util.Map;
import java.util.UUID;

/**
 * 原版组合之外的可选外观通道。单包最多一层 256 格，客户端上行只有协商、停用和区块纠偏。
 * 不接受实物状态或操作请求。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
public sealed interface IViewPacket {
    String CHANNEL = "teaneko:view";
    int VERSION = 3;
    int MAX_REQUEST = 42;
    int MAX_BYTES = 64 + 58 * 256;

    /** @return 客户端首次请求号或服务端签发的本轮连接号 */
    long token();

    /**
     * 客户端主动声明已加载的目录。每次切换世界或资源重载均使用新请求号。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Hello(long token, String digest) implements IViewPacket {
        public Hello {
            if (!digest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("外观目录摘要无效。");
            }
        }
    }

    /**
     * 服务端按登录代次、世界和本轮请求建立独立会话。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Begin(long token, long request, UUID world) implements IViewPacket {
    }

    /**
     * 双向控制。首批传输结束后客户端才能确认就绪，服务器撤下展示后才允许绘制。
     * OUTLINE 只订阅状态，不接管展示。末尾追加，保留旧版四种动作的线序。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.4.0
     * @version MC-1.8.0
     */
    enum Action {
        FENCE, READY, ACTIVATE, STOP, OUTLINE
    }

    /**
     * 仅作用于本轮外观会话。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Signal(long token, Action action) implements IViewPacket {
    }

    /**
     * 客户端发现基准缺失时只能申请重发仍在可见范围内的区块。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Repair(long token, int x, int z) implements IViewPacket {
    }

    /**
     * 撤销区块内所有高度及其本地缓存。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Forget(long token, long sequence, int x, int z) implements IViewPacket {
        public Forget {
            if (sequence <= 0) {
                throw new IllegalArgumentException("区块撤销序号无效。");
            }
        }
    }

    /**
     * 一次同高批量变更。每格键为区块内 Z × 16 + X。基准为零时完整替换该层。
     * 同一会话内所有层共用递增序号，每层只依赖该层上一次实际下发的序号。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Layer(long token, long sequence, int x, int y, int z, long previous,
                 Map<Integer, ? extends IViewChange> changes) implements IViewPacket {
        public Layer {
            if (previous < 0 || sequence <= previous || changes.isEmpty() || changes.size() > 256) {
                throw new IllegalArgumentException("区块外观基准或条目数无效。");
            }
            changes = Map.copyOf(changes);
            for (var entry : changes.entrySet()) {
                var cell = entry.getValue();
                if ((entry.getKey() & ~255) != 0 || previous == 0
                        && (cell instanceof IViewChange.Update || cell.base() < 0 || cell.ticks() != 0)) {
                    throw new IllegalArgumentException("区块位置越界或完整快照中含有相对更新、移除或动画。");
                }
            }
        }
    }
}
