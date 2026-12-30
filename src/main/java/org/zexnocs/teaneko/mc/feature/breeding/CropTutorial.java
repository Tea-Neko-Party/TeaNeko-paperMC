package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropForecast;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuideCollection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static java.util.Map.of;

/**
 * 杂交选育的三册手册。图鉴从选育使用的物种和特性声明编排，新增作物会同时出现在两本图鉴中。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.1.0
 * @version MC-1.13.0
 */
@FoliaMainMenuEntry(id = "breeding", slot = 21, icon = Material.WHEAT,
        title = "i18n:breeding-guide:guide.teaneko.entry",
        description = {"i18n:breeding-guide:guide.teaneko.intro", "i18n:breeding-guide:guide.teaneko.volumes"})
public final class CropTutorial implements IFoliaGuideCollection {
    private final CropBreeding breeding;
    private final CropLabels labels;
    private final FoliaMessages messages;
    private final List<CropSpecies> plants;
    private final AtomicReference<Edition> edition = new AtomicReference<>();

    /**
     * @param breeding 已完成物种与配对校验的选育服务
     * @param labels 与种袋和观察面板共用的文案
     */
    public CropTutorial(CropBreeding breeding, CropLabels labels) {
        this.breeding = breeding;
        this.labels = labels;
        this.messages = labels.messages;
        plants = breeding.seedKeys().stream().map(breeding::species)
                .sorted(Comparator.comparingInt(CropSpecies::tier).thenComparing(CropSpecies::name)).toList();
    }

    /** {@inheritDoc} */
    @Override
    public boolean refreshable() {
        return true;
    }

    /** @return 同一代的首架预测、特性说明和植物图鉴，规则变更后一起更新 */
    @Override
    public List<Volume> volumes() {
        var previous = edition.get();
        var snapshot = breeding.snapshot();
        if (previous != null && previous.generation() == snapshot.generation()) {
            return previous.volumes();
        }
        var basics = List.of("prepare", "recipe", "layout", "timing", "inspect", "harvest", "improve", "weed")
                .stream().map(key -> key.equals("timing") ? timing(snapshot) : chapter(key, snapshot)).toList();
        var atlas = new Volume(Material.WHEAT_SEEDS, messages.text("guide.teaneko.plants"),
                messages.text("guide.teaneko.plants.summary"),
                plants.stream().map(type -> plant(type, snapshot)).toList());
        var volumes = List.of(
                new Volume(Material.WRITABLE_BOOK, messages.text("guide.teaneko.basics"),
                        messages.text("guide.teaneko.basics.summary"), basics),
                new Volume(Material.ENCHANTED_BOOK, messages.text("guide.teaneko.traits"),
                        messages.text("guide.teaneko.traits.summary"), attributes(snapshot)), atlas);
        edition.compareAndSet(previous, new Edition(snapshot.generation(), volumes));
        return volumes;
    }

    /** 首架按玩家用原版材料种下的亲本预测。没有出苗时不展示无定义的条件占比。 */
    private FoliaGuidePage timing(HybridSnapshot snapshot) {
        var parents = List.of(new CropParent(0, breeding.starter(Material.DANDELION).orElseThrow(), 0),
                new CropParent(1, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0));
        var forecast = breeding.forecast(parents, snapshot);
        double sprout = forecast.values().stream().mapToDouble(CropForecast::perCheck).sum();
        var twin = forecast.get(NekoCrops.CAT_TAIL);
        String prefix = "guide.teaneko.timing.";
        String result = sprout == 0 ? messages.text(prefix + "empty")
                : messages.format(prefix + "result", of("species", breeding.species(NekoCrops.CAT_TAIL).name(),
                        "sprout", labels.odds(sprout), "share", labels.odds(twin == null ? 0 : twin.chance()),
                        "chance", labels.odds(twin == null ? 0 : twin.perCheck())));
        String body = messages.format(prefix + "current", of("result", result));
        return new FoliaGuidePage(messages.text(prefix + "title"), body, "timing");
    }

    /** 旧规则下同种配对只能回亲。两个版本共用章节标题和插图。 */
    private FoliaGuidePage chapter(String key, HybridSnapshot snapshot) {
        var prefix = "guide.teaneko." + key;
        String body = key.equals("improve") && !snapshot.config().rules().diversity() ? ".legacy.body" : ".body";
        return new FoliaGuidePage(messages.text(prefix + ".title"), messages.text(prefix + body), key);
    }

    /** 共用特性按声明顺序排列，专属特性与植物图鉴顺序一致。 */
    private List<FoliaGuidePage> attributes(HybridSnapshot snapshot) {
        var pages = new ArrayList<FoliaGuidePage>();
        for (var id : List.of("potential", "growth", "resistance", "special")) {
            pages.add(chapter(id, snapshot));
        }
        var common = new HashSet<String>();
        var tiers = new HashSet<String>();
        for (var species : plants) {
            for (var trait : species.traits().enabled()) {
                if (trait.pool() == CropTrait.Pool.COMMON && common.add(trait.id())) {
                    pages.add(traitPage(trait, labels.traitName(trait.id()),
                            messages.text("guide.teaneko.trait.common"), species, snapshot));
                }
            }
        }
        for (var species : plants) {
            for (var trait : species.traits().enabled()) {
                if (trait.pool() == CropTrait.Pool.TIER && tiers.add(species.tier() + "/" + trait.id())) {
                    pages.add(traitPage(trait, labels.traitName(trait.id()),
                            messages.format("guide.teaneko.trait.tier", of("tier", species.tier())), species, snapshot));
                }
            }
            for (var trait : species.traits().plants()) {
                String title = messages.format("guide.teaneko.trait.title",
                        of("species", species.name(), "trait", labels.traitName(trait.id())));
                String scope = messages.format("guide.teaneko.trait.exclusive", of("species", species.name(),
                        "normal", species.form().normal(), "curled", species.form().curled()));
                pages.add(traitPage(trait, title, scope, species, snapshot));
            }
        }
        return pages;
    }

    /** 冲突双方均可用时才提示。没有配对目标的回弹只说明卷尾和遗传。 */
    private FoliaGuidePage traitPage(CropTrait trait, String title, String scope, CropSpecies species,
                                    HybridSnapshot snapshot) {
        var opposite = species.traits().opposite(trait.id());
        if (opposite != null) {
            String exclusion = messages.format("guide.teaneko.trait.excludes", of("trait", labels.traitName(opposite)));
            scope = messages.format("guide.teaneko.trait.conflict", of("scope", scope, "exclusion", exclusion));
        }
        boolean directed = snapshot.hasTraitTarget(trait.id());
        String prefix = "guide.teaneko.trait." + (directed ? "directed" : trait.id());
        if (trait.id().equals("mutable") && snapshot.config().rules().formula().extension()) {
            prefix += ".extension";
        }
        var levels = new ArrayList<String>();
        for (int level = 1; level <= trait.max(); level++) {
            var parameters = trait.bonus() > 0 && !directed ? of("form", species.form().curled())
                    : NekoTraits.guideParameters(trait, level, snapshot, plants.size());
            if (parameters == null) {
                prefix += ".variable";
                levels.clear();
                levels.add(messages.text(prefix + ".effect"));
                break;
            }
            levels.add(messages.format(prefix + ".effect", parameters));
        }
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

    /** 只有杂交首株继承亲本三项。合成首粒使用配方产出的固定品系，后续仍可正常繁育。 */
    private FoliaGuidePage plant(CropSpecies type, HybridSnapshot snapshot) {
        var initial = type.initial();
        var row = snapshot.config().species().get(initial.species());
        var recipe = row == null ? null : row.binding().firstRecipe();
        boolean hybrid = recipe == null && type.tier() > 0 && type.starter() == null;
        var hints = new ArrayList<String>();
        if (recipe != null) {
            String prefix = "guide.breeding.spider_orchid.";
            hints.add(messages.text(prefix + "first"));
            hints.add(messages.format(prefix + "craft", of("ear", messages.text("item.teaneko.cat_tail_ear.name"),
                    "eye", messages.text(prefix + "eye"))));
            hints.add(messages.text(prefix + "inherit"));
        } else if (hybrid) {
            hints.add(snapshot.portable() ? pairing(snapshot.recommendations(initial.species()))
                    : messages.text("guide.breeding.cross.dynamic"));
        }
        hints.addAll(type.hints());
        String key = hybrid ? "guide.teaneko.plant.hybrid" : "guide.teaneko.plant.stats";
        String stats = messages.format(key, of("seconds", initial.baseSeconds(), "growth", initial.growth(),
                "yield", initial.yield(), "resistance", initial.resistance()));
        String title = messages.format("guide.teaneko.plant.title", of("species", type.name(), "tier", type.tier()));
        var plantTraits = type.traits().plants();
        String names = plantTraits.stream().map(trait -> labels.traitName(trait.id()))
                .collect(Collectors.joining(messages.text("guide.teaneko.trait.separator")));
        String template = plantTraits.isEmpty() ? "guide.teaneko.plant.ordinary" : "guide.teaneko.plant.page";
        String page = messages.format(template, of("hints", String.join("\n", hints),
                "stats", stats, "seed", type.seedName(), "product", type.product().name(),
                "normal", type.form().normal(), "curled", type.form().curled(),
                "trait", names));
        String tierTraits = type.traits().enabled().stream().filter(trait -> trait.pool() == CropTrait.Pool.TIER)
                .map(trait -> labels.traitName(trait.id()))
                .collect(Collectors.joining(messages.text("guide.teaneko.trait.separator")));
        if (!tierTraits.isEmpty()) {
            page = messages.format("guide.teaneko.plant.tier", of("page", page, "traits", tierTraits));
        }
        return new FoliaGuidePage(title, page, recipe == null ? "" : recipe.getKey());
    }

    /** 每株只举一对推荐与一对备选。按原始每检概率识别并列，多组同率时给出总数。 */
    private String pairing(List<HybridSnapshot.Recommendation> options) {
        String prefix = "guide.breeding.cross.";
        if (options.isEmpty()) {
            return messages.text(prefix + "none");
        }
        var best = options.getFirst();
        String primary = messages.format(prefix + "expected", of("parent_a", breeding.species(best.first()).name(),
                "parent_b", breeding.species(best.second()).name(), "chance", labels.odds(best.perCheck())));
        if (options.size() == 1) {
            return primary;
        }
        long ties = options.stream().takeWhile(option -> option.perCheck() == best.perCheck()).count();
        if (ties > 2) {
            return primary + "\n" + messages.format(prefix + "ties", of("count", ties));
        }
        var other = options.get(1);
        return primary + "\n" + messages.format(prefix + (ties == 2 ? "tied" : "secondary"),
                of("parent_a", breeding.species(other.first()).name(),
                        "parent_b", breeding.species(other.second()).name(), "chance", labels.odds(other.perCheck())));
    }

    /**
     * 只保留最新一代完整书目；旧请求完成时不能替换更新的内容。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Edition(long generation, List<Volume> volumes) {
    }
}
