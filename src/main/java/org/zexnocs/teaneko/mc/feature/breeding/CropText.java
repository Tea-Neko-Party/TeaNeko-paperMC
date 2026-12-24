package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;

import java.util.Locale;

/**
 * 种袋、田间手册和操作提示共用的品系说明，数值仅在此处为显示取整。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
final class CropText {
    private CropText() {
    }

    static String percent(double probability) {
        if (probability > 0 && probability < 0.00005) {
            return String.format(Locale.ROOT, "约 1 / %.0f", 1 / probability);
        }
        return String.format(Locale.ROOT, "%.2f%%", 100 * probability);
    }

    /** 常规结籽两次，保种只在两次都失败时生效，分蘖不能让零粒变成一粒。 */
    static String seeds(CropStrain strain) {
        double chance = strain.seedChance();
        if (chance == 1) {
            return "正常成熟至少两粒";
        }
        if (strain.level("reserve") > 0) {
            return "保种生效，至少一粒";
        }
        return "零粒机会 " + percent((1 - chance) * (1 - chance));
    }

    static String duration(long millis) {
        return String.format(Locale.ROOT, "%.2f 秒", millis / 1000.0);
    }

    static String potential(CropStrain strain) {
        return "潜力 " + strain.potential() + " 级 · 每项上限 " + strain.limit();
    }

    static String risk(CropStrain strain) {
        return strain.weedChance() == 0 ? "安全" : "半程变草 " + percent(strain.weedChance());
    }

    static String trait(CropSpecies type, String name, int value) {
        var trait = type.trait(name);
        if (trait == null) {
            throw new IllegalArgumentException("无法显示未声明的特性：" + name);
        }
        return trait.name() + " " + value + " · " + trait.effect().apply(value);
    }
}
