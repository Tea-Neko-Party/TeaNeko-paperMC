package org.zexnocs.folia.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.Dynamic3CommandExceptionType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.commands.item.BlockItemAccessor;
import net.minecraft.world.Container;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 原版物品命令取槽前拒绝将受保护容器用作复制源或目标。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = BlockItemAccessor.class, remap = false)
abstract class FoliaContainerItemCommandMixin {
    /** 沿用调用命令的目标不可用错误，不能允许只执行半边转移。 */
    @Inject(method = "getContainer", at = @At("HEAD"), require = 1, allow = 1)
    private static void teaneko$command(CommandSourceStack source, BlockPos pos, Dynamic3CommandExceptionType error,
                                        CallbackInfoReturnable<Container> callback) throws CommandSyntaxException {
        if (FoliaContainerGuard.held(source.getLevel(), pos)) {
            throw error.create(pos.getX(), pos.getY(), pos.getZ());
        }
    }
}
