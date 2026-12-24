package org.zexnocs.teaneko.mc.feature.workshop.transfer;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.COMMITTED;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.REJECTED;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.UNCERTAIN;

/**
 * 工坊与玩家背包之间的同步改槽端点。所有操作只在当前登录的玩家实体域执行。
 * 调用方负责串行认领执行许可、保留机器库存和最终结算，现场回执不能证明玩家文件已经存盘。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
public final class PlayerSlots {
    private static final NamespacedKey RECEIPT = new NamespacedKey("teaneko", "workshop/player_receipt");
    private final ILogger logger;

    /** @param logger 记录无法完成或需要核账的交付 */
    public PlayerSlots(ILogger logger) {
        this.logger = logger;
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
        var stack = contents[index];
        if (stack == null || stack.isEmpty() || stack.getAmount() != expectedCount
                || stack.getMaxStackSize() != sample.maxStackSize()
                || stack.getAmount() > sample.maxStackSize() || !stack.isSimilar(sample.item(1))) {
            return null;
        }
        int before = stack.getAmount();
        int amount = Math.min(before, max);
        int remaining = before - amount;
        var slot = new Transfer.Slot(index, sample, before, remaining == 0 ? null : sample, remaining);
        return new Transfer.Plan("player:" + player.getUniqueId(), List.of(slot), amount);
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
     * 在调用方已领取执行许可后复验持久化计划。只允许完整提交原计划，容量变化由调用方重新报价。
     *
     * @param player 当前授权连接
     * @param opId 本次操作号
     * @param plan 已持久化并保留的改槽计划
     * @return 本端确认执行、明确未执行或结果不明，最后一次已确认的操作号重放不重复改槽
     */
    public Transfer.Status execute(Player player, UUID opId, Transfer.Plan plan) {
        if (!plan.endpoint().equals("player:" + player.getUniqueId())) {
            return REJECTED;
        }
        UUID previous;
        try {
            previous = receipt(player);
        } catch (RuntimeException failure) {
            logger.error("工坊交付", "无法核实玩家上次改槽回执，操作号 " + opId, failure);
            return UNCERTAIN;
        }
        if (opId.equals(previous)) {
            return COMMITTED;
        }
        var first = plan.slots().getFirst();
        // 按原品样重新试装，比较前后像和索引。品样能否合堆由实际物品判定，不比较两次序列化结果。
        boolean debit = first.beforeCount() > first.afterCount();
        var sample = debit ? first.before() : first.after();
        if (sample == null) {
            return REJECTED;
        }
        var current = debit ? deposit(player, first.index(), sample, first.beforeCount(), plan.amount())
                : withdraw(player, sample, plan.amount());
        if (!plan.equals(current)) {
            return REJECTED;
        }
        var inventory = player.getInventory();
        var changes = new FoliaInventoryChanges();
        for (var slot : plan.slots()) {
            var before = inventory.getItem(slot.index());
            var after = slot.after();
            changes.add(inventory, slot.index(), before == null ? null : before.clone(),
                    after == null ? null : after.item(slot.afterCount()));
        }
        return commit(player, opId, plan, previous, changes);
    }

    /** 同域提交并复读现场结果。操作号写入失败也必须还原库存和旧回执。 */
    private Transfer.Status commit(Player player, UUID opId, Transfer.Plan plan, @Nullable UUID previous,
                                   FoliaInventoryChanges changes) {
        var inventory = player.getInventory();
        var data = player.getPersistentDataContainer();
        try {
            changes.commit(() -> {
                if (!matches(inventory, plan, true)) {
                    throw new IllegalStateException("玩家交付后读回的物品或数量不符。");
                }
                data.set(RECEIPT, PersistentDataType.STRING, opId.toString());
                if (!opId.equals(receipt(player))) {
                    throw new IllegalStateException("玩家交付回执未能完整写入。");
                }
            });
            return COMMITTED;
        } catch (RuntimeException failure) {
            // 修改集已逆序恢复槽位，玩家 PDC 另行还原。两个结果均可核实时才允许释放保留。
            var status = UNCERTAIN;
            try {
                // 回执可能只写入了部分文本，恢复前不能要求损坏的新值可解析。
                if (!Objects.equals(Objects.toString(previous, null), data.get(RECEIPT, PersistentDataType.STRING))) {
                    if (previous == null) {
                        data.remove(RECEIPT);
                    } else {
                        data.set(RECEIPT, PersistentDataType.STRING, previous.toString());
                    }
                }
                if (failure.getSuppressed().length == 0 && Objects.equals(previous, receipt(player))
                        && matches(inventory, plan, false)) {
                    status = REJECTED;
                }
            } catch (RuntimeException restoreFailure) {
                if (restoreFailure != failure) {
                    failure.addSuppressed(restoreFailure);
                }
            }
            logger.error("工坊交付", "玩家改槽失败，操作号 " + opId + "，结果 " + status, failure);
            return status;
        }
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
            } else if (sample == null || stack.getAmount() != count || !stack.isSimilar(sample.item(1))) {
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
    public @Nullable UUID receipt(Player player) {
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
