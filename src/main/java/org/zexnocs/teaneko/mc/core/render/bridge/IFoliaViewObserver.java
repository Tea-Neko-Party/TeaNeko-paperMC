package org.zexnocs.teaneko.mc.core.render.bridge;

/**
 * 每次订阅只服务一个连接代次和世界。调用可能来自网络线程，接收端只能记录不可变信息并投递任务。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public interface IFoliaViewObserver {
    /** @param available 本次连接已成功加载指定 ID 和摘要的包，或该包已不可用 */
    void ready(boolean available);

    /**
     * @param x 区块横坐标
     * @param z 区块纵坐标
     * @param visible 区块发送或移除包已成功写入
     */
    void chunk(int x, int z, boolean visible);

    /** 玩家重建世界视图，旧的客户端对象已失效。 */
    void reset();

    /** 连接已断开，取消该代次的任务并释放订阅。 */
    void disconnected();
}
