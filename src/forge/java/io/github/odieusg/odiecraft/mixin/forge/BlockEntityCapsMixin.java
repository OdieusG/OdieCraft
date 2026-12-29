package io.github.odieusg.odiecraft.mixin.forge;

import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Some Forge builds (seen on 1.21.8) save a block entity's capabilities with its level's registries, but a
 * block entity in a chunk that is still being generated has no level yet. Bottled Wisdom gives every
 * container a capability (its stored XP), so a server stopping while chests are being generated logged
 * "Failed to save chunk" and lost those chunks. This hands Forge the server's registries in that case.
 * Forge builds without that call are left as they are (require = 0).
 */
@Mixin(BlockEntity.class)
abstract class BlockEntityCapsMixin {
    @Redirect(
            method = "saveAdditional",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;registryAccess()Lnet/minecraft/core/RegistryAccess;"),
            require = 0
    )
    private RegistryAccess odiecraft$registriesWithoutLevel(Level level) {
        if (level != null) {
            return level.registryAccess();
        }
        return ServerLifecycleHooks.getCurrentServer().registryAccess();
    }
}
