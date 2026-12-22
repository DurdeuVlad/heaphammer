package com.dwurdy.heaphammer.scenario.players;

import com.dwurdy.heaphammer.application.ExecutionBudget;
import com.dwurdy.heaphammer.application.CrashRecoveryJournal;
import com.dwurdy.heaphammer.application.ExperimentStateMachine;
import com.dwurdy.heaphammer.domain.CheckpointPhase;
import com.dwurdy.heaphammer.domain.ExperimentPlan;
import com.dwurdy.heaphammer.domain.ExperimentState;
import com.dwurdy.heaphammer.domain.PlayerAction;
import com.dwurdy.heaphammer.platform.PlayerLifecyclePort;
import com.dwurdy.heaphammer.scenario.ScenarioExecutor;
import com.dwurdy.heaphammer.scenario.UnloadWait;
import com.dwurdy.heaphammer.scenario.WorkloadTally;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/** Tick-driven executor for authentic player login/logout lifecycle workloads. */
public final class PlayerScenarioExecutor implements ScenarioExecutor {
    private static final Logger LOGGER = LogManager.getLogger("heaphammer-players");
    private static final long PRELOAD_NANOS_PER_TICK = 40_000_000L;

    private final ExperimentPlan plan;
    private final PlayerLifecyclePort port;
    private final ExperimentStateMachine stateMachine;
    private final ExecutionBudget budget;
    private final BiConsumer<CheckpointPhase, Integer> checkpointTrigger;
    private final Consumer<ExperimentState> completionCallback;
    private final Set<UUID> activePlayerIds = new HashSet<>();
    private final CrashRecoveryJournal recoveryJournal;

    private int currentIteration;
    private int currentOperationIndex;
    private int settleTicksRemaining;
    private int cohortHoldTicksRemaining;
    private int cohortHoldAppliedIteration = -1;
    private boolean waitingForSettle;
    private boolean baselineRecorded;
    private final WorkloadTally tally = new WorkloadTally();
    private Deque<int[]> chunksToPreload;
    private int preloadSettleTicks;
    private final UnloadWait unloadWait;
    private boolean started;

    public PlayerScenarioExecutor(
            ExperimentPlan plan,
            PlayerLifecyclePort port,
            BiConsumer<CheckpointPhase, Integer> checkpointTrigger,
            Consumer<ExperimentState> completionCallback
    ) {
        this(plan, port, checkpointTrigger, completionCallback, null, () -> 0);
    }

    public PlayerScenarioExecutor(
            ExperimentPlan plan,
            PlayerLifecyclePort port,
            BiConsumer<CheckpointPhase, Integer> checkpointTrigger,
            Consumer<ExperimentState> completionCallback,
            CrashRecoveryJournal recoveryJournal,
            IntSupplier loadedChunks
    ) {
        this.plan = Objects.requireNonNull(plan, "plan must not be null");
        this.port = Objects.requireNonNull(port, "port must not be null");
        this.checkpointTrigger = Objects.requireNonNull(checkpointTrigger, "checkpointTrigger must not be null");
        this.completionCallback = Objects.requireNonNull(completionCallback, "completionCallback must not be null");
        this.recoveryJournal = recoveryJournal;
        this.unloadWait = new UnloadWait(loadedChunks);
        this.stateMachine = new ExperimentStateMachine();
        this.budget = new ExecutionBudget(plan.spec().maxOperationsPerTick(), plan.spec().maxMillisPerTick());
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
        if (state.isTerminal() || state == ExperimentState.PAUSED) return;

        budget.startTick();
        port.housekeepingTick();
        if (!baselineRecorded) {
            if (!started) {
                unloadWait.begin();
                started = true;
            }
            if (preloadWorld() || unloadWait.isWaiting()) return;
            checkpointTrigger.accept(CheckpointPhase.BASELINE, 0);
            baselineRecorded = true;
            stateMachine.transitionTo(ExperimentState.RUNNING, "Starting player iteration " + currentIteration);
        }

        if (waitingForSettle) {
            if (settleTicksRemaining > 0) {
                settleTicksRemaining--;
                return;
            }
            if (unloadWait.isWaiting()) return;
            waitingForSettle = false;
            stateMachine.transitionTo(ExperimentState.MEASURING, "Measuring player iteration " + currentIteration);
            boolean warmup = currentIteration < plan.spec().warmupIterations();
            checkpointTrigger.accept(warmup ? CheckpointPhase.WARMUP : CheckpointPhase.ITERATION_CLEANUP, currentIteration);
            currentIteration++;
            if (currentIteration >= plan.spec().iterations()) {
                completeExperiment();
            } else {
                stateMachine.transitionTo(ExperimentState.RUNNING, "Starting player iteration " + currentIteration);
            }
            return;
        }

        List<ResolvedPlayerOperation> operations = plan.playerOperations();

        // Cohort dwell: once every middle action for this iteration is done and
        // only QUITs remain, keep the aimed cohort online for holdTicks so
        // observation-style fixtures observe real concurrent state across tick
        // boundaries instead of a same-tick join/look/quit burst.
        if (cohortHoldTicksRemaining > 0) {
            cohortHoldTicksRemaining--;
            return;
        }

        while (currentOperationIndex < operations.size() && !budget.isExceeded()) {
            ResolvedPlayerOperation operation = operations.get(currentOperationIndex);
            if (operation.iteration() != currentIteration) break;
            if (plan.spec().playerCohort() && cohortHoldAppliedIteration != currentIteration
                    && operation.action() == PlayerAction.QUIT && remainingOpsAreQuits(operations)) {
                cohortHoldAppliedIteration = currentIteration;
                cohortHoldTicksRemaining = plan.spec().holdTicks();
                break;
            }
            execute(operation);
            currentOperationIndex++;
            budget.recordOperation();
        }

        boolean iterationFinished = currentOperationIndex >= operations.size()
                || operations.get(currentOperationIndex).iteration() > currentIteration;
        if (iterationFinished && !waitingForSettle) {
            waitingForSettle = true;
            settleTicksRemaining = plan.spec().settleTicks();
            stateMachine.transitionTo(ExperimentState.CLEANING_UP,
                    "Cleaning up player lifecycle after iteration " + currentIteration);
            stateMachine.transitionTo(ExperimentState.SETTLING,
                    "Settling player lifecycle after iteration " + currentIteration);
        }
    }

    /**
     * A cohort stays online long enough for the server to generate the chunks around it, and the
     * ones near the world spawn then stay in memory. On a young world that read as a leak of up to
     * 6 MB per cycle, so generate them first. Returns true while there is work left.
     */
    private boolean preloadWorld() {
        if (!plan.spec().playerCohort() || plan.playerOperations().isEmpty()) return false;
        if (chunksToPreload == null) {
            ResolvedPlayerOperation first = plan.playerOperations().get(0);
            chunksToPreload = new ArrayDeque<>(port.chunksSeenByPlayers(first.dimension(), first.x(), first.z()));
            preloadSettleTicks = chunksToPreload.isEmpty() ? 0 : plan.spec().settleTicks();
            if (!chunksToPreload.isEmpty()) {
                LOGGER.info("Loading the {} chunks the test players will see before the first measurement",
                        chunksToPreload.size());
            }
        }
        if (chunksToPreload.isEmpty()) return preloadSettleTicks-- > 0;
        long deadline = System.nanoTime() + PRELOAD_NANOS_PER_TICK;
        do {
            int[] chunk = chunksToPreload.poll();
            port.loadChunk(plan.spec().dimension(), chunk[0], chunk[1]);
        } while (!chunksToPreload.isEmpty() && System.nanoTime() < deadline);
        return true;
    }

    @Override
    public WorkloadTally getTally() {
        return tally;
    }

    private boolean remainingOpsAreQuits(List<ResolvedPlayerOperation> operations) {
        for (int i = currentOperationIndex; i < operations.size(); i++) {
            ResolvedPlayerOperation op = operations.get(i);
            if (op.iteration() != currentIteration) return true;
            if (op.action() != PlayerAction.QUIT) return false;
        }
        return true;
    }

    private void execute(ResolvedPlayerOperation operation) {
        if (operation.action() == PlayerAction.JOIN) {
            UUID joined = port.join(operation.dimension(), operation.profileName(), operation.playerId(),
                    operation.x(), operation.y(), operation.z());
            if (joined != null) {
                activePlayerIds.add(joined);
                tally.recordSuccess();
            } else {
                String reason = port.lastJoinFailure();
                tally.recordRefused("test login" + (reason != null ? " (" + reason + ")" : ""));
            }
            if (joined != null && recoveryJournal != null) recoveryJournal.recordPlayerJoined(joined);
        } else if (operation.action() == PlayerAction.QUIT) {
            if (port.quit(operation.dimension(), operation.playerId())) {
                activePlayerIds.remove(operation.playerId());
                if (recoveryJournal != null) recoveryJournal.recordPlayerRemoved(operation.playerId());
            }
        } else {
            port.perform(operation.dimension(), operation.playerId(), operation.action(), operation.dimension(),
                    operation.x(), operation.y(), operation.z());
        }
    }

    @Override
    public synchronized void stop(String reason) {
        stateMachine.transitionTo(ExperimentState.STOPPING, "Stopping: " + reason);
        activePlayerIds.clear();
        port.cleanupTestPlayers();
        stateMachine.transitionTo(ExperimentState.ABORTED, "Aborted: " + reason);
        completionCallback.accept(ExperimentState.ABORTED);
    }

    private void completeExperiment() {
        activePlayerIds.clear();
        port.cleanupTestPlayers();
        checkpointTrigger.accept(CheckpointPhase.FINAL_CLEANUP, currentIteration);
        stateMachine.transitionTo(ExperimentState.COMPLETED, "Player experiment completed successfully");
        completionCallback.accept(ExperimentState.COMPLETED);
    }
}
