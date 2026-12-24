package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * 一株成熟作物的收成。只接收当前区域已经取得的时段和邻株条件，不持有世界、方块或背包。
 * 预览只求上下界，实际收获用植株的固定随机序列。
 *
 * @param products 主产物数量
 * @param seeds 逐粒进入直属遗传的种子数
 * @param extras 额外的原版产物
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
record CropHarvest(int products, int seeds, List<Material> extras) {
    /**
     * 先判产量、饱满和条件补收，再结籽两次并处理保种与额外种子。
     * 限田收的效果不在拆田掉落时触发，昼夜或邻株变化不能替种子重掷随机数。
     *
     * @param type 已装配的作物
     * @param strain 过滤停用项后的品系
     * @param field 是否由玩家正常收获
     * @param time 所在世界的日内刻数
     * @param companion 同高八邻是否有成熟伴生作物
     * @param rolls 本株随机源
     * @return 一次收成
     */
    static CropHarvest roll(CropSpecies type, CropStrain strain, boolean field, long time, boolean companion,
                            RandomGenerator rolls) {
        int products = rolls.nextDouble() < strain.yieldChance() ? 2 : 1;
        if (products == 1 && strain.supplementChance() > 0 && rolls.nextDouble() < strain.supplementChance()) {
            products++;
        }
        var extras = new ArrayList<Material>();
        if (field) {
            if (products == 1 && condition(strain, time, companion, rolls)) {
                products++;
            }
            if (strain.level("juicy") > 0 && rolls.nextInt(100) < 25 * strain.level("juicy")) {
                products++;
            }
            if (strain.level("sugar") > 0 && rolls.nextInt(100) < 15 * strain.level("sugar")) {
                extras.add(Material.SUGAR);
            }
            if (strain.level("orchard") > 0 && rolls.nextInt(100) < 10 * strain.level("orchard")) {
                extras.add(Material.APPLE);
            }
            if (strain.level("bark") > 0 && rolls.nextInt(100) < 20 * strain.level("bark")) {
                extras.add(Material.PAPER);
            }
        }
        int seeds = 0;
        double chance = strain.seedChance();
        for (int attempt = 0; attempt < 2; attempt++) {
            if (rolls.nextDouble() < chance) {
                seeds++;
            }
        }
        if (seeds == 0 && strain.level("reserve") > 0) {
            seeds = 1;
        }
        if (seeds > 0 && rolls.nextInt(100) < bonus(type, strain)) {
            seeds++;
        }
        if (field) {
            if (strain.level("fork") > 0 && seeds == 1 && rolls.nextInt(100) < 20 * strain.level("fork")) {
                seeds++;
            }
            if (strain.level("eyes") > 0 && products == 2 && rolls.nextInt(100) < 15 * strain.level("eyes")) {
                seeds++;
            }
            if (strain.level("cutting") > 0 && rolls.nextInt(100) < 10 * strain.level("cutting")) {
                seeds++;
            }
        }
        return new CropHarvest(products, seeds, List.copyOf(extras));
    }

    /** 条件只决定该次抽取是否生效，条件本身不改变后续抽取的位置。 */
    private static boolean condition(CropStrain strain, long time, boolean companion, RandomGenerator rolls) {
        boolean extra = false;
        if (strain.level("dew") > 0) {
            extra = rolls.nextInt(100) < 15 * strain.level("dew") && time >= 13000 && time < 23000;
        }
        if (strain.level("sunny") > 0) {
            extra |= rolls.nextInt(100) < 6 * strain.level("sunny") && time >= 0 && time < 12000;
        }
        if (strain.level("companion") > 0) {
            extra |= rolls.nextInt(100) < 10 * strain.level("companion") && companion;
        }
        return extra;
    }

    /** 分蘖在原有种子不为零时生效，作物族还可以通过组件修正这一概率。 */
    static int bonus(CropSpecies type, CropStrain strain) {
        return type.bonusSeedPercent().applyAsInt(strain) + 20 * strain.level("tillers");
    }
}
