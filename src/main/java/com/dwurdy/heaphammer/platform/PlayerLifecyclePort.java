package com.dwurdy.heaphammer.platform;

import com.dwurdy.heaphammer.domain.PlayerAction;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Loader-neutral contract for authentic server-side player lifecycle churn. */
public interface PlayerLifecyclePort {
    UUID join(String dimension, String profileName, UUID profileId, double x, double y, double z);

    boolean perform(String dimension, UUID playerId, PlayerAction action, String targetDimension,
                   double x, double y, double z);

    boolean quit(String dimension, UUID playerId);

    int activeTestPlayerCount();

    int cleanupTestPlayers();

    /** Why the last {@link #join} returned null, in words fit for a report; null when unknown. */
    default String lastJoinFailure() {
        return null;
    }

    /**
     * Chunk coordinates that players joining here will see. Loading them before the baseline keeps
     * first-time world generation out of the measured cycles.
     */
    default List<int[]> chunksSeenByPlayers(String dimension, double x, double z) {
        return Collections.emptyList();
    }

    /** Loads one chunk and lets the server drop it again when nothing else keeps it. */
    default void loadChunk(String dimension, int chunkX, int chunkZ) {
    }

    /** Per-tick housekeeping hook; implementations may drain synthetic connection queues. */
    default void housekeepingTick() {
    }
}
