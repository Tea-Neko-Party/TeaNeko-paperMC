package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuideCollection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static java.util.Map.of;

/**
 * 杂交选育的三册手册。图鉴从选育使用的物种和特性声明编排，新增作物会同时出现在两本图鉴中。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
@FoliaMainMenuEntry(id = "breeding", slot = 21, icon = Material.WHEAT,
        title = "i18n:breeding-guide:guide.teaneko.entry",
        description = {"i18n:breeding-guide:guide.teaneko.intro", "i18n:breeding-guide:guide.teaneko.volumes"})
public final class CropTutorial implements IFoliaGuideCollection {
    private final CropBreeding breeding;
    private final CropLabels labels;
    private final FoliaMessages messages;

    /**
     * @param breeding 已完成物种与配对校验的选育服务
     * @param labels 与种袋和观察面板共用的文案
     */
    public CropTutorial(CropBreeding breeding, CropLabels labels) {
        this.breeding = breeding;
        this.labels = labels;
        this.messages = labels.messages;
    }

    /** {@inheritDoc} */
    @Override
    public List<Volume> volumes() {
        var plants = breeding.seedKeys().stream().map(breeding::species)
                .sorted(Comparator.comparingInt(CropSpecies::tier).thenComparing(CropSpecies::name)).toList();
        var basics = List.of("prepare", "recipe", "layout", "timing", "inspect", "harvest", "improve", "weed")
                .stream().map(this::chapter).toList();
        return List.of(
                new Volume(Material.WRITABLE_BOOK, messages.text("guide.teaneko.basics"),
                        messages.text("guide.teaneko.basics.summary"), basics),
                new Volume(Material.ENCHANTED_BOOK, messages.text("guide.teaneko.traits"),
                        messages.text("guide.teaneko.traits.summary"), attributes(plants)),
                new Volume(Material.WHEAT_SEEDS, messages.text("guide.teaneko.plants"),
                        messages.text("guide.teaneko.plants.summary"), plants.stream().map(this::plant).toList()));
    }

    private FoliaGuidePage chapter(String key) {
        var prefix = "guide.teaneko." + key;
        return new FoliaGuidePage(messages.text(prefix + ".title"), messages.text(prefix + ".body"), key);
    }

    /** 共用特性按声明顺序排列，专属特性与植物图鉴顺序一致。 */
    private List<FoliaGuidePage> attributes(List<CropSpecies> plants) {
        var pages = new ArrayList<FoliaGuidePage>();
        for (var id : List.of("potential", "growth", "resistance", "special")) {
            pages.add(chapter(id));
        }
        var common = new HashSet<String>();
        var tiers = new HashSet<String>();
        for (var species : plants) {
            for (var trait : species.traits().enabled()) {
                if (trait.pool() == CropTrait.Pool.COMMON && common.add(trait.id())) {
                    pages.add(traitPage(trait, labels.traitName(trait.id()),
                            messages.text("guide.teaneko.trait.common"), species));
                }
            }
        }
        for (var species : plants) {
            for (var trait : species.traits().enabled()) {
                if (trait.pool() == CropTrait.Pool.TIER && tiers.add(species.tier() + "/" + trait.id())) {
                    pages.add(traitPage(trait, labels.traitName(trait.id()),
                            messages.format("guide.teaneko.trait.tier", of("tier", species.tier())), species));
                }
            }
            for (var trait : species.traits().plants()) {
                String title = messages.format("guide.teaneko.trait.title",
                        of("species", species.name(), "trait", labels.traitName(trait.id())));
                String scope = messages.format("guide.teaneko.trait.exclusive", of("species", species.name(),
                        "normal", species.form().normal(), "curled", species.form().curled()));
                pages.add(traitPage(trait, title, scope, species));
            }
        }
        return pages;
    }

    /** 冲突双方均可用时才提示。没有配对目标的回弹只说明卷尾和遗传。 */
    private FoliaGuidePage traitPage(CropTrait trait, String title, String scope, CropSpecies species) {
        var opposite = species.traits().opposite(trait.id());
        if (opposite != null) {
            String exclusion = messages.format("guide.teaneko.trait.excludes", of("trait", labels.traitName(opposite)));
            scope = messages.format("guide.teaneko.trait.conflict", of("scope", scope, "exclusion", exclusion));
        }
        boolean directed = breeding.hasTraitTarget(trait.id());
        String prefix = "guide.teaneko.trait." + (directed ? "directed" : trait.id());
        var levels = IntStream.rangeClosed(1, trait.max()).mapToObj(level ->
                messages.format(prefix + ".effect", trait.bonus() > 0 && !directed
                        ? of("form", species.form().curled()) : trait.parameters().apply(level))).toList();
        String effects = levels.getFirst();
        if (!levels.stream().allMatch(levels.getFirst()::equals)) {
            var rows = new ArrayList<String>();
            for (int i = 0; i < levels.size(); i++) {
                rows.add(messages.format("guide.teaneko.trait.rank", of("level", i + 1, "effect", levels.get(i))));
            }
            effects = String.join("\n", rows);
        }
        String single = messages.format("guide.teaneko.trait.single", of("chance", trait.inheritance()));
        String advice = messages.text(prefix + (directed ? ".condition" : ".advice"));
        String description = messages.format("guide.teaneko.trait.details", of("single", single, "advice", advice));
        return new FoliaGuidePage(title, messages.format("guide.teaneko.trait.page", of("scope", scope,
                "max", trait.max(), "advice", description, "effects", effects)));
    }

    /** 杂交新品种的三项由亲本决定，不能把展示样品的点数当成固定初值。 */
    private FoliaGuidePage plant(CropSpecies type) {
        var initial = type.initial();
        String key = type.tier() > 0 && type.starter() == null
                ? "guide.teaneko.plant.hybrid" : "guide.teaneko.plant.stats";
        String stats = messages.format(key, of("seconds", initial.baseSeconds(), "growth", initial.growth(),
                "yield", initial.yield(), "resistance", initial.resistance()));
        String title = messages.format("guide.teaneko.plant.title", of("species", type.name(), "tier", type.tier()));
        var plantTraits = type.traits().plants();
        String names = plantTraits.stream().map(trait -> labels.traitName(trait.id()))
                .collect(Collectors.joining(messages.text("guide.teaneko.trait.separator")));
        String template = plantTraits.isEmpty() ? "guide.teaneko.plant.ordinary" : "guide.teaneko.plant.page";
        String page = messages.format(template, of("hints", String.join("\n", type.hints()),
                "stats", stats, "seed", type.seedName(), "product", type.product().name(),
                "normal", type.form().normal(), "curled", type.form().curled(),
                "trait", names));
        String tierTraits = type.traits().enabled().stream().filter(trait -> trait.pool() == CropTrait.Pool.TIER)
                .map(trait -> labels.traitName(trait.id()))
                .collect(Collectors.joining(messages.text("guide.teaneko.trait.separator")));
        if (!tierTraits.isEmpty()) {
            page = messages.format("guide.teaneko.plant.tier", of("page", page, "traits", tierTraits));
        }
        return new FoliaGuidePage(title, page);
    }
}
