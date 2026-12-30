package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 本株已经判定的全部田收。分组保留首次出现的次序，封样选择按完整品系核对。
 * 供粉和目标使用育种配置原始成分标识与整数百分数，不在此换算先天。
 *
 * @param id 本次实收号，也是选留时发给玩家的样本号
 * @param field 原田实例
 * @param harvestedAt 定收时刻
 * @param time 判产时使用的日内刻数
 * @param companion 本次伴生条件
 * @param result 主产量、实际粒数及逐件额外产物
 * @param groups 实际种粒分组
 * @param rules 仅供服务端复核的原始输入
 * @param published 原区块本次保存是否已通过正式回读，只在本轮内存中使用
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
record CropLot(UUID id, UUID field, long harvestedAt, long time, boolean companion, CropHarvest result,
               Map<CropStrain, Integer> groups, Basis rules, boolean published) {
    CropLot {
        result = new CropHarvest(result.products(), result.seeds(), List.copyOf(result.extras()));
        groups = Collections.unmodifiableMap(new LinkedHashMap<>(groups));
        if (harvestedAt < 0 || time < 0 || time >= 24_000 || result.products() < 1 || result.products() > 64
                || result.seeds() < 0 || result.seeds() > 64 || result.extras().size() > 64
                || result.extras().stream().anyMatch(material -> !material.isItem() || material.isAir())
                || groups.size() > result.seeds() || groups.values().stream().anyMatch(n -> n < 1 || n > 64)
                || groups.values().stream().mapToInt(Integer::intValue).sum() != result.seeds()) {
            throw new IllegalArgumentException("育种田的定收数量、时刻或品系分组无效。");
        }
    }

    /**
     * 三个独立向量依次对应出生记录中的两株亲本与实际收获株，缺省成分按零计。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    record Basis(String release, String channel, String sha256, int tier, Map<String, Integer> first,
                 Map<String, Integer> second, Map<String, Integer> target) {
        Basis {
            if (release.isBlank() || channel.isBlank() || sha256.length() != 64
                    || !sha256.chars().allMatch(HexFormat::isHexDigit) || tier < 1) {
                throw new IllegalArgumentException("定收记录缺少有效的规则依据。");
            }
            first = percentages(first);
            second = percentages(second);
            target = percentages(target);
        }

        private static Map<String, Integer> percentages(Map<String, Integer> values) {
            if (values.size() > 100 || values.keySet().stream().anyMatch(String::isBlank)
                    || values.values().stream().anyMatch(value -> value < 1 || value > 100)
                    || values.values().stream().mapToInt(Integer::intValue).sum() != 100) {
                throw new IllegalArgumentException("定收记录的原始成分百分数不完整。");
            }
            return Collections.unmodifiableMap(new TreeMap<>(values));
        }
    }
}
