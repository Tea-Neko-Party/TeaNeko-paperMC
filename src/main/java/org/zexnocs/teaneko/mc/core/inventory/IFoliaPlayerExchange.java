package org.zexnocs.teaneko.mc.core.inventory;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;

/**
 * 按唯一业务号向玩家整笔交付或从原手扣件。每次尝试独占原号，确定未成交才允许再次申请。
 * 业务方先持久化来源及操作依据，交付方负责原槽复验、原生存盘和持久核销。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.14.0
 */
public interface IFoliaPlayerExchange {
    /**
     * 依次表示成交、整批无法装入、本次未执行和待核。待核时禁止重发。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    enum Outcome {
        COMMITTED, FULL, REJECTED, UNCERTAIN
    }

    /**
     * @return 本轮成交索引可查、初始补扫完成且入口已开放的只读信号。恢复中止时异常结束，提交仍须复验就绪状态
     */
    CompletionStage<Void> restored();

    /** @return 目录已完成恢复且仍接受新交付 */
    boolean ready();

    /**
     * @param key 唯一业务号
     * @return 已受理且尚未核实终态，含需停写恢复的操作
     */
    boolean pending(UUID key);

    /**
     * @param key 唯一业务号
     * @return 已通过持久复读的业务原文。未就绪时不能据空值判定可以再次交付
     */
    Optional<String> committed(UUID key);

    /**
     * 在实体域核实本次操作的原手和完整物品叠，扣除一件。原生调用方不得再消耗这件物品。
     * 只有同号成交原文匹配时才能发布已付实物，待核时保留原预留。
     *
     * @param player 当前玩家
     * @param actor 绑定本次登录的玩家引用
     * @param key 唯一业务号
     * @param payload 与原预留相同的非空业务原文
     * @param inputSlot 主手选中的快捷栏槽或副手槽 40
     * @param expected 操作前的完整物品叠
     * @param authorized 原连接实体域内复验本次操作和权限，不得捕获活对象
     * @return 本次结案结果，拒绝不代表同号其他尝试未成交
     */
    CompletionStage<Outcome> debit(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                   int inputSlot, ItemStack expected, Predicate<Player> authorized);

    /**
     * 工具首次成功时，将副手材料和主手工具各扣一件，两槽使用同一份玩家档前后像。
     *
     * @param player 当前玩家
     * @param actor 绑定本次登录的玩家引用
     * @param key 唯一业务号
     * @param payload 绑定材料和工具的非空业务原文
     * @param inputSlot 副手槽 40
     * @param expected 原副手材料整叠
     * @param toolSlot 原主手选中的快捷栏槽
     * @param tool 原工具整叠
     * @param authorized 原连接实体域内复验工具、操作和权限，不得捕获活对象
     * @return 两槽共同的结案结果
     */
    CompletionStage<Outcome> debit(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                   int inputSlot, ItemStack expected, int toolSlot, ItemStack tool,
                                   Predicate<Player> authorized);

    /**
     * 在玩家实体域提交。每次尝试另配操作号，拒绝仅代表本次未执行，不能撤销其他尝试的成交或占用。
     *
     * @param player 当前玩家
     * @param actor 绑定本次登录的玩家引用
     * @param key 跨玩家、跨重启唯一的业务号
     * @param payload 随本次成交永久封存的非空业务原文
     * @param inputSlot 整件扣除的储物槽，仅领取时为 -1
     * @param input 原槽单件品样，仅领取时为空
     * @param outputs 必须全部装入的产物
     * @param authorized 仅在原连接实体域复验来源和权限，不能捕获玩家等活对象
     * @return 本次实际结案，未决时禁止重发
     */
    CompletionStage<Outcome> exchange(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                      int inputSlot, @Nullable ItemStack input, List<ItemStack> outputs,
                                      Predicate<Player> authorized);

    /**
     * 在玩家实体域将主手单件原位换成另一件物品，同时从指定储物槽扣一件。两槽共用一个核销号和一份玩家档。
     *
     * @param player 当前玩家
     * @param actor 绑定本次登录的玩家引用
     * @param key 跨玩家、跨重启唯一的业务号
     * @param payload 随成交永久封存的非空业务原文
     * @param handSlot 原主手选中的快捷栏槽
     * @param hand 独占该槽的原物品
     * @param costSlot 与主手不同的原储物槽
     * @param cost 选定时的完整材料叠，包含本次保留的部分
     * @param output 在原主手槽交付的单件产物
     * @param authorized 在原连接实体域反复核验现场和权限，不得捕获活对象
     * @return 本次结案结果，原槽失效时拒绝，待核时禁止重发
     */
    CompletionStage<Outcome> exchange(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                      int handSlot, ItemStack hand, int costSlot, ItemStack cost,
                                      ItemStack output, Predicate<Player> authorized);

    /**
     * 在原连接实体域按槽号从小到大扣除同品材料，再将一件异品装入背包。全程共用一张执行票。
     *
     * @param player 当前玩家
     * @param actor 绑定本次登录的玩家引用
     * @param key 跨玩家、跨重启唯一的业务号
     * @param payload 绑定本次报价的成交原文
     * @param expected 实际扣料涉及的储物槽及其完整原叠快照
     * @param count 本次材料总数，只允许一至三件
     * @param output 单件产物
     * @param authorized 在原连接实体域复验操作和权限，不得捕获活对象
     * @return 原槽失效时拒绝，扣后仍无位时返回满包，待核时禁止重发
     */
    CompletionStage<Outcome> exchange(Player player, FoliaOnlinePlayerRef actor, UUID key, String payload,
                                      Map<Integer, ItemStack> expected, int count, ItemStack output,
                                      Predicate<Player> authorized);
}
