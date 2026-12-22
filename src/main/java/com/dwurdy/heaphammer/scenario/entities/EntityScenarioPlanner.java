package com.dwurdy.heaphammer.scenario.entities;

import com.dwurdy.heaphammer.domain.ExperimentId;
import com.dwurdy.heaphammer.domain.ExperimentPlan;
import com.dwurdy.heaphammer.domain.ExperimentSpec;
import com.dwurdy.heaphammer.domain.EntityWorkloadProfile;

import java.util.*;

/**
 * Deterministic scenario planner for entity churn experiments (Section 11.2, Issue #16).
 */
public class EntityScenarioPlanner {

    private static final List<String> DEFAULT_FALLBACK_TYPES = Collections.unmodifiableList(Arrays.asList(
            "minecraft:pig",
            "minecraft:cow",
            "minecraft:sheep",
            "minecraft:chicken",
            "minecraft:zombie",
            "minecraft:skeleton"
    ));

    /**
     * Entity types never spawned by the churn workload even when the platform offers them:
     * boss mobs that rewrite the world or broadcast boss bars to every player (the 1.2.1
     * capture run spawned an ender dragon and saw a clean run turn SUSPICIOUS).
     */
    static final Set<String> EXCLUDED_TYPES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "minecraft:ender_dragon",
            "minecraft:wither",
            // Slimes and magma cubes split into new, untracked entities when they die during a
            // hold (other pool mobs attack them), so cleanup would leave the children behind.
            "minecraft:slime",
            "minecraft:magma_cube",
            // Tadpoles dry out on land and turn into frogs: both leave untracked entities.
            "minecraft:tadpole"
    )));

    public ExperimentPlan plan(ExperimentSpec spec, List<String> availableEntityTypes) {
        return plan(ExperimentId.generate(), spec, availableEntityTypes);
    }

    public ExperimentPlan plan(ExperimentId id, ExperimentSpec spec, List<String> availableEntityTypes) {
        Objects.requireNonNull(id, "ExperimentId must not be null");
        Objects.requireNonNull(spec, "ExperimentSpec must not be null");

        List<String> rawPool = new ArrayList<>();
        if (availableEntityTypes != null) {
            for (String type : availableEntityTypes) {
                if (type != null && !EXCLUDED_TYPES.contains(type)) {
                    rawPool.add(type);
                }
            }
        }
        if (rawPool.isEmpty()) {
            rawPool.addAll(DEFAULT_FALLBACK_TYPES);
        }

        // Apply mod filtering and coverage sampling
        com.dwurdy.heaphammer.scenario.targeting.ModFilter filter =
                new com.dwurdy.heaphammer.scenario.targeting.ModFilter(spec.includeMods(), spec.excludeMods());
        com.dwurdy.heaphammer.scenario.targeting.RegistrySampler sampler =
                new com.dwurdy.heaphammer.scenario.targeting.RegistrySampler();
        com.dwurdy.heaphammer.scenario.targeting.TargetPartition partition =
                sampler.sample("minecraft:entity_type", rawPool, filter, spec.coverage(), spec.seed());

        // Falling back to vanilla types here would report a PASS for a mod that was never exercised.
        if (partition.sampledEntries().isEmpty()) {
            throw new IllegalArgumentException("no entity type matches --include-mod=" + String.join(",", spec.includeMods())
                    + " --exclude-mod=" + String.join(",", spec.excludeMods()));
        }
        List<String> pool = new ArrayList<>(partition.sampledEntries());

        // Sort pool for cross-platform determinism regardless of input order
        Collections.sort(pool);

        Random rng = new Random(spec.seed());
        List<ResolvedEntityOperation> operations = new ArrayList<>();
        int stepIndex = 0;

        String removeMode = (spec.strategy() != null && spec.strategy().equalsIgnoreCase("KILL"))
                ? ResolvedEntityOperation.MODE_KILL
                : ResolvedEntityOperation.MODE_DISCARD;

        for (int iter = 0; iter < spec.iterations(); iter++) {
            // Phase 1: Spawn batch
            for (int b = 0; b < spec.batchSize(); b++) {
                String typeId = pool.get(rng.nextInt(pool.size()));
                double angle = rng.nextDouble() * 2.0 * Math.PI;
                double dist = rng.nextDouble() * spec.radius();
                double x = spec.centerX() + (dist * Math.cos(angle));
                double z = spec.centerZ() + (dist * Math.sin(angle));
                double y = ResolvedEntityOperation.SURFACE_Y;

                operations.add(new ResolvedEntityOperation(
                        iter,
                        stepIndex++,
                        spec.dimension(),
                        x,
                        y,
                        z,
                        typeId,
                        ResolvedEntityOperation.ACTION_SPAWN,
                        spec.holdTicks(),
                        removeMode,
                        spec.entityProfile()
                ));
            }

            if (spec.entityProfile() != EntityWorkloadProfile.TRANSIENT) {
                for (int b = 0; b < spec.batchSize(); b++) {
                    operations.add(new ResolvedEntityOperation(
                            iter,
                            stepIndex++,
                            spec.dimension(),
                            spec.centerX() + b,
                            ResolvedEntityOperation.SURFACE_Y,
                            spec.centerZ(),
                            "ANY",
                            ResolvedEntityOperation.ACTION_CYCLE_CHUNK,
                            0,
                            removeMode,
                            spec.entityProfile()
                    ));
                }
            }

            // Phase 2: Remove batch
            for (int b = 0; b < spec.batchSize(); b++) {
                operations.add(new ResolvedEntityOperation(
                        iter,
                        stepIndex++,
                        spec.dimension(),
                        spec.centerX(),
                        ResolvedEntityOperation.SURFACE_Y,
                        spec.centerZ(),
                        "ANY",
                        ResolvedEntityOperation.ACTION_REMOVE,
                        0,
                        removeMode,
                        spec.entityProfile()
                ));
            }
        }

        int estimatedDurationTicks = spec.iterations() * (spec.holdTicks() + spec.settleTicks() + Math.max(1, spec.batchSize() / spec.maxOperationsPerTick()));

        return ExperimentPlan.forEntities(
                id,
                System.currentTimeMillis(),
                spec,
                operations,
                partition,
                estimatedDurationTicks
        );
    }
}
