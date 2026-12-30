package codes.castled.stall.fabric.mixin;

import codes.castled.stall.fabric.StallFabric;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Use the actual placed position and stack. This covers either hand and replacement of grass or snow. */
@Mixin(BlockItem.class)
abstract class BlockItemMixin {
    @Inject(method = "placeBlock", at = @At("RETURN"))
    private void stall$placed(BlockPlaceContext context, BlockState state, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValue() && context.getPlayer() instanceof ServerPlayer player)
            StallFabric.blockPlaced(player, context.getClickedPos(), context.getItemInHand());
    }
}
