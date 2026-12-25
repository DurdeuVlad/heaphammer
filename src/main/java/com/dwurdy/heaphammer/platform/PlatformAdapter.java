package com.dwurdy.heaphammer.platform;

import com.dwurdy.heaphammer.domain.EnvironmentFingerprint;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Platform abstraction isolating Minecraft and mod loader interactions (Section 15.7).
 */
public interface PlatformAdapter {

    ChunkTicketManager getChunkTicketManager();

    EnvironmentFingerprint captureFingerprint();

    int getLoadedChunkCount(String dimension);

    int getTotalLoadedChunkCount();

    /** True once a chunk is fully loaded. Adapters that load chunks on the spot keep the default. */
    default boolean isChunkLoaded(String dimension, int chunkX, int chunkZ) {
        return true;
    }

    /**
     * Called when a run starts and on every tick of it. Minecraft stops ticking entities and block entities in a
     * dimension 15 seconds after its last player left, so a run started from the console would
     * exercise frozen objects, and some of them are only let go by the next tick.
     */
    default void keepDimensionTicking(String dimension) {
    }

    /** Chunks unloaded since the server started, or -1 where the loader does not tell. */
    default long getChunkUnloadCount() {
        return -1L;
    }

    int getActiveEntityCount(String dimension);

    boolean isDimensionAvailable(String dimension);

    void registerServerTickHook(Consumer<Long> tickConsumer);

    boolean isServerReady();

    /**
     * Shows a message in the chat of everyone online who may use /hh: operators, and players
     * with the permission node. May be called from any thread.
     * The console gets the same text through the log.
     */
    default void tellOperators(String message) {
    }

    /**
     * Returns the explicit runtime capability matrix. Adapters that do not
     * implement a 1.1.0 extension must report it as unsupported rather than
     * silently simulating the behavior.
     */
    default com.dwurdy.heaphammer.domain.PlatformCapabilities getCapabilities() {
        return com.dwurdy.heaphammer.domain.PlatformCapabilities.none();
    }

    default Optional<PlayerLifecyclePort> getPlayerLifecyclePort() {
        return Optional.empty();
    }

    default Optional<EntityLifecyclePort> getEntityLifecyclePort() {
        return Optional.empty();
    }

    default Optional<WorldStoreMetricsPort> getWorldStoreMetricsPort() {
        return Optional.empty();
    }

    default Optional<EventMetricsPort> getEventMetricsPort() {
        return Optional.empty();
    }

    default Optional<RetentionObservationPort> getRetentionObservationPort() {
        return Optional.empty();
    }

    /**
     * Fallback Y used by {@link #getSurfaceY} on adapters that have no world access
     * (headless mocks and reflective stubs).
     */
    int FALLBACK_SURFACE_Y = 64;

    /**
     * Returns the Y of the first free block above the terrain at block column (x, z):
     * the top of the {@code MOTION_BLOCKING} heightmap plus one. Entity and
     * block entity workloads use it so objects stand on the ground instead of a fixed
     * y=64, which floats them in the air on superflat worlds and buries them in caves
     * or mountains elsewhere.
     */
    default int getSurfaceY(String dimension, int x, int z) {
        return FALLBACK_SURFACE_Y;
    }

    // Entity lifecycle operations (Phase 3, Issue #16)

    /**
     * Entity types the entity workload may spawn. Real adapters return only living mobs
     * that can be summoned and have a spawn egg, so the pool excludes projectiles,
     * dropped items, vehicles, lightning, primed TNT and other non-mob entities.
     */
    List<String> getAvailableEntityTypes();

    UUID spawnEntity(String dimension, String entityTypeId, double x, double y, double z);

    boolean removeEntity(String dimension, UUID entityUuid, String removeMode);

    int removeAllTestEntities(String dimension);

    // Block entity lifecycle operations (Phase 3, Issue #17)
    List<String> getAvailableBlockEntityTypes();

    boolean placeBlockEntity(String dimension, String blockEntityTypeId, int x, int y, int z);

    boolean removeBlockEntity(String dimension, int x, int y, int z);

    int removeAllTestBlockEntities(String dimension);

    /**
     * Purges any orphaned test state (leftover chunk tickets, test-tagged entities, block entities)
     * across all dimensions, typically invoked on server startup or after a crash.
     *
     * @return count of cleaned up assets
     */
    default int cleanupOrphanedState() {
        return 0;
    }
}
