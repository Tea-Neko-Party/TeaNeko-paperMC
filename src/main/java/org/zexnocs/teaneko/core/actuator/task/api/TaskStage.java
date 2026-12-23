package org.zexnocs.teaneko.core.actuator.task.api;

import org.springframework.stereotype.Component;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 为由 Spring 托管的任务阶段指定命名空间与执行优先级。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Component
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface TaskStage {
    /**
     * 任务阶段的命名空间列表。
     *
     * @return 任务阶段的命名空间列表。
     */
    String[] value();

    /**
     * @return 数值越大越先进入、越晚退出的阶段优先级
     */
    int priority() default 0;
}
