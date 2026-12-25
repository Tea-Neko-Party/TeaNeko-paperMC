package org.zexnocs.teaneko.mc.core.item.api;

import org.bukkit.Material;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 在扫描根包中的具体类上为一个物品分类注册外观。可直接标在内容模块或独立的声明类上。
 * 图标采用原版物品，也可指定物品模型。分类由物品声明产生，缺少外观声明时显示石头。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface FoliaItemCategory {
    /** @return 与 {@link FoliaItemModel#category()} 或 {@link FoliaItemModel#recipeCategory()} 一致的分类标识 */
    String value();

    /** @return 展示名称，留空时显示分类标识 */
    String name() default "";

    /** @return 图标的原版物品材料 */
    Material icon() default Material.STONE;

    /** @return 可选的资源包模型标识，与物品模型共用贴图目录 */
    String model() default "";
}
