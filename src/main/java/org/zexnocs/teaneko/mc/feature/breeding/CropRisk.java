package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.Random;
import java.util.TreeMap;

/**
 * 田间与栽培盆共用的半程草害和退化规则。风险与退化使用相互独立的固定随机序列。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class CropRisk {
    private static final int[] ORDINARY = {100, 75, 50, 25, 10};
    private static final int[] THORNS = {0, 0, 10, 25, 50};

    private CropRisk() {
    }

    /**
     * @param type 当前物种
     * @param active 只包含生效特性的品系
     * @param seed 本轮风险随机种子
     * @return 净苗生效后的草级，零表示健康
     */
    public static int roll(CropSpecies type, CropStrain active, long seed) {
        double risk = active.weedChance();
        var random = new Random(seed);
        if (risk == 0 || random.nextDouble() >= risk) {
            return 0;
        }
        int high = Math.max(active.growth(), active.yield());
        int row = Math.min(4, (high - 101) / 20 + type.tier());
        int roll = random.nextInt(100);
        int level = roll < ORDINARY[row] ? 1 : roll >= 100 - THORNS[row] ? 3 : 2;
        return Math.max(1, level - active.level("clean"));
    }

    /** 护根只补偿潜力损失，三项点数仍按原草级折损。 */
    static int retainedPotential(CropStrain active, int level) {
        return Math.min(active.potential(), active.potential() / (level + 1) + active.level("rooted"));
    }

    /** 厚皮降低每一项特性独立丢失的百分比。 */
    static int lossPercent(CropStrain active, int level) {
        return level * (5 - active.level("rind")) * 5;
    }

    /**
     * @param strain 须保留扩展属性和未启用特性的原品系
     * @param active 本轮生效的品系
     * @param level 已判定的实际草级
     * @param seed 本轮退化随机种子
     * @return 在新潜力上限内截断点数的同种退化品系
     */
    public static CropStrain degraded(CropStrain strain, CropStrain active, int level, long seed) {
        int divisor = level + 1;
        var cultivation = new CropStrain.Cultivation(retainedPotential(active, level), strain.baseSeconds());
        int max = cultivation.limit();
        var points = new CropStrain.Stats(Math.clamp(strain.growth() / divisor, 1, max),
                Math.clamp(strain.yield() / divisor, 1, max), Math.clamp(strain.resistance() / divisor, 1, max));
        var random = new Random(seed);
        var kept = new TreeMap<>(strain.traits());
        // 不带厚皮的存量株沿用原随机序列，满包后重试仍会获得相同的退化种。
        int tickets = active.level("rind") == 0 ? 4 : 20;
        int lost = lossPercent(active, level) * tickets / 100;
        kept.keySet().removeIf(key -> random.nextInt(tickets) < lost);
        var components = strain.components().without(CropStrain.HISTORY).with(CropStrain.CULTIVATION, cultivation)
                .with(CropStrain.STATS, points).with(CropStrain.TRAITS, new CropStrain.Traits(kept));
        return new CropStrain(strain.species(), components);
    }
}
