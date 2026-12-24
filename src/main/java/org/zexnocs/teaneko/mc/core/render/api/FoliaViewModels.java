package org.zexnocs.teaneko.mc.core.render.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 在一个扩展上集中声明多种外观，例如朝向不同的主体以及独立替换的指示部件。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface FoliaViewModels {
    /** @return 同一业务扩展需要的全部展示模型 */
    FoliaViewModel[] value();
}
