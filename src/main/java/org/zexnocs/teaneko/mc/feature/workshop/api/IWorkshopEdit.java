package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.jspecify.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * 一笔按主人串行的操作。仅供本次异步回调逐步编排，不得缓存、并发使用或嵌套提交。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IWorkshopEdit {
    /** @return 本次请求的唯一编号 */
    UUID opId();

    /**
     * 在枚举候选前绑定同主机器的加载集合，包括报价时尚不在线的来源。
     *
     * @return 已完成启动补扫且加载集合仍有效，失败则整笔撤销
     */
    boolean requireLoadedSet();

    /**
     * 为旧窗口或预览绑定前提，提交前再次核对。
     *
     * @param ref 同主实例
     * @param revision 预期修订
     * @param online 是否要求同一加载代次
     * @return 当前是否允许继续，失败使整笔操作失效
     */
    boolean require(MachineRef ref, long revision, boolean online);

    /**
     * @param ref 机器实例
     * @param key 模块独占的记录键
     * @param type 状态类型
     * @param initial 首次缺失时的空状态，损坏的记录不会回退为空
     * @return 已登记前提的状态，含本笔先前修改
     */
    <T> T read(MachineRef ref, String key, Class<T> type, T initial);

    /**
     * @param ref 机器实例
     * @param key 模块独占的记录键
     * @param value 提交后发布的不可变状态
     */
    void write(MachineRef ref, String key, Object value);

    /**
     * 即使目前没有产物，这台机器的加载代次、修订和下一结算时间也约束本笔提交。
     *
     * @param ref 生产机器
     * @return 当前可取得的确定产品，无货、离线或不可取时为空
     */
    Transfer.@Nullable Offer offer(MachineRef ref);

    /**
     * @param offer 之前取得的产品报价
     * @param amount 本笔接收端的实际接纳量
     * @return 是否能在本笔中扣除准确件数，失败整笔撤销
     */
    boolean take(Transfer.Offer offer, int amount);

    /**
     * @param slot 玩家储物槽，不含装备、副手和光标
     * @param sample 指定物品样品
     * @param expectedCount 选中时该槽的原始总数，排队期间变化须重新选物
     * @param max 本次存入上限
     * @return 可实扣件数，扣款前必须把同量加入机器
     */
    CompletionStage<Integer> deposit(int slot, StackSample sample, int expectedCount, int max);

    /**
     * @param sample 待交付样品
     * @param max 本次取货上限
     * @return 背包可接纳的件数，实际交付前必须从机器保留同量
     */
    CompletionStage<Integer> withdraw(StackSample sample, int max);

    /**
     * 登记箱桶交付。写入执行凭据后才调用一次外部操作。
     *
     * @param plan 目标现场准备的改槽计划
     * @param execute 回到目标域核对并执行，不得捕获活方块、库存、物品
     */
    void external(Transfer.Plan plan, Supplier<CompletionStage<Transfer.Status>> execute);
}
