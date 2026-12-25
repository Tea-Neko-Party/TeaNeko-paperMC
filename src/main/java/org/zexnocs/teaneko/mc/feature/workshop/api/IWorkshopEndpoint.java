package org.zexnocs.teaneko.mc.feature.workshop.api;

import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;

/**
 * 单笔玩家或容器交付。适配器负责在原拥有域验权，保护端点，等真实执行退出及原生写者确认。
 * 观察者取消不能抢先完成这些阶段。结果不明时异常结束并保留保护，不能返回空证明。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IWorkshopEndpoint {
    /** @return 试装时封存的端点、存储单元和原版业务回执 */
    Delivery.Target target();

    /**
     * @param ticket 仅能保存前像的预留票
     * @param valid 在目标域重新核对本次加载与授权
     * @return 已持久的前像，确定未动槽时可为空
     */
    CompletionStage<Optional<Delivery.Proof>> capture(Delivery.Ticket ticket, BooleanSupplier valid);

    /**
     * @param permit 持久授权完成后，在原拥有域写第一槽前认领一次
     * @return 已持久的后像，仅在确证没有后像且未改槽或已完整回滚时可为空
     */
    CompletionStage<Optional<Delivery.Proof>> apply(Delivery.Permit permit);

    /**
     * 仅在事务已有明确终态后按原票解除限制。未持有该票时不影响其他占用。
     *
     * @param ticket 原预留票
     * @param status 成交或明确拒绝
     * @return 占用和必要的续行均已处理
     */
    CompletionStage<Void> release(Delivery.Ticket ticket, Transfer.Status status);
}
