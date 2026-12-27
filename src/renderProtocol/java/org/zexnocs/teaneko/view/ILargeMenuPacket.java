package org.zexnocs.teaneko.view;

import java.util.List;
import java.util.UUID;

/**
 * 增强只读箱子的独立双向协议。客户端仅回传本次窗口、帧和可见位置，不传物品或业务标识。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public sealed interface ILargeMenuPacket {
    String CHANNEL = "teaneko:large_menu";
    String MARKER_KEY = "teaneko:large_menu";
    int VERSION = 1;
    int MAX_REQUEST = 512;
    int MAX_BYTES = 30_000;
    int COLUMNS = 12;
    int ROWS = 7;
    int MIN_ROWS = 5;
    int CAPACITY = COLUMNS * ROWS;
    int MAX_QUERY = 48;
    int MAX_KEY_BYTES = 256;
    int MAX_TEXT_BYTES = 384;
    int MAX_LORE = 12;

    /**
     * 客户端在此基础上按实际可见行数限制滚动。
     *
     * @param total 过滤后的条目数
     * @return 最小窗口的末页起点，按整行计算
     */
    static int maxOffset(int total) {
        return Math.max(0, Math.ceilDiv(total, COLUMNS) - MIN_ROWS) * COLUMNS;
    }

    /**
     * 客户端只在本次连接就绪后声明菜单能力。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Hello(UUID nonce) implements ILargeMenuPacket {
    }

    /**
     * 服务端回显本次声明并发出独立于世界渲染的随机挑战。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Challenge(UUID nonce, UUID capability) implements ILargeMenuPacket {
    }

    /**
     * 客户端确认当前连接的挑战。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Ready(UUID capability) implements ILargeMenuPacket {
    }

    /**
     * 在现有箱子的导航书上放置本次窗口的标记，客户端核对原版同步与附加消息。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Offer(UUID capability, UUID session, long revision, int markerSlot) implements ILargeMenuPacket {
        /** @return 导航书上按字符串存储的会话及首帧修订，仅用于比对窗口 */
        public String marker() {
            return session + ":" + revision;
        }
    }

    /**
     * 客户端在同一普通箱子核对标记之后才上报容器号。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Attach(UUID capability, UUID session, long revision, int window) implements ILargeMenuPacket {
    }

    /**
     * 连接挑战、服务端会话和单次修订共同绑定本次原版窗口。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Binding(UUID capability, UUID session, long revision, int window) {
    }

    /**
     * 仅用于绘制的公开图标。空模型表示使用原版材料，不传组件、库存或物品身份。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Icon(String material, String model, int count, String name, List<String> lore, boolean active) {
        public Icon {
            lore = List.copyOf(lore);
        }
    }

    /**
     * 一帧内的连续分片。offset 为首项在过滤结果中的位置，start 为本片在该帧中的起点。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Frame(Binding binding, String title, boolean searchable, String query, boolean back,
                 int total, int offset, int start, List<Icon> icons) implements ILargeMenuPacket {
        public Frame {
            icons = List.copyOf(icons);
        }
    }

    /**
     * 客户端完整安装该帧后才确认，半帧不具备操作资格。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Seen(Binding binding) implements ILargeMenuPacket {
    }

    /**
     * 只滚动当前查询的结果，不允许借此切换查询。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Browse(Binding binding, int offset) implements ILargeMenuPacket {
    }

    /**
     * 仅显式启用搜索的页面接受，清空条件也走同一授权。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Search(Binding binding, String query) implements ILargeMenuPacket {
    }

    /**
     * 指向本帧可见格，下标从零开始，负一仅表示左键返回。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Click(Binding binding, int index, boolean right) implements ILargeMenuPacket {
    }

    /**
     * 客户端退回仍由服务端维护的普通分页。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Release(Binding binding) implements ILargeMenuPacket {
    }

    /**
     * 服务端撤销指定修订及之前的增强界面，不改变其他窗口。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record End(UUID capability, UUID session, long revision) implements ILargeMenuPacket {
    }
}
