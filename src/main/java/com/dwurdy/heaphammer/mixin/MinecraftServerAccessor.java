package com.dwurdy.heaphammer.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Since 1.21.2 a server without players pauses after {@code pause-when-empty-seconds} (default 60)
 * and runs no ticks. Neither Minecraft nor the loaders offer a way to hold that off, so an active
 * run resets the counter.
 */
@Mixin(MinecraftServer.class)
public interface MinecraftServerAccessor {
    @Accessor("emptyTicks")
    void heaphammer$setEmptyTicks(int ticks);
}
