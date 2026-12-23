package org.zexnocs.teaneko.core.database.itemdata;

import org.zexnocs.teaneko.core.database.base.DatabaseTaskConfig;
import org.zexnocs.teaneko.core.database.base.interfaces.IDatabaseService;
import org.zexnocs.teaneko.core.database.itemdata.exception.InsufficientItemCountException;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataCreateService;
import org.zexnocs.teaneko.core.database.itemdata.interfaces.IItemDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.itemdata.metadata.IItemMetadata;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * 按提交顺序先取得记录标识，再执行物品写入。只有事务成功后才回写同一物品视图。
 *
 * @param <T> 元数据类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public class ItemDataDTOTaskConfig<T extends IItemMetadata>
        extends DatabaseTaskConfig implements IItemDataDtoTaskConfig<T> {
    /// 物品数据传输对象，包含了物品的 uuid、数量和元数据等信息。
    private final ItemDataDTO<T> itemDataDTO;

    /// 物品数据仓库，用于执行数据库操作。
    private final ItemDataRepository itemDataRepository;

    /// 对象映射器，用于将元数据对象转换为 JSON 字符串存储到数据库中。
    private final ObjectMapper objectMapper;

    /// 每次事务尝试都先获取记录标识，同次尝试中的后续写入共用该值。
    private UUID itemId;

    /**
     * 使用默认的任务阶段链创建数据库任务配置。
     *
     * @param databaseService 数据库服务
     * @param itemDataRepository 物品数据仓库
     * @param objectMapper   对象映射器
     * @param itemDataDTO     物品数据传输对象
     * @param itemDataCreateService 事务中的记录创建服务
     * @param taskName        任务名称
     */
    public ItemDataDTOTaskConfig(IDatabaseService databaseService,
                                 ItemDataRepository itemDataRepository,
                                 ObjectMapper objectMapper,
                                 ItemDataDTO<T> itemDataDTO,
                                 IItemDataCreateService itemDataCreateService,
                                 String taskName) {
        super(databaseService, taskName);
        this.itemDataRepository = itemDataRepository;
        this.itemDataDTO = itemDataDTO;
        this.objectMapper = objectMapper;
        // 第一步先确保该物品数据对象存在，如果不存在则创建一个新的对象。
        addTransactionTask(() -> {
            var created = itemDataCreateService.createIfAbsent(itemDataDTO);
            // 更新 uuid 指针，供后续任务使用。
            itemId = created.getUuid();
        });
    }

    /**
     * 增加数量，提交成功后才更新缓存。
     * @param amount 增加的数量
     * @return 当前任务配置对象
     * @throws IllegalArgumentException 如果增加的数量小于或等于零
     */
    @Override
    public IItemDataDtoTaskConfig<T> addCount(int amount) throws IllegalArgumentException {
        if (amount <= 0) {
            throw new IllegalArgumentException("要加的数量必须是正数。");
        }
        // 数据库写入
        addTransactionTask(() -> itemDataRepository.incrementItemCount(itemId, amount));
        // 缓存更新
        addCacheTask(() -> itemDataDTO.getCountAtomic().addAndGet(amount));
        return this;
    }

    /**
     * 在数据库中按可用数量扣减，数量不足会使事务回滚并跳过缓存回写。
     *
     * @param amount 减少的数量
     * @return 当前任务配置对象
     * @throws IllegalArgumentException 如果减少的数量小于或等于零
     */
    @Override
    public IItemDataDtoTaskConfig<T> reduceCount(int amount)
            throws IllegalArgumentException {
        // 参数不合法
        if (amount <= 0) {
            throw new IllegalArgumentException("要减的数量必须是正数。");
        }

        // 数据库写入
        addTransactionTask(() -> {
            var number = itemDataRepository.decrementItemCount(itemId, amount);
            if (number <= 0) {
                throw new InsufficientItemCountException(String.format("""
                        数量不足，当前数量：%d，尝试减少数量：%d""",
                        itemDataDTO.getCount(), amount));
            }
        });

        // 缓存更新
        addCacheTask(() -> itemDataDTO.getCountAtomic().addAndGet(-amount));
        return this;
    }

    /**
     * 设置物品数量
     * @param count 新的数量
     * @return 当前任务配置对象
     * @throws IllegalArgumentException 数量为负数时抛出
     */
    @Override
    public IItemDataDtoTaskConfig<T> setCount(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("物品数量不能为负数。");
        }
        // 数据库写入
        addTransactionTask(() -> itemDataRepository.safeUpdateCount(itemId, count));

        // 缓存更新
        addCacheTask(() -> itemDataDTO.getCountAtomic().set(count));
        return this;
    }

    /**
     * 修改物品元数据
     * @param metaData 新的元数据
     * @return 当前任务配置对象
     * @throws JacksonException 如果元数据序列化失败
     */
    @Override
    public IItemDataDtoTaskConfig<T> setMetaData(T metaData) throws JacksonException {
        String metaDataJson = objectMapper.writeValueAsString(metaData);
        // 数据库写入
        addTransactionTask(() -> itemDataRepository.updateMetadata(itemId, metaDataJson));
        // 缓存更新
        addCacheTask(() -> itemDataDTO.setMetadata(metaData));
        return this;
    }
}
