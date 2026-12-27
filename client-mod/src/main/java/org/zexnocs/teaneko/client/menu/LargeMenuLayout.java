package org.zexnocs.teaneko.client.menu;

import org.jspecify.annotations.Nullable;

import static org.zexnocs.teaneko.view.ILargeMenuPacket.COLUMNS;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.MIN_ROWS;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.ROWS;

/**
 * 按界面缩放后的逻辑像素计算巨型箱子的网格和滚动条。绘制与命中共用同一套边界。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
record LargeMenuLayout(int left, int top, int pitch, int rows, boolean searchable) {
    static final int TRACK_WIDTH = 10;
    private static final int MIN_PITCH = 20;
    private static final int SEARCH_HEIGHT = 26;

    /** @return 至少能清晰展示五行的布局，空间不足时交回原版分页 */
    static @Nullable LargeMenuLayout fit(int width, int height, boolean searchable) {
        int space = height - 58 - (searchable ? SEARCH_HEIGHT : 0) - 12;
        int rows = Math.clamp(space / 26, MIN_ROWS, ROWS);
        int pitch = Math.min(28, Math.min((width - 52) / COLUMNS, space / rows));
        if (pitch < MIN_PITCH) {
            return null;
        }
        int left = (width - pitch * COLUMNS - 40) / 2;
        int top = (height - pitch * rows - 58 - (searchable ? SEARCH_HEIGHT : 0)) / 2;
        return new LargeMenuLayout(left, top, pitch, rows, searchable);
    }

    int right() {
        return left + pitch * COLUMNS + 40;
    }

    int bottom() {
        return gridY() + pitch * rows + 28;
    }

    int gridX() {
        return left + 12;
    }

    int gridY() {
        return top + 30 + (searchable ? SEARCH_HEIGHT : 0);
    }

    int trackX() {
        return gridX() + pitch * COLUMNS + 6;
    }

    /** @return 只包含完整格子内部的帧内下标，空隙或面板外为 -1 */
    int slot(double x, double y) {
        double dx = x - gridX();
        double dy = y - gridY();
        if (dx < 0 || dy < 0 || dx >= pitch * COLUMNS || dy >= pitch * rows
                || dx % pitch < 1 || dx % pitch >= pitch - 1 || dy % pitch < 1 || dy % pitch >= pitch - 1) {
            return -1;
        }
        return (int) dy / pitch * COLUMNS + (int) dx / pitch;
    }

    /** @return 最后一屏首项的绝对下标，不足一行的尾部同样可见 */
    int limit(int total) {
        return Math.max(0, Math.ceilDiv(total, COLUMNS) - rows) * COLUMNS;
    }

    int thumbSize(int total) {
        int height = pitch * rows;
        return Math.max(18, height * rows / Math.max(rows, Math.ceilDiv(total, COLUMNS)));
    }

    int thumbY(int total, int offset) {
        return gridY() + (int) Math.round((double) offset * (pitch * rows - thumbSize(total)) /
                Math.max(1, limit(total)));
    }

    /** @return 拖动滑块至指定顶边时对应的整行偏移，滑出轨道后仍可抵达首尾 */
    int dragOffset(int total, double thumbTop) {
        int range = pitch * rows - thumbSize(total);
        if (range == 0) {
            return 0;
        }
        double progress = Math.clamp((thumbTop - gridY()) / range, 0, 1);
        return (int) Math.round(progress * (limit(total) / COLUMNS)) * COLUMNS;
    }
}
