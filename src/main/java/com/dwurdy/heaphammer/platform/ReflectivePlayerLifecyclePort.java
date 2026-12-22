package com.dwurdy.heaphammer.platform;

import com.dwurdy.heaphammer.diagnostics.RetentionTracker;
import com.dwurdy.heaphammer.domain.PlayerAction;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Loader-neutral reflective bridge for the server-side player lifecycle.
 * Minecraft changed PlayerList and Connection signatures across the supported
 * branches. Keeping the compatibility logic here lets Fabric and NeoForge
 * adapters share one implementation while still using the real login,
 * respawn, and disconnect path when the running version exposes it.
 */
public final class ReflectivePlayerLifecyclePort implements PlayerLifecyclePort {
    private static final Logger LOGGER = LogManager.getLogger("heaphammer-players");
    private static final String TEST_NAME_PREFIX = "hh_test_";
    private static final String[] PLAYER_CLASS_NAMES = {
            "net.minecraft.server.level.ServerPlayer",
            "net.minecraft.server.network.ServerPlayerEntity"
    };
    private static final String[] PLAYER_GAME_MODE_CLASS_NAMES = {
            "net.minecraft.server.level.ServerPlayerGameMode",
            "net.minecraft.server.network.ServerPlayerInteractionManager"
    };
    private static final String[] CONNECTION_CLASS_NAMES = {
            "net.minecraft.network.Connection",
            "net.minecraft.network.ClientConnection"
    };
    private static final String[] PACKET_FLOW_CLASS_NAMES = {
            "net.minecraft.network.protocol.PacketFlow",
            "net.minecraft.network.packet.PacketFlow"
    };
    private static final int MAX_OUTBOUND_DRAIN_PER_CALL = 8192;
    private final Supplier<?> serverSupplier;
    private volatile RetentionTracker retentionTracker;
    private String lastJoinFailure;
    private String loggedJoinFailure;

    private final BiConsumer<Object, Object> beforeLogin;

    public ReflectivePlayerLifecyclePort(Supplier<?> serverSupplier) {
        this(serverSupplier, (connection, profile) -> { });
    }

    /** @param beforeLogin gets the connection and the profile before each login, to tell other mods about it */
    public ReflectivePlayerLifecyclePort(Supplier<?> serverSupplier, BiConsumer<Object, Object> beforeLogin) {
        this.serverSupplier = serverSupplier;
        this.beforeLogin = beforeLogin;
    }

    public void attach(RetentionTracker tracker) {
        retentionTracker = tracker;
    }

    @Override
    public UUID join(String dimension, String profileName, UUID playerId, double x, double y, double z) {
        Object server = serverSupplier.get();
        Object playerList = value(invoke(server, "getPlayerList"));
        lastJoinFailure = null;
        if (server == null || playerList == null) return joinFailed("the server has no player list");
        if (value(invoke(playerList, "getPlayer", playerId)) != null) return joinFailed("the test player is already online");

        Object level = findLevel(server, dimension);
        Object profile = construct("com.mojang.authlib.GameProfile", playerId, profileName);
        Object cookie = createInitialCookie(profile);
        Object clientInformation = value(invoke(cookie, "clientInformation"));
        if (level == null || profile == null) return joinFailed("no such dimension or player profile");

        // The whitelist and the player limit are not asked: they guard against outsiders, and a
        // test login refused by them would make this workload useless on every whitelisted server.
        Object connection = constructConnection();
        if (connection == null) return joinFailed("this Minecraft version has no compatible connection class");
        try {
            beforeLogin.accept(connection, profile);
        } catch (RuntimeException | LinkageError error) {
            return joinFailed(error);
        }
        Object player = constructPlayer(server, level, profile, clientInformation);
        if (player == null) return joinFailed("this Minecraft version has no compatible player class");

        invoke(player, "setPos", x, y, z);
        Invocation placed = invoke(playerList, "placeNewPlayer", connection, player, cookie);
        if (!placed.found && placed.failure == null) placed = invoke(playerList, "placeNewPlayer", connection, player);
        // placeNewPlayer is the authoritative join boundary. On some
        // historical runtimes the player-list lookup becomes visible only
        // after this call returns, so immediate list visibility is only a
        // fallback for runtimes that do not report the invocation cleanly.
        if (!placed.found && !isPlayerTracked(playerList, player, playerId)) {
            discardUnplacedPlayer(playerList, player, playerId);
            return placed.failure != null ? joinFailed(placed.failure) : joinFailed("the login did not complete");
        }
        if (placed.failure != null) {
            LOGGER.warn("A mod failed while a test player logged in; the player is online, so the test goes on.", placed.failure);
        }

        // placeNewPlayer relocates fresh players to the world spawn point,
        // overriding the earlier setPos. Re-apply the planned position so
        // cohort ring geometry survives the authoritative join boundary.
        invoke(player, "setPos", x, y, z);

        // The EmbeddedChannel backing this synthetic connection has no client
        // draining its outbound queue. Consume it so login packets do not
        // accumulate for the lifetime of the session.
        drainOutbound(connection);
        PlayerLifecycleObservers.notifyJoined(player);
        RetentionTracker tracker = retentionTracker;
        if (tracker != null) tracker.observe(player.getClass().getName(), player);
        return playerId;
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

    /**
     * Creating a server player already registers its advancement listeners and statistics under
     * its UUID, and only a completed login has a logout that takes them out again. Without this,
     * every login another mod interrupts would leave about 3 MB behind in a large pack.
     */
    static void discardUnplacedPlayer(Object playerList, Object player, UUID playerId) {
        invoke(value(invoke(player, "getAdvancements")), "stopListening");
        forgetPlayer(playerList, playerId);
    }

    /** Drops every per-player entry of the player list. Goes by field type, so it needs no mapped names. */
    public static void forgetPlayer(Object playerList, UUID playerId) {
        for (Class<?> type = playerList.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !Map.class.isAssignableFrom(field.getType())) continue;
                try {
                    field.setAccessible(true);
                    Map<?, ?> byPlayer = (Map<?, ?>) field.get(playerList);
                    if (byPlayer != null) byPlayer.remove(playerId);
                } catch (Exception ignored) {
                    // An unmodifiable or unrelated map holds nothing of this player.
                }
            }
        }
    }

    @Override
    public List<int[]> chunksSeenByPlayers(String dimension, double x, double z) {
        Object server = serverSupplier.get();
        Object level = findLevel(server, dimension);
        if (level == null) return Collections.emptyList();
        Object viewDistance = value(invoke(value(invoke(server, "getPlayerList")), "getViewDistance"));
        Object spawn = value(invoke(level, "getSharedSpawnPos"));
        Object spawnX = value(invoke(spawn, "getX"));
        Object spawnZ = value(invoke(spawn, "getZ"));
        return PlayerViewArea.chunks(viewDistance instanceof Integer ? (Integer) viewDistance : 10, x, z,
                spawnX instanceof Integer ? (Integer) spawnX : (int) x,
                spawnZ instanceof Integer ? (Integer) spawnZ : (int) z);
    }

    @Override
    public void loadChunk(String dimension, int chunkX, int chunkZ) {
        invoke(findLevel(serverSupplier.get(), dimension), "getChunk", chunkX, chunkZ);
    }

    @Override
    public boolean perform(String dimension, UUID playerId, PlayerAction action, String targetDimension,
                           double x, double y, double z) {
        Object server = serverSupplier.get();
        Object playerList = value(invoke(server, "getPlayerList"));
        Object player = value(invoke(playerList, "getPlayer", playerId));
        if (server == null || playerList == null || player == null) return false;

        if (action == PlayerAction.LOOKAT) {
            boolean looked = lookAt(player, x, y, z);
            drainPlayerConnection(player);
            return looked;
        }
        if (action == PlayerAction.TELEPORT) {
            boolean moved = invoke(player, "teleportTo", x, y, z).found;
            drainPlayerConnection(player);
            return moved;
        }
        if (action == PlayerAction.DIMCHANGE) {
            Object target = findLevel(server, targetDimension);
            if (target == null) return false;
            Object yaw = value(invoke(player, "getYRot"));
            Object pitch = value(invoke(player, "getXRot"));
            boolean moved = invoke(player, "teleportTo", target, x, y, z, Collections.emptySet(),
                    yaw == null ? Float.valueOf(0.0F) : yaw,
                    pitch == null ? Float.valueOf(0.0F) : pitch).found;
            drainPlayerConnection(player);
            return moved;
        }
        if (action == PlayerAction.RESPAWN) {
            boolean respawned = respawn(playerList, player);
            drainPlayerConnection(player);
            return respawned;
        }
        drainPlayerConnection(player);
        return true;
    }

    @Override
    public boolean quit(String dimension, UUID playerId) {
        Object playerList = value(invoke(serverSupplier.get(), "getPlayerList"));
        Object player = value(invoke(playerList, "getPlayer", playerId));
        return player != null && disconnect(player, "HeapHammer lifecycle cycle complete")
                && value(invoke(playerList, "getPlayer", playerId)) == null;
    }

    @Override
    public int activeTestPlayerCount() {
        Object playerList = value(invoke(serverSupplier.get(), "getPlayerList"));
        int count = 0;
        for (Object player : iterable(value(invoke(playerList, "getPlayers")))) {
            if (isTestPlayer(player)) count++;
        }
        return count;
    }

    @Override
    public int cleanupTestPlayers() {
        Object playerList = value(invoke(serverSupplier.get(), "getPlayerList"));
        List<Object> players = new ArrayList<>();
        for (Object player : iterable(value(invoke(playerList, "getPlayers")))) {
            if (isTestPlayer(player)) players.add(player);
        }
        int count = 0;
        for (Object player : players) {
            if (disconnect(player, "HeapHammer cleanup")) count++;
        }
        return count;
    }

    /**
     * Server-side packets written to a synthetic connection have nowhere to
     * go: the EmbeddedChannel queues them as outbound messages forever. Drain
     * every online test player's connection once per tick so held-online
     * cohort workloads do not turn HeapHammer into the leak it is measuring.
     */
    @Override
    public void housekeepingTick() {
        Object server = serverSupplier.get();
        Object playerList = value(invoke(server, "getPlayerList"));
        for (Object player : iterable(value(invoke(playerList, "getPlayers")))) {
            if (isTestPlayer(player)) {
                drainPlayerConnection(player);
            }
        }
    }

    /**
     * Rotates the player so its view vector points at the given position.
     * Raycast- and observation-style mods read the rotation fields on the
     * server side; no client acknowledgement is required.
     */
    private static boolean lookAt(Object player, double x, double y, double z) {
        Double eyeX = asDouble(value(invoke(player, "getX")));
        Double eyeY = asDouble(value(invoke(player, "getEyeY")));
        Double eyeZ = asDouble(value(invoke(player, "getZ")));
        if (eyeX == null || eyeZ == null) return false;
        if (eyeY == null) {
            Double feetY = asDouble(value(invoke(player, "getY")));
            Double eyeHeight = asDouble(value(invoke(player, "getEyeHeight")));
            if (feetY == null || eyeHeight == null) return false;
            eyeY = feetY + eyeHeight;
        }
        double dx = x - eyeX;
        double dy = y - eyeY;
        double dz = z - eyeZ;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(Math.atan2(-dy, Math.sqrt(dx * dx + dz * dz)));
        boolean applied = invoke(player, "setRot", yaw, pitch).found;
        if (!applied) {
            applied = invoke(player, "setYRot", yaw).found & invoke(player, "setXRot", pitch).found;
        }
        invoke(player, "setYHeadRot", yaw);
        invoke(player, "setYBodyRot", yaw);
        setFieldValue(player, "yRotO", yaw);
        setFieldValue(player, "xRotO", pitch);
        setFieldValue(player, "yHeadRotO", yaw);
        setFieldValue(player, "yBodyRotO", yaw);
        return applied;
    }

    private static void drainPlayerConnection(Object player) {
        Object listener = fieldValue(player, "connection");
        drainOutbound(fieldValue(listener, "connection"));
    }

    /**
     * Consumes outbound messages queued on the connection's channel and
     * releases any reference-counted payloads. Bounded per call so the drain
     * itself stays inside the tick budget.
     */
    private static void drainOutbound(Object connection) {
        Object channel = fieldValue(connection, "channel");
        if (channel == null) return;
        for (int i = 0; i < MAX_OUTBOUND_DRAIN_PER_CALL; i++) {
            Object message = value(invoke(channel, "readOutbound"));
            if (message == null) return;
            invokeStatic("io.netty.util.ReferenceCountUtil", "release", message);
        }
    }

    private static Double asDouble(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : null;
    }

    private static boolean respawn(Object playerList, Object player) {
        if (playerList == null || player == null) return false;
        for (Method method : methods(playerList.getClass(), "respawn")) {
            Class<?>[] types = method.getParameterTypes();
            if (types.length < 2 || !types[0].isAssignableFrom(player.getClass()) || !isBoolean(types[1])) continue;
            Object[] args = new Object[types.length];
            args[0] = player;
            args[1] = Boolean.FALSE;
            for (int i = 2; i < types.length; i++) args[i] = defaultValue(types[i]);
            try {
                method.setAccessible(true);
                Object respawned = method.invoke(playerList, args);
                // The packet handler that normally asks for a respawn points itself at the new
                // player. Skipping that made the later logout remove the old one and leave the
                // new one online for good.
                if (respawned != null) setFieldValue(fieldValue(respawned, "connection"), "player", respawned);
                return respawned != null;
            } catch (Exception ignored) {
                // Try another version-specific overload, if present.
            }
        }
        return false;
    }

    private static boolean disconnect(Object player, String message) {
        Object listener = fieldValue(player, "connection");
        if (listener == null) return false;
        for (Method method : methods(listener.getClass(), "onDisconnect")) {
            if (method.getParameterTypes().length != 1) continue;
            Class<?> parameter = method.getParameterTypes()[0];
            Object reason = disconnectReason(parameter, message);
            if (reason == null && parameter.isPrimitive()) continue;
            try {
                method.setAccessible(true);
                method.invoke(listener, reason);
                closeNetworkConnection(listener, message);
                releaseDisconnectedReferences(listener);
                return true;
            } catch (Exception ignored) {
                // Try another overload, if present.
            }
        }
        return false;
    }

    /**
     * The synthetic player path invokes the server listener directly because
     * there is no real client event loop. Close the underlying transport too;
     * otherwise the listener/connection pair can keep a disconnected player
     * reachable after PlayerList removes it.
     */
    private static void closeNetworkConnection(Object listener, String message) {
        Object networkConnection = fieldValue(listener, "connection");
        if (networkConnection == null) return;
        for (Method method : methods(networkConnection.getClass(), "disconnect")) {
            if (method.getParameterTypes().length != 1) continue;
            Object reason = disconnectReason(method.getParameterTypes()[0], message);
            if (reason == null && method.getParameterTypes()[0].isPrimitive()) continue;
            try {
                method.setAccessible(true);
                method.invoke(networkConnection, reason);
                drainOutbound(networkConnection);
                return;
            } catch (Exception ignored) {
                // Older runtimes may not expose a compatible transport close.
            }
        }
    }

    /**
     * Break the synthetic listener graph after the authoritative disconnect
     * callback. Only the transport-side references are severed: entity
     * trackers retain Connection records whose player() dereferences
     * listener.player, so nulling it corrupts every later entity removal
     * (ServerEntity.removePairing NPE). Vanilla keeps the player reference
     * until the tracker drops the record — matching that keeps GC honest and
     * exposes tracker retention to measurement instead of masking it.
     */
    private static void releaseDisconnectedReferences(Object listener) {
        Object networkConnection = fieldValue(listener, "connection");
        if (networkConnection != null) {
            setFieldValue(networkConnection, "packetListener", null);
            setFieldValue(networkConnection, "disconnectListener", null);
        }
    }

    private static Object disconnectReason(Class<?> parameter, String message) {
        if ("net.minecraft.network.chat.Component".equals(parameter.getName())) {
            return value(invokeStatic(parameter, "literal", message));
        }
        if ("net.minecraft.network.DisconnectionDetails".equals(parameter.getName())) {
            Object component = value(invokeStatic("net.minecraft.network.chat.Component", "literal", message));
            return construct(parameter, component);
        }
        if (String.class.equals(parameter)) return message;
        return defaultValue(parameter);
    }

    private static Object createInitialCookie(Object profile) {
        if (profile == null) return null;
        Class<?> cookieClass = load("net.minecraft.server.network.CommonListenerCookie");
        if (cookieClass == null) return null;
        for (Method method : cookieClass.getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers()) || !cookieClass.isAssignableFrom(method.getReturnType())) continue;
            Class<?>[] types = method.getParameterTypes();
            if ((types.length != 1 && types.length != 2) || !types[0].isAssignableFrom(profile.getClass())) {
                continue;
            }
            if (types.length == 2 && !isBoolean(types[1])) continue;
            try {
                method.setAccessible(true);
                return types.length == 1 ? method.invoke(null, profile) : method.invoke(null, profile, Boolean.FALSE);
            } catch (Exception ignored) {
                // Continue searching for a compatible overload.
            }
        }
        return null;
    }

    private static Object findLevel(Object server, String dimension) {
        if (server == null || dimension == null) return null;
        for (Object level : iterable(value(invoke(server, "getAllLevels")))) {
            Object key = value(invoke(level, "dimension"));
            Object location = value(invoke(key, "location"));
            if (dimension.equals(String.valueOf(location))) return level;
        }
        return null;
    }

    /**
     * Confirms that PlayerList accepted the player. Some historical runtimes
     * populate the iterable player list before their UUID lookup is visible,
     * so the direct getPlayer(UUID) result cannot be the only confirmation.
     */
    static boolean isPlayerTracked(Object playerList, Object player, UUID playerId) {
        if (playerList == null || player == null) return false;
        if (value(invoke(playerList, "getPlayer", playerId)) != null) return true;
        for (Object listedPlayer : iterable(value(invoke(playerList, "getPlayers")))) {
            if (listedPlayer == player) return true;
            Object profile = value(invoke(listedPlayer, "getGameProfile"));
            Object listedId = value(invoke(profile, "getId"));
            if (playerId.equals(listedId)) return true;
        }
        return false;
    }

    private static boolean isTestPlayer(Object player) {
        Object profile = value(invoke(player, "getGameProfile"));
        Object name = value(invoke(profile, "getName"));
        return name != null && String.valueOf(name).startsWith(TEST_NAME_PREFIX);
    }

    private static Object constructPlayer(Object server, Object level, Object profile, Object clientInformation) {
        for (String className : PLAYER_CLASS_NAMES) {
            // CommonListenerCookie and ClientInformation are used by the
            // modern player lifecycle.
            Object player = construct(className, server, level, profile, clientInformation);
            if (player != null) return player;

            // The 1.16-1.20.1 lifecycle predates both types.
            player = construct(className, server, level, profile);
            if (player != null) return player;

            // Minecraft 1.16.5 additionally requires an explicit game-mode
            // manager when constructing its server player.
            for (String gameModeClassName : PLAYER_GAME_MODE_CLASS_NAMES) {
                Object gameMode = construct(gameModeClassName, level);
                if (gameMode == null) continue;
                player = construct(className, server, level, profile, gameMode);
                if (player != null) return player;
            }
        }
        return null;
    }

    private static Object constructConnection() {
        for (String packetFlowClassName : PACKET_FLOW_CLASS_NAMES) {
            Object packetFlow = enumConstant(packetFlowClassName, "SERVERBOUND");
            if (packetFlow == null) continue;
            for (String connectionClassName : CONNECTION_CLASS_NAMES) {
                Object connection = construct(connectionClassName, packetFlow);
                Object channel = construct("io.netty.channel.embedded.EmbeddedChannel");
                if (connection != null && channel != null && configureConnectionChannel(connection, channel)) {
                    return connection;
                }
            }
        }
        return null;
    }

    /**
     * Installs the synthetic channel and initializes the protocol attributes
     * expected by the server's authoritative player-placement path. Older
     * runtimes may not expose the protocol helpers, so the channel field and
     * initializer remain compatibility fallbacks where those helpers exist.
     */
    static boolean configureConnectionChannel(Object connection, Object channel) {
        if (connection == null || channel == null) return false;
        if (!setFieldValue(connection, "channel", channel)) return false;

        Invocation initializer = invoke(connection, "setInitialProtocolAttributes", channel);
        if (!initializer.found && initializer.failure == null) {
            initializer = invoke(connection, "setHandlers", channel);
        }
        if (initializer.failure != null) return false;

        Class<?> protocolType = load("net.minecraft.network.ConnectionProtocol");
        Object play = enumConstant(protocolType, "PLAY");
        if (play != null && !configurePlayProtocol(connection, channel, play)) return false;
        // NeoForge throws when a mod sends a payload to a client that never announced it. Mods such
        // as KubeJS send one during login, so without a full handshake every test login beside them
        // failed. This is the same setup NeoForge gives the mock players of its own game tests.
        Invocation handshake = invokeStatic("net.neoforged.neoforge.network.registration.NetworkRegistry",
                "configureMockConnection", connection);
        if (handshake.failure != null) {
            LOGGER.warn("Test logins run without the NeoForge handshake; mods that send login payloads will refuse them",
                    handshake.failure);
        }
        return true;
    }

    private static boolean configurePlayProtocol(Object connection, Object channel, Object play) {
        Class<?> connectionType = connection.getClass();
        boolean metadataAvailableOnAnyCandidate = false;
        for (String packetFlowClassName : PACKET_FLOW_CLASS_NAMES) {
            Class<?> packetFlowType = load(packetFlowClassName);
            if (packetFlowType == null || !packetFlowType.isEnum()) continue;

            boolean configured = true;
            boolean metadataAvailable = false;
            for (String flowName : new String[]{"SERVERBOUND", "CLIENTBOUND"}) {
                Object flow = enumConstant(packetFlowType, flowName);
                Object key = value(invokeStatic(connectionType, "getProtocolKey", flow));
                if (key == null) {
                    Object networkSide = enumConstant("net.minecraft.network.NetworkSide", flowName);
                    if (networkSide == null) {
                        networkSide = enumConstant("net.minecraft.network.protocol.NetworkSide", flowName);
                    }
                    key = value(invokeStatic(connectionType, "getProtocolAttributeKey", networkSide));
                }
                if (key == null) {
                    String primaryField = "SERVERBOUND".equals(flowName)
                            ? "ATTRIBUTE_SERVERBOUND_PROTOCOL" : "ATTRIBUTE_CLIENTBOUND_PROTOCOL";
                    String legacyField = "SERVERBOUND".equals(flowName)
                            ? "SERVERBOUND_PROTOCOL_KEY" : "CLIENTBOUND_PROTOCOL_KEY";
                    key = staticFieldValue(connectionType, primaryField, legacyField);
                }
                Object codec = value(invoke(play, "codec", flow));
                if (codec == null) codec = value(invoke(play, "getHandler", flow));
                if (key == null || codec == null) {
                    configured = false;
                    break;
                }
                metadataAvailable = true;
                metadataAvailableOnAnyCandidate = true;
                Object attribute = value(invoke(channel, "attr", key));
                if (attribute == null
                        || !invoke(attribute, "set", codec).found) {
                    configured = false;
                    break;
                }
            }
            if (configured) return true;
            if (metadataAvailable) metadataAvailableOnAnyCandidate = true;
        }
        return !metadataAvailableOnAnyCandidate;
    }

    private static List<Object> iterable(Object value) {
        if (!(value instanceof Iterable<?>)) return Collections.emptyList();
        List<Object> result = new ArrayList<>();
        for (Object item : (Iterable<?>) value) result.add(item);
        return result;
    }

    private static Object fieldValue(Object target, String name) {
        if (target == null) return null;
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (Exception ignored) {
                // Search the superclass hierarchy.
            }
        }
        return null;
    }

    private static Object staticFieldValue(Class<?> type, String... names) {
        if (type == null) return null;
        for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass()) {
            for (String name : names) {
                try {
                    Field field = cursor.getDeclaredField(name);
                    if (!Modifier.isStatic(field.getModifiers())) continue;
                    field.setAccessible(true);
                    return field.get(null);
                } catch (Exception ignored) {
                    // Try the next mapped field name or superclass.
                }
            }
        }
        return null;
    }

    private static boolean setFieldValue(Object target, String name, Object value) {
        if (target == null) return false;
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return true;
            } catch (Exception ignored) {
                // Search the superclass hierarchy.
            }
        }
        return false;
    }

    private static Invocation invoke(Object target, String name, Object... args) {
        if (target == null) return Invocation.ABSENT;
        Throwable failure = null;
        for (Method method : methods(target.getClass(), name)) {
            if (!compatible(method.getParameterTypes(), args)) continue;
            try {
                method.setAccessible(true);
                return new Invocation(true, method.invoke(target, args));
            } catch (Exception exception) {
                failure = rootCause(exception);
                // Try another overload, if present.
            }
        }
        return failure == null ? Invocation.ABSENT : new Invocation(false, null, failure);
    }

    private static Invocation invokeStatic(Class<?> type, String name, Object... args) {
        if (type == null) return Invocation.ABSENT;
        Throwable failure = null;
        for (Method method : methods(type, name)) {
            if (!Modifier.isStatic(method.getModifiers()) || !compatible(method.getParameterTypes(), args)) continue;
            try {
                method.setAccessible(true);
                return new Invocation(true, method.invoke(null, args));
            } catch (Exception exception) {
                failure = rootCause(exception);
                // Try another overload, if present.
            }
        }
        return failure == null ? Invocation.ABSENT : new Invocation(false, null, failure);
    }

    private static Invocation invokeStatic(String className, String name, Object... args) {
        return invokeStatic(load(className), name, args);
    }

    private static Object construct(String className, Object... args) {
        return construct(load(className), args);
    }

    private static Object construct(Class<?> type, Object... args) {
        if (type == null) return null;
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (!compatible(constructor.getParameterTypes(), args)) continue;
            try {
                constructor.setAccessible(true);
                return constructor.newInstance(args);
            } catch (Exception ignored) {
                // Try another overload, if present.
            }
        }
        return null;
    }

    private static Method[] methods(Class<?> type, String name) {
        List<Method> result = new ArrayList<>();
        for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass()) {
            for (Method method : cursor.getDeclaredMethods()) {
                if (name.equals(method.getName())) result.add(method);
            }
        }
        return result.toArray(new Method[result.size()]);
    }

    private static boolean compatible(Class<?>[] types, Object[] args) {
        if (types.length != args.length) return false;
        for (int i = 0; i < types.length; i++) {
            if (args[i] == null) {
                if (types[i].isPrimitive()) return false;
            } else if (!wrap(types[i]).isAssignableFrom(args[i].getClass())) {
                return false;
            }
        }
        return true;
    }

    private static Class<?> wrap(Class<?> type) {
        if (!type.isPrimitive()) return type;
        if (type == boolean.class) return Boolean.class;
        if (type == byte.class) return Byte.class;
        if (type == short.class) return Short.class;
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == float.class) return Float.class;
        if (type == double.class) return Double.class;
        if (type == char.class) return Character.class;
        return type;
    }

    private static boolean isBoolean(Class<?> type) {
        return type == boolean.class || type == Boolean.class;
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return type.isEnum() ? enumConstant(type, "DISCARDED") : null;
        if (type == boolean.class) return Boolean.FALSE;
        if (type == char.class) return Character.valueOf('\0');
        if (type == byte.class) return Byte.valueOf((byte) 0);
        if (type == short.class) return Short.valueOf((short) 0);
        if (type == int.class) return Integer.valueOf(0);
        if (type == long.class) return Long.valueOf(0L);
        if (type == float.class) return Float.valueOf(0.0F);
        if (type == double.class) return Double.valueOf(0.0D);
        return null;
    }

    private static Object enumConstant(String className, String name) {
        return enumConstant(load(className), name);
    }

    private static Object enumConstant(Class<?> type, String name) {
        if (type == null || !type.isEnum()) return null;
        Object[] constants = type.getEnumConstants();
        if (constants == null) return null;
        for (Object constant : constants) if (name.equals(String.valueOf(constant))) return constant;
        return null;
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException ignored) {
            return null;
        }
    }

    private static Object value(Invocation invocation) {
        return invocation == null ? null : invocation.value;
    }

    private static Throwable rootCause(Exception exception) {
        Throwable cause = exception;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause;
    }

    private static final class Invocation {
        private static final Invocation ABSENT = new Invocation(false, null);
        private final boolean found;
        private final Object value;
        private final Throwable failure;

        private Invocation(boolean found, Object value) {
            this(found, value, null);
        }

        private Invocation(boolean found, Object value, Throwable failure) {
            this.found = found;
            this.value = value;
            this.failure = failure;
        }
    }
}
