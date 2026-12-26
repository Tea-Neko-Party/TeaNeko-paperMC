package org.zexnocs.teaneko.client.outline.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.teaneko.client.TeaNekoRenderClient;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;

/**
 * 在原版准星完成实体竞争后复核农业目标。只替换经原版再次命中的方块，不修改全局拾取、碰撞或网络。
 * 一次按住期间若已纠正的植株消失，须松开按键后才能对后方目标开始下一次操作。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.1
 * @version MC-1.8.1
 */
@Mixin(Minecraft.class)
abstract class AgriculturePickMixin {
    @Unique private @Nullable ViewCell teaneko$selected;
    @Unique private @Nullable ViewCell teaneko$attacking;
    @Unique private @Nullable ViewCell teaneko$using;

    /** 原版准星和复核使用同一时刻的玩家视点。方块放置、取物和特殊攻击沿用原始目标。 */
    @Inject(method = "pick(F)V", at = @At("TAIL"))
    private void teaneko$pickField(float partialTick, CallbackInfo callback) {
        var client = Minecraft.getInstance();
        var player = client.player;
        var level = client.level;
        var outline = TeaNekoRenderClient.outline();
        teaneko$selected = null;
        if (!client.options.keyAttack.isDown()) {
            teaneko$attacking = null;
        }
        if (!client.options.keyUse.isDown()) {
            teaneko$using = null;
        }
        if (outline == null || level == null || player == null || player != client.getCameraEntity()
                || !player.isAlive() || player.isSpectator() || player.isSleeping()
                || !(client.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                || client.options.keyPickItem.isDown() || player.getActiveItem().has(DataComponents.ATTACK_RANGE)
                || outline.keepPlacement(player.getMainHandItem())) {
            return;
        }
        var eye = player.getEyePosition(partialTick);
        var border = level.getWorldBorder();
        if (!border.isWithinBounds(eye)) {
            return;
        }
        var target = outline.pick(hit, eye, player.blockInteractionRange(), level, CollisionContext.of(player),
                p -> level.hasChunk(p.getX() >> 4, p.getZ() >> 4) && border.isWithinBounds(p),
                point -> ProjectileUtil.getEntityHitResult(player, eye, point,
                        player.getBoundingBox().expandTowards(point.subtract(eye)).inflate(1),
                        EntitySelector.CAN_BE_PICKED, eye.distanceToSqr(point)) != null);
        if (target != hit) {
            client.hitResult = target;
            teaneko$selected = outline.correctedCell(target);
        }
    }

    /** 准星提取与按键处理之间可能刚好换株、卸载或重载资源。 */
    @Unique
    private boolean teaneko$canContinue(@Nullable ViewCell held) {
        if (held != null && held != teaneko$selected) {
            return false;
        }
        if (teaneko$selected == null) {
            return true;
        }
        var client = Minecraft.getInstance();
        var outline = TeaNekoRenderClient.outline();
        return outline != null && client.level != null && client.hitResult instanceof BlockHitResult hit
                && outline.correctedCell(hit) == teaneko$selected
                && client.level.getBlockState(hit.getBlockPos()).is(Blocks.FARMLAND);
    }

    /** 不向已失效的田块发起第一次挖掘。 */
    @Inject(method = "startAttack()Z", at = @At("HEAD"), cancellable = true)
    private void teaneko$startFieldAttack(CallbackInfoReturnable<Boolean> callback) {
        if (!teaneko$canContinue(teaneko$attacking)) {
            callback.setReturnValue(false);
            return;
        }
        teaneko$attacking = teaneko$selected;
    }

    /** 丢失目标时由原版按松开挖掘处理，保留其取消流程。 */
    @ModifyVariable(method = "continueAttack(Z)V", at = @At("HEAD"), argsOnly = true)
    private boolean teaneko$continueFieldAttack(boolean pressed) {
        if (!pressed || !teaneko$canContinue(teaneko$attacking)) {
            return false;
        }
        teaneko$attacking = teaneko$selected;
        return true;
    }

    /** 只拦截长按过程中失效的目标，初次使用及主副手处理仍交给原版。 */
    @Inject(method = "startUseItem()V", at = @At("HEAD"), cancellable = true)
    private void teaneko$useField(CallbackInfo callback) {
        if (!teaneko$canContinue(teaneko$using)) {
            callback.cancel();
            return;
        }
        teaneko$using = teaneko$selected;
    }
}
