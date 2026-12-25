package org.zexnocs.teaneko.core.database.easydata.core.interfaces;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyData;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;

import java.util.Map;
import java.util.Set;

/**
 * 为业务命名空间提供共享或按次创建的目标视图。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since 4.0.8
 * @version MC-1.8.0
 */
public interface IEasyDataService {
    /**
     * @param easyData 绑定实体和命名空间的业务入口
     * @param target 命名空间内的目标
     * @return 该目标的共享视图
     */
    @NonNull
    IEasyDataDto getEasyData(IEasyData easyData, String target);

    /**
     * 复用当前数据库及任务配置，每次创建独立视图，跳过共享目标缓存。
     * 提交后的回调只更新本次视图，同一目标的写入应始终使用同一种访问方式。
     *
     * @param easyData 绑定实体和命名空间的业务入口
     * @param target 命名空间内的目标
     * @return 首次使用时加载数据的独立视图
     * @since MC-1.8.0
     */
    @NonNull
    IEasyDataDto createUncached(IEasyData easyData, String target);

    /**
     * 在独立只读事务内一次核对多份凭据。仅适用于停写恢复或异步域内的提交复查，不更新共享缓存。
     *
     * @param easyData 绑定命名空间的业务入口
     * @param targets 需要核对的目标集合，空引用表示核对整个命名空间
     * @return 目标到键值原文的不可变快照，不存在的目标不入表
     */
    Map<String, Map<String, String>> snapshot(IEasyData easyData, @Nullable Set<String> targets);
}
