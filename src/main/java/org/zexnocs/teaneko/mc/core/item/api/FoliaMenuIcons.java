package org.zexnocs.teaneko.mc.core.item.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 将已有展示贴图作为菜单图标，构建时按需生成平面、焦点和数字叠加模型，不登记额外的物品身份。
 * 阶段从同一类型的物品声明展开。未指定任何来源时使用该类型的静态展示模型。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface FoliaMenuIcons {
    /** @return 直接使用的贴图标识，全路径不含扩展名 */
    String[] value() default {};

    /** @return 主模型和全部变体中需要生成平面图标的阶段序号 */
    int[] stages() default {};

    /** @return 焦点标识的透明前景图，仅叠加在普通图标上 */
    String focus() default "";

    /** @return 需要独立数字叠加入口的贴图标识，不改变其原模型，也不要求另列在普通图标中 */
    String[] numbered() default {};
}
