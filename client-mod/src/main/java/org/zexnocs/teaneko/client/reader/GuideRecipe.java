package org.zexnocs.teaneko.client.reader;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * 只读的工作台示例。槽号沿用原版工作台，零为结果，一至九逐行排列，不访问玩家的背包。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record GuideRecipe(String caption, Map<Integer, Sample> slots) {
    private static final Identifier TABLE = Identifier.parse("minecraft:textures/gui/container/crafting_table.png");

    /**
     * 对照工坊的 PlanterContent 和育种的 NekoCrops 声明，在当前连接内创建展示物品。
     *
     * @param chapter 入口和正文的稳定键
     * @param resources 当前客户端可用资源
     * @return 有合成示例的章节返回配方，其余章节保留原图
     */
    static @Nullable GuideRecipe create(String chapter, ResourceProvider resources) {
        return switch (chapter) {
            case "recipes.read", "recipes.planter" -> new GuideRecipe("reader.recipe.planter", Map.of(
                    2, model(resources, Items.PAPER, "crops/cat_tail_ear", 1),
                    5, new Sample(new ItemStack(Items.DIRT), null),
                    8, new Sample(new ItemStack(Items.COMPOSTER), null),
                    0, model(resources, Items.GLASS, "machines/planter", 1)));
            case "breeding.prepare" -> new GuideRecipe("reader.recipe.nitrophosphate", Map.of(
                    1, new Sample(new ItemStack(Items.GUNPOWDER), null),
                    2, new Sample(new ItemStack(Items.BONE_MEAL), null),
                    0, model(resources, Items.SUGAR, "crops/nitrophosphate", 3)));
            case "breeding.recipe" -> new GuideRecipe("reader.recipe.rack", Map.of(
                    1, new Sample(new ItemStack(Items.OAK_FENCE_GATE), null),
                    2, model(resources, Items.SUGAR, "crops/nitrophosphate", 1),
                    0, model(resources, Items.OAK_FENCE_GATE, "crops/rack", 1)));
            case "breeding.spider_orchid_seed" -> new GuideRecipe("reader.recipe.spider_orchid_seed", Map.of(
                    1, model(resources, Items.PAPER, "crops/cat_tail_ear", 1),
                    2, new Sample(new ItemStack(Items.FERMENTED_SPIDER_EYE), null),
                    0, model(resources, Items.PAPER, "crops/spider_orchid", 1)));
            default -> null;
        };
    }

    /** 有资源包时使用正式的物品模型，未接受资源包时直接显示该模型的原始图层。 */
    private static Sample model(ResourceProvider resources, Item item, String path, int count) {
        var stack = new ItemStack(item, count);
        stack.set(DataComponents.ITEM_MODEL, Identifier.parse("teaneko:" + path));
        if (resources.getResource(Identifier.parse("teaneko:items/" + path + ".json")).isPresent()) {
            return new Sample(stack, null);
        }
        String name = path.substring(path.lastIndexOf('/') + 1);
        return new Sample(stack, Identifier.parse("teaneko:textures/reader/" + name + ".png"));
    }

    /** 截取原版工作台中的九格、箭头和结果框，保持原版槽位坐标与数量标记。 */
    void draw(GuiGraphicsExtractor g, Font font, int cx, int cy, int width) {
        float scale = width / 128f;
        g.pose().pushMatrix().translate(cx, cy).scale(scale).translate(-87, -43);
        g.blit(RenderPipelines.GUI_TEXTURED, TABLE, 23, 10, 23, 10, 128, 66, 256, 256);
        for (var entry : slots.entrySet()) {
            int slot = entry.getKey();
            int x = slot == 0 ? 124 : 30 + (slot - 1) % 3 * 18;
            int y = slot == 0 ? 35 : 17 + (slot - 1) / 3 * 18;
            var sample = entry.getValue();
            if (sample.image() == null) {
                g.item(sample.stack(), x, y);
            } else {
                g.blit(RenderPipelines.GUI_TEXTURED, sample.image(), x, y, 0, 0, 16, 16, 16, 16);
            }
            g.itemDecorations(font, sample.stack(), x, y);
        }
        g.pose().popMatrix();
    }

    /**
     * 当前书页使用的展示物品及缺少模型时的原图。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Sample(ItemStack stack, @Nullable Identifier image) {
    }
}
