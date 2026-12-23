package org.zexnocs.teaneko.mc.core.initializer.api;

import org.springframework.stereotype.Component;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 将 Spring Bean 标记为 Folia 初始化器，并声明失败策略与初始化顺序。
 * <p>
 * 初始化器默认是可选组件，优先级为零。
 * 必须组件失败时会终止插件启动。依赖先于消费者执行，优先级只决定已满足依赖的组件顺序。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@Component
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface TeaNekoInitializer {
    /**
     * 表示该初始化器失败时是否必须终止插件启动。
     *
     * @return 必须成功时返回 {@code true}，默认作为可选初始化器处理
     */
    boolean required() default false;

    /**
     * 获取已满足依赖的组件之间的初始化优先级，数值越大越早执行。
     *
     * @return 初始化优先级
     */
    int priority() default 0;

    /**
     * 声明必须先成功初始化的具体类型或业务接口。接口的提供者可以是初始化器或其发布对象。
     * 同一声明不可重复，多个接口由同一组件提供时只等待该组件一次。
     * 依赖失败时跳过可选消费者，必需消费者使启动失败。Spring 构造注入不代表生命周期已经就绪。
     *
     * @return 初始化器依赖，默认无依赖
     * @since MC-1.0.0
     */
    Class<? extends IFoliaInitializerDependency>[] dependsOn() default {};
}
