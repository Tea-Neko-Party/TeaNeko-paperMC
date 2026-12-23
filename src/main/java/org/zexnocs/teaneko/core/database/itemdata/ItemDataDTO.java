package org.zexnocs.teaneko.core.database.itemdata;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataDTO;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.itemdata.metadata.IItemMetadata;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/**
 * 保存一个物品视图及其任务工厂，数据库事务提交后由关联任务更新数量与元数据。
 *
 * @param <T> 元数据类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public class ItemDataDTO<T extends IItemMetadata> implements IItemDataDTO<T> {
    private final BiFunction<ItemDataDTO<T>, String, IItemDataDtoTaskConfig<T>> taskFactory;

    /// 物品命名空间
    @Getter
    private final String namespace;

    /// 物品拥有者的唯一标识符
    @Getter
    private final UUID ownerId;

    /// 物品类型键
    @Getter
    private final String type;

    /// 物品元数据
    @Getter
    private volatile @Nullable T metadata;

    /// 元数据的类类型
    @Getter
    private final @Nullable Class<?> metadataClass;

    /// 物品数量
    private final AtomicInteger count;

    /**
     * @param taskFactory 按当前视图与任务名称创建写任务的工厂
     * @param namespace 物品命名空间
     * @param ownerId 拥有者标识
     * @param type 物品类型
     * @param count 初始数量
     * @param metadata 当前元数据，未设置时为空
     * @param metadataClass 元数据类型，旧记录未提供类型时为空
     */
    public ItemDataDTO(BiFunction<ItemDataDTO<T>, String, IItemDataDtoTaskConfig<T>> taskFactory,
                       String namespace,
                       UUID ownerId,
                       String type,
                       int count,
                       @Nullable T metadata,
                       @Nullable Class<?> metadataClass) {
        this.taskFactory = taskFactory;
        this.ownerId = ownerId;
        this.namespace = namespace;
        this.type = type;
        this.metadata = metadata;
        this.metadataClass = metadataClass;
        this.count = new AtomicInteger(count);
    }

    /**
     * 获取物品数量的原子操作对象
     * @return 物品数量的原子操作对象
     */
    protected AtomicInteger getCountAtomic() {
        return count;
    }

    /**
     * @param metadata 已提交的元数据
     */
    protected void setMetadata(T metadata) {
        this.metadata = metadata;
    }

    /**
     * 获取物品数量
     * @return 物品数量
     */
    @Override
    public int getCount() {
        return count.get();
    }

    /**
     * 获取数据库任务配置
     * @param taskName 任务名称
     * @return 数据库任务配置
     */
    @Override
    public IItemDataDtoTaskConfig<T> getDatabaseTaskConfig(String taskName) {
        return taskFactory.apply(this, taskName);
    }
}
