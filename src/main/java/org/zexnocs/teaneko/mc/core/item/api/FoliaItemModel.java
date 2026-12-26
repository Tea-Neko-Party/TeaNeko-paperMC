package org.zexnocs.teaneko.mc.core.item.api;

import org.bukkit.Material;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 在 {@link IFoliaItemDefinition} 的具体实现类上声明资源包模型。多个物品可以共用同一外观。
 * 注册表在工厂返回的副本上设置该模型，物品身份仍由定义的 {@code key()} 决定。
 * 模型预览和配方图鉴分别指定分类。声明本身不会自动注册 Spring Bean。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface FoliaItemModel {
    /** 旧扩展使用的默认分类标识。浏览器可以更换显示名称，分类归属保持不变。 */
    String DEFAULT_CATEGORY = "其他";

    /** @return 完整的命名空间和模型路径，如 {@code teaneko:icons/example}，不含贴图目录和扩展名 */
    String value();

    /**
     * @return 菜单无配套资源包时显示的原版物品，所有变体沿用同一选择。{@link Material#AIR} 表示未声明
     * @since MC-1.8.0
     */
    Material menuFallback() default Material.AIR;

    /** @return 此物品按状态切换的其他模型，构建时一并检查贴图，不单独注册为物品 */
    String[] variants() default {};

    /** @return 在构建时把主图和各变体分别印到同一张底图上。空值表示直接使用原图 */
    String iconTemplate() default "";

    /** @return 主模型及各变体的阶段数量。阶段贴图放在各自同名目录下，从 0 开始编号，零表示没有阶段 */
    int stages() default 0;

    /** @return 各阶段共用的立体模型模板标识，不改变物品栏图标 */
    String stageTemplate() default "";

    /** @return 管理员模型预览中的分类标识，可由 {@link FoliaItemCategory} 单独提供图标和显示名称 */
    String category() default DEFAULT_CATEGORY;

    /**
     * @return 玩家配方图鉴的分类标识，留空时不进入图鉴的分类和全部物品列表
     * @since MC-1.8.0
     */
    String recipeCategory() default "";
}
