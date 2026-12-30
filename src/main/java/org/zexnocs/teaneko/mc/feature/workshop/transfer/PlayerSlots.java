package org.zexnocs.teaneko.mc.feature.workshop.transfer;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 工坊与玩家背包之间的同步改槽端点。所有操作只在当前登录的玩家实体域执行。
 * 调用方负责串行认领执行许可、保留机器库存和最终结算，现场回执不能证明玩家文件已经存盘。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Service
public final class PlayerSlots {
    private static final int OFF_HAND = 40;
    private final ILogger logger;
    private final FoliaExecutionService execution;
    private final FoliaStorageService storage;

    /**
     * @param logger 记录需要核账的交付
     * @param execution 本轮玩家实体域
     * @param storage 接管实际玩家文件的同版引导
     */
    public PlayerSlots(ILogger logger, FoliaExecutionService execution, FoliaStorageService storage) {
        this.logger = logger;
        this.execution = execution;
        this.storage = storage;
    }

    /**
     * 向机器存入时仅从玩家选定的储物槽扣除，不能转用背包中另一叠同品物品。
     *
     * @param player 当前玩家
     * @param index 储物槽序号
     * @param sample 已获准存入的品样
     * @param expectedCount 选物时的整叠数量，包括本次不会扣除的部分
     * @param max 本次点击与机器容量共同允许的最大件数
     * @return 单槽扣除计划，槽位失效、品样不符或无可存量时为空
     */
    public Transfer.@Nullable Plan deposit(Player player, int index, StackSample sample, int expectedCount, int max) {
        var contents = player.getInventory().getStorageContents();
        if (max <= 0 || index < 0 || index >= contents.length) {
            return null;
        }
        var slot = deduction(index, contents[index], sample, expectedCount, max);
        return slot == null ? null : new Transfer.Plan("player:" + player.getUniqueId(), List.of(slot),
                slot.beforeCount() - slot.afterCount());
    }

    /**
     * 只从操作时的原手扣一件。副手按 Bukkit 的独立槽取值，不扩展机器投料的储物槽范围。
     *
     * @param player 当前玩家
     * @param index 操作时选中的快捷栏槽或副手槽 40
     * @param sample 操作时的完整单件品样
     * @param expectedCount 操作时的整叠数量
     * @return 原手扣一件的计划，换槽、换物或数量变化时为空
     */
    public Transfer.@Nullable Plan debit(Player player, int index, StackSample sample, int expectedCount) {
        var inventory = player.getInventory();
        if (!held(inventory, index)) {
            return null;
        }
        var slot = deduction(index, inventory.getItem(index), sample, expectedCount, 1);
        return slot == null ? null : Transfer.Plan.debit("player:" + player.getUniqueId(), List.of(slot));
    }

    /**
     * 同一次操作扣除副手材料和主手手杖各一件。两槽一并取证、写入和回滚。
     *
     * @param player 当前玩家
     * @param index 原材料槽，只允许副手槽 40
     * @param sample 材料品样
     * @param expectedCount 材料原叠数量
     * @param wandIndex 操作时选中的快捷栏槽
     * @param wand 手杖品样
     * @param wandCount 手杖原叠数量
     * @return 按副手、主手顺序封存的计划，任一原槽失效时为空
     */
    public Transfer.@Nullable Plan debit(Player player, int index, StackSample sample, int expectedCount,
                                         int wandIndex, StackSample wand, int wandCount) {
        var inventory = player.getInventory();
        if (index != OFF_HAND || wandIndex == OFF_HAND || !held(inventory, wandIndex)) {
            return null;
        }
        var material = deduction(index, inventory.getItem(index), sample, expectedCount, 1);
        var tool = deduction(wandIndex, inventory.getItem(wandIndex), wand, wandCount, 1);
        return material == null || tool == null ? null
                : Transfer.Plan.debit("player:" + player.getUniqueId(), List.of(material, tool));
    }

    /** 主手跟随快捷栏选择，副手独立于当前选中的主手槽。 */
    private static boolean held(PlayerInventory inventory, int index) {
        return index == OFF_HAND || index >= 0 && index < 9 && inventory.getHeldItemSlot() == index;
    }

    /** 不同入口先限定槽域，再统一核对整叠并固定单品前后像。 */
    private static Transfer.@Nullable Slot deduction(int index, @Nullable ItemStack stack,
                                                     StackSample sample, int expectedCount, int max) {
        if (stack == null || stack.isEmpty() || stack.getAmount() != expectedCount
                || stack.getMaxStackSize() != sample.maxStackSize()
                || stack.getAmount() > sample.maxStackSize() || !stack.isSimilar(sample.item(1))) {
            return null;
        }
        int remaining = Math.max(0, expectedCount - max);
        return new Transfer.Slot(index, sample, expectedCount, remaining == 0 ? null : sample, remaining);
    }

    /**
     * 在储物槽副本上先补堆再填空。装备、副手、菜单和光标不计入可用空间。
     *
     * @param player 当前玩家
     * @param sample 机器报价的品样
     * @param max 机器与本次操作允许交付的最大件数
     * @return 实际可装入的改槽计划，无可交付量时为空
     */
    public Transfer.@Nullable Plan withdraw(Player player, StackSample sample, int max) {
        if (max <= 0) {
            return null;
        }
        var inventory = player.getInventory();
        var before = inventory.getStorageContents();
        var after = before.clone();
        int amount = FoliaInventoryPacking.fitBatches(after, sample.item(1), inventory.getMaxStackSize(), 1, max);
        if (amount == 0) {
            return null;
        }
        var slots = new ArrayList<Transfer.Slot>();
        for (int index = 0; index < before.length; index++) {
            if (before[index] != after[index]) {
                int count = before[index] == null || before[index].isEmpty() ? 0 : before[index].getAmount();
                slots.add(new Transfer.Slot(index, count == 0 ? null : sample, count,
                        sample, after[index].getAmount()));
            }
        }
        return new Transfer.Plan("player:" + player.getUniqueId(), slots, amount);
    }

    /**
     * 在当前实体域试装整批产物。换物先在副本清空原槽，全部产物装得下才封存一份逐槽计划。
     *
     * @param player 当前登录玩家
     * @param slot 选定的原储物槽，无扣料时为 -1
     * @param cost 必须独占原槽的单件品样，无扣料时为空
     * @param outputs 已由业务核定的所有产物，保留每堆的全部组件与数量
     * @return 完整交付计划，原槽失效或装不下整批时为空
     * @throws IllegalArgumentException 产物为空或包含原样退回的扣料
     */
    public Transfer.@Nullable Plan exchange(Player player, int slot, @Nullable StackSample cost,
                                            List<ItemStack> outputs) {
        var inventory = player.getInventory();
        var before = inventory.getStorageContents();
        var after = before.clone();
        if (cost == null) {
            if (slot != -1) {
                return null;
            }
        } else {
            if (slot < 0 || slot >= before.length || before[slot] == null || before[slot].getAmount() != 1
                    || !before[slot].isSimilar(cost.item(1))) {
                return null;
            }
            after[slot] = null;
        }
        int limit = inventory.getMaxStackSize();
        int amount = 0;
        for (var output : outputs) {
            if (output.isEmpty() || cost != null && output.isSimilar(before[slot])) {
                throw new IllegalArgumentException("整批产物必须非空且不能返还原扣料。");
            }
            if (FoliaInventoryPacking.fitBatches(after, output, limit, output.getAmount(), 1) != 1) {
                return null;
            }
            amount = Math.addExact(amount, output.getAmount());
        }
        var slots = new ArrayList<Transfer.Slot>();
        for (int index = 0; index < before.length; index++) {
            if (before[index] == after[index]) {
                continue;
            }
            int count = before[index] == null || before[index].isEmpty() ? 0 : before[index].getAmount();
            var product = after[index] == null ? null : StackSample.of(after[index]);
            // 合堆由完整组件判定，前后共用一次编码，避免压缩字节顺序影响离线复核。
            var original = index == slot ? cost : count == 0 ? null : product;
            slots.add(new Transfer.Slot(index, original, count, product,
                    after[index] == null ? 0 : after[index].getAmount()));
        }
        return Transfer.Plan.exchange("player:" + player.getUniqueId(), slots, amount, slot);
    }

    /**
     * 主手原位换品，另一原槽只扣一件。即使背包已满也不移动其他物品。
     *
     * @param player 当前登录玩家
     * @param handSlot 原主手槽
     * @param hand 独占主手槽的原物品
     * @param costSlot 选定的材料储物槽
     * @param cost 材料的完整原叠
     * @param output 单件产物
     * @return 按主手、材料顺序记录的计划，换槽、换物或数量不符时为空
     */
    public Transfer.@Nullable Plan exchange(Player player, int handSlot, ItemStack hand, int costSlot,
                                            ItemStack cost, ItemStack output) {
        var inventory = player.getInventory();
        if (handSlot == OFF_HAND || !held(inventory, handSlot) || costSlot < 0 || costSlot >= 36
                || costSlot == handSlot || hand.isEmpty() || hand.getAmount() != 1 || cost.isEmpty()
                || output.isEmpty() || output.getAmount() != 1 || output.isSimilar(hand) || output.isSimilar(cost)) {
            return null;
        }
        var original = inventory.getItem(handSlot);
        if (original == null || original.getAmount() != 1 || original.getMaxStackSize() != hand.getMaxStackSize()
                || !original.isSimilar(hand)) {
            return null;
        }
        var material = deduction(costSlot, inventory.getItem(costSlot), StackSample.of(cost), cost.getAmount(), 1);
        if (material == null) {
            return null;
        }
        var replacement = new Transfer.Slot(handSlot, StackSample.of(hand), 1, StackSample.of(output), 1);
        return new Transfer.Plan("player:" + player.getUniqueId(), List.of(replacement, material), 1,
                handSlot, null, costSlot);
    }

    /**
     * 在储物槽副本按升序扣足材料，试装单件产物。所有扣料槽共用一次编码，便于离线核实同品。
     *
     * @param player 当前登录玩家
     * @param costs 同一实体回调已核对的原槽及整叠，按槽号升序
     * @param count 原报价的材料总件数
     * @param output 单件异品
     * @return 原槽和出货槽合并后的计划，扣后仍放不下时为空
     */
    public Transfer.@Nullable Plan exchange(Player player, NavigableMap<Integer, ItemStack> costs, int count,
                                            ItemStack output) {
        var inventory = player.getInventory();
        var before = inventory.getStorageContents();
        var after = before.clone();
        int remaining = count;
        for (var entry : costs.entrySet()) {
            var stack = entry.getValue();
            int taken = Math.min(remaining, stack.getAmount());
            after[entry.getKey()] = taken == stack.getAmount() ? null : stack.asQuantity(stack.getAmount() - taken);
            remaining -= taken;
        }
        if (FoliaInventoryPacking.fitBatches(after, output, inventory.getMaxStackSize(), 1, 1) == 0) {
            return null;
        }
        var material = StackSample.of(costs.firstEntry().getValue());
        var product = StackSample.of(output);
        var slots = new ArrayList<Transfer.Slot>();
        for (int index = 0; index < before.length; index++) {
            if (before[index] == after[index]) {
                continue;
            }
            int previous = before[index] == null || before[index].isEmpty() ? 0 : before[index].getAmount();
            var original = costs.containsKey(index) ? material : previous == 0 ? null : product;
            var result = after[index] == null ? null : output.isSimilar(after[index]) ? product : material;
            slots.add(new Transfer.Slot(index, original, previous, result, after[index] == null ? 0 : after[index].getAmount()));
        }
        var plan = new Transfer.Plan("player:" + player.getUniqueId(), slots, 1, -1, null, null, count);
        plan.validateExchange();
        return plan;
    }

    /**
     * 试装后在当前实体域封存真实档案位置和旧回执。后续阶段只带玩家不可变引用。
     *
     * @param player 当前登录玩家
     * @param actor 绑定登录代的操作者
     * @param opId 操作号
     * @param plan 原始逐槽计划
     * @param authorized 每次在原连接重新验权的谓词
     * @return 只允许依次取证和改槽一次的端点
     * @throws IllegalArgumentException 玩家或端点与计划不一致，或手持操作缺少原连接、手槽不合法
     * @throws IllegalStateException 已有同号实物回执或旧回执损坏
     */
    public IWorkshopEndpoint endpoint(Player player, FoliaOnlinePlayerRef actor, UUID opId, Transfer.Plan plan,
                                      Predicate<Player> authorized) {
        if (!actor.uuid().equals(player.getUniqueId()) || !plan.endpoint().equals("player:" + actor.uuid())) {
            throw new IllegalArgumentException("玩家交付计划不属于当前连接。");
        }
        if (plan.debitSlot() != null || plan.costSlot() != null) {
            if (actor.connectionId() == null) {
                throw new IllegalArgumentException("手持扣料必须绑定原玩家连接。");
            }
            int hand;
            if (plan.debitSlot() != null) {
                plan.validateDebit();
                // 双手纯扣固定副手在前，单副手不受主手切换影响。
                hand = plan.slots().getLast().index();
            } else {
                plan.validateExchange();
                hand = plan.slots().getFirst().index();
            }
            authorized = authorized.and(owner -> owner.isOnline() && held(owner.getInventory(), hand));
        }
        var previous = PlayerEndpoint.receipt(player);
        if (opId.equals(previous)) {
            throw new IllegalStateException("玩家档已有本操作号，必须先核对原生证明和工坊账本。");
        }
        return new PlayerEndpoint(storage.bridge(), execution, logger, actor, opId, plan, authorized, previous, owner -> {
            if (plan.debitSlot() != null) {
                return PlayerEndpoint.matches(owner.getInventory(), plan, false);
            }
            if (plan.exchangeSlot() != null) {
                // 整批已固定每一槽的产物，重新验证原槽及容量，不从第一槽推导其余产物。
                var inventory = owner.getInventory();
                int limit = inventory.getMaxStackSize();
                return plan.slots().stream().allMatch(slot -> slot.afterCount() <= limit)
                        && PlayerEndpoint.matches(inventory, plan, false);
            }
            var first = plan.slots().getFirst();
            boolean debit = first.beforeCount() > first.afterCount();
            var sample = Objects.requireNonNull(debit ? first.before() : first.after());
            var current = debit ? deposit(owner, first.index(), sample, first.beforeCount(), plan.amount())
                    : withdraw(owner, sample, plan.amount());
            return plan.equals(current);
        });
    }

    /**
     * 真实玩家文件与该次登录分开校验，重登不能接走旧执行票，断开也不取消已经开始的原生写入。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    private static final class PlayerEndpoint extends NativeEndpoint<Player> {
        private static final NamespacedKey RECEIPT = new NamespacedKey("teaneko", "workshop/player_receipt");
        private final FoliaExecutionService execution;
        private final ILogger logger;
        private final Predicate<Player> quoted;
        private final FoliaOnlinePlayerRef actor;
        private final Transfer.Plan plan;
        private final Predicate<Player> authorized;
        private final @Nullable UUID previous;

        private PlayerEndpoint(IFoliaStorageBridge bridge, FoliaExecutionService execution, ILogger logger,
                               FoliaOnlinePlayerRef actor, UUID opId, Transfer.Plan plan, Predicate<Player> authorized,
                               @Nullable UUID previous, Predicate<Player> quoted) {
            super(bridge, opId, plan, bridge.player(actor.uuid(), RECEIPT.toString()),
                    Objects.toString(previous, ""), opId.toString());
            this.execution = execution;
            this.logger = logger;
            this.quoted = quoted;
            this.actor = actor;
            this.plan = plan;
            this.authorized = authorized;
            this.previous = previous;
        }

        /** {@inheritDoc} */
        @Override
        protected CompletionStage<Void> visit(Consumer<Player> callback) {
            return execution.runForPlayer(actor, callback);
        }

        /** {@inheritDoc} 重新试装时仍按完整组件判定同品，不直接比较两次压缩结果。 */
        @Override
        protected boolean eligible(Player owner) {
            if (!actor.uuid().equals(owner.getUniqueId()) || !authorized.test(owner)
                    || !Objects.equals(previous, receipt(owner))) {
                return false;
            }
            return quoted.test(owner);
        }

        /** {@inheritDoc} */
        @Override
        protected boolean mutate(Player owner, Delivery.Permit permit) {
            var inventory = owner.getInventory();
            var changes = new FoliaInventoryChanges();
            for (var slot : plan.slots()) {
                var before = inventory.getItem(slot.index());
                var after = slot.after();
                changes.add(inventory, slot.index(), before == null ? null : before.clone(),
                        after == null ? null : after.item(slot.afterCount()));
            }
            if (!authorized.test(owner) || !Objects.equals(previous, receipt(owner))
                    || !matches(inventory, plan, false) || !permit.claim()) {
                return false;
            }
            var opId = permit.ticket().opId();
            var data = owner.getPersistentDataContainer();
            try {
                changes.commit(() -> {
                    if (!matches(inventory, plan, true)) {
                        throw new IllegalStateException("玩家交付后读回的物品或数量不符。");
                    }
                    data.set(RECEIPT, PersistentDataType.STRING, opId.toString());
                    if (!opId.equals(receipt(owner))) {
                        throw new IllegalStateException("玩家交付回执未能完整写入。");
                    }
                });
                return true;
            } catch (RuntimeException failure) {
                // 槽位由修改集逆序还原。损坏的新回执不要求可解析，直接恢复原文再核验。
                try {
                    if (previous == null) {
                        data.remove(RECEIPT);
                    } else {
                        data.set(RECEIPT, PersistentDataType.STRING, previous.toString());
                    }
                    if (failure.getSuppressed().length == 0 && Objects.equals(previous, receipt(owner))
                            && matches(inventory, plan, false)) {
                        logger.error("工坊交付", "玩家改槽失败并已还原，操作号 " + opId, failure);
                        return false;
                    }
                } catch (RuntimeException restoreFailure) {
                    if (restoreFailure != failure) {
                        failure.addSuppressed(restoreFailure);
                    }
                }
                throw new IllegalStateException("玩家交付未能核实完整恢复，操作号 " + opId, failure);
            }
        }

        /** {@inheritDoc} 原生写者在离线或原连接的实体域完成必要续行。 */
        @Override
        protected CompletionStage<Void> releaseHeld(IFoliaStorageBridge bridge, Delivery.Ticket ticket,
                                                    Transfer.Status status) {
            return bridge.release(ticket.target().unit(), ticket.token());
        }

        /** 只核对本次涉及的槽位，无论提交或恢复都必须逐一匹配品样与件数。 */
        private static boolean matches(PlayerInventory inventory, Transfer.Plan plan, boolean after) {
            for (var slot : plan.slots()) {
                var stack = inventory.getItem(slot.index());
                int count = after ? slot.afterCount() : slot.beforeCount();
                var sample = after ? slot.after() : slot.before();
                if (stack == null || stack.isEmpty()) {
                    if (count != 0) {
                        return false;
                    }
                } else if (sample == null || stack.getAmount() != count
                        || stack.getMaxStackSize() != sample.maxStackSize() || !stack.isSimilar(sample.item(1))) {
                    return false;
                }
            }
            return true;
        }

        /**
         * @param player 当前玩家
         * @return 最近一次成功改槽的操作号，尚无记录时为空
         * @throws IllegalStateException 现场回执损坏
         */
        private static @Nullable UUID receipt(Player player) {
            var data = player.getPersistentDataContainer();
            var value = data.get(RECEIPT, PersistentDataType.STRING);
            if (value == null && !data.has(RECEIPT)) {
                return null;
            }
            if (value != null) {
                try {
                    var id = UUID.fromString(value);
                    if (id.toString().equals(value)) {
                        return id;
                    }
                } catch (IllegalArgumentException failure) {
                    throw new IllegalStateException("玩家交付回执中的操作号无效。", failure);
                }
            }
            throw new IllegalStateException("玩家交付回执格式无效。");
        }
    }
}
