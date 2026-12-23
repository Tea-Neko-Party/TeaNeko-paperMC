package org.zexnocs.teaneko.core.database.base;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.zexnocs.teaneko.core.framework.function.VoidCallable;

import java.util.Collection;

/**
 * Spring 事务边界。快捷写入和组合任务都经过这个独立 Bean，调用返回后才能发布缓存变化。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
class DatabaseTransaction {
    /**
     * @param operations 本次尝试需要原子提交的操作
     * @throws Exception 任一操作失败即回滚，保留原异常供任务阶段判断是否重试
     */
    @Transactional(rollbackFor = Exception.class)
    public void execute(Collection<VoidCallable> operations) throws Exception {
        for (var operation : operations) {
            operation.call();
        }
    }
}
