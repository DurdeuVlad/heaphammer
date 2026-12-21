package com.dwurdy.heaphammer.scenario.blockentities;

import com.dwurdy.heaphammer.domain.*;
import com.dwurdy.heaphammer.platform.MockPlatformAdapter;
import com.dwurdy.heaphammer.application.CrashRecoveryJournal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class BlockEntityScenarioExecutorTest {

    @Test
    @DisplayName("BlockEntityScenarioExecutor runs tick-by-tick lifecycle to completion and clears all test block entities")
    void testBlockEntityExecutorLifecycle() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        ExperimentSpec spec = ExperimentSpec.builder()
                .scenarioId(ScenarioId.BLOCK_ENTITIES)
                .iterations(2)
                .batchSize(3)
                .holdTicks(2)
                .settleTicks(2)
                .maxOperationsPerTick(5)
                .build();

        BlockEntityScenarioPlanner planner = new BlockEntityScenarioPlanner();
        ExperimentPlan plan = planner.plan(spec, mockPlatform.getAvailableBlockEntityTypes());

        List<CheckpointPhase> capturedPhases = new ArrayList<>();
        AtomicReference<ExperimentState> finalState = new AtomicReference<>();

        BlockEntityScenarioExecutor executor = new BlockEntityScenarioExecutor(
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
        assertEquals(0, mockPlatform.removeAllTestBlockEntities(spec.dimension()), "All test block entities must be purged upon completion");
        assertTrue(capturedPhases.contains(CheckpointPhase.BASELINE));
        assertTrue(capturedPhases.contains(CheckpointPhase.FINAL_CLEANUP));
    }

    @Test
    @DisplayName("Hold runs once per iteration, not once per removed block entity (1.2.1 stuck CLEANING_UP regression)")
    void testHoldRunsOncePerIteration() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        ExperimentSpec spec = ExperimentSpec.builder()
                .scenarioId(ScenarioId.BLOCK_ENTITIES)
                .iterations(2)
                .batchSize(5)
                .holdTicks(50)
                .settleTicks(5)
                .maxOperationsPerTick(50)
                .build();
        ExperimentPlan plan = new BlockEntityScenarioPlanner().plan(spec, mockPlatform.getAvailableBlockEntityTypes());
        BlockEntityScenarioExecutor executor = new BlockEntityScenarioExecutor(plan, mockPlatform, (phase, iter) -> { }, state -> { });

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
        assertTrue(ticks < 150, "Run took " + ticks + " ticks");
    }

    @Test
    @DisplayName("Place and remove use the same resolved surface Y, so removal clears every placed block")
    void testPlaceAndRemoveShareSurfaceY() {
        SurfacePlatform platform = new SurfacePlatform();
        ExperimentSpec spec = ExperimentSpec.builder()
                .scenarioId(ScenarioId.BLOCK_ENTITIES)
                .center(100, -40)
                .iterations(2)
                .batchSize(10)
                .holdTicks(1)
                .settleTicks(1)
                .maxOperationsPerTick(50)
                .build();
        ExperimentPlan plan = new BlockEntityScenarioPlanner().plan(spec, platform.getAvailableBlockEntityTypes());
        CrashRecoveryJournal journal = new CrashRecoveryJournal(tempJournal());
        journal.recordStart(plan);
        BlockEntityScenarioExecutor executor = new BlockEntityScenarioExecutor(plan, platform, (phase, iter) -> { }, state -> { }, journal);

        int ticks = 0;
        int maxLivePlaced = 0;
        while (!executor.getStateMachine().getState().isTerminal() && ticks++ < 400) {
            executor.tick();
            maxLivePlaced = Math.max(maxLivePlaced, platform.live.size());
        }

        assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
        assertEquals(10, maxLivePlaced, "All 10 blocks of an iteration are placed before removal starts");
        assertEquals(20, platform.placedYs.size());
        for (int i = 0; i < platform.placedYs.size(); i++) {
            int[] p = platform.placedPositions.get(i);
            assertEquals(platform.getSurfaceY(spec.dimension(), p[0], p[2]), p[1],
                    "Block entities must be placed on the surface of their own column");
        }
        assertEquals(20, platform.removeHits, "Every REMOVE must hit the exact position its PLACE used");
        assertTrue(platform.live.isEmpty(), "No placed block may be left behind");
        assertTrue(journal.getCurrentState() == null || journal.getCurrentState().activeBlockPositions.isEmpty(),
                "The crash journal must not keep removed positions");
    }

    @Test
    @DisplayName("A column whose PLACE was refused is never touched by REMOVE")
    void testRefusedPlacementIsNotRemoved() {
        SurfacePlatform platform = new SurfacePlatform();
        platform.refuseAll = true;
        ExperimentSpec spec = ExperimentSpec.builder()
                .scenarioId(ScenarioId.BLOCK_ENTITIES)
                .iterations(1)
                .batchSize(4)
                .holdTicks(1)
                .settleTicks(1)
                .maxOperationsPerTick(50)
                .build();
        ExperimentPlan plan = new BlockEntityScenarioPlanner().plan(spec, platform.getAvailableBlockEntityTypes());
        BlockEntityScenarioExecutor executor = new BlockEntityScenarioExecutor(plan, platform, (phase, iter) -> { }, state -> { });

        int ticks = 0;
        while (!executor.getStateMachine().getState().isTerminal() && ticks++ < 200) {
            executor.tick();
        }

        assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
        assertEquals(0, platform.removeCalls, "Nothing was placed, so nothing may be removed from the world");
    }

    private static java.nio.file.Path tempJournal() {
        try {
            java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("hh-journal");
            return dir.resolve("journal.json");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Mock world with a sloped surface (y depends on x and z) that tracks exact positions. */
    static class SurfacePlatform extends MockPlatformAdapter {
        final java.util.Set<String> live = new java.util.HashSet<>();
        final List<Integer> placedYs = new ArrayList<>();
        final List<int[]> placedPositions = new ArrayList<>();
        int removeHits = 0;
        int removeCalls = 0;
        boolean refuseAll = false;

        @Override
        public int getSurfaceY(String dimension, int x, int z) {
            return 70 + Math.floorMod(x + 3 * z, 9);
        }

        @Override
        public boolean placeBlockEntity(String dimension, String blockEntityTypeId, int x, int y, int z) {
            if (refuseAll) {
                return false;
            }
            placedYs.add(y);
            placedPositions.add(new int[]{x, y, z});
            return live.add(x + "," + y + "," + z);
        }

        @Override
        public boolean removeBlockEntity(String dimension, int x, int y, int z) {
            removeCalls++;
            boolean hit = live.remove(x + "," + y + "," + z);
            if (hit) {
                removeHits++;
            }
            return hit;
        }

        @Override
        public int removeAllTestBlockEntities(String dimension) {
            int n = live.size();
            live.clear();
            return n;
        }
    }
}
