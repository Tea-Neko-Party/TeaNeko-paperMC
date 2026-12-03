package org.zexnocs.teaneko.core.actuator.timer;

/**
 * 在一次观察时计算可处理的完整周期数，按实际完成量推进结算时间。
 * 调用方选择时钟及其单位，并保存返回的结算时间，供下次观察使用。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class ElapsedPeriods {
    private final long checkpoint;
    private final long period;
    private final int available;

    /**
     * 创建一次结算窗口。时钟回拨期间没有到期周期，已保存的结算时间保持原值。
     *
     * @param checkpoint 上次完成的周期边界，首次使用时为起算时间
     * @param now 同一时钟本次的观测值
     * @param period 每个周期的长度，与时钟单位一致
     * @param maxPeriods 本次最多可处理的周期数
     * @throws IllegalArgumentException 时钟值或限额为负数，或周期小于一时抛出
     */
    public ElapsedPeriods(long checkpoint, long now, long period, int maxPeriods) {
        if (checkpoint < 0 || now < 0) {
            throw new IllegalArgumentException("结算时间和观测时间必须为非负数。");
        }
        if (period <= 0 || maxPeriods < 0) {
            throw new IllegalArgumentException("结算周期必须为正数，单次限额不能为负数。");
        }
        this.checkpoint = checkpoint;
        this.period = period;
        this.available = (int) Math.min(maxPeriods, Math.max(0L, now - checkpoint) / period);
    }

    /** @return 本次限额内已经到期的完整周期数 */
    public int available() {
        return available;
    }

    /**
     * 计算应保存的周期边界，未处理的整周期与不足一周期的余量均保留。
     *
     * @param completed 业务实际完成的周期数
     * @return 下次结算使用的时间
     * @throws IllegalArgumentException 实际完成量不在零与本次可用周期数之间时抛出
     */
    public long checkpointAfter(int completed) {
        if (completed < 0 || completed > available) {
            throw new IllegalArgumentException("完成的周期数超出本次可结算范围：" + completed);
        }
        return checkpoint + period * completed;
    }
}
