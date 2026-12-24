package org.zexnocs.teaneko.mc.core.render.api;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 独立声明静态的基础层和部件，或复用 {@link FoliaItemModel} 的全部阶段模型。
 * 原版和可选客户端共用同一份声明，不改变物品身份、获取方式和实体方块的材质。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.3.2
 * @version MC-1.8.0
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface FoliaViewModel {
    /** @return 独立世界模型。留空时登记同一物品定义的全部形态与阶段作为上层 */
    String value() default "";

    /** @return 静态外观复用的几何模板。未指定时使用同名独立几何或平面模型 */
    String template() default "";

    /** @return 派生阶段的来源目录，包含命名空间。只选中该目录下已声明的阶段外观 */
    String stageSource() default "";

    /** @return 派生阶段的独立目标目录。保留来源下的相对形态路径与阶段编号 */
    String stageTarget() default "";

    /** @return 派生几何绕底面中心的等比缩放，原模型与贴图均保持不变 */
    double stageScale() default 1;

    /** @return 与同类基础层相邻时使用的模型。留空时不维护邻接关系 */
    String connected() default "";

    /** @return 指定静态模型时，是否作为可独立替换的上层部件 */
    boolean detail() default false;

    /** @return 此模型允许的水平朝向，只为声明过的方向生成分支 */
    FoliaViewRotation[] rotations() default FoliaViewRotation.NONE;

    /** @return 模型底边距真实方块底部的高度，以格为单位 */
    float lift() default 0;

    /** @return 独立展示时承载模型的原版物品 */
    Material carrier() default Material.PAPER;

    /** @return 可选客户端所需的绘制能力。未提供此能力的连接仍然使用原版模型 */
    String capability() default ViewCatalog.ITEM;
}
