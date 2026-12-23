package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;

import java.util.List;

/**
 * 杂交选育的主菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.3.2
 */
@FoliaMainMenuEntry(id = "breeding", slot = 21, icon = Material.WHEAT, title = "杂交选育",
        description = {"用小麦和蒲公英育出双尾麦。", "从施肥到收获，再试试卷尾遗传。"})
public final class CropTutorial implements IFoliaGuide {
    /** @return 杂交选育的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage("备齐材料",
                        "准备一把锄头、\n一份火药、一份骨粉、\n一粒小麦种子、\n一朵蒲公英。\n\n"
                                + "锄出三格同高的地，\n干湿都可以。\n入门作物不用搭架。"),
                new FoliaGuidePage("开辟育种田",
                        "在背包或工作台把\n火药和骨粉各放一份，\n位置随意，得到三份\n硝磷基肥。\n\n"
                                + "主手拿基肥，右键\n三格空耕地各一次。\n认准田边的猫爪牌。\n配方见 /recipes。"),
                new FoliaGuidePage("田地怎么摆",
                        "俯视，图上方是北。\n花  麦  ·\n·   田  ·\n·   ·   ·\n\n"
                                + "花、麦、田都要施肥。\n「田」留空等花粉，\n圆点处不用耕作。\n田上方放了方块，\n拆掉后重新接粉。"),
                new FoliaGuidePage("种下亲本",
                        "手持蒲公英右键「花」，\n拿麦种右键「麦」。\n只要周围八格成熟的\n亲本只有这两株，\n就能育出双尾麦。\n\n"
                                + "斜角也能传粉。\n出苗前直接播种会\n结束这一轮等待。"),
                new FoliaGuidePage("多久能收",
                        "同时种下两株，\n蒲公英 114 秒开花，\n小麦 126 秒成熟。\n再等 48 秒出苗。\n\n"
                                + "双尾麦再长约两分，\n全程约五分钟。\n可以离开，成熟后\n作物会等你回来。"),
                new FoliaGuidePage("看苗与预测",
                        "八个阶段看苗长高。\n空手右键未熟的田，\n看进度和剩余时间。\n潜行右键查看品系。\n\n"
                                + "接粉时点种袋看预测。\n剪刀清自然苗不掉种。\n空田能恢复普通耕地，\n不返还基肥。"),
                new FoliaGuidePage("第一次收获",
                        "成熟后空手右键，保底\n双尾麦种子 ×2 粒\n猫尾穗 ×1 支\n\n"
                                + "袋装种子保留品系。\n猫尾穗能合堆，\n不能播种。每点产量\n给两者各加 5% 机会\n独立多收一份。"),
                new FoliaGuidePage("选出卷尾",
                        "取一代双尾麦种子两粒\n分种在空育种田旁。\n只留这两株成熟亲本。\n\n每次出苗独立判定。\n"
                                + "25% 卷尾 tt\n50% 直尾携带 Tt\n25% 普通直尾 TT\n两株卷尾可固定卷尾。"));
    }
}
