package org.zexnocs.folia.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

import java.util.Optional;

/**
 * 将已登记玩家的每次原版保存交给同一写者，登录禁止使用旧备份或旧名称文件。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = PlayerDataStorage.class, remap = false)
abstract class FoliaPlayerStorageMixin {
    /** 在原版吞掉异常或静默禁存之前接管。 */
    @Inject(method = "save(Lnet/minecraft/world/entity/player/Player;)V",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$save(Player player, CallbackInfo callback) {
        if (FoliaPlayerStorage.ordinary((PlayerDataStorage) (Object) this, player)) {
            callback.cancel();
        }
    }

    /** 装入正式路径失败时异常直接向上传播，避免原版创建空背包重新入服。 */
    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$load(NameAndId profile, CallbackInfoReturnable<Optional<CompoundTag>> callback) {
        FoliaPlayerStorage.login((PlayerDataStorage) (Object) this, profile, callback::setReturnValue);
    }
}
