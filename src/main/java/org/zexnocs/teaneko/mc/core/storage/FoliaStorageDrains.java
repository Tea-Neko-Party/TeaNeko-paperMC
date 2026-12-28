package org.zexnocs.teaneko.mc.core.storage;

import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 一轮插件共享一次原生停服接管。首次登记时接通引导，之后的模块加入同一次排空。
 * 超时、原生未决检查、Global 续行与批准次数仍由引导裁定。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaStorageDrains {
    private final IFoliaStorageBridge bridge;
    private final Function<Runnable, CompletionStage<Void>> global;
    private final Map<Class<? extends ITeaNekoInitializer>, Participant> participants = new LinkedHashMap<>();
    private boolean stopping;

    FoliaStorageDrains(IFoliaStorageBridge bridge, Function<Runnable, CompletionStage<Void>> global) {
        this.bridge = bridge;
        this.global = global;
    }

    /** 登记和关准入互斥。引导拒绝本轮接管时不能留下已登记的假象。 */
    synchronized void register(Class<? extends ITeaNekoInitializer> owner,
                               Supplier<? extends CompletionStage<Void>> drain, Runnable approved) {
        if (stopping) {
            throw new IllegalStateException("停服期间不能加入新的存储写入方。");
        }
        var participant = new Participant(Objects.requireNonNull(drain), Objects.requireNonNull(approved));
        if (participants.putIfAbsent(Objects.requireNonNull(owner), participant) != null) {
            throw new IllegalStateException("重复登记停服排空入口：" + owner.getName());
        }
        if (participants.size() == 1) {
            try {
                bridge.register(this::drain, this::approve, global);
            } catch (RuntimeException | Error failure) {
                participants.remove(owner);
                throw failure;
            }
        }
    }

    /** 在请求线程逐个同步封住入口。即便某一方同步失败，其他写者也必须关门并实际退场。 */
    private CompletionStage<Void> drain() {
        List<Participant> snapshot;
        synchronized (this) {
            stopping = true;
            snapshot = List.copyOf(participants.values());
        }
        var results = new CompletableFuture<?>[snapshot.size()];
        for (int i = 0; i < snapshot.size(); i++) {
            try {
                results[i] = snapshot.get(i).drain().get().toCompletableFuture();
            } catch (Throwable failure) {
                results[i] = CompletableFuture.failedFuture(failure);
            }
        }
        return CompletableFuture.allOf(results).minimalCompletionStage();
    }

    /** 仅在本轮全部成功、且引导赢得最终续行权后才会进入。此时成员表已封闭。 */
    private void approve() {
        participants.values().forEach(participant -> participant.approved().run());
    }

    /**
     * 一个实际写入方的关准入入口与成功通知。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Participant(Supplier<? extends CompletionStage<Void>> drain, Runnable approved) {
    }
}
