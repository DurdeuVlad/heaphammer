package com.dwurdy.heaphammer.platform.forge;

import com.dwurdy.heaphammer.diagnostics.RetentionTracker;
import com.dwurdy.heaphammer.domain.PlayerAction;
import com.dwurdy.heaphammer.platform.PlayerLifecycleObservers;
import com.dwurdy.heaphammer.platform.PlayerLifecyclePort;
import com.dwurdy.heaphammer.platform.PlayerViewArea;
import com.mojang.authlib.GameProfile;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.EnumConnectionState;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Test logins on Forge 1.12.2, through the server's own login and logout code. */
public final class ForgePlayerLifecyclePort implements PlayerLifecyclePort {
    private static final Logger LOGGER = LogManager.getLogger("heaphammer-players");
    private static final String TEST_NAME_PREFIX = "hh_test_";
    private static final int MAX_OUTBOUND_DRAIN_PER_CALL = 8192;

    private final Map<UUID, Transport> transports = new HashMap<>();
    private volatile RetentionTracker retentionTracker;
    private String lastJoinFailure;
    private String loggedJoinFailure;

    void attach(RetentionTracker tracker) {
        retentionTracker = tracker;
    }

    @Override
    public UUID join(String dimension, String profileName, UUID profileId, double x, double y, double z) {
        lastJoinFailure = null;
        WorldServer world = DirectForgePlatformAdapter.world(dimension);
        if (world == null) return joinFailed("no such dimension: " + dimension);
        MinecraftServer server = DirectForgePlatformAdapter.server();
        PlayerList playerList = server.getPlayerList();
        if (playerList.getPlayerByUUID(profileId) != null) return joinFailed("the test player is already online");

        EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(profileId, profileName),
                new PlayerInteractionManager(world));
        player.dimension = world.provider.getDimension();
        player.setPosition(x, y, z);
        Transport transport = new Transport();
        try {
            transport.connection.setConnectionState(EnumConnectionState.PLAY);
            playerList.initializeConnectionToPlayer(transport.connection, player,
                    new NetHandlerPlayServer(server, transport.connection, player));
        } catch (RuntimeException | LinkageError error) {
            // Another mod's login handler threw; the player may already be listed by then.
            if (playerList.getPlayerByUUID(profileId) == null) {
                world.getPlayerChunkMap().removePlayer(player);
                world.removeEntity(player);
                return joinFailed(error);
            }
            LOGGER.warn("A mod failed while a test player logged in; the player is online, so the test goes on.", error);
        }
        transports.put(profileId, transport);
        player.connection.setPlayerLocation(x, y, z, 0.0F, 0.0F);
        transport.drain();
        PlayerLifecycleObservers.notifyJoined(player);
        observe(player);
        return profileId;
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

    private void observe(EntityPlayerMP player) {
        RetentionTracker tracker = retentionTracker;
        if (tracker != null) tracker.observe(player.getClass().getName(), player);
    }

    @Override
    public boolean perform(String dimension, UUID playerId, PlayerAction action, String targetDimension,
                           double x, double y, double z) {
        EntityPlayerMP player = player(playerId);
        if (player == null) return false;
        PlayerList playerList = DirectForgePlatformAdapter.server().getPlayerList();
        boolean done = true;
        if (action == PlayerAction.LOOKAT) {
            double dx = x - player.posX;
            double dy = y - (player.posY + player.getEyeHeight());
            double dz = z - player.posZ;
            float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
            player.connection.setPlayerLocation(player.posX, player.posY, player.posZ, yaw, pitch);
        } else if (action == PlayerAction.TELEPORT) {
            player.connection.setPlayerLocation(x, y, z, player.rotationYaw, player.rotationPitch);
        } else if (action == PlayerAction.DIMCHANGE) {
            WorldServer target = DirectForgePlatformAdapter.world(targetDimension);
            done = target != null;
            if (done && target.provider.getDimension() == player.dimension) {
                player.connection.setPlayerLocation(x, y, z, player.rotationYaw, player.rotationPitch);
            } else if (done) {
                playerList.transferPlayerToDimension(player, target.provider.getDimension(),
                        (world, entity, yaw) -> entity.setLocationAndAngles(x, y, z, yaw, 0.0F));
            }
        } else if (action == PlayerAction.RESPAWN) {
            NetHandlerPlayServer handler = player.connection;
            // The packet handler that normally asks for a respawn does this too; without it the
            // logout removes the old player and the new one stays online.
            handler.player = playerList.recreatePlayerEntity(player, player.dimension, false);
            observe(handler.player);
        }
        drain(playerId);
        return done;
    }

    @Override
    public boolean quit(String dimension, UUID playerId) {
        EntityPlayerMP player = player(playerId);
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
        List<EntityPlayerMP> players = testPlayers();
        for (EntityPlayerMP player : players) {
            disconnect(player, "HeapHammer cleanup");
        }
        return players.size();
    }

    /** Nothing reads what the server sends to a test player, so throw it away every tick. */
    @Override
    public void housekeepingTick() {
        transports.values().forEach(Transport::drain);
    }

    @Override
    public List<int[]> chunksSeenByPlayers(String dimension, double x, double z) {
        WorldServer world = DirectForgePlatformAdapter.world(dimension);
        if (world == null) return Collections.emptyList();
        BlockPos spawn = world.getSpawnPoint();
        return PlayerViewArea.chunks(DirectForgePlatformAdapter.server().getPlayerList().getViewDistance(), x, z,
                spawn.getX(), spawn.getZ());
    }

    @Override
    public void loadChunk(String dimension, int chunkX, int chunkZ) {
        WorldServer world = DirectForgePlatformAdapter.world(dimension);
        if (world == null || world.getChunkProvider().getLoadedChunk(chunkX, chunkZ) != null) return;
        DirectForgeTicketBridge.loadChunk(world, chunkX, chunkZ);
        DirectForgeTicketBridge.dropIfUnused(world, chunkX, chunkZ);
    }

    private void disconnect(EntityPlayerMP player, String reason) {
        TextComponentString message = new TextComponentString(reason);
        player.connection.onDisconnect(message);
        Transport transport = transports.remove(player.getUniqueID());
        if (transport != null) {
            transport.connection.closeChannel(message);
            transport.drain();
        }
    }

    private void drain(UUID playerId) {
        Transport transport = transports.get(playerId);
        if (transport != null) transport.drain();
    }

    private static List<EntityPlayerMP> testPlayers() {
        MinecraftServer server = DirectForgePlatformAdapter.server();
        List<EntityPlayerMP> players = new ArrayList<>();
        if (server == null || server.getPlayerList() == null) return players;
        for (EntityPlayerMP player : server.getPlayerList().getPlayers()) {
            if (player.getName().startsWith(TEST_NAME_PREFIX)) players.add(player);
        }
        return players;
    }

    private static EntityPlayerMP player(UUID playerId) {
        MinecraftServer server = DirectForgePlatformAdapter.server();
        return server == null ? null : server.getPlayerList().getPlayerByUUID(playerId);
    }

    /** In-memory connection: packets queue in the channel instead of going over a socket. */
    private static final class Transport {
        private final NetworkManager connection = new NetworkManager(EnumPacketDirection.SERVERBOUND);
        private final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInitializer<Channel>() {
            @Override
            protected void initChannel(Channel created) {
                // Mods add their own handlers next to this one and look it up by name.
                created.pipeline().addLast("packet_handler", connection);
            }
        });

        private void drain() {
            for (int i = 0; i < MAX_OUTBOUND_DRAIN_PER_CALL; i++) {
                Object message = channel.readOutbound();
                if (message == null) return;
                ReferenceCountUtil.release(message);
            }
        }
    }
}
