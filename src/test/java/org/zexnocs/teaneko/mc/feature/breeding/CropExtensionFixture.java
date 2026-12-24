package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.core.esc.EscSystem;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropAttribute;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropPlant;

import java.util.List;
import java.util.Set;

/**
 * 独立于原有物种的测试扩展。亲本数值改变杂交机会，附加位点按双亲遗传，直属留种只改变第一粒。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
final class CropExtensionFixture implements ICropFamily {
    static final CropAttribute<Integer> LEVEL = new CropAttribute<>("test:level", Integer.class,
            Set.of(), String::valueOf, Integer::valueOf, value -> "测试等级 " + value);
    static final CropAttribute<CropGenes.Pair> LOCUS = new CropAttribute<>("test:locus", CropGenes.Pair.class,
            Set.of(), CropGenes.Pair::name, CropGenes.Pair::valueOf, value -> "测试位点 " + value.name());

    @Override
    public List<CropSpecies> species() {
        return List.of();
    }

    @Override
    public List<CropAttribute<?>> attributes() {
        return List.of(LOCUS, LEVEL);
    }

    @Override
    public List<EscSystem<CropStrain, CropCross.Partner, CropCross.Chances>> chanceSystems() {
        return List.of(new EscSystem<>("test:chance", 0, Set.of(LEVEL), (parent, partner, chance) -> {
            double effect = parent.components().require(LEVEL) / 100.0;
            if (partner.target() == null) {
                return new CropCross.Chances(0, chance.first() + (partner.first() ? effect : -effect));
            }
            return new CropCross.Chances(chance.hybrid() + effect, chance.first());
        }));
    }

    @Override
    public List<EscSystem<CropStrain, CropCross.Parents, CropStrain>> inheritanceSystems() {
        return List.of(new EscSystem<>("test:inherit", 0, Set.of(CropStrain.CULTIVATION), (child, parents, result) -> {
            var first = parents.first().components().find(LOCUS);
            var second = parents.second().components().find(LOCUS);
            if (first.isEmpty() || second.isEmpty()) {
                return result;
            }
            return result.with(LOCUS, first.get().combine(second.get(), parents.random()));
        }));
    }

    @Override
    public List<EscSystem<ICropPlant, ICropPlant.Seed, CropStrain>> seedSystems() {
        return List.of(new EscSystem<>("test:seed", 0, Set.of(LEVEL), (plant, seed, result) -> {
            if (seed.index() != 0) {
                return result;
            }
            int level = result.components().require(LEVEL) + seed.random().nextInt(1, 10);
            return result.with(LEVEL, level);
        }));
    }
}
