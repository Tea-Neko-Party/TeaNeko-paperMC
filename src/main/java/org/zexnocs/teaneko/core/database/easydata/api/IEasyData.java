package org.zexnocs.teaneko.core.database.easydata.api;

/**
 * 为指定实体与命名空间提供共享或按次创建的目标视图。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since 4.0.8
 * @version MC-1.8.0
 */
public interface IEasyData {
    /**
     * 获取该数据对象的实体类。
     * 用于给服务来获取相应的数据库类。
     * @return 实体类。
     */
    Class<? extends BaseEasyDataObject> getEntityClass();

    /**
     * 获取该数据对象的命名空间。
     * @return 命名空间。
     */
    String getNamespace();

    /**
     * @param target 命名空间内的目标
     * @return 该目标的共享视图
     */
    IEasyDataDto get(String target);

    /**
     * 为一次性目标创建独立视图，适合持续新增、很少复用的记录。
     * 写入只更新当前视图，避免与 {@link #get(String)} 混用同一可变目标。
     *
     * @param target 命名空间内的目标
     * @return 跳过共享目标缓存、按需加载的独立视图
     * @since MC-1.8.0
     */
    IEasyDataDto createUncached(String target);

    /**
     * 根据 IEasyDataKey 获取数据对象。
     */
    default IEasyDataDto get(IEasyDataKey key) {
        return get(key.getKey());
    }
}
