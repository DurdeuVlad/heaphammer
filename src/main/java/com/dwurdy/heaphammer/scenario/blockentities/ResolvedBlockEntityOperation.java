package com.dwurdy.heaphammer.scenario.blockentities;

import com.github.bsideup.jabel.Desugar;

import java.util.Objects;

/**
 * Resolved deterministic operation on a block entity lifecycle (Section 11.3, Issue #17).
 */
@Desugar
public record ResolvedBlockEntityOperation(
        int iteration,
        int stepIndex,
        String dimension,
        int x,
        int y,
        int z,
        String blockEntityTypeId,
        String action
) {
    public static final String ACTION_PLACE = "PLACE";
    public static final String ACTION_REMOVE = "REMOVE";
    /**
     * Sentinel Y: the executor resolves it at run time to the terrain surface at (x, z)
     * through {@link com.dwurdy.heaphammer.platform.PlatformAdapter#getSurfaceY}.
     * Plans saved before 1.2.2 carry an explicit y=64 and keep working unchanged.
     */
    public static final int SURFACE_Y = Integer.MIN_VALUE;

    /** True when this operation's Y must be resolved to the terrain surface at run time. */
    public boolean usesSurfaceY() {
        return y == SURFACE_Y;
    }

    public ResolvedBlockEntityOperation {
        Objects.requireNonNull(dimension, "dimension must not be null");
        Objects.requireNonNull(blockEntityTypeId, "blockEntityTypeId must not be null");
        Objects.requireNonNull(action, "action must not be null");
    }
}
