package org.zexnocs.teaneko.app.sender.api.sender_box;

import org.zexnocs.teaneko.app.message.api.ITeaNekoMessageData;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;

/**
 * 按平台消息标识查询历史消息。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
public interface IGetMessageSender {
    /**
     * @param messageId 消息 ID
     * @return 历史消息查询任务
     */
    TaskFuture<? extends ITaskResult<ITeaNekoMessageData>> getMsg(String messageId);
}
