package org.zexnocs.teaneko.core.command.easydata;

import org.springframework.beans.factory.annotation.Autowired;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyData;
import org.zexnocs.teaneko.core.database.easydata.api.BaseEasyDataObject;
import org.zexnocs.teaneko.core.database.easydata.core.EasyData;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;

import java.util.Objects;
import java.util.concurrent.CompletionStage;

/**
 * 绑定指令权限包或作用域的 EasyData 数据入口。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.0
 * @version MC-1.0.0
 */
@EasyData
public class CommandEasyData extends BaseEasyData {
    private static final RegistrationSlot<IEasyDataService> LEGACY = new RegistrationSlot<>("指令数据库服务");

    /** @param service Spring 注册实体时注入的数据库服务 */
    @Autowired
    public CommandEasyData(IEasyDataService service) {
        super(LEGACY, service);
    }

    /**
     * @param service 当前应用上下文的数据库服务
     * @param namespace 指令数据命名空间
     */
    public CommandEasyData(IEasyDataService service, String namespace) {
        super(Objects.requireNonNull(service, "数据库服务不能为空。"),
                Objects.requireNonNull(namespace, "指令命名空间不能为空。"));
    }

    /**
     * 兼容旧调用。新服务在构造时显式绑定自己的数据库服务。
     *
     * @param namespace 指令数据命名空间
     * @return 使用最近一次注入的数据库服务的数据入口
     * @throws IllegalStateException 本次容器尚未注入数据库服务或已关闭
     */
    public static CommandEasyData of(String namespace) {
        return new CommandEasyData(LEGACY.requireReady(), namespace);
    }

    /**
     * 通过当前目标的数据库任务提交一个标记，向调用方传播实际写入结果。
     *
     * @param target 权限包或指令标识
     * @param key 作用域内的用户或作用域标识
     * @param value 标记值
     * @param taskName 写入任务名称
     * @return 数据库任务完成阶段
     */
    public CompletionStage<Void> setFlag(String target, String key, boolean value, String taskName) {
        var task = get(target).getTaskConfig(taskName);
        task.setBoolean(key, value);
        return task.pushWithFuture().finishStage().thenApply(ignored -> null);
    }

    /** @return 指令数据的持久化实体类型 */
    @Override
    public Class<? extends BaseEasyDataObject> getEntityClass() {
        return CommandEasyDataObject.class;
    }
}
