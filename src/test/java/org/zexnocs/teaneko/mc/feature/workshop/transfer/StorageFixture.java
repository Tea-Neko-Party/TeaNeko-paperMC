package org.zexnocs.teaneko.mc.feature.workshop.transfer;

import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.COMMITTED;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.REJECTED;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.UNCERTAIN;

/**
 * 玩家和容器端点共用的原生桥夹具。只替代磁盘和事务时序，实体域或区域域内的改槽始终由真实端点执行。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class StorageFixture {
    public final FoliaStorageService storage = mock(FoliaStorageService.class);
    public final IFoliaStorageBridge bridge = mock(IFoliaStorageBridge.class);
    private final UUID archive = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final AtomicLong sequence = new AtomicLong();
    private final ConcurrentHashMap<String, Long> committed = new ConcurrentHashMap<>();

    /** 未特别指定时前后像均直接完成，测试可单独替换各阶段为尚未结束的写者。 */
    public StorageFixture() {
        when(storage.available()).thenReturn(true);
        when(storage.bridge()).thenReturn(bridge);
        when(storage.archive()).thenReturn(archive);
        when(storage.run()).thenReturn(run);
        when(bridge.archive()).thenReturn(archive);
        when(bridge.run()).thenReturn(run);
        when(bridge.player(any(UUID.class), anyString())).thenAnswer(call -> {
            String unit = "player/" + call.getArgument(0);
            return new FoliaStorageRequest.Target(unit, unit + "#" + call.getArgument(1));
        });
        when(bridge.container(any(UUID.class), anyInt(), anyInt(), anyInt(), anyString(), anyString(), anyString(),
                anyString())).thenAnswer(call -> {
            int x = call.getArgument(1);
            int z = call.getArgument(3);
            String unit = "chunk/" + call.getArgument(0) + "/" + (x >> 4) + "/" + (z >> 4);
            var identity = new StringBuilder(unit);
            for (int index = 1; index < 8; index++) {
                identity.append('#').append(call.getArgument(index, Object.class));
            }
            return new FoliaStorageRequest.Target(unit, identity.toString());
        });
        when(bridge.capture(any(FoliaStorageRequest.class))).thenAnswer(call ->
                completedFuture(Optional.of(before(call.getArgument(0)))));
        when(bridge.apply(any(FoliaStorageFact.class), any(BooleanSupplier.class))).thenAnswer(call -> {
            BooleanSupplier action = call.getArgument(1);
            return completedFuture(action.getAsBoolean() ? Optional.of(after(call.getArgument(0))) : Optional.empty());
        });
        when(bridge.release(anyString(), any(UUID.class))).thenReturn(completedFuture(null));
    }

    /**
     * @param endpoint 已封存原回执的端点
     * @param opId 本次操作号
     * @param plan 原始试装
     * @return 与本次试装和实际目标绑定的唯一票据
     */
    public Delivery.Ticket ticket(IWorkshopEndpoint endpoint, UUID opId, Transfer.Plan plan) {
        var target = endpoint.target();
        return new Delivery.Ticket(archive, run, opId, UUID.randomUUID(), sequence.incrementAndGet(),
                committed.getOrDefault(target.unit(), 0L), target, plan);
    }

    /**
     * 只在明确结案后调用端点释放。未确认的原生写入留给恢复处理，不能降格为拒绝。
     *
     * @param endpoint 执行取证、改槽和释放的实际端点
     * @param opId 本次操作号
     * @param plan 原始试装
     * @return 业务端实际观察到的交付结果
     */
    public CompletionStage<Transfer.Status> deliver(IWorkshopEndpoint endpoint, UUID opId, Transfer.Plan plan) {
        var ticket = ticket(endpoint, opId, plan);
        return completedFuture(ticket).thenCompose(value -> endpoint.capture(value, () -> true))
                .thenCompose(before -> {
                    if (before.isEmpty()) {
                        return completedFuture(REJECTED);
                    }
                    var proof = before.get();
                    if (!proof.ticket().equals(ticket)) {
                        throw new IllegalStateException("原生写者提供了其他票的前像。");
                    }
                    var permit = new Delivery.Permit(proof, () -> true);
                    return endpoint.apply(permit).thenApply(after -> {
                        if (after.isEmpty()) {
                            return REJECTED;
                        }
                        var written = after.get();
                        if (!permit.claimed() || !written.ticket().equals(ticket)
                                || written.phase() != Delivery.Phase.AFTER
                                || written.generation() <= proof.generation()
                                || !written.before().equals(proof.before()) || !written.after().equals(proof.after())) {
                            throw new IllegalStateException("原生写者未提供本票的完整后像。");
                        }
                        committed.put(ticket.target().unit(), ticket.sequence());
                        return COMMITTED;
                    });
                })
                .thenCompose(status -> endpoint.release(ticket, status).thenApply(ignored -> status))
                .exceptionally(failure -> UNCERTAIN);
    }

    /**
     * @param request 真实端点交给原生桥的请求
     * @return 保留原请求身份、回执和逐槽原文的测试前像
     */
    public static FoliaStorageFact before(FoliaStorageRequest request) {
        var target = request.target();
        var slots = request.sample() + request.slots();
        return new FoliaStorageFact(request.archive(), request.run(), request.opId(), request.token(),
                request.sequence(), request.previous(), target.unit(), request.endpoint(), target.identity(),
                request.beforeReceipt(), request.afterReceipt(), false, request.sequence() * 2,
                "前像" + slots, "后像" + slots, true);
    }

    /**
     * @param before 已签发的测试前像
     * @return 与前像逐字段对应的下一代证明
     */
    public static FoliaStorageFact after(FoliaStorageFact before) {
        return new FoliaStorageFact(before.archive(), before.run(), before.opId(), before.token(),
                before.sequence(), before.previous(), before.unit(), before.endpoint(), before.identity(),
                before.beforeReceipt(), before.afterReceipt(), true, before.generation() + 1,
                before.before(), before.after(), true);
    }
}
