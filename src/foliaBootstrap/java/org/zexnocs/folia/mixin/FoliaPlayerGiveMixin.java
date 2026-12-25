package org.zexnocs.folia.mixin;

import io.papermc.paper.threadedregions.EntityScheduler;
import net.minecraft.server.commands.GiveCommand;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.storage.player.FoliaPlayerActions;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.folia.storage.player.IFoliaPlayerDeferred;

import java.util.function.Consumer;

/**
 * 在给予命令的原实体回调中复核交付票。已计入成功反馈的每一堆必须原样续行。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = GiveCommand.class, remap = false)
abstract class FoliaPlayerGiveMixin {
    /** 保留原版调度和满包掉落分支，不能让在途拒收被当成满包或丢掉整批物品。 */
    @Redirect(method = "giveItem", require = 1, allow = 1, at = @At(value = "INVOKE",
            target = "Lio/papermc/paper/threadedregions/EntityScheduler;"
                    + "scheduleOrExecute(Ljava/util/function/Consumer;)Ljava/lang/Boolean;"))
    private static Boolean teaneko$give(EntityScheduler scheduler, Consumer<ServerPlayer> give) {
        return scheduler.scheduleOrExecute((ServerPlayer player) -> {
            if (FoliaPlayerStorage.held(player)) {
                ((IFoliaPlayerDeferred) player).teaneko$actions().defer(FoliaPlayerActions.Kind.GIVE,
                        () -> give.accept(player));
            } else {
                give.accept(player);
            }
        });
    }
}
