package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static java.util.Map.of;
import static net.kyori.adventure.text.Component.text;
import static org.zexnocs.teaneko.mc.feature.breeding.CropText.percent;

/**
 * 已占用田格的只读说明。只用观察时可见的进度和概率，不提前展示变草、收获或退化抽取结果。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.6.0
 * @version MC-1.13.0
 */
record CropDetails(CropJournal journal, CropLabels labels, CropBreeding breeding,
                   Map<Integer, CropPlant> neighbors, long now, HybridSnapshot snapshot) {
    /** 根据真实收获规则估算上下界，三维与预计收成分别占格。 */
    String show(Map<Integer, FoliaMenuButton> buttons, CropSpecies type, CropPlant plant) {
        int grade = plant.weed(now);
        if (grade > 0) {
            return weed(buttons, type, plant, grade);
        }
        var strain = plant.strain();
        boolean ripe = plant.matureAt() <= now;
        int progress = plant.percent(now);
        boolean risk = strain.weedChance() > 0 && progress < 50;
        long seconds = plant.secondsLeft(now);
        var center = summary(plant, progress, seconds, risk, ripe);
        harvest(buttons, center, type, plant.active(), risk);
        for (var extra : strain.attributes()) {
            center.add(text(extra.describe(strain.components()), labels.story));
        }
        var birth = plant.pedigree();
        if (birth == null) {
            center.add(journal.line("sample.noRecord"));
        }
        var name = plantName(type, plant);
        buttons.put(10, journal.plant(type, plant, now, true, journal.focus(name), center));
        stats(buttons, type, plant, risk, ripe, seconds);
        if (risk || plant.pressure() > 0) {
            warning(buttons, plant, risk, seconds);
        }
        int slot = 22;
        for (var id : labels.traits(strain)) {
            var trait = type.traits().get(id);
            String hint = "trait." + id;
            if (trait == null) {
                hint = "trait.inactive";
            } else if (snapshot.hasTraitTarget(id)) {
                hint = "trait.conditional";
            } else if (id.equals("mutable") && !snapshot.config().rules().formula().extension()) {
                hint = "trait.mutable.legacy";
            }
            buttons.put(slot++, journal.button(Icon.trait(id), labels.trait(type, id, strain.level(id)),
                    journal.line(hint)));
        }
        if (birth != null) {
            var base = birth.baseline();
            buttons.put(24, journal.button(Icon.FAMILY, text(labels.field("family"), labels.name),
                    journal.line("family.pair", of("first", breeding.species(birth.first().strain().species()).name(),
                            "second", breeding.species(birth.second().strain().species()).name())),
                    journal.line("family.base", of("growth", base.growth(), "yield", base.yield(),
                            "resistance", base.resistance())),
                    journal.line("family.diff", of("growth", delta(strain.growth() - base.growth()),
                            "yield", delta(strain.yield() - base.yield()),
                            "resistance", delta(strain.resistance() - base.resistance()))),
                    sample(birth, strain, ripe)));
        }
        String key = ripe ? "title.ripe" : "title.growing";
        var values = of("species", type.name(), "progress", progress, "growth", strain.growth(),
                "yield", strain.yield(), "resistance", strain.resistance());
        String title = labels.field(key, values);
        // 默认字体下为箱子标题留出两端边距，长名称的完整三维始终能在中心格查看。
        int width = title.codePoints().map(c -> c == ' ' ? 4 : c > 127 ? 9 : 6).sum();
        return width > 160 ? labels.field(key + ".short", values) : title;
    }

    /**
     * 只认出苗时实际选中的双亲和本株物种，不按当前邻株或新规则重算出生概率。
     * 规则发布前已核验各物种的供粉和育出需求，单独登记的扩展物种可能没有对应数据。
     */
    private Component sample(CropPedigree birth, CropStrain strain, boolean ripe) {
        var first = birth.first().strain().species();
        var second = birth.second().strain().species();
        if (first.equals(second)) {
            return journal.line("sample.sameSpecies");
        }
        var rules = snapshot.config().species();
        var child = rules.get(strain.species());
        if (birth.first().slot() == birth.second().slot() || child == null
                || !rules.containsKey(first) || !rules.containsKey(second)) {
            return journal.line("sample.unavailable");
        }
        if (child.tier() < 1) {
            return journal.line("sample.lowTier");
        }
        return journal.line(ripe ? "sample.eligible" : "sample.growing");
    }

    /** 中心格与产物、种袋两格共用同一收获范围，只按公开属性计算，不读取本株的实际抽取结果。 */
    private void harvest(Map<Integer, FoliaMenuButton> buttons, List<Component> center, CropSpecies type,
                         CropStrain strain, boolean risk) {
        var product = type.product();
        int minSeeds = strain.seedChance() == 1 ? 2 : Math.min(1, strain.level("reserve"));
        int maxSeeds = strain.seedChance() > 0 ? 2 : minSeeds;
        int bonus = CropHarvest.bonus(type, strain);
        minSeeds += bonus >= 100 && minSeeds > 0 ? 1 : 0;
        maxSeeds += bonus > 0 && maxSeeds > 0 ? 1 : 0;
        int minProducts = strain.extraYield() >= 1 ? 2 : 1;
        int maxProducts = strain.extraYield() > 0 ? 2 : 1;
        if (strain.level("juicy") > 0) {
            maxProducts++;
        }
        if (strain.level("eyes") > 0 && maxProducts >= 2) {
            maxSeeds++;
        }
        if (strain.level("cutting") > 0) {
            maxSeeds++;
        }

        center.add(journal.line("center.harvest", of("product", product.name(), "unit", product.unit(),
                "productMin", minProducts, "productMax", maxProducts, "seedMin", minSeeds, "seedMax", maxSeeds)));
        buttons.put(5, journal.product(product,
                journal.line(risk ? "product.conditional" : "product.count",
                        of("min", minProducts, "max", maxProducts, "unit", product.unit()))));
        buttons.put(6, journal.crop(type, type.model(strain), text(type.seedName(), labels.name),
                List.of(journal.line(risk ? "seed.conditional" : "seed.count", of("min", minSeeds, "max", maxSeeds)))));
    }

    /** 汇总玩家已经能观察到的生长状态，半程前只显示风险。 */
    private List<Component> summary(CropPlant plant, int progress, long seconds, boolean risk,
                                    boolean ripe) {
        var strain = plant.strain();
        var center = new ArrayList<Component>();
        if (ripe) {
            center.add(text(labels.field("center.ripe"), labels.action));
        } else {
            String key = risk ? "center.risk" : plant.pressure() > 0 ? "center.slow" : "center.growing";
            center.add(journal.line(key, of("progress", progress, "seconds", seconds)));
        }
        center.add(text(labels.messages.format("seed.teaneko.potential", of("potential", strain.potential(),
                "cap", strain.limit())), labels.body));
        center.add(text(labels.messages.format("seed.teaneko.stats", of("growth", strain.growth(),
                "yield", strain.yield(), "resistance", strain.resistance())), labels.body));
        if (risk) {
            center.add(text(labels.field("center.ifHealthy"), labels.warning));
        }
        return center;
    }

    /** 物种、阶数、出苗方式和形态共同构成田间称呼。 */
    private String plantName(CropSpecies type, CropPlant plant) {
        var strain = plant.strain();
        var birth = plant.pedigree();
        String origin = "origin.planted";
        if (birth != null) {
            boolean same = strain.species().equals(birth.first().strain().species())
                    && strain.species().equals(birth.second().strain().species());
            origin = same ? "origin.rack" : "origin.hybrid";
        }
        return labels.field("center.name", of("species", type.name(), "tier", type.tier(),
                "origin", labels.field(origin), "form", type.appearance(strain)));
    }

    private String delta(int change) {
        if (change == 0) {
            return labels.field("family.same");
        }
        return labels.field(change < 0 ? "family.minus" : "family.plus", of("value", Math.abs(change)));
    }

    /** 三维显示每次独立判定的概率，保种与额外结籽只改变预计收成。 */
    private void stats(Map<Integer, FoliaMenuButton> buttons, CropSpecies type, CropPlant plant, boolean risk,
                       boolean ripe, long seconds) {
        var strain = plant.active();
        var progress = ripe ? journal.line("growth.done")
                : journal.line(risk || plant.pressure() > 0 ? "growth.left" : "growth.safe", of("seconds", seconds));
        buttons.put(13, journal.stat(Icon.HOURGLASS, "growth", strain.growth(),
                journal.line("growth.base", of("seconds", strain.baseSeconds())),
                journal.line("growth.normal", of("seconds", Math.ceilDiv(plant.duration(), 1000L))), progress));
        buttons.put(14, journal.stat(Icon.BASKET, "yield", strain.yield(),
                journal.line("yield.chance", of("unit", type.product().unit(), "chance", percent(strain.extraYield())))));
        buttons.put(15, journal.stat(Icon.SHIELD, "resistance", strain.resistance(),
                journal.line("resistance.chance", of("chance", percent(strain.seedChance())))));
    }

    /** 只列同高八格中正在生效的最强减速，同格可同时出现风险与减速。 */
    private void warning(Map<Integer, FoliaMenuButton> buttons, CropPlant plant, boolean risk, long seconds) {
        var lines = new ArrayList<Component>();
        if (risk) {
            lines.add(text(labels.field("risk", of("chance", percent(plant.strain().weedChance()))), labels.warning));
            lines.add(journal.line("risk.safe"));
            lines.add(journal.line("risk.estimate"));
        }
        if (plant.pressure() > 0) {
            var pressure = plant.pressure();
            lines.add(text(labels.field("slow", of("speed", plant.speed() * 5)), labels.warning));
            for (var entry : neighbors.entrySet()) {
                if (entry.getValue().weed(now) == pressure) {
                    lines.add(journal.line("slow.source", of("direction", labels.direction(entry.getKey()),
                            "weed", labels.weed(pressure))));
                    break;
                }
            }
            lines.add(journal.line("slow.time", of("seconds", seconds)));
            lines.add(journal.line("slow.clear"));
        }
        buttons.put(4, journal.button(Icon.WEED_WARNING, lines.getFirst(), lines.subList(1, lines.size())
                .toArray(Component[]::new)));
    }

    /** 当前只有拔除可执行。救株只显示用量预告，不能消耗玩家物品。 */
    private String weed(Map<Integer, FoliaMenuButton> buttons, CropSpecies type, CropPlant plant, int grade) {
        String weed = labels.weed(grade);
        String title = labels.field("title.weed", of("weed", weed, "grade", grade));
        var name = labels.field("weed.origin", of("weed", weed, "species", type.name()));
        var impact = journal.line("weed.speed", of("speed", (4 - grade) * 25));
        buttons.put(10, journal.plant(type, plant, now, true, journal.focus(name),
                List.of(journal.line("weed.sterile"), impact, journal.line("weed.refund"), journal.line("sample.weed"))));
        buttons.put(13, journal.button(Icon.WEED_WARNING,
                text(labels.field("weed.danger", of("weed", weed)), labels.warning),
                impact, journal.line("weed.area"), journal.line("weed.strongest")));
        String portion = labels.field("weed.portion", of("divisor", grade + 1));
        var kept = plant.active().level("rooted") > 0
                ? journal.line("weed.rooted", of("potential", plant.retainedPotential(), "portion", portion))
                : journal.line("weed.kept", of("portion", portion));
        buttons.put(14, journal.crop(type, type.form().normalModel(),
                text(labels.field("weed.return", of("species", type.name())), labels.name),
                List.of(kept, journal.line("weed.limit"))));
        buttons.put(15, journal.button(Icon.GENES, text(labels.field("weed.loss"), labels.danger),
                journal.line("weed.chance", of("chance", plant.lossPercent()))));
        buttons.put(22, journal.button(Icon.TRAIT_CLEAN, text(labels.field("weed.future"), labels.story),
                journal.line("weed.dose", of("weed", weed, "amount", grade))));
        return title;
    }
}
