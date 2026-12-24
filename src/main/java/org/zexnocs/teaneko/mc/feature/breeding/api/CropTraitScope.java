package org.zexnocs.teaneko.mc.feature.breeding.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 扩展作物族的适用物种。所有声明先取并集，排除最后生效，未开放物种不提前登记。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Repeatable(CropTraitScope.Declarations.class)
public @interface CropTraitScope {
    /** @return 特性存档短名 */
    String trait();

    /** @return 阶位专属使用的固定物种阶位 */
    int[] tiers() default {};

    /** @return 额外允许的完整物种标识 */
    String[] include() default {};

    /** @return 停用该项的完整物种标识 */
    String[] exclude() default {};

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
        CropTraitScope[] value();
    }
}
