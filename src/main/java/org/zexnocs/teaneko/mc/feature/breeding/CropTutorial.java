package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuideCollection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * 杂交选育的三册手册。图鉴从选育使用的物种和特性声明编排，新增作物会同时出现在两本图鉴中。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
@FoliaMainMenuEntry(id = "breeding", slot = 21, icon = Material.WHEAT, title = "杂交选育",
        description = {"用小麦和蒲公英育出双尾麦。", "基础教程手册 · 属性图鉴 · 植物图鉴"})
public final class CropTutorial implements IFoliaGuideCollection {
    private final CropBreeding breeding;

    /** @param breeding 已完成物种与配对校验的选育服务 */
    public CropTutorial(CropBreeding breeding) {
        this.breeding = breeding;
    }

    /** {@inheritDoc} */
    @Override
    public List<Volume> volumes() {
        var plants = breeding.seedKeys().stream().map(breeding::species)
                .sorted(Comparator.comparingInt(CropSpecies::tier).thenComparing(CropSpecies::name)).toList();
        return List.of(
                new Volume(Material.WRITABLE_BOOK, "基础教程手册", "从第一块育种田到第一株双尾麦。", basics()),
                new Volume(Material.ENCHANTED_BOOK, "属性图鉴", "查三项点数、潜力、通用与专属特性。", attributes(plants)),
                new Volume(Material.WHEAT_SEEDS, "植物图鉴", "查植物来源、种子、产物和外观。",
                        plants.stream().map(CropTutorial::plant).toList()));
    }

    /** 沿着首次选育的实际操作编排，配方和摆法可单独从目录跳转。 */
    private static List<FoliaGuidePage> basics() {
        return List.of(
                new FoliaGuidePage("备齐材料",
                        "锄头、小麦种子、\n蒲公英、任意栅栏门。\n火药和骨粉各备两份。\n\n"
                                + "背包或工作台里，\n火药加骨粉各一份，\n合成三份硝磷基肥。\n做两次，共得六份。"),
                new FoliaGuidePage("合成杂交架",
                        "任意栅栏门加一份\n硝磷基肥，合成杂交架。\n背包或工作台都行，\n摆放顺序不限。\n\n"
                                + "在 /recipes 里，\n左键杂交架看配方，\n右键基肥查用途。\n背包里的旧架也能用。"),
                new FoliaGuidePage("田地怎么摆",
                        "锄三格同高的耕地，\n用基肥各右键一次。\n种下蒲公英和小麦，\n第三格放杂交架。\n"
                                + "花  麦\n空  架\n剩两份基肥可扩建，\n一份开左下格的田，\n一份配门做第二副架。"),
                new FoliaGuidePage("等亲本成熟",
                        "原版蒲公英约 97 秒，\n小麦约 117 秒成熟。\n两株都成熟才计时。\n同高周围八格都算。\n"
                                + "起始配对每 10 秒检测，\n每次有 50% 出苗。\n出了苗才看物种，\n其中双尾麦占 20%。\n合计每次有 10% 机会。"),
                new FoliaGuidePage("看苗与选苗",
                        "空手潜行右键看手册。\n点种袋看出苗预测。\n没选中的自然幼苗，\n点剪刀清掉，不返种。\n\n"
                                + "空架只长一株。\n收获后留架再等，\n拆架则保留植株。\n手动播种要先拆架。"),
                new FoliaGuidePage("收获与留种",
                        "成熟时空手右键。\n双尾麦至少给一支\n猫尾穗，能合堆。\n另判两次结籽，\n可能一粒都没有。\n\n"
                                + "袋装种子保留品系。\n复种用种子，别用穗。"),
                new FoliaGuidePage("改良品系",
                        "让同种亲本反复供粉。\n潜力决定三项上限，\n突破后上限才提高。\n生长缩短成熟时间，\n产量提高增收机会，\n高抗更利于杂交，\n但会减少结籽。\n\n"
                                + "更多效果见属性图鉴。"),
                new FoliaGuidePage("半程看草",
                        "生长、产量都不超\n100 点就安全。\n任一超过才可能\n长到一半变成草。\n\n"
                                + "草会拖慢周围八格。\n空手左键或右键拔，\n取回一粒退化种。\n草越强，损失越大。"));
    }

    /** 共用特性按声明顺序排列，专属特性与植物图鉴顺序一致。 */
    private static List<FoliaGuidePage> attributes(List<CropSpecies> plants) {
        var pages = new ArrayList<FoliaGuidePage>();
        pages.add(new FoliaGuidePage("阶位与潜力",
                "阶位跟物种走，\n会影响杂草的等级。\n潜力决定单项上限。\n0 级上限 5 点，\n11 级开放 100 点，\n21 级封顶 200 点。\n\n"
                        + "子代追平较高的潜力，\n且有一项越过上限，\n才有机会突破。"));
        pages.add(new FoliaGuidePage("生长与产量",
                "生长缩短基础时长。\n100 点可缩短 30%。\n产量决定多收一份\n产物的机会，\n100 点时为 50%。\n\n"
                        + "两项都在 100 点内\n就安全。任一超出，\n半程有变草风险。"));
        pages.add(new FoliaGuidePage("抗性与结籽",
                "两亲本的平均抗性\n越高，子代的三项\n越容易上升。\n单靠高抗不会变草。\n\n"
                        + "代价是收种更难。\n每株独立结籽两次，\n抗性 100 且无特性，\n每次成功率为 80%。"));
        pages.add(new FoliaGuidePage("特殊属性",
                "每株最多两项特性。\n通用特性各族可得，\n专属特性只传本族，\n有它就能改变外观。\n\n"
                        + "双亲都有的特性，\n同级可升一级，\n异级取较高一级。\n收种也可能添特性。"));
        for (var trait : CropSpecies.COMMON) {
            pages.add(traitPage(trait, trait.name(), "通用特性"));
        }
        for (var plant : plants) {
            var trait = plant.exclusive();
            pages.add(traitPage(trait, plant.name() + " · " + trait.name(),
                    plant.name() + "专属\n" + plant.form().normal() + " → " + plant.form().curled()));
        }
        return pages;
    }

    /** 相同效果只列一次，避免外观类特性因等级不同而显得有额外收益。 */
    private static FoliaGuidePage traitPage(CropSpecies.Trait trait, String title, String scope) {
        var body = new StringBuilder(scope).append(" · 最高 ").append(trait.max()).append(" 级\n\n");
        body.append(trait.advice()).append('\n');
        var levels = IntStream.rangeClosed(1, trait.max()).mapToObj(trait.effect()).toList();
        if (levels.stream().allMatch(levels.getFirst()::equals)) {
            body.append('\n').append(levels.getFirst());
        } else {
            for (int i = 0; i < levels.size(); i++) {
                body.append('\n').append(i + 1).append(" 级  ").append(levels.get(i).replace("，", "\n      "));
            }
        }
        return new FoliaGuidePage(title, body.toString());
    }

    /** 杂交新品种的三项由亲本决定，不能把展示样品的点数当成固定初值。 */
    private static FoliaGuidePage plant(CropSpecies type) {
        var initial = type.initial();
        String stats = type.starter() == null
                ? "基础 " + initial.baseSeconds() + " 秒，可浮动\n三项由亲本决定"
                : "基础 " + initial.baseSeconds() + " 秒\n生长 " + initial.growth() + " 产量 " + initial.yield()
                        + " 抗性 " + initial.resistance();
        return new FoliaGuidePage(type.name() + " · " + type.tier() + " 阶",
                String.join("\n", type.hints()) + "\n\n" + stats + "\n\n复种用" + type.seedName()
                        + "\n产物为" + type.product().name() + "\n" + type.form().normal() + " → "
                        + type.form().curled() + "（" + type.exclusive().name() + "）");
    }
}
