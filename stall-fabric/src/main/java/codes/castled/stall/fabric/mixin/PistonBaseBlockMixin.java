package codes.castled.stall.fabric.mixin;

import codes.castled.stall.fabric.ShopProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps pistons from moving a block that an extension uses, such as a card reader. */
@Mixin(PistonBaseBlock.class)
abstract class PistonBaseBlockMixin
{
    @Inject(method = "isPushable", at = @At("HEAD"), cancellable = true)
    private static void stall$keepExtensionBlocks(BlockState state, Level level, BlockPos pos, Direction push,
            boolean allowDestroyable, Direction piston, CallbackInfoReturnable<Boolean> callback)
    {
        if (ShopProtection.ownedByExtension(level, pos)) callback.setReturnValue(false);
    }
}
