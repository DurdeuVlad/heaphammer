package com.dwurdy.heaphammer.platform.forge;

import com.dwurdy.heaphammer.diagnostics.RetentionTracker;
import com.dwurdy.heaphammer.domain.PlayerAction;
import com.dwurdy.heaphammer.platform.LoginPreparation;
import com.dwurdy.heaphammer.platform.PlayerLifecycleObservers;
import com.dwurdy.heaphammer.platform.PlayerLifecyclePort;
import com.dwurdy.heaphammer.platform.PlayerViewArea;
import com.dwurdy.heaphammer.platform.ReflectivePlayerLifecyclePort;
import com.mojang.authlib.GameProfile;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.AttributeKey;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerNegotiationEvent;
import net.minecraftforge.network.NetworkConstants;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/**
 * Test logins on Forge, the way the game's own test framework makes its mock players.
 *
 * <p>This calls Minecraft directly instead of through reflection: a released Forge jar runs
 * against SRG names, which the build rewrites in code but not in strings, so looking up
 * "ServerPlayer" or "getPlayerList" by name only ever worked in the development environment.
 */
public final class ForgePlayerLifecyclePort implements PlayerLifecyclePort {
    private static final Logger LOGGER = LogManager.getLogger("heaphammer-players");
    private static final String TEST_NAME_PREFIX = "hh_test_";
    private static final int MAX_OUTBOUND_DRAIN_PER_CALL = 8192;

    private final Supplier<MinecraftServer> serverSupplier;
    private final Map<UUID, Transport> transports = new HashMap<>();
    private volatile RetentionTracker retentionTracker;
    private String lastJoinFailure;
    private String loggedJoinFailure;

    public ForgePlayerLifecyclePort(Supplier<MinecraftServer> serverSupplier) {
        this.serverSupplier = serverSupplier;
    }

    public void attach(RetentionTracker tracker) {
        retentionTracker = tracker;
    }

    @Override
    public UUID join(String dimension, String profileName, UUID profileId, double x, double y, double z) {
        lastJoinFailure = null;
        ServerLevel level = level(dimension);
        if (level == null) return joinFailed("no such dimension: " + dimension);
        PlayerList playerList = level.getServer().getPlayerList();
        if (playerList.getPlayer(profileId) != null) return joinFailed("the test player is already online");

        GameProfile profile = new GameProfile(profileId, profileName);
        Transport transport = new Transport();
        try {
            negotiate(transport.connection, profile);
        } catch (RuntimeException | LinkageError error) {
            return joinFailed(error);
        }
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile);
        player.setPos(x, y, z);
        try {
            playerList.placeNewPlayer(transport.connection, player);
        } catch (RuntimeException | LinkageError error) {
            // Another mod's login handler threw; the player may already be listed by then.
            if (playerList.getPlayer(profileId) == null) {
                player.getAdvancements().stopListening();
                ReflectivePlayerLifecyclePort.forgetPlayer(playerList, profileId);
                return joinFailed(error);
            }
            LOGGER.warn("A mod failed while a test player logged in; the player is online, so the test goes on.", error);
        }
        transports.put(profileId, transport);
        // placeNewPlayer moves fresh players to the world spawn, so set the planned position again.
        player.setPos(x, y, z);
        transport.drain();
        PlayerLifecycleObservers.notifyJoined(player);
        RetentionTracker tracker = retentionTracker;
        if (tracker != null) tracker.observe(player.getClass().getName(), player);
        return profileId;
    }

    /** A real login fires this event first. LuckPerms loads the player there and refuses whoever it does not know. */
    private static void negotiate(Connection connection, GameProfile profile) {
        List<Future<Void>> work = new ArrayList<>();
        MinecraftForge.EVENT_BUS.post(new PlayerNegotiationEvent(connection, profile, work));
        LoginPreparation.await(work);
    }

    @Override
    public String lastJoinFailure() {
        return lastJoinFailure;
    }

    /** Every login of a run fails the same way, so the log names the guilty mod once and not hundreds of times. */
    private UUID joinFailed(Throwable error) {
        String reason = String.valueOf(error);
        if (!reason.equals(loggedJoinFailure)) {
            loggedJoinFailure = reason;
            LOGGER.warn("A test login was refused. The mod that caused it is in this stack trace:", error);
        }
        return joinFailed(reason);
    }

    private UUID joinFailed(String reason) {
        lastJoinFailure = reason;
        return null;
    }

    @Override
    public boolean perform(String dimension, UUID playerId, PlayerAction action, String targetDimension,
                           double x, double y, double z) {
        ServerPlayer player = player(playerId);
        if (player == null) return false;
        boolean done = true;
        if (action == PlayerAction.LOOKAT) {
            player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(x, y, z));
        } else if (action == PlayerAction.TELEPORT) {
            player.teleportTo(x, y, z);
        } else if (action == PlayerAction.DIMCHANGE) {
            ServerLevel target = level(targetDimension);
            done = target != null;
            if (done) player.teleportTo(target, x, y, z, player.getYRot(), player.getXRot());
        } else if (action == PlayerAction.RESPAWN) {
            ServerPlayer respawned = player.server.getPlayerList().respawn(player, false);
            // The packet handler that normally asks for a respawn does this; without it the logout
            // removes the old player and the new one stays online.
            respawned.connection.player = respawned;
        }
        drain(playerId);
        return done;
    }

    @Override
    public boolean quit(String dimension, UUID playerId) {
        ServerPlayer player = player(playerId);
        if (player == null) return false;
        disconnect(player, "HeapHammer lifecycle cycle complete");
        return player(playerId) == null;
    }

    @Override
    public int activeTestPlayerCount() {
        return testPlayers().size();
    }

    @Override
    public int cleanupTestPlayers() {
        List<ServerPlayer> players = testPlayers();
        for (ServerPlayer player : players) {
            disconnect(player, "HeapHammer cleanup");
        }
        return players.size();
    }

    /** Nothing reads what the server sends to a test player, so throw it away every tick. */
    @Override
    public void housekeepingTick() {
        for (UUID playerId : transports.keySet()) {
            drain(playerId);
        }
    }

    @Override
    public List<int[]> chunksSeenByPlayers(String dimension, double x, double z) {
        ServerLevel level = level(dimension);
        if (level == null) return Collections.emptyList();
        BlockPos spawn = level.getSharedSpawnPos();
        return PlayerViewArea.chunks(level.getServer().getPlayerList().getViewDistance(), x, z,
                spawn.getX(), spawn.getZ());
    }

    @Override
    public void loadChunk(String dimension, int chunkX, int chunkZ) {
        ServerLevel level = level(dimension);
        if (level != null) level.getChunk(chunkX, chunkZ);
    }

    private void disconnect(ServerPlayer player, String reason) {
        Component message = new TextComponent(reason);
        player.connection.onDisconnect(message);
        Transport transport = transports.remove(player.getUUID());
        if (transport != null) {
            transport.connection.disconnect(message);
            transport.drain();
        }
    }

    private void drain(UUID playerId) {
        Transport transport = transports.get(playerId);
        if (transport != null) transport.drain();
    }

    private List<ServerPlayer> testPlayers() {
        MinecraftServer server = serverSupplier.get();
        List<ServerPlayer> players = new ArrayList<>();
        if (server == null || server.getPlayerList() == null) return players;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.getGameProfile().getName().startsWith(TEST_NAME_PREFIX)) players.add(player);
        }
        return players;
    }

    private ServerPlayer player(UUID playerId) {
        MinecraftServer server = serverSupplier.get();
        return server == null ? null : server.getPlayerList().getPlayer(playerId);
    }

    private ServerLevel level(String dimension) {
        MinecraftServer server = serverSupplier.get();
        ResourceLocation id = dimension == null ? null : ResourceLocation.tryParse(dimension);
        return server == null || id == null ? null : server.getLevel(ResourceKey.create(Registry.DIMENSION_REGISTRY, id));
    }

    /** In-memory connection: packets queue in the channel instead of going over a socket. */
    private static final class Transport {
        private final Connection connection = new Connection(PacketFlow.SERVERBOUND);
        private final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInitializer<Channel>() {
            @Override
            protected void initChannel(Channel created) {
                // Forge and other mods add their own handlers next to this one and look it up by name.
                created.pipeline().addLast("packet_handler", connection);
            }
        });

        private Transport() {
            // Forge notes on the channel during the handshake whether the client has Forge, and the
            // login fails without that note. A test player is a client without mods.
            channel.attr(AttributeKey.<String>valueOf("fml:netversion")).set(NetworkConstants.NOVERSION);
        }

        private void drain() {
            for (int i = 0; i < MAX_OUTBOUND_DRAIN_PER_CALL; i++) {
                Object message = channel.readOutbound();
                if (message == null) return;
                ReferenceCountUtil.release(message);
            }
        }
    }
}
