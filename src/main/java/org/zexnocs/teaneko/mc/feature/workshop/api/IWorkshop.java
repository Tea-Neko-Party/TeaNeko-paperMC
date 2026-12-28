package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * 机器目录、实存视图和单一业务提交入口。菜单、物流和生产读取同一份已提交状态。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
public interface IWorkshop {
    /** @return 仅供方块定义转发现场事件的生命周期入口 */
    IWorkshopSites sites();

    /**
     * @param owner 放置者
     * @return 当前登记的该玩家机器，含离线实例
     */
    List<MachineRef> machines(UUID owner);

    /** @return 位置登记的当前实例，不存在时为空 */
    @Nullable MachineRef at(FoliaBlockPosition position);

    /** @return 对应放置实例，已拆除或不存在时为空 */
    @Nullable MachineRef find(UUID instanceId);

    /** @return 当前是否已通过同代加载和身份核查 */
    boolean online(MachineRef ref);

    /**
     * 只用于核对本次预览与提交之间的连续加载，不持久化，也不计入请求身份。
     *
     * @param ref 机器实例
     * @return 当前加载代次，负值表示已失效
     */
    long loadEpoch(MachineRef ref);

    /** @return 目录已恢复且启动时的全部已加载区块已补扫，未定品的汇收可开始比较来源 */
    boolean ready();

    /** @return 是否有未决操作、身份冲突或恢复尚未完成 */
    boolean pending(MachineRef ref);

    /** @return 实例的当前修订，已失效返回负值 */
    long revision(MachineRef ref);

    /**
     * @param ref 机器实例
     * @param key 机器下的状态键
     * @param type 保存的不可变状态类型
     * @param initial 仅无该字段时使用
     * @return 已提交的状态快照
     */
    <T> T read(MachineRef ref, String key, Class<T> type, T initial);

    /** @return 在线生产机器可交付的产品，无货或身份未决时为空 */
    Transfer.@Nullable Offer offer(MachineRef ref);

    /**
     * 方块截止唤醒。只推进已登记且仍在线的实物，重复通知不会重复结算。
     * @param ref 需要核对到期的生产机器
     */
    void advance(MachineRef ref);

    /** 在玩家实体域验证本人、实际入口和距离。 */
    boolean authorized(Player player, MachineRef entry);

    /**
     * @param entry 自动操作的入口机器
     * @param request 首次确认时固定的请求，重试时复用
     * @param work 计算实交量并登记同笔写入，零表示不执行
     * @return 真实交付回执或待核状态。未开放、在途已满或停写查无原号时，以
     *         {@link java.util.concurrent.RejectedExecutionException} 异常完成，不能据此推断原号未成交
     */
    CompletionStage<Transfer> submit(MachineRef entry, WorkshopRequest request,
                                     Function<IWorkshopEdit, CompletionStage<Integer>> work);

    /**
     * @param entry 玩家实际操作的机器
     * @param actor 含本次连接的玩家引用
     * @param request 首次确认时固定的请求，重试时复用
     * @param work 计算实交量并登记同笔写入，零表示不执行
     * @return 复核连接、入口和现场后的交付结果。失去查询资格或未获准入时，以
     *         {@link java.util.concurrent.RejectedExecutionException} 异常完成，不泄露原号状态，不改用新号重发
     */
    CompletionStage<Transfer> submit(MachineRef entry, FoliaOnlinePlayerRef actor, WorkshopRequest request,
                                     Function<IWorkshopEdit, CompletionStage<Integer>> work);

    /**
     * 在停服请求内同步停止接收写入，等待已受理操作的真实写者和终态。重复请求共享结果。
     *
     * @return 完成后允许引导继续停服，异常时必须走故障路径
     */
    CompletionStage<Void> drain();
}
