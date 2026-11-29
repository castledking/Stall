package codes.castled.stall.fabric.mixin;

import codes.castled.stall.fabric.StallFabric;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(SignBlockEntity.class)
abstract class SignBlockEntityMixin
{
    // Only valid edits reach the editor reset, and the submitted text has already been applied.
    @Group(name = "stall$sign", min = 1, max = 1)
    @Inject(method = "updateSignText(Lnet/minecraft/world/entity/player/Player;ZLjava/util/List;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/SignBlockEntity;setAllowedPlayerEditor(Ljava/util/UUID;)V"), require = 0)
    private void stall$legacySign(Player player, boolean front, List<?> messages, CallbackInfo ci)
    {
        if (front) StallFabric.signEdited(player, (SignBlockEntity) (Object) this);
    }

    @Group(name = "stall$sign", min = 1, max = 1)
    @Inject(method = "updateSignText(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/block/entity/SignTextSlot;Ljava/util/List;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/SignBlockEntity;setAllowedPlayerEditor(Ljava/util/UUID;)V"), require = 0)
    private void stall$modernSign(Player player, @Coerce Object slot, List<?> messages, CallbackInfo ci)
    {
        if (slot instanceof Enum<?> side && side.name().equals("FRONT"))
        {
            StallFabric.signEdited(player, (SignBlockEntity) (Object) this);
        }
    }
}
