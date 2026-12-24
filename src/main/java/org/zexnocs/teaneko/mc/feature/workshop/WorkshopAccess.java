package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopSites;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * 菜单与物流共用的已提交实存视图。按放置者串行推进和交付，入口代次在排队之前截取。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
final class WorkshopAccess implements IWorkshop {
    private final WorkshopPresence presence;
    private final WorkshopStore store;
    private final WorkshopTransactions transactions;
    private final IWorkshopSites sites;
    private final FoliaExecutionService execution;
    private final ILogger logger;

    WorkshopAccess(WorkshopPresence presence, WorkshopStore store, WorkshopTransactions transactions,
                   IWorkshopSites sites, FoliaExecutionService execution, ILogger logger) {
        this.presence = presence;
        this.store = store;
        this.transactions = transactions;
        this.sites = sites;
        this.execution = execution;
        this.logger = logger;
    }

    @Override
    public IWorkshopSites sites() {
        return sites;
    }

    @Override
    public List<MachineRef> machines(UUID owner) {
        return store.snapshot(owner).values().stream().map(MachineRecord::ref).toList();
    }

    @Override
    public @Nullable MachineRef at(FoliaBlockPosition position) {
        return presence.at(position);
    }

    @Override
    public @Nullable MachineRef find(UUID instanceId) {
        return presence.find(instanceId);
    }

    @Override
    public boolean online(MachineRef ref) {
        return presence.epoch(ref) >= 0;
    }

    @Override
    public boolean ready() {
        return presence.ready();
    }

    @Override
    public boolean pending(MachineRef ref) {
        return !presence.active() || presence.pending(ref);
    }

    @Override
    public long revision(MachineRef ref) {
        var current = store.current(ref);
        return current == null ? -1 : current.revision();
    }

    @Override
    public <T> T read(MachineRef ref, String key, Class<T> type, T initial) {
        var row = store.current(ref);
        if (row == null) {
            throw new IllegalStateException("工坊机器尚未完成登记或已经移除：" + ref);
        }
        return row.read(key, type, initial);
    }

    @Override
    public Transfer.@Nullable Offer offer(MachineRef ref) {
        var row = store.current(ref);
        return row == null || !online(ref) || pending(ref) ? null : WorkshopEdit.product(row);
    }

    @Override
    public boolean authorized(Player player, MachineRef entry) {
        return presence.authorized(player, entry);
    }

    /** 只处理本次载入的通知。迟到或重复的通知按快照判断，不额外落库。 */
    @Override
    public void advance(MachineRef ref) {
        long epoch = presence.epoch(ref);
        if (epoch < 0 || pending(ref)) {
            return;
        }
        store.serial(ref.ownerId(), () -> {
            var current = store.current(ref);
            return current == null || presence.epoch(ref) != epoch || pending(ref)
                    ? completedFuture(null) : transactions.advance(current, epoch);
        }).exceptionally(failure -> {
            if (online(ref) && !(failure instanceof CancellationException)) {
                logger.error("猫猫工坊", "结算到期轮次失败：" + ref, failure);
            }
            return null;
        });
    }

    @Override
    public CompletionStage<Transfer> submit(MachineRef entry, UUID opId,
                                            Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        return enqueue(entry, null, opId, work);
    }

    @Override
    public CompletionStage<Transfer> submit(MachineRef entry, FoliaOnlinePlayerRef actor, UUID opId,
                                            Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        if (actor.connectionId() == null || !entry.ownerId().equals(actor.uuid())) {
            return completedFuture(new Transfer(opId, 0, Transfer.Status.REJECTED));
        }
        return enqueue(entry, actor, opId, work);
    }

    /** 每次先按原号查询已完成或待核的操作，避免重复回调重进改槽程序。 */
    private CompletionStage<Transfer> enqueue(MachineRef entry, @Nullable FoliaOnlinePlayerRef actor, UUID opId,
                                              Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        if (!presence.active()) {
            return completedFuture(new Transfer(opId, 0, Transfer.Status.REJECTED));
        }
        long epoch = presence.epoch(entry);
        return store.serial(entry.ownerId(), () -> {
            var replay = store.previous(entry.ownerId(), opId);
            if (replay != null) {
                return completedFuture(replay);
            }
            var current = store.current(entry);
            if (current == null || epoch < 0 || presence.epoch(entry) != epoch || pending(entry)) {
                return transactions.reject(entry, opId);
            }
            return transactions.advance(current, epoch).thenCompose(ignored -> {
                var row = store.current(entry);
                if (row == null || presence.epoch(entry) != epoch || pending(entry)) {
                    return transactions.reject(entry, opId);
                }
                var edit = transactions.edit(opId, row, actor);
                if (!edit.require(entry, row.revision(), true)) {
                    return transactions.reject(entry, opId);
                }
                return work.apply(edit).thenCompose(amount -> execution.supplyAsync(() ->
                        transactions.commit(edit, entry, actor, amount))).thenCompose(stage -> stage);
            });
        });
    }
}
