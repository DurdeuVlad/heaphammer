package com.dwurdy.heaphammer.scenario.entities;

import com.dwurdy.heaphammer.application.ExecutionBudget;
import com.dwurdy.heaphammer.application.CrashRecoveryJournal;
import com.dwurdy.heaphammer.application.ExperimentStateMachine;
import com.dwurdy.heaphammer.domain.CheckpointPhase;
import com.dwurdy.heaphammer.domain.ExperimentPlan;
import com.dwurdy.heaphammer.domain.ExperimentSpec;
import com.dwurdy.heaphammer.domain.ExperimentState;
import com.dwurdy.heaphammer.domain.EntityWorkloadProfile;
import com.dwurdy.heaphammer.platform.PlatformAdapter;
import com.dwurdy.heaphammer.scenario.ScenarioExecutor;
import com.dwurdy.heaphammer.scenario.WorkloadTally;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Tick-driven executor for Entity Churn experiments (Section 11.2, Issue #16).
 */
public class EntityScenarioExecutor implements ScenarioExecutor {
    private final ExperimentPlan plan;
    private final PlatformAdapter adapter;
    private final ExperimentStateMachine stateMachine;
    private final ExecutionBudget budget;
    private final BiConsumer<CheckpointPhase, Integer> checkpointTrigger;
    private final Consumer<ExperimentState> completionCallback;
    private final CrashRecoveryJournal recoveryJournal;

    private final WorkloadTally tally = new WorkloadTally();
    private final Queue<UUID> activeEntityUuids = new ArrayDeque<>();
    private int currentIteration = 0;
    private int currentOperationIndex = 0;
    private int holdTicksRemaining = 0;
    private int settleTicksRemaining = 0;
    private boolean waitingForHold = false;
    private boolean waitingForSettle = false;
    // The hold phase runs once per iteration, between the last SPAWN/PLACE and the first REMOVE.
    // Without this flag every REMOVE re-armed the hold, so the run sat in CLEANING_UP/HOLDING
    // for holdTicks per removed object (bug found in the 1.2.1 capture run).
    private boolean holdCompletedForIteration = false;
    private boolean baselineRecorded = false;

    public EntityScenarioExecutor(
            ExperimentPlan plan,
            PlatformAdapter adapter,
            BiConsumer<CheckpointPhase, Integer> checkpointTrigger,
            Consumer<ExperimentState> completionCallback
    ) {
        this(plan, adapter, checkpointTrigger, completionCallback, null);
    }

    public EntityScenarioExecutor(
            ExperimentPlan plan,
            PlatformAdapter adapter,
            BiConsumer<CheckpointPhase, Integer> checkpointTrigger,
            Consumer<ExperimentState> completionCallback,
            CrashRecoveryJournal recoveryJournal
    ) {
        this.plan = Objects.requireNonNull(plan, "plan must not be null");
        this.adapter = Objects.requireNonNull(adapter, "adapter must not be null");
        this.checkpointTrigger = Objects.requireNonNull(checkpointTrigger, "checkpointTrigger must not be null");
        this.completionCallback = Objects.requireNonNull(completionCallback, "completionCallback must not be null");
        this.recoveryJournal = recoveryJournal;

        this.stateMachine = new ExperimentStateMachine();
        ExperimentSpec spec = plan.spec();
        this.budget = new ExecutionBudget(spec.maxOperationsPerTick(), spec.maxMillisPerTick());
    }

    @Override
    public ExperimentStateMachine getStateMachine() {
        return stateMachine;
    }

    @Override
    public ExperimentPlan getPlan() {
        return plan;
    }

    @Override
    public int getCurrentIteration() {
        return currentIteration;
    }

    @Override
    public synchronized void tick() {
        ExperimentState state = stateMachine.getState();
        if (state.isTerminal() || state == ExperimentState.PAUSED) {
            return;
        }

        budget.startTick();

        // 1. Record pre-workload baseline on very first tick
        if (!baselineRecorded) {
            checkpointTrigger.accept(CheckpointPhase.BASELINE, 0);
            baselineRecorded = true;
            boolean isWarmup = currentIteration < plan.spec().warmupIterations();
            stateMachine.transitionTo(isWarmup ? ExperimentState.WARMING_UP : ExperimentState.RUNNING, "Starting entity iteration " + currentIteration);
        }

        // 2. Handle hold delay countdown
        if (waitingForHold) {
            if (holdTicksRemaining > 0) {
                holdTicksRemaining--;
                return;
            } else {
                waitingForHold = false;
                stateMachine.transitionTo(ExperimentState.CLEANING_UP, "Removing entities for iteration " + currentIteration);
            }
        }

        // 3. Handle settle delay countdown
        if (waitingForSettle) {
            if (settleTicksRemaining > 0) {
                settleTicksRemaining--;
                return;
            } else {
                waitingForSettle = false;
                stateMachine.transitionTo(ExperimentState.MEASURING, "Measuring entity iteration " + currentIteration);

                boolean isWarmup = currentIteration < plan.spec().warmupIterations();
                checkpointTrigger.accept(isWarmup ? CheckpointPhase.WARMUP : CheckpointPhase.ITERATION_CLEANUP, currentIteration);

                currentIteration++;
                holdCompletedForIteration = false;
                if (currentIteration >= plan.spec().iterations()) {
                    completeExperiment();
                    return;
                } else {
                    boolean nextIsWarmup = currentIteration < plan.spec().warmupIterations();
                    stateMachine.transitionTo(nextIsWarmup ? ExperimentState.WARMING_UP : ExperimentState.RUNNING, "Starting entity iteration " + currentIteration);
                }
            }
        }

        // 4. Process operations for the current iteration
        List<ResolvedEntityOperation> ops = plan.entityOperations();
        while (currentOperationIndex < ops.size() && !budget.isExceeded()) {
            ResolvedEntityOperation op = ops.get(currentOperationIndex);

            // Only process operations for the current iteration
            if (op.iteration() != currentIteration) {
                break;
            }

            if (ResolvedEntityOperation.ACTION_SPAWN.equals(op.action())) {
                UUID uuid = spawn(op);
                if (uuid != null) {
                    activeEntityUuids.add(uuid);
                    if (recoveryJournal != null) recoveryJournal.recordEntitySpawned(uuid);
                }
            } else if (ResolvedEntityOperation.ACTION_CYCLE_CHUNK.equals(op.action())) {
                com.dwurdy.heaphammer.platform.EntityLifecyclePort port = adapter.getEntityLifecyclePort()
                        .orElseThrow(() -> new IllegalStateException(
                                "Entity profile " + op.profile() + " is unsupported by this platform"));
                port.cycleChunk(op.dimension(), ((int) Math.floor(op.x())) >> 4,
                        ((int) Math.floor(op.z())) >> 4, op.profile());
            } else if (ResolvedEntityOperation.ACTION_REMOVE.equals(op.action())) {
                UUID uuid = activeEntityUuids.poll();
                if (uuid != null) {
                    try {
                        adapter.removeEntity(op.dimension(), uuid, op.removeMode());
                    } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
                        tally.recordError("removal of an entity", e);
                    }
                    if (recoveryJournal != null) recoveryJournal.recordEntityRemoved(uuid);
                }
            }

            budget.recordOperation();
            currentOperationIndex++;

            // If we just finished the SPAWN phase for this iteration, initiate HOLD
            boolean nextIsRemove = currentOperationIndex < ops.size() &&
                    ops.get(currentOperationIndex).iteration() == currentIteration &&
                    ResolvedEntityOperation.ACTION_REMOVE.equals(ops.get(currentOperationIndex).action());

            if (nextIsRemove && !waitingForHold && !holdCompletedForIteration) {
                waitingForHold = true;
                holdCompletedForIteration = true;
                holdTicksRemaining = plan.spec().holdTicks();
                stateMachine.transitionTo(ExperimentState.HOLDING, "Holding entities for " + holdTicksRemaining + " ticks");
                return;
            }
        }

        // Check if all operations for this iteration have been consumed
        boolean iterationOpsFinished = currentOperationIndex >= ops.size() ||
                ops.get(currentOperationIndex).iteration() > currentIteration;

        if (iterationOpsFinished && !waitingForSettle && !waitingForHold) {
            waitingForSettle = true;
            settleTicksRemaining = plan.spec().settleTicks();
            stateMachine.transitionTo(ExperimentState.SETTLING, "Settling world after entity cleanup for " + settleTicksRemaining + " ticks");
        }
    }

    @Override
    public synchronized void stop(String reason) {
        stateMachine.transitionTo(ExperimentState.STOPPING, "Stopping: " + reason);
        activeEntityUuids.clear();
        adapter.removeAllTestEntities(plan.spec().dimension());
        adapter.getEntityLifecyclePort().ifPresent(com.dwurdy.heaphammer.platform.EntityLifecyclePort::cleanupTestEntities);
        stateMachine.transitionTo(ExperimentState.ABORTED, "Aborted: " + reason);
        completionCallback.accept(ExperimentState.ABORTED);
    }

    /** Spawns one entity, or returns null when the game refuses it or its mod throws. */
    private UUID spawn(ResolvedEntityOperation op) {
        com.dwurdy.heaphammer.platform.EntityLifecyclePort port = op.profile() == EntityWorkloadProfile.TRANSIENT
                ? null
                : adapter.getEntityLifecyclePort().orElseThrow(() -> new IllegalStateException(
                        "Entity profile " + op.profile() + " is unsupported by this platform"));
        if (tally.isBroken(op.entityTypeId())) {
            return null;
        }
        try {
            double y = resolveY(op);
            UUID uuid = port == null
                    ? adapter.spawnEntity(op.dimension(), op.entityTypeId(), op.x(), y, op.z())
                    : port.spawn(op.dimension(), op.entityTypeId(), op.x(), y, op.z(), op.profile());
            if (uuid == null) {
                tally.recordRefused(op.entityTypeId());
            } else {
                tally.recordSuccess();
            }
            return uuid;
        } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
            tally.recordError(op.entityTypeId(), e);
            return null;
        }
    }

    @Override
    public WorkloadTally getTally() {
        return tally;
    }

    /** Resolves a surface sentinel Y to the terrain height at the operation's block column. */
    private double resolveY(ResolvedEntityOperation op) {
        if (!op.usesSurfaceY()) {
            return op.y();
        }
        int blockX = (int) Math.floor(op.x());
        int blockZ = (int) Math.floor(op.z());
        return adapter.getSurfaceY(op.dimension(), blockX, blockZ);
    }

    private void completeExperiment() {
        activeEntityUuids.clear();
        adapter.removeAllTestEntities(plan.spec().dimension());
        adapter.getEntityLifecyclePort().ifPresent(com.dwurdy.heaphammer.platform.EntityLifecyclePort::cleanupTestEntities);
        checkpointTrigger.accept(CheckpointPhase.FINAL_CLEANUP, currentIteration);
        stateMachine.transitionTo(ExperimentState.COMPLETED, "Entity experiment completed successfully");
        completionCallback.accept(ExperimentState.COMPLETED);
    }
}
