package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.item.api.FoliaMenuIcons;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModels;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewSwing;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.List;

import static org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils.parse;

/**
 * 从已经提交的育种田和植株状态提取公开外观。这里不写实物，不持有显示实体或玩家连接。
 * 一次性效果和可重建的模型分开发送，任何外观故障均不能回滚收成或播种。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
@Component
@FoliaMenuIcons(focus = CropItemModels.FOCUS)
@FoliaViewModels({
        @FoliaViewModel(value = "teaneko:crops/weed", template = NekoCrops.CROSS, detail = true, lift = 15f / 16),
        @FoliaViewModel(value = "teaneko:crops/vine", template = NekoCrops.CROSS, detail = true, lift = 15f / 16),
        @FoliaViewModel(value = "teaneko:crops/bramble", template = NekoCrops.CROSS, detail = true, lift = 15f / 16)
})
final class CropVisuals {
    static final List<NamespacedKey> WEEDS = List.of(parse("teaneko:crops/weed", "普通杂草"),
            parse("teaneko:crops/vine", "蔓草"), parse("teaneko:crops/bramble", "棘草"));
    private static final NamespacedKey SOIL = parse(NekoCrops.FIELD_MODEL, "育种田");
    private static final FoliaViewSwing MATURE = new FoliaViewSwing(0.22f, 4);
    private final CropBreeding breeding;
    private final FoliaRenderService renderer;
    private final ILogger logger;

    CropVisuals(CropBreeding breeding, FoliaRenderService renderer, ILogger logger) {
        this.breeding = breeding;
        this.renderer = renderer;
        this.logger = logger;
    }

    /** 只公开当前形态和阶段。区块恢复直接呈现最新状态，不补播成熟动作。 */
    void render(Block block, FoliaBlockInstance instance, CropFieldState state, long now, boolean wake) {
        try {
            var element = state.element();
            if (element != null) {
                renderer.show(block, ElementSeedAppearance.view(instance.instanceId(), element.origin().plantId(),
                    element.origin().tier(), element.stage(now), element.stock().expanded()), null);
                return;
            }
            var plant = state.plant();
            FoliaBlockView.Detail detail = null;
            boolean swing = false;
            if (plant != null) {
                var strain = plant.strain();
                int weed = plant.weed(now);
                var model = weed > 0 ? WEEDS.get(weed - 1) : breeding.species(strain.species()).model(strain);
                detail = new FoliaBlockView.Detail(plant.id(), model, weed > 0 ? null : plant.stage(now),
                        FoliaViewRotation.NONE);
                swing = wake && now >= plant.matureAt() && strain.species().equals(NekoCrops.CAT_TAIL);
            }
            renderer.show(block, new FoliaBlockView(instance.instanceId(), SOIL, FoliaViewRotation.NONE, detail),
                    swing ? MATURE : null);
            if (swing) {
                var center = block.getLocation().add(0.5, 0.95, 0.5);
                block.getWorld().playSound(center, Sound.ENTITY_CAT_PURR, 0.6f, 1.35f);
            }
        } catch (RuntimeException failure) {
            logger.error("育种田", "更新田间外观失败，实例 " + instance.instanceId(), failure);
        }
    }

    /** 每条花粉轨迹从实际亲本方向收向中心，开始授粉时仅绘制一次。 */
    void pollen(Block block, List<CropParent> parents) {
        try {
            var center = block.getLocation().add(0.5, 1, 0.5);
            var pollen = new Particle.Trail(center, Color.fromRGB(255, 218, 103), 18);
            for (var parent : parents) {
                int x = parent.dx();
                int z = parent.dz();
                var source = center.clone().add(x, 0.66, z);
                block.getWorld().spawnParticle(Particle.TRAIL, source, 3, 0.07, 0.08, 0.07, 0, pollen);
            }
        } catch (RuntimeException failure) {
            logger.warn("育种田", "显示授粉轨迹失败。", failure);
        }
    }

    /** 只撤回该次放置，不影响同一坐标的新实例。 */
    void remove(Block block, FoliaBlockInstance instance) {
        renderer.remove(block, instance.instanceId());
    }
}
