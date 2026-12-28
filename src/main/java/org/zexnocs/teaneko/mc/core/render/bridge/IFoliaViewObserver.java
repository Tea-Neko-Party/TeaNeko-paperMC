package org.zexnocs.teaneko.mc.core.render.bridge;

/**
 * 每次订阅只服务一个连接代次和世界。网络线程只可查询内存快照、记录不可变信息及投递任务。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.3.2
 * @version MC-1.10.0
 */
public interface IFoliaViewObserver {
    /** @param available 本次连接的原版包已加载或自带资源已通过协商，失效时为假 */
    void ready(boolean available);

    /**
     * 原生配对已写入且可安全接替时订阅。解绑由引导直接回收，旧票据不能复用。
     *
     * @param track 一次可投影的原生跟踪
     * @param active 是否接受姿势
     */
    default void mannequin(FoliaNpcTrack track, boolean active) {
    }

    /**
     * @param x 区块横坐标
     * @param z 区块纵坐标
     * @param visible 区块发送或移除包已成功写入
     */
    void chunk(int x, int z, boolean visible);

    /**
     * 已可见的完整区块再次成功写入，客户端此前收到的局部外观可能已被覆盖。
     *
     * @param x 区块横坐标
     * @param z 区块纵坐标
     */
    default void chunkResent(int x, int z) {
    }

    /**
     * 仅在本次连接已收到的区块内，按内存快照判断原版玻璃更新能否直接替换。不得访问玩家或世界。
     *
     * @param x 方块横坐标
     * @param y 方块高度
     * @param z 方块纵坐标
     * @return 本连接应将该格玻璃显示为不含水的屏障
     */
    default boolean hideGlass(int x, int y, int z) {
        return false;
    }

    /** 玩家重建世界视图，旧的客户端对象已失效。 */
    void reset();

    /** 连接已断开，取消该代次的任务并释放订阅。 */
    void disconnected();
}
