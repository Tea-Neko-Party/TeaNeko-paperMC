package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;

/**
 * 一笔按主人串行的操作。仅供本次异步回调逐步编排，不得缓存、并发使用或嵌套提交。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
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
     * 为旧窗口或预览绑定前提，提交前再次核对。修改入口以外的库存必须绑定在线代次。
     *
     * @param ref 同主实例
     * @param revision 预期修订
     * @param online 是否要求同一加载代次
     * @return 当前是否允许继续，失败使整笔操作失效
     */
    boolean require(MachineRef ref, long revision, boolean online);

    /**
     * 登记入口机器在最终现场复验时必须满足的条件。多项条件须全部成立，机器修订仍由 require 绑定。
     *
     * @param check 在机身所在 Region 仅读现场，可重复执行，不得捕获或留存 Bukkit 活对象
     * @throws IllegalStateException 本次操作回调已经结束
     */
    void requireSite(Predicate<Block> check);

    /**
     * 声明现场核验后仍须满足的玩家权限。所有节点均须通过，无原玩家连接时拒绝提交。
     *
     * @param node 非空白的权限节点
     * @throws IllegalArgumentException 权限节点为空白
     * @throws IllegalStateException 本次操作回调已经结束
     */
    void requirePermission(String node);

    /**
     * @param ref 机器实例
     * @param key 模块独占的记录键
     * @param type 状态类型
     * @param initial 首次缺失时的空状态，损坏的记录不会回退为空
     * @return 已登记前提的状态，含本笔先前修改
     */
    <T> T read(MachineRef ref, String key, Class<T> type, T initial);

    /**
     * 同一实例的生产字段可以直接更新，也可以通过 {@link #take} 扣取，二者不能在同一笔中混用。
     * 扣取后再写该字段会使整笔失效，即使写回原值或扣取后的值。其他字段和其他实例不受此限制。
     *
     * @param ref 机器实例
     * @param key 模块独占的记录键
     * @param value 提交后发布的不可变状态
     * @throws IllegalStateException 本次操作回调已经结束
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
     * 按当前有效报价扣取成品。同一笔中每台生产机只能扣取一次，已直接写过其生产字段也不能再扣取。
     * 任何一次扣取失败都会使整笔永久失效。换报价或换机器均不能重试，回调返回正数也不会提交任何机器变更。
     *
     * @param offer 之前取得的产品报价，实例、修订、样品和可取件数必须仍然相符
     * @param amount 本笔接收端的实际接纳量，必须为正且不超过报价
     * @return 本笔是否已按要求暂扣件数，最终结果以整笔回执为准
     * @throws IllegalStateException 本次操作回调已经结束，或生产规则未按报价精确扣减
     */
    boolean take(Transfer.Offer offer, int amount);

    /**
     * 已登记本笔唯一的外部交付，调用方只按返回实量增加机器库存，不再调用 external。
     *
     * @param slot 玩家储物槽，不含装备、副手和光标
     * @param sample 指定物品样品
     * @param expectedCount 选中时该槽的原始总数，排队期间变化须重新选物
     * @param max 本次存入上限
     * @return 可实扣件数，扣款前必须把同量加入机器
     */
    CompletionStage<Integer> deposit(int slot, StackSample sample, int expectedCount, int max);

    /**
     * 按背包实际可接纳量登记外部交付，调用方只扣减同量库存，不再调用 external。
     *
     * @param sample 待交付样品
     * @param max 本次取货上限
     * @return 背包可接纳的件数，实际交付前必须从机器保留同量
     */
    CompletionStage<Integer> withdraw(StackSample sample, int max);

    /**
     * 供原版容器适配器登记唯一的外部交付。写入必须经过持久前像和独立的改槽授权。
     *
     * @param plan 目标现场准备的改槽计划
     * @param endpoint 只携带不可变身份和执行能力，不能捕获活库存或方块
     */
    void external(Transfer.Plan plan, IWorkshopEndpoint endpoint);
}
