package org.zexnocs.teaneko.core.actuator.task.result;

import org.jspecify.annotations.Nullable;

/**
 * 无需返回数据的成功任务结果。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
public enum EmptyTaskResult implements ITaskResult<Void> {
    INSTANCE;

    /**
     * @return 始终返回 true，表示任务成功完成。
     */
    @Override
    public boolean isSuccess() {
        return true;
    }

    /**
     * 始终返回 null，因为没有结果。
     * @return null
     */
    @Override
    public @Nullable Void getResult() {
        return null;
    }

    /**
     * 获取结果类型，始终返回 Void.class。
     *
     * @return Void.class
     */
    public static Class<Void> getResultType() {
        return Void.class;
    }
}
