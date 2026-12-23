package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Gate;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

import static org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils.parse;

/**
 * 土面、支撑架和交叉植株都固定朝向。展示仅在状态改变时同步，不承担交互或生长计时。
 * 卸载时由世界回收，恢复后根据区块内的真实品系重建。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
@Component
final class CropVisuals {
    private static final NamespacedKey OWNER = new NamespacedKey("teaneko", "crop/view");
    private static final NamespacedKey FRAME = new NamespacedKey("teaneko", "crop/frame");
    private static final NamespacedKey SINGLE = parse(NekoCrops.SINGLE_MODEL, "单层作物架");
    private static final NamespacedKey SOIL = parse(NekoCrops.FIELD_MODEL, "育种田");
    private static final double VIEW_Y = 0.95;
    // 所有生长阶段都从贴图底行生根。模型原点在中心，底面紧贴 15/16 高的耕地。
    private static final float PLANT_LIFT = (float) (15.0 / 16 + 0.5 - VIEW_Y);
    private final CropBreeding breeding;
    private final FoliaExecutionService execution;
    private final ILogger logger;

    CropVisuals(CropBreeding breeding, FoliaExecutionService execution, ILogger logger) {
        this.breeding = breeding;
        this.execution = execution;
        this.logger = logger;
    }

    /**
     * 在目标区域内共用一次小范围查询。显示故障不能回滚已经提交的田间状态或重复发放收成。
     *
     * @param block 育种田或支撑架所在的方块
     * @param instance 本次放置的身份
     * @param state 已提交的田间状态
     * @param now 结算时间戳，单位为毫秒
     * @param wake 是否由到期唤醒触发，区块恢复时不播放成熟动画
     */
    void render(Block block, FoliaBlockInstance instance, CropFieldState state, long now, boolean wake) {
        try {
            boolean support = instance.type().equals(NekoCrops.RACK);
            boolean rotate = false;
            if (support) {
                if (!(block.getBlockData() instanceof Gate gate)) {
                    return;
                }
                if (gate.isOpen() || gate.isInWall()) {
                    gate.setOpen(false);
                    gate.setInWall(false);
                    block.setBlockData(gate, false);
                }
                rotate = gate.getFacing() == BlockFace.EAST || gate.getFacing() == BlockFace.WEST;
            }
            var center = block.getLocation().add(0.5, VIEW_Y, 0.5);
            ItemDisplay frame = null;
            ItemDisplay plant = null;
            for (var entity : center.getWorld().getNearbyEntitiesByType(ItemDisplay.class, center, 0.2)) {
                if (!owned(entity, instance)) {
                    continue;
                }
                if (entity.getPersistentDataContainer().has(FRAME)) {
                    if (frame == null) {
                        frame = entity;
                        continue;
                    }
                } else if (plant == null && state.plant() != null) {
                    plant = entity;
                    continue;
                }
                // 清除收种后的旧植株或重复展示，不影响同格其他插件的实体。
                entity.remove();
            }
            renderFrame(center, instance, support ? SINGLE : SOIL, rotate, frame);
            renderPlant(block, center, instance, state, plant, now, wake);
        } catch (RuntimeException failure) {
            logger.error("育种田", "更新田间外观失败，实例 " + instance.instanceId(), failure);
        }
    }

    /** 土面和支撑架都以方块中心为模型原点。已有展示朝向不变时无需重复发送。 */
    private static void renderFrame(Location center, FoliaBlockInstance instance, NamespacedKey model,
                                    boolean rotate, @Nullable ItemDisplay frame) {
        String pose = model.asString() + (rotate ? "/x" : "/z");
        if (frame != null && pose.equals(frame.getPersistentDataContainer().get(FRAME, PersistentDataType.STRING))) {
            return;
        }
        var stack = displayStack(model.equals(SOIL) ? Material.PAPER : Material.OAK_FENCE_GATE, model);
        var matrix = new Matrix4f().translate(0, (float) (0.5 - VIEW_Y), 0);
        if (rotate) {
            matrix.rotateY((float) (Math.PI / 2));
        }
        show(center, instance, frame, entity -> {
            entity.setItemStack(stack);
            entity.setTransformationMatrix(matrix);
            entity.getPersistentDataContainer().set(FRAME, PersistentDataType.STRING, pose);
        });
    }

    /** 按品系与实际生长阶段切换整株贴图，几何尺寸与根部位置固定。 */
    private void renderPlant(Block block, Location center, FoliaBlockInstance instance, CropFieldState state,
                             @Nullable ItemDisplay display, long now, boolean wake) {
        var plant = state.plant();
        if (plant == null) {
            return;
        }
        boolean mature = plant.matureAt() <= now;
        var strain = plant.strain();
        var base = breeding.species(strain.species()).model(strain);
        var sprite = displayStack(Material.PAPER, FoliaItemModelUtils.stage(base, plant.stage(now)));
        var crop = show(center, instance, display, entity -> {
            entity.setItemStack(sprite);
            entity.setTransformationMatrix(new Matrix4f().translate(0, PLANT_LIFT, 0));
        });
        if (mature && wake && strain.species().equals(NekoCrops.CAT_TAIL)) {
            center.getWorld().playSound(center, Sound.ENTITY_CAT_PURR, 0.6f, 1.35f);
            var id = crop.getUniqueId();
            swing(block, instance, id, 1, -0.22f);
            swing(block, instance, id, 5, 0.22f);
            swing(block, instance, id, 9, 0);
        }
    }

    /** 展示只需要外观，无需给客户端发送种苗的物品身份、品系数据和说明。 */
    private static ItemStack displayStack(Material carrier, NamespacedKey model) {
        var stack = ItemStack.of(carrier);
        if (!stack.editMeta(meta -> meta.setItemModel(model))) {
            throw new IllegalStateException("无法设置田间展示模型：" + model);
        }
        return stack;
    }

    /**
     * 优先更新同一展示。新实体在加入世界前完成模型、位姿与归属标记，避免暴露未完成的空展示。
     *
     * @param center 同一位置的共享查询中心
     * @param instance 放置实例，区分同一格先后登记的田块
     * @param current 当前角色的已有展示，缺失时创建
     * @param appearance 写入本次外观和变换
     * @return 完成更新的展示实体，仅在当前区域回调内使用
     */
    private static ItemDisplay show(Location center, FoliaBlockInstance instance, @Nullable ItemDisplay current,
                                    Consumer<ItemDisplay> appearance) {
        if (current != null) {
            if (current.getBillboard() != Display.Billboard.FIXED) {
                current.setBillboard(Display.Billboard.FIXED);
            }
            appearance.accept(current);
            return current;
        }
        return center.getWorld().spawn(center, ItemDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setInvulnerable(true);
            entity.setGravity(false);
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            entity.setViewRange(0.5f);
            entity.getPersistentDataContainer().set(OWNER, PersistentDataType.STRING, instance.instanceId().toString());
            appearance.accept(entity);
        });
    }

    /** 只在成熟瞬间插值摆动三次。收种、替换或区块卸载后旧标识不能控制新植株。 */
    private void swing(Block block, FoliaBlockInstance instance, UUID id, long delay, float angle) {
        execution.runAtBlockLater(block, delay, current -> {
            if (current.getWorld().getEntity(id) instanceof ItemDisplay display && owned(display, instance)
                    && !display.getPersistentDataContainer().has(FRAME)) {
                display.setInterpolationDuration(4);
                display.setInterpolationDelay(0);
                display.setTransformationMatrix(new Matrix4f().translate(0, PLANT_LIFT - 0.5f, 0)
                        .rotateZ(angle).translate(0, 0.5f, 0));
            }
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.warn("育种田", "穗尖摆动失败，实例 " + instance.instanceId(), TaskFuture.unwrapException(failure));
            }
        });
    }

    /** 每条花粉轨迹从实际亲本方向收向中心，开始授粉时仅绘制一次。 */
    void pollen(Block block, List<CropParent> parents) {
        var center = block.getLocation().add(0.5, 1, 0.5);
        var pollen = new Particle.Trail(center, Color.fromRGB(255, 218, 103), 18);
        for (var parent : parents) {
            int x = parent.slot() % 3 - 1;
            int z = parent.slot() / 3 - 1;
            var source = center.clone().add(x, 0.66, z);
            block.getWorld().spawnParticle(Particle.TRAIL, source, 3, 0.07, 0.08, 0.07, 0, pollen);
        }
    }

    /** 仅清理本次放置产生的显示，不碰同位置的其他展示实体。 */
    void remove(Block block, FoliaBlockInstance instance) {
        var center = block.getLocation().add(0.5, VIEW_Y, 0.5);
        for (var entity : block.getWorld().getNearbyEntitiesByType(ItemDisplay.class, center, 0.2)) {
            if (owned(entity, instance)) {
                entity.remove();
            }
        }
    }

    private static boolean owned(ItemDisplay display, FoliaBlockInstance instance) {
        return Bukkit.isOwnedByCurrentRegion(display) && instance.instanceId().toString().equals(
                display.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING));
    }
}
