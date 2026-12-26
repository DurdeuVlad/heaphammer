package com.dwurdy.heaphammer.platform.neoforge;

import com.dwurdy.heaphammer.domain.PlayerAction;
import com.dwurdy.heaphammer.platform.LoginPreparation;
import com.dwurdy.heaphammer.platform.PlayerLifecyclePort;
import com.dwurdy.heaphammer.platform.ReflectivePlayerLifecyclePort;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerNegotiationEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/** NeoForge entry point for the shared cross-version player lifecycle bridge. */
public final class NeoForgePlayerLifecyclePort implements PlayerLifecyclePort {
    private final ReflectivePlayerLifecyclePort delegate;

    public NeoForgePlayerLifecyclePort(Supplier<?> serverSupplier) {
        this.delegate = new ReflectivePlayerLifecyclePort(serverSupplier, (connection, profile) ->
                negotiate((MinecraftServer) serverSupplier.get(), (Connection) connection, (GameProfile) profile));
    }

    /** Lets mods load the player before the login, as they do for a real one. */
    private static void negotiate(MinecraftServer server, Connection connection, GameProfile profile) {
        List<Future<Void>> work = new ArrayList<>();
        NeoForge.EVENT_BUS.post(new PlayerNegotiationEvent(connection, profile, work));
        work.addAll(LuckPermsLogin.begin(server, connection, profile));
        LoginPreparation.await(work);
    }

    public void attach(com.dwurdy.heaphammer.diagnostics.RetentionTracker tracker) {
        delegate.attach(tracker);
    }

    @Override
    public UUID join(String dimension, String profileName, UUID profileId, double x, double y, double z) {
        return delegate.join(dimension, profileName, profileId, x, y, z);
    }

    @Override
    public boolean perform(String dimension, UUID playerId, PlayerAction action, String targetDimension,
                           double x, double y, double z) {
        return delegate.perform(dimension, playerId, action, targetDimension, x, y, z);
    }

    @Override
    public boolean quit(String dimension, UUID playerId) {
        return delegate.quit(dimension, playerId);
    }

    @Override
    public int activeTestPlayerCount() {
        return delegate.activeTestPlayerCount();
    }

    @Override
    public int cleanupTestPlayers() {
        return delegate.cleanupTestPlayers();
    }

    @Override
    public void housekeepingTick() {
        delegate.housekeepingTick();
    }

    @Override
    public String lastJoinFailure() {
        return delegate.lastJoinFailure();
    }

    @Override
    public java.util.List<int[]> chunksSeenByPlayers(String dimension, double x, double z) {
        return delegate.chunksSeenByPlayers(dimension, x, z);
    }

    @Override
    public void loadChunk(String dimension, int chunkX, int chunkZ) {
        delegate.loadChunk(dimension, chunkX, chunkZ);
    }
}
