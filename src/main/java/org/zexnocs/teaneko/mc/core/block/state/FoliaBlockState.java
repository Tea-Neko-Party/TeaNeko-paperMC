package org.zexnocs.teaneko.mc.core.block.state;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataType;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Objects;
import java.util.Optional;

/**
 * 将一个业务字段绑定到具体放置实例，使用独立实例路径隔离同坐标先后存在的状态。
 * 读写均在目标 Region 内进行，实例被解除后仍可读取和清理旧字段，但不能继续写入。
 * 本类型只负责实例隔离；字段格式及版本演进由声明该字段的扩展负责。
 *
 * @param <T> 扩展字段的值类型
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.13.0
 */
public final class FoliaBlockState<T> {
    private final FoliaBlockService blocks;
    private final NamespacedKey key;
    private final PersistentDataType<?, T> type;

    /**
     * 声明可复用字段，不读取世界，也不要求方块服务已经初始化。
     *
     * @param blocks 用于复核当前实例的方块服务
     * @param key 扩展拥有的字段标识
     * @param type 该字段稳定的持久化类型
     */
    public FoliaBlockState(FoliaBlockService blocks, NamespacedKey key, PersistentDataType<?, T> type) {
        this.blocks = Objects.requireNonNull(blocks, "实例状态的方块服务不能为空。");
        this.key = Objects.requireNonNull(key, "实例状态的字段标识不能为空。");
        this.type = Objects.requireNonNull(type, "实例状态的持久化类型不能为空。");
    }

    /**
     * 读取指定实例的字段，允许在移除回调内访问刚被解除的身份。
     *
     * @param block 当前区域借用的方块位置
     * @param instance 字段所属的实例
     * @return 该实例尚未写入或已经清理时为空，不会读取同位置其他实例的字段
     * @throws IllegalStateException 当前线程未持有区块或区块已经卸载
     */
    public Optional<T> read(Block block, FoliaBlockInstance instance) {
        return field(instance).read(block.getChunk(), FoliaBlockPosition.capture(block));
    }

    /**
     * 只向当前仍存在且载体一致的实例写入。旧异步结果重新进入 Region 后须通过此处复核。
     *
     * @param block 当前区域借用的方块
     * @param instance 字段所属的实例
     * @param value 要保存的非空值
     * @throws IllegalStateException 实例已被移除或替换、区块不可访问，或方块服务未就绪
     */
    public void write(Block block, FoliaBlockInstance instance, T value) {
        Objects.requireNonNull(instance, "实例状态所属的身份不能为空。");
        if (blocks.find(block).filter(instance::equals).isEmpty() || block.getType() != instance.carrier()) {
            throw new IllegalStateException("实例状态写入失败：方块身份或载体已经失效。");
        }
        field(instance).write(block.getChunk(), FoliaBlockPosition.capture(block), value);
    }

    /**
     * 只移除指定实例的字段，可用于移除回调或旧实例的延迟收尾，不影响新实例。
     *
     * @param block 当前区域借用的方块位置
     * @param instance 待清理字段所属的实例
     * @return 实际删除了该实例字段时为 true
     * @throws IllegalStateException 当前线程未持有区块或区块已经卸载
     */
    public boolean remove(Block block, FoliaBlockInstance instance) {
        return field(instance).remove(block.getChunk(), FoliaBlockPosition.capture(block));
    }

    /**
     * 返回该实例独占的字段声明，供检查点核验正式文件。状态写入仍须由本类复核实例和载体。
     *
     * @param instance 本次核验的实例
     * @return 不持有世界和区块的实例字段
     */
    public FoliaBlockField<T> field(FoliaBlockInstance instance) {
        Objects.requireNonNull(instance, "实例状态所属的身份不能为空。");
        var scoped = new NamespacedKey(key.getNamespace(), "instance/" + instance.instanceId() + "/" + key.getKey());
        return new FoliaBlockField<>(scoped, type);
    }
}
