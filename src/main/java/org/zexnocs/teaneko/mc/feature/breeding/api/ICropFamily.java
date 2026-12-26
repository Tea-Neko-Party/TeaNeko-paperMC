package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.core.esc.EscSystem;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 通过 Spring 贡献作物与配对。所有物种收集完毕后统一验证跨模块引用。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
public interface ICropFamily {
    /** @return 当前模块拥有的物种，种苗须同时登记为同键的内容物品 */
    Collection<CropSpecies> species();

    /** @return 本族全部实物是否由共享配置登记血统、变异率和路线 */
    default boolean usesHybridRules() {
        return false;
    }

    /** @return 本模块拥有的特性定义，适用范围通过作物族上的注解合并 */
    default Collection<CropTrait> traits() {
        return List.of();
    }

    /**
     * @return 按物种标识登记的后台血统，每种仅声明一次。未登记的物种只参与显式配对和普通繁育
     */
    default Map<NamespacedKey, CropLineage> lineages() {
        return Map.of();
    }

    /** @return 当前模块新增的显式配对，同一无序亲本对和目标不得与自动或其他显式路线重复 */
    default Collection<CropCross> crosses() {
        return List.of();
    }

    /** @return 需要跨种子、田块及亲本记录保存的附加组件声明 */
    default Collection<CropAttribute<?>> attributes() {
        return List.of();
    }

    /** @return 异种配对中按亲本分别计算的杂交与回交修正，仅允许确定性计算 */
    default Collection<EscSystem<CropStrain, CropCross.Partner, CropCross.Chances>> chanceSystems() {
        return List.of();
    }

    /** @return 子代物种确定后运行一次的附加遗传系统，实体为待继承的子代品系 */
    default Collection<EscSystem<CropStrain, CropCross.Parents, CropStrain>> inheritanceSystems() {
        return List.of();
    }

    /** @return 成熟后逐粒执行的直属繁育系统，实体为原植株 */
    default Collection<EscSystem<ICropPlant, ICropPlant.Seed, CropStrain>> seedSystems() {
        return List.of();
    }
}
