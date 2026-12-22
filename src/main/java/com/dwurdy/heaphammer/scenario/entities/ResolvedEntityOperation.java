package com.dwurdy.heaphammer.scenario.entities;

import com.github.bsideup.jabel.Desugar;
import com.dwurdy.heaphammer.domain.EntityWorkloadProfile;

import java.util.Objects;

/**
 * Resolved deterministic operation on an entity instance (Section 11.2, Issue #16).
 */
@Desugar
public record ResolvedEntityOperation(
        int iteration,
        int stepIndex,
        String dimension,
        double x,
        double y,
        double z,
        String entityTypeId,
        String action,
        int lifetimeTicks,
        String removeMode,
        EntityWorkloadProfile profile
) {
    public static final String ACTION_SPAWN = "SPAWN";
    public static final String ACTION_REMOVE = "REMOVE";
    /**
     * Sentinel Y: the executor resolves it at run time to the terrain surface at (x, z)
     * through {@link com.dwurdy.heaphammer.platform.PlatformAdapter#getSurfaceY}.
     * Plans saved before 1.2.2 carry an explicit y=64 and keep working unchanged.
     */
    public static final double SURFACE_Y = Integer.MIN_VALUE;

    /** True when this operation's Y must be resolved to the terrain surface at run time. */
    public boolean usesSurfaceY() {
        return y == SURFACE_Y;
    }
    public static final String ACTION_CYCLE_CHUNK = "CYCLE_CHUNK";
    public static final String MODE_DISCARD = "DISCARD";
    public static final String MODE_KILL = "KILL";

    public ResolvedEntityOperation {
        Objects.requireNonNull(dimension, "dimension must not be null");
        Objects.requireNonNull(entityTypeId, "entityTypeId must not be null");
        Objects.requireNonNull(action, "action must not be null");
        if (removeMode == null) {
            removeMode = MODE_DISCARD;
        }
        profile = profile == null ? EntityWorkloadProfile.TRANSIENT : profile;
    }

    public ResolvedEntityOperation(
            int iteration,
            int stepIndex,
            String dimension,
            double x,
            double y,
            double z,
            String entityTypeId,
            String action,
            int lifetimeTicks,
            String removeMode
    ) {
        this(iteration, stepIndex, dimension, x, y, z, entityTypeId, action, lifetimeTicks,
                removeMode, EntityWorkloadProfile.TRANSIENT);
    }
}
