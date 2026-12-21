package com.dwurdy.heaphammer.scenario.entities;

import com.dwurdy.heaphammer.domain.*;
import com.dwurdy.heaphammer.platform.MockPlatformAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class EntityScenarioExecutorTest {

    @Test
    @DisplayName("EntityScenarioExecutor runs tick-by-tick lifecycle to completion and clears all test entities")
    void testEntityExecutorLifecycle() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        ExperimentSpec spec = ExperimentSpec.builder()
                .scenarioId(ScenarioId.ENTITIES)
                .iterations(2)
                .batchSize(3)
                .holdTicks(2)
                .settleTicks(2)
                .maxOperationsPerTick(5)
                .build();

        EntityScenarioPlanner planner = new EntityScenarioPlanner();
        ExperimentPlan plan = planner.plan(spec, mockPlatform.getAvailableEntityTypes());

        List<CheckpointPhase> capturedPhases = new ArrayList<>();
        AtomicReference<ExperimentState> finalState = new AtomicReference<>();

        EntityScenarioExecutor executor = new EntityScenarioExecutor(
                plan,
                mockPlatform,
                (phase, iter) -> capturedPhases.add(phase),
                finalState::set
        );

        int maxTicks = 200;
        int ticks = 0;
        while (!executor.getStateMachine().getState().isTerminal() && ticks++ < maxTicks) {
            executor.tick();
        }

        assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
        assertEquals(ExperimentState.COMPLETED, finalState.get());
        assertEquals(0, mockPlatform.removeAllTestEntities(spec.dimension()), "All test entities must be purged upon completion");
        assertTrue(capturedPhases.contains(CheckpointPhase.BASELINE));
        assertTrue(capturedPhases.contains(CheckpointPhase.FINAL_CLEANUP));
    }

    @Test
    @DisplayName("Hold runs once per iteration, not once per removed entity (1.2.1 stuck CLEANING_UP regression)")
    void testHoldRunsOncePerIteration() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        ExperimentSpec spec = ExperimentSpec.builder()
                .scenarioId(ScenarioId.ENTITIES)
                .iterations(2)
                .batchSize(5)
                .holdTicks(50)
                .settleTicks(5)
                .maxOperationsPerTick(50)
                .build();
        ExperimentPlan plan = new EntityScenarioPlanner().plan(spec, mockPlatform.getAvailableEntityTypes());
        EntityScenarioExecutor executor = new EntityScenarioExecutor(plan, mockPlatform, (phase, iter) -> { }, state -> { });

        int holdEntries = 0;
        ExperimentState previous = null;
        int ticks = 0;
        while (!executor.getStateMachine().getState().isTerminal() && ticks++ < 2000) {
            executor.tick();
            ExperimentState current = executor.getStateMachine().getState();
            if (current == ExperimentState.HOLDING && previous != ExperimentState.HOLDING) {
                holdEntries++;
            }
            previous = current;
        }

        assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
        assertEquals(2, holdEntries, "One hold per iteration; 1.2.1 re-armed the hold after every REMOVE");
        // 2 x (50 hold + 5 settle) plus a few transition ticks. The buggy executor needed 2 x 5 x 50.
        assertTrue(ticks < 150, "Run took " + ticks + " ticks");
        assertEquals(0, mockPlatform.removeAllTestEntities(spec.dimension()));
    }

    @Test
    @DisplayName("Spawns resolve the surface sentinel to the platform's terrain height")
    void testSpawnUsesSurfaceY() {
        SurfaceRecordingPlatform platform = new SurfaceRecordingPlatform(-60);
        ExperimentSpec spec = ExperimentSpec.builder()
                .scenarioId(ScenarioId.ENTITIES)
                .iterations(1)
                .batchSize(4)
                .holdTicks(1)
                .settleTicks(1)
                .maxOperationsPerTick(50)
                .build();
        ExperimentPlan plan = new EntityScenarioPlanner().plan(spec, platform.getAvailableEntityTypes());
        EntityScenarioExecutor executor = new EntityScenarioExecutor(plan, platform, (phase, iter) -> { }, state -> { });

        int ticks = 0;
        while (!executor.getStateMachine().getState().isTerminal() && ticks++ < 200) {
            executor.tick();
        }

        assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
        assertEquals(4, platform.spawnYs.size());
        for (double y : platform.spawnYs) {
            assertEquals(-60.0, y, 1e-9, "Entities must spawn on the surface, not at a fixed y=64");
        }
    }

    /** Mock with a flat surface at a configurable Y that records every spawn Y. */
    static class SurfaceRecordingPlatform extends MockPlatformAdapter {
        private final int surfaceY;
        final List<Double> spawnYs = new ArrayList<>();

        SurfaceRecordingPlatform(int surfaceY) {
            this.surfaceY = surfaceY;
        }

        @Override
        public int getSurfaceY(String dimension, int x, int z) {
            return surfaceY;
        }

        @Override
        public java.util.UUID spawnEntity(String dimension, String entityTypeId, double x, double y, double z) {
            spawnYs.add(y);
            return super.spawnEntity(dimension, entityTypeId, x, y, z);
        }
    }
}
