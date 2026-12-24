package org.zexnocs.teaneko.mc.feature.breeding.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 同株不能新获得的两个相反项。声明一次即双向生效。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Repeatable(CropTraitConflict.Declarations.class)
public @interface CropTraitConflict {
    /** @return 两个不同的特性短名 */
    String[] value();

    /** @return 是否曾允许同株持有，供旧种读取和直属复制 */
    boolean legacy() default false;

    /**
     * 保存同一作物族的多条声明。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface Declarations {
        /** @return 同一作物族的全部同类声明 */
        CropTraitConflict[] value();
    }
}
