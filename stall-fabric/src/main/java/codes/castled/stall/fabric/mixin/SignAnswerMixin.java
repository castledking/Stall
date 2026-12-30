package codes.castled.stall.fabric.mixin;

import codes.castled.stall.fabric.StallFabric;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.FilteredText;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Takes the text a player typed on a sign that Stall opened for them. That sign isn't in the world. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class SignAnswerMixin
{
    @Shadow public ServerPlayer player;

    @Inject(method = "updateSignText", at = @At("HEAD"), cancellable = true)
    private void stall$answer(ServerboundSignUpdatePacket packet, List<FilteredText> lines, CallbackInfo callback)
    {
        if (!lines.isEmpty() && StallFabric.signAnswered(player, packet, lines.getFirst().raw())) callback.cancel();
    }
}
