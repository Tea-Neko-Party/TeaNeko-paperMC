package org.zexnocs.teaneko.mc.core.block.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.List;
import java.util.function.Supplier;

/**
 * 声明单格自定义方块及其区域内生命周期。实现注册为独立 Spring Bean 或由内容模块提供，
 * 同键物品定义提供放置物与默认掉落。对已有地形的原地登记可以不提供放置物。
 * 回调中借用的方块只在当前调用期间有效。
 * 放置和移除期间可读写实例业务字段，不能在回调中再次变更同一位置的身份。
 * 标识与放置载体在服务运行期间保持不变。不同区域可以同时进入同一个定义，
 * 因此共享状态及关闭逻辑必须支持并发，不能依赖全服单线程。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.0.0
 * @version MC-1.6.0
 */
public interface IFoliaBlockDefinition extends AutoCloseable {
    /** @return 唯一的方块类型标识，允许物品放置时与物品标识相同 */
    NamespacedKey key();

    /** @return 登记前的放置载体材质，允许物品放置时须与物品载体一致 */
    Material carrier();

    /**
     * @return 是否只允许在已有方块上通过程序登记。此类方块无需同键物品，默认没有掉落。
     * @since MC-1.2.0
     */
    default boolean programmaticOnly() {
        return false;
    }

    /**
     * 在玩家放置仍可取消时检查环境。只读当前区域，不能预写状态、扣除物品或安排唤醒。
     *
     * @param block 本次放置的目标方块
     * @return 拒绝放置时给玩家的提示，允许放置时返回 null
     */
    default @Nullable String placementProblem(Block block) {
        return null;
    }

    /**
     * 确认放置后，允许用不同的原版材质承担碰撞与占位。只在新登记或恢复仍使用放置载体的旧实例时调用。
     * 实现只读区域状态，返回独立方块数据。平台在原位置更换载体，保留实例标识和业务字段。
     *
     * @param block 已通过放置载体校验的方块
     * @param previous 恢复时的原实例，新登记时为空
     * @return 新载体的数据，保留原载体时为空
     * @since MC-1.6.0
     */
    default @Nullable BlockData installedData(Block block, @Nullable FoliaBlockInstance previous) {
        return null;
    }

    /**
     * 在身份写入后初始化业务字段。失败时平台撤销此次身份登记。
     * 此时原版放置已确认，平台不回滚方块或返还物品；扩展应自行撤销尚未完成的业务字段与资源。
     *
     * @param block 区域内的方块
     * @param instance 此次放置的独立身份
     * @param sourceItem 实际放置物的独立单件副本，程序化登记时为 null；仅在本次回调中使用
     */
    default void onPlaced(Block block, FoliaBlockInstance instance, @Nullable ItemStack sourceItem) {
    }

    /**
     * 在玩家破坏的可取消阶段读取实例状态并准备掉落，不得在此清理状态或直接发放物品。
     * 平台复制并校验结果，最终事件未取消且实例仍一致时才统一交付。
     * 创造模式、禁止掉落或已经取消的破坏不会调用此方法。
     *
     * @param block 当前区域内尚未移除的方块
     * @param instance 即将破坏的实例
     * @param defaultItem 按同键物品定义创建默认掉落的工厂，仅有放置物时可在本次回调中使用
     * @return 全部掉落，空列表表示不掉落，不能包含空物品或超过堆叠上限的物品
     */
    default List<ItemStack> drops(Block block, FoliaBlockInstance instance, Supplier<ItemStack> defaultItem) {
        return programmaticOnly() ? List.of() : List.of(defaultItem.get());
    }

    /**
     * 在区块恢复后读取业务状态，扩展可按需要重新安排到期唤醒。
     *
     * @param block 区域内的方块
     * @param instance 已保存的身份
     */
    default void onLoaded(Block block, FoliaBlockInstance instance) {
    }

    /**
     * 处理主手右键，玩家引用和输入状态均为入口快照。
     *
     * @param block 区域内的方块
     * @param instance 当前身份
     * @param interaction 交互快照
     * @return 本次交互已处理时为 true，平台据此阻止原版交互和物品使用
     */
    default boolean onInteract(Block block, FoliaBlockInstance instance, FoliaBlockInteraction interaction) {
        return false;
    }

    /**
     * 身份已解除时收尾，扩展在此处清理自身字段和释放运行期资源。
     * 玩家破坏的物品交付由 {@link #drops} 声明，不应在此重复发放。
     *
     * @param block 移除时的方块，替换路径可能已经变为其他材质
     * @param instance 已解除的身份
     * @param reason 移除原因
     */
    default void onRemoved(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
    }

    /**
     * 区块卸载时释放运行期资源，持久状态仍属于此位置。
     *
     * @param position 方块位置快照
     * @param instance 已保存的身份
     */
    default void onUnloaded(FoliaBlockPosition position, FoliaBlockInstance instance) {
    }

    /**
     * 在实例仍存在、区块仍已加载时执行一次请求的到期工作。
     *
     * @param block 区域内的方块
     * @param instance 安排唤醒时的身份
     */
    default void onWake(Block block, FoliaBlockInstance instance) {
    }

    /**
     * 在平台关闭时释放定义拥有的运行期资源，必须幂等。
     * 此回调处于 Global 生命周期，世界操作须在关闭开始前通过执行域服务完成。
     * 关闭会取消尚未开始的唤醒，已经进入的区域回调可能仍在收尾；
     * 实现应停止接收新工作，并在最后一个在途操作结束后释放其仍借用的资源。
     */
    @Override
    default void close() {
    }
}
