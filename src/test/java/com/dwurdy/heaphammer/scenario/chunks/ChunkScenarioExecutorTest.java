package com.dwurdy.heaphammer.scenario.chunks;

import com.dwurdy.heaphammer.domain.*;
import com.dwurdy.heaphammer.platform.MockPlatformAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ChunkScenarioExecutorTest {

    @Test
    @DisplayName("ChunkScenarioExecutor executes complete plan tick-by-tick to completion")
    void testExecutorLifecycle() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        ExperimentSpec spec = ExperimentSpec.builder()
                .iterations(2)
                .batchSize(2)
                .holdTicks(2)
                .settleTicks(2)
                .maxOperationsPerTick(5)
                .build();

        ChunkWorkloadPlanner planner = new ChunkWorkloadPlanner();
        ExperimentPlan plan = planner.plan(spec);

        List<CheckpointPhase> capturedPhases = new ArrayList<>();
        AtomicReference<ExperimentState> finalState = new AtomicReference<>();

        ChunkScenarioExecutor executor = new ChunkScenarioExecutor(
                plan,
                mockPlatform.getChunkTicketManager(),
                (phase, iter) -> capturedPhases.add(phase),
                finalState::set
        );

        // Run ticks until completed
        int maxTicks = 200;
        int ticks = 0;
        while (!executor.getStateMachine().getState().isTerminal() && ticks++ < maxTicks) {
            executor.tick();
        }

        assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
        assertEquals(ExperimentState.COMPLETED, finalState.get());
        assertEquals(0, mockPlatform.getChunkTicketManager().getActiveTicketCount(), "All tickets must be released");

        // Baseline + 2 iterations + final cleanup = 4 checkpoints
        assertTrue(capturedPhases.contains(CheckpointPhase.BASELINE));
        assertTrue(capturedPhases.contains(CheckpointPhase.FINAL_CLEANUP));
    }

    @Test
    @DisplayName("Hold runs once per iteration, not once per released chunk ticket")
    void testHoldRunsOncePerIteration() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        ExperimentSpec spec = ExperimentSpec.builder()
                .iterations(2)
                .batchSize(5)
                .holdTicks(50)
                .settleTicks(5)
                .maxOperationsPerTick(50)
                .build();
        ExperimentPlan plan = new ChunkWorkloadPlanner().plan(spec);
        ChunkScenarioExecutor executor = new ChunkScenarioExecutor(
                plan, mockPlatform.getChunkTicketManager(), (phase, iter) -> { }, state -> { });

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
        assertEquals(2, holdEntries);
        assertTrue(ticks < 150, "Run took " + ticks + " ticks");
        assertEquals(0, mockPlatform.getChunkTicketManager().getActiveTicketCount());
    }

    /** Chunks need some ticks to load; released ones unload unless something else holds them. */
    private static final class SlowServer extends MockPlatformAdapter {
        private final boolean heldElsewhere;
        private int loadChecksLeft;
        private long unloads;

        private SlowServer(boolean heldElsewhere, int loadChecks) {
            this.heldElsewhere = heldElsewhere;
            this.loadChecksLeft = loadChecks;
        }

        @Override
        public boolean isChunkLoaded(String dimension, int chunkX, int chunkZ) {
            return loadChecksLeft-- <= 0;
        }

        @Override
        public long getChunkUnloadCount() {
            return heldElsewhere ? 0L : unloads++ * 15L;
        }
    }

    private static ChunkScenarioExecutor runOn(SlowServer server, List<Integer> checksLeftAtMeasure) {
        ExperimentPlan plan = new ChunkWorkloadPlanner().plan(
                ExperimentSpec.builder().iterations(3).batchSize(5).holdTicks(2).settleTicks(2).build());
        ChunkScenarioExecutor executor = new ChunkScenarioExecutor(plan, server.getChunkTicketManager(),
                (phase, iter) -> {
                    if (phase != CheckpointPhase.BASELINE) checksLeftAtMeasure.add(server.loadChecksLeft);
                }, state -> { }, server);
        int ticks = 0;
        while (!executor.getStateMachine().getState().isTerminal() && ticks++ < 5000) {
            executor.tick();
        }
        assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
        return executor;
    }

    @Test
    @DisplayName("Testing chunks that something else keeps loaded is reported, not passed")
    void testChunksThatNeverUnloadAreReported() {
        ChunkScenarioExecutor inSpawnArea = runOn(new SlowServer(true, 0), new ArrayList<>());
        assertEquals(0, inSpawnArea.getTally().getSucceeded());
        assertEquals(1, inSpawnArea.getTally().warnings().size());
        assertTrue(inSpawnArea.getTally().warnings().get(0).contains("stayed loaded"));

        ChunkScenarioExecutor farAway = runOn(new SlowServer(false, 0), new ArrayList<>());
        assertEquals(1, farAway.getTally().getSucceeded());
        assertTrue(farAway.getTally().warnings().isEmpty(), farAway.getTally().warnings().toString());
    }

    @Test
    @DisplayName("The hold waits until the server has finished loading the chunks")
    void testHoldWaitsForChunksToLoad() {
        List<Integer> checksLeftAtMeasure = new ArrayList<>();
        ChunkScenarioExecutor executor = runOn(new SlowServer(false, 400), checksLeftAtMeasure);
        assertTrue(checksLeftAtMeasure.get(0) <= 0, "first measurement came before the chunks were loaded");
        assertTrue(executor.getTally().warnings().isEmpty());
    }

    @Test
    @DisplayName("Chunks that never finish loading end the wait with a warning")
    void testLoadWaitIsBounded() {
        ChunkScenarioExecutor executor = runOn(new SlowServer(false, Integer.MAX_VALUE), new ArrayList<>());
        assertTrue(executor.getTally().warnings().get(0).contains("did not finish loading"));
    }

    @Test
    @DisplayName("Measuring waits until the released chunks have left memory, but not forever")
    void testMeasurementWaitsForUnloads() {
        int[] loaded = {100};
        boolean[] stuck = {false};
        List<Integer> loadedAtMeasure = new ArrayList<>();
        MockPlatformAdapter server = new MockPlatformAdapter() {
            @Override
            public int getLoadedChunkCount(String dimension) {
                if (!stuck[0] && loaded[0] > 100) loaded[0]--;
                return loaded[0];
            }
        };
        ExperimentPlan plan = new ChunkWorkloadPlanner().plan(
                ExperimentSpec.builder().iterations(3).batchSize(5).holdTicks(2).settleTicks(2).build());

        for (boolean chunksStayLoaded : new boolean[]{false, true}) {
            stuck[0] = chunksStayLoaded;
            loaded[0] = 100;
            loadedAtMeasure.clear();
            ChunkScenarioExecutor executor = new ChunkScenarioExecutor(plan, server.getChunkTicketManager(),
                    (phase, iter) -> {
                        if (phase == CheckpointPhase.FINAL_CLEANUP) return;
                        if (phase != CheckpointPhase.BASELINE) loadedAtMeasure.add(loaded[0]);
                        loaded[0] += 50;
                    }, state -> { }, server);
            int ticks = 0;
            while (!executor.getStateMachine().getState().isTerminal() && ticks++ < 2000) {
                executor.tick();
            }
            assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
            if (!chunksStayLoaded) {
                assertEquals(List.of(100, 100, 100), loadedAtMeasure);
            }
        }
    }
}
