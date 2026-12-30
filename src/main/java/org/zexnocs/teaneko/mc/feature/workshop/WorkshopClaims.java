package org.zexnocs.teaneko.mc.feature.workshop;

import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * 拆机前检验工具和单件样品。退役提交后只凭本人的返还记录尝试一次交付，
 * 背包不足、连接失效或明确未改槽时保留原记录，供本人另行领取。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@Service
public final class WorkshopClaims {
    public static final String PERMISSION = "teaneko.command.nekoreturn";
    private static final String EMPTY = "workshop.return.empty";
    private static final String BUSY = "workshop.return.busy";
    private static final String PENDING = "workshop.return.pending";
    private static final String PAID = "workshop.return.paid";
    private static final String UNCERTAIN = "workshop.return.uncertain";
    private final WorkshopStore store;
    private final WorkshopPresence presence;
    private final WorkshopTransactions transactions;
    private final FoliaExecutionService execution;
    private final IFoliaItemRegistry items;
    private final PlayerSlots players;
    private final ILogger logger;
    private final FoliaMessages messages;

    WorkshopClaims(WorkshopStore store, WorkshopPresence presence, WorkshopTransactions transactions,
                   FoliaExecutionService execution, IFoliaItemRegistry items, PlayerSlots players, ILogger logger,
                   @Value("${teaneko.mc.data-directory}") String directory) {
        this.store = store;
        this.presence = presence;
        this.transactions = transactions;
        this.execution = execution;
        this.items = items;
        this.players = players;
        this.logger = logger;
        messages = FoliaMessages.load(Path.of(directory), "workshop-return");
    }

    /** 只认当前主手的正式扳手，损坏的物品身份没有拆机权限。 */
    boolean wrench(Player player) {
        try {
            return items.keyOf(player.getInventory().getItemInMainHand()).filter(WorkshopWrench.KEY::equals).isPresent();
        } catch (IllegalArgumentException damaged) {
            return false;
        }
    }

    /** 实物还在时先做一次完整编解码，不能在拆机后才发现样品无法还原。 */
    StackSample sample(NamespacedKey type) {
        var registered = items.create(type, 1);
        var sample = StackSample.of(registered);
        var decoded = sample.item(1);
        if (items.keyOf(decoded).filter(type::equals).isEmpty() || !decoded.isSimilar(registered)) {
            throw new IllegalStateException("拆机返还样品与注册物品不符：" + type);
        }
        return sample;
    }

    /** 拆前与返包用同一储物槽试装规则，允许已有同品堆再容纳一件。 */
    boolean fits(Player actor, StackSample sample) {
        return players.withdraw(actor, sample, 1) != null;
    }

    /** 原区块在退役结案前卸载时，只通知拆机当时的连接。 */
    void verifying(FoliaOnlinePlayerRef actor) {
        notifyPlayer(actor, null, completedFuture("workshop.return.verifying"));
    }

    /** 退出退役队列后只尝试对应原号。手动领取若已先到，自动回调不改领另一笔也不重复提示。 */
    void claim(FoliaOnlinePlayerRef actor, UUID removal) {
        notifyPlayer(actor, removal, attempt(actor, removal));
    }

    /** 提示不参与结案，玩家离线或调度已经关闭都不能反向改变拆机结果。 */
    private void notifyPlayer(FoliaOnlinePlayerRef actor, @Nullable UUID removal, CompletionStage<String> result) {
        result.thenCompose(key -> {
            if (EMPTY.equals(key) || PAID.equals(key)) {
                return completedFuture(null);
            }
            return execution.runForPlayer(actor, player -> {
                if (!PENDING.equals(key) || store.available(actor.uuid(), removal) != null) {
                    player.sendMessage(Component.text(messages.text(key)));
                }
            });
        }).exceptionally(error -> {
            if (!(TaskFuture.unwrapException(error) instanceof CancellationException)) {
                logger.error("猫猫工坊", "拆机返还提示未能送达。" + (removal == null ? "" : "退役号 " + removal), error);
            }
            return null;
        });
    }

    /**
     * @param actor 指令发送者本次登录的引用
     * @return 本次只领取一笔，返回可直接回复给本人的结果
     */
    public CompletionStage<String> claim(FoliaOnlinePlayerRef actor) {
        return attempt(actor, null).thenApply(messages::text);
    }

    /** 入队前取票。取消消息或指令观察不应取消已受理的写者，也不能使同主队尾提前退出。 */
    private CompletionStage<String> attempt(FoliaOnlinePlayerRef actor, @Nullable UUID removal) {
        if (actor.connectionId() == null || !presence.active()) {
            return completedFuture(BUSY);
        }
        var operation = UUID.randomUUID();
        var admitted = store.writers().admit(() -> {
            var writer = store.writers().enter("拆机返还", operation);
            if (writer == null) {
                return completedFuture(BUSY);
            }
            CompletionStage<String> delivery;
            try {
                delivery = store.serial(actor.uuid(), () -> collect(actor, removal, operation));
            } catch (RuntimeException failure) {
                delivery = CompletableFuture.failedStage(failure);
            } catch (Error failure) {
                writer.fail(failure);
                throw failure;
            }
            return delivery.handle((key, failure) -> {
                if (failure != null) {
                    writer.fail(failure);
                    logger.error("猫猫工坊", "拆机返还未能完成，领取号 " + operation, failure);
                    return UNCERTAIN;
                }
                writer.close();
                return key;
            });
        });
        return admitted == null ? completedFuture(BUSY) : admitted;
    }

    /** 在同主队列内选取并复核原文。直到真实交付结案才释放队尾，不要求已退役的实物或原区块在线。 */
    private CompletionStage<String> collect(FoliaOnlinePlayerRef actor, @Nullable UUID removal, UUID operation) {
        if (!store.writers().accepting()) {
            return completedFuture(BUSY);
        }
        var receipt = store.available(actor.uuid(), removal);
        if (receipt == null) {
            return completedFuture(removal == null && store.hasQuarantined(actor.uuid()) ? UNCERTAIN : EMPTY);
        }
        var sample = Objects.requireNonNull(receipt.sample(), "拆机返还记录缺少生存样品。");
        Predicate<Player> eligible = player -> player.isOnline() && !player.isDead()
                && player.getGameMode() == GameMode.SURVIVAL && receipt.actor().equals(player.getUniqueId())
                && (removal != null || player.hasPermission(PERMISSION));
        return execution.<Supplier<CompletionStage<String>>>supplyForPlayer(actor, player -> {
            if (!eligible.test(player)) {
                return () -> completedFuture(PENDING);
            }
            if (!compatible(receipt, sample)) {
                return () -> {
                    store.quarantine(receipt);
                    return removal == null ? collect(actor, null, operation) : completedFuture(UNCERTAIN);
                };
            }
            var plan = players.withdraw(player, sample, 1);
            if (plan == null) {
                return () -> completedFuture(PENDING);
            }
            var endpoint = players.endpoint(player, actor, operation, plan, eligible);
            return () -> deliver(receipt, operation, plan, endpoint);
        }).exceptionally(error -> {
            if (TaskFuture.unwrapException(error) instanceof CancellationException) {
                return () -> completedFuture(PENDING);
            }
            throw new IllegalStateException("拆机返还试装失败，退役号 " + receipt.removal(), error);
        }).thenComposeAsync(Supplier::get, store.workers());
    }

    /**
     * 旧样品保留拆机时的名称、说明和其他组件。只隔离无法还原或失去原身份的样品，
     * 注册表停用、端点及存储异常仍按写者故障处理。
     */
    private boolean compatible(WorkshopReturn receipt, StackSample sample) {
        ItemStack decoded;
        try {
            decoded = sample.item(1);
        } catch (RuntimeException invalid) {
            // #31 解压 NBT 失败会用普通 RuntimeException 包装 IOException。隔离范围仅为原样解码。
            logger.error("猫猫工坊", "拆机返还样品无法还原，需核对退役号 " + receipt.removal(), invalid);
            return false;
        }
        try {
            if (items.keyOf(decoded).filter(receipt.ref().type()::equals).isPresent()) {
                return true;
            }
            logger.error("猫猫工坊", "拆机返还样品与原机型不符，需核对退役号 " + receipt.removal());
        } catch (IllegalArgumentException invalid) {
            logger.error("猫猫工坊", "拆机返还样品身份失效，需核对退役号 " + receipt.removal(), invalid);
        }
        return false;
    }

    /** 玩家域只交回计划和端点。在同主队列内提交原样交付，交付票产生后不再改选待领行。 */
    private CompletionStage<String> deliver(WorkshopReturn receipt, UUID operation, Transfer.Plan plan,
                                            IWorkshopEndpoint endpoint) {
        if (!store.writers().accepting()) {
            return completedFuture(PENDING);
        }
        var identity = new WorkshopJournal.Identity(receipt.actor(), receipt.actor(), receipt.ref().instanceId(),
                false, receipt.request(operation));
        var batch = new WorkshopStore.Batch(identity, Map.of(), Map.of(), null);
        var delivery = transactions.deliver(batch, endpoint, plan,
                () -> completedFuture(presence.active()),
                () -> receipt.equals(store.available(receipt.actor(), receipt.removal())));
        if (delivery == null) {
            return completedFuture(PENDING);
        }
        return delivery.thenApply(result -> switch (result.status()) {
            case COMMITTED -> PAID;
            case REJECTED -> PENDING;
            case UNCERTAIN -> UNCERTAIN;
        });
    }
}
