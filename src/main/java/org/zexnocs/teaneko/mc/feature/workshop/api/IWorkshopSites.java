package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.UUID;
import java.util.function.Predicate;

/**
 * 将各机通用的准入、锚点和装卸事件交给本次运行的工坊目录，不缓存现场对象。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.12.0
 */
public interface IWorkshopSites {
    /** 在原玩家执行域反馈工坊操作的拒绝原因，错误键由业务代码指定。 */
    void report(Player actor, String error);

    /**
     * 在容器所属 Region 的实际写入回调中同步补签或撤签，不用于已持有交付票的收尾。
     *
     * @param position 封签所在位置
     * @param mutation 本次同步写入，不得另行投递工作
     * @return 是否已执行，准入关闭时返回 false
     */
    boolean editSeal(FoliaBlockPosition position, Runnable mutation);

    /** @return 是否在已预热的区域取得放置许可 */
    boolean reserve(Block block, Player actor, NamespacedKey type, UUID ticket);

    /** 按本次放置凭据回收预留，结果未明时隔离位置。 */
    void abort(FoliaBlockPosition position, UUID ticket, boolean uncertain);

    /** 绑定平台刚建立的现场身份并发起持久登记。 */
    void placed(Block block, FoliaBlockInstance instance);

    /** 恢复同一实例的在线资格。 */
    void loaded(Block block, FoliaBlockInstance instance);

    /** 先停止操作，再处理撤销中的通知。 */
    void unloaded(FoliaBlockPosition position, FoliaBlockInstance instance);

    /** @return 已验放置者、实存、网络关系和未决状态后是否允许物理拆除 */
    boolean beginBreak(Block block, FoliaBlockInstance instance, Player actor, Predicate<MachineRef> removable);

    /**
     * 原生破坏最终允许时，在移块前同步复核本次预留、连接、修订和真实背包容量。
     *
     * @param block 尚未移除的原格
     * @param instance 本次命中的旧实例
     * @param actor 原连接上的实际操作者
     * @return 本票能否执行一次移块，拒绝后由原生调用者撤销本票
     */
    boolean verifyBreak(Block block, FoliaBlockInstance instance, Player actor);

    /**
     * 移块结果未知或已移块却未能交接时，保留证据并停止写入。
     *
     * @param instance 原预留实例
     * @param failure 原生操作的失败原因
     */
    void failBreak(FoliaBlockInstance instance, Throwable failure);

    /** 撤销未完成的拆除。 */
    void abortBreak(FoliaBlockInstance instance);

    /** 正常回收解除登记，意外替换保留原状态。 */
    void removed(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason);

    /** @return 仍拥有本次连接与操作权限的操作者，拒绝时为空 */
    @Nullable FoliaOnlinePlayerRef actor(MachineRef ref, FoliaOnlinePlayerRef input);
}
