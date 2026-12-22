package com.dwurdy.heaphammer.scenario.chunks;

import com.dwurdy.heaphammer.application.ExecutionBudget;
import com.dwurdy.heaphammer.application.ExperimentStateMachine;
import com.dwurdy.heaphammer.domain.CheckpointPhase;
import com.dwurdy.heaphammer.domain.ExperimentPlan;
import com.dwurdy.heaphammer.domain.ExperimentSpec;
import com.dwurdy.heaphammer.domain.ExperimentState;
import com.dwurdy.heaphammer.domain.ResolvedChunkOperation;
import com.dwurdy.heaphammer.platform.ChunkTicketManager;
import com.dwurdy.heaphammer.platform.PlatformAdapter;
import com.dwurdy.heaphammer.scenario.WorkloadTally;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Tick-driven executor for Chunk Churn experiments (Section 18.2).
 */
public class ChunkScenarioExecutor implements com.dwurdy.heaphammer.scenario.ScenarioExecutor {
    private final ExperimentPlan plan;
    private final ChunkTicketManager ticketManager;
    private final ExperimentStateMachine stateMachine;
    private final ExecutionBudget budget;
    private final BiConsumer<CheckpointPhase, Integer> checkpointTrigger;
    private final Consumer<ExperimentState> completionCallback;

    /** Longest wait for the server to load or generate one cycle's chunks (30 seconds). */
    private static final int MAX_LOAD_TICKS = 600;

    /** Longest extra wait for released chunks to leave memory before measuring (10 seconds). */
    private static final int MAX_UNLOAD_TICKS = 200;

    /** Tells which chunks are loaded and how many were unloaded; null where that cannot be read. */
    private final PlatformAdapter platform;
    private final WorkloadTally tally = new WorkloadTally();
    private final List<ResolvedChunkOperation> stillLoading = new ArrayList<>();
    private int loadTicksRemaining = 0;
    private int chunksThisIteration = 0;
    private long unloadsBeforeRelease = 0L;
    private int loadedChunksBeforeRun = 0;
    private int unloadTicksRemaining = 0;

    private int currentIteration = 0;
    private int currentOperationIndex = 0;
    private int holdTicksRemaining = 0;
    private int settleTicksRemaining = 0;
    private boolean waitingForHold = false;
    // The hold phase runs once per iteration, between the last ACQUIRE and the first RELEASE.
    // Without this flag every RELEASE re-armed the hold for another holdTicks.
    private boolean holdCompletedForIteration = false;
    private boolean waitingForSettle = false;
    private boolean baselineRecorded = false;

    public ChunkScenarioExecutor(
            ExperimentPlan plan,
            ChunkTicketManager ticketManager,
            BiConsumer<CheckpointPhase, Integer> checkpointTrigger,
            Consumer<ExperimentState> completionCallback
    ) {
        this(plan, ticketManager, checkpointTrigger, completionCallback, null);
    }

    public ChunkScenarioExecutor(
            ExperimentPlan plan,
            ChunkTicketManager ticketManager,
            BiConsumer<CheckpointPhase, Integer> checkpointTrigger,
            Consumer<ExperimentState> completionCallback,
            PlatformAdapter platform
    ) {
        this.platform = platform;
        this.plan = Objects.requireNonNull(plan, "plan must not be null");
        this.ticketManager = Objects.requireNonNull(ticketManager, "ticketManager must not be null");
        this.checkpointTrigger = Objects.requireNonNull(checkpointTrigger, "checkpointTrigger must not be null");
        this.completionCallback = Objects.requireNonNull(completionCallback, "completionCallback must not be null");

        this.stateMachine = new ExperimentStateMachine();
        ExperimentSpec spec = plan.spec();
        this.budget = new ExecutionBudget(spec.maxOperationsPerTick(), spec.maxMillisPerTick());
    }

    public ExperimentStateMachine getStateMachine() {
        return stateMachine;
    }

    public ExperimentPlan getPlan() {
        return plan;
    }

    public int getCurrentIteration() {
        return currentIteration;
    }

    public synchronized void tick() {
        ExperimentState state = stateMachine.getState();
        if (state.isTerminal() || state == ExperimentState.PAUSED) {
            return;
        }

        budget.startTick();

        // 1. Record pre-workload baseline on very first tick
        if (!baselineRecorded) {
            loadedChunksBeforeRun = platform == null ? 0 : platform.getLoadedChunkCount(plan.spec().dimension());
            checkpointTrigger.accept(CheckpointPhase.BASELINE, 0);
            baselineRecorded = true;
            boolean isWarmup = currentIteration < plan.spec().warmupIterations();
            stateMachine.transitionTo(isWarmup ? ExperimentState.WARMING_UP : ExperimentState.RUNNING, "Starting iteration " + currentIteration);
        }

        // 2. Handle hold delay countdown, once every chunk is really there
        if (waitingForHold) {
            if (waitForChunks()) {
                return;
            }
            if (holdTicksRemaining > 0) {
                holdTicksRemaining--;
                return;
            } else {
                waitingForHold = false;
                unloadsBeforeRelease = platform == null ? -1L : platform.getChunkUnloadCount();
                stateMachine.transitionTo(ExperimentState.CLEANING_UP, "Releasing chunks for iteration " + currentIteration);
            }
        }

        // 3. Handle settle delay countdown
        if (waitingForSettle) {
            if (settleTicksRemaining > 0) {
                settleTicksRemaining--;
                return;
            } else if (waitForUnloads()) {
                return;
            } else {
                waitingForSettle = false;
                recordUnloadedChunks();
                stateMachine.transitionTo(ExperimentState.MEASURING, "Measuring iteration " + currentIteration);

                boolean isWarmup = currentIteration < plan.spec().warmupIterations();
                checkpointTrigger.accept(isWarmup ? CheckpointPhase.WARMUP : CheckpointPhase.ITERATION_CLEANUP, currentIteration);

                currentIteration++;
                holdCompletedForIteration = false;
                if (currentIteration >= plan.spec().iterations()) {
                    completeExperiment();
                    return;
                } else {
                    boolean nextIsWarmup = currentIteration < plan.spec().warmupIterations();
                    stateMachine.transitionTo(nextIsWarmup ? ExperimentState.WARMING_UP : ExperimentState.RUNNING, "Starting iteration " + currentIteration);
                }
            }
        }

        // 4. Process operations for the current iteration
        List<ResolvedChunkOperation> ops = plan.operations();
        while (currentOperationIndex < ops.size() && !budget.isExceeded()) {
            ResolvedChunkOperation op = ops.get(currentOperationIndex);

            // Only process operations for the current iteration
            if (op.iteration() != currentIteration) {
                break;
            }

            if (ResolvedChunkOperation.ACTION_ACQUIRE.equals(op.action())) {
                if (ticketManager.acquireTicket(op.dimension(), op.chunkX(), op.chunkZ())) {
                    stillLoading.add(op);
                }
            } else if (ResolvedChunkOperation.ACTION_RELEASE.equals(op.action())) {
                ticketManager.releaseTicket(op.dimension(), op.chunkX(), op.chunkZ());
            }

            budget.recordOperation();
            currentOperationIndex++;

            // If we just finished the ACQUIRE phase for this iteration, initiate HOLD
            boolean nextIsRelease = currentOperationIndex < ops.size() &&
                    ops.get(currentOperationIndex).iteration() == currentIteration &&
                    ResolvedChunkOperation.ACTION_RELEASE.equals(ops.get(currentOperationIndex).action());

            if (nextIsRelease && !waitingForHold && !holdCompletedForIteration) {
                waitingForHold = true;
                holdCompletedForIteration = true;
                holdTicksRemaining = plan.spec().holdTicks();
                loadTicksRemaining = MAX_LOAD_TICKS;
                chunksThisIteration = stillLoading.size();
                stateMachine.transitionTo(ExperimentState.HOLDING, "Holding chunks for " + holdTicksRemaining + " ticks");
                return;
            }
        }

        // Check if all operations for this iteration have been consumed (including releases)
        boolean iterationOpsFinished = currentOperationIndex >= ops.size() ||
                ops.get(currentOperationIndex).iteration() > currentIteration;

        if (iterationOpsFinished && !waitingForSettle && !waitingForHold) {
            waitingForSettle = true;
            settleTicksRemaining = plan.spec().settleTicks();
            unloadTicksRemaining = MAX_UNLOAD_TICKS;
            stateMachine.transitionTo(ExperimentState.SETTLING, "Settling world for " + settleTicksRemaining + " ticks");
        }
    }

    /**
     * A ticket only asks for a chunk. Up to 1.2.4 the hold started right away and let go after a
     * second, so on a slow or young world the chunks were never finished and nothing was tested.
     */
    private boolean waitForChunks() {
        if (platform != null) {
            stillLoading.removeIf(op -> platform.isChunkLoaded(op.dimension(), op.chunkX(), op.chunkZ()));
            if (!stillLoading.isEmpty() && loadTicksRemaining-- > 0) {
                return true;
            }
            if (!stillLoading.isEmpty()) {
                tally.addNote("Some test chunks did not finish loading within " + MAX_LOAD_TICKS / 20
                        + " seconds. Use a smaller --batch, or run the test again now that part of the area exists.");
            }
        }
        stillLoading.clear();
        return false;
    }

    /**
     * A busy server unloads only a few chunks per tick, and the test also makes the server load the
     * chunks around its own. Measuring while they are still queued shows up as heap growth, so wait
     * until the dimension is back to the size it had before the run. If players explore meanwhile
     * it never gets there; the wait then ends and the larger size counts from the next cycle on.
     */
    private boolean waitForUnloads() {
        if (platform == null) {
            return false;
        }
        int loaded = platform.getLoadedChunkCount(plan.spec().dimension());
        if (loaded <= loadedChunksBeforeRun) {
            return false;
        }
        if (unloadTicksRemaining-- > 0) {
            return true;
        }
        loadedChunksBeforeRun = loaded;
        return false;
    }

    /**
     * A chunk that players, the spawn area or a chunk loader keep loaded does not unload when the
     * test lets go of it, so a mod that leaks on unload stays invisible. Up to 1.2.4 the default
     * test ran in exactly such an area and passed beside a mod that kept every unloaded chunk.
     */
    private void recordUnloadedChunks() {
        long unloaded = unloadsBeforeRelease < 0L ? chunksThisIteration
                : platform.getChunkUnloadCount() - unloadsBeforeRelease;
        if (unloaded > 0) {
            tally.recordSuccess();
        }
        if (unloaded * 2 < chunksThisIteration) {
            tally.addNote("Most test chunks stayed loaded after the test let go of them (because of players, the spawn "
                    + "area or chunk loaders), so a leak on unload cannot show. Run again with --center=X,Z in chunk "
                    + "coordinates, at least 50 chunks away from them.");
        }
    }

    @Override
    public WorkloadTally getTally() {
        return tally;
    }

    public synchronized void stop(String reason) {
        stateMachine.transitionTo(ExperimentState.STOPPING, "Stopping: " + reason);
        ticketManager.releaseAllTickets();
        stateMachine.transitionTo(ExperimentState.ABORTED, "Aborted: " + reason);
        completionCallback.accept(ExperimentState.ABORTED);
    }

    private void completeExperiment() {
        ticketManager.releaseAllTickets();
        checkpointTrigger.accept(CheckpointPhase.FINAL_CLEANUP, currentIteration);
        stateMachine.transitionTo(ExperimentState.COMPLETED, "Experiment completed successfully");
        completionCallback.accept(ExperimentState.COMPLETED);
    }
}
