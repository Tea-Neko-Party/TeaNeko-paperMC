package org.zexnocs.teaneko.mc.feature.breeding.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 由提供目标物种的作物族声明定向加成。只影响已合格目标，不开放携带资格。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Repeatable(CropTraitTarget.Declarations.class)
public @interface CropTraitTarget {
    /** @return 提供加成的特性短名 */
    String trait();

    /** @return 接受加成的完整物种标识 */
    String[] targets();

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
        CropTraitTarget[] value();
    }
}
