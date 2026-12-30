package codes.castled.stall.fabric.mixin;

import codes.castled.stall.fabric.StallFabric;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ScreenInputMixin {
    @Shadow public ServerPlayer player;
    // entityId is read on the server thread after the vanilla packet thread check.
    @Inject(method = "handleInteract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;entityId()I"), cancellable = true)
    private void stall$target(ServerboundInteractPacket packet, CallbackInfo ci) {
        if (!StallFabric.screenTarget(player, packet.entityId())) return;
        if (packet.hand() == InteractionHand.MAIN_HAND) StallFabric.useScreen(player);
        ci.cancel();
    }

    @Inject(method = "handlePlayerAction", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket;getAction()Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket$Action;"),
            cancellable = true)
    private void stall$screen(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        if (packet.getAction() == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND
                && StallFabric.useScreen(player)) ci.cancel();
    }
}
