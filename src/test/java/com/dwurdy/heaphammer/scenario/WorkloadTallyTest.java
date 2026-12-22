package com.dwurdy.heaphammer.scenario;

import com.dwurdy.heaphammer.application.ExperimentService;
import com.dwurdy.heaphammer.application.ReplayService;
import com.dwurdy.heaphammer.domain.ExperimentPlan;
import com.dwurdy.heaphammer.domain.ExperimentReport;
import com.dwurdy.heaphammer.domain.ExperimentSpec;
import com.dwurdy.heaphammer.domain.ExperimentState;
import com.dwurdy.heaphammer.domain.ScenarioId;
import com.dwurdy.heaphammer.platform.MockPlatformAdapter;
import com.dwurdy.heaphammer.report.PlanStorage;
import com.dwurdy.heaphammer.report.ReportService;
import com.dwurdy.heaphammer.scenario.blockentities.BlockEntityScenarioExecutor;
import com.dwurdy.heaphammer.scenario.blockentities.BlockEntityScenarioPlanner;
import com.dwurdy.heaphammer.scenario.entities.EntityScenarioExecutor;
import com.dwurdy.heaphammer.scenario.entities.EntityScenarioPlanner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** A modpack contains types that throw or refuse; the workload has to survive and report them. */
class WorkloadTallyTest {

    private static ExperimentSpec spec(ScenarioId scenario) {
        return ExperimentSpec.builder().scenarioId(scenario).iterations(3).batchSize(12)
                .holdTicks(1).settleTicks(1).build();
    }

    private static void runToEnd(ScenarioExecutor executor) {
        for (int i = 0; i < 500 && !executor.getStateMachine().getState().isTerminal(); i++) {
            executor.tick();
        }
        assertEquals(ExperimentState.COMPLETED, executor.getStateMachine().getState());
    }

    @Test
    @DisplayName("One mob whose mod throws is skipped and named; the others still run")
    void throwingEntityTypeDoesNotEndTheRun() {
        int[] attempts = {0};
        MockPlatformAdapter platform = new MockPlatformAdapter() {
            @Override
            public UUID spawnEntity(String dimension, String type, double x, double y, double z) {
                if (type.equals("minecraft:cow")) {
                    attempts[0]++;
                    throw new NoClassDefFoundError("broken/mod/Client");
                }
                return super.spawnEntity(dimension, type, x, y, z);
            }
        };
        ExperimentPlan plan = new EntityScenarioPlanner().plan(spec(ScenarioId.ENTITIES), platform.getAvailableEntityTypes());
        EntityScenarioExecutor executor = new EntityScenarioExecutor(plan, platform, (p, i) -> {}, s -> {});
        runToEnd(executor);

        assertEquals(1, attempts[0], "a broken type is tried once");
        assertTrue(executor.getTally().getSucceeded() > 0);
        assertEquals(1, executor.getTally().warnings().size());
        assertTrue(executor.getTally().warnings().get(0).contains("minecraft:cow"));
    }

    @Test
    @DisplayName("A run that places nothing reports zero successes and why")
    void refusedBlockEntitiesAreCounted() {
        MockPlatformAdapter platform = new MockPlatformAdapter() {
            @Override
            public boolean placeBlockEntity(String dimension, String type, int x, int y, int z) {
                return false;
            }
        };
        ExperimentPlan plan = new BlockEntityScenarioPlanner().plan(spec(ScenarioId.BLOCK_ENTITIES), platform.getAvailableBlockEntityTypes());
        BlockEntityScenarioExecutor executor = new BlockEntityScenarioExecutor(plan, platform, (p, i) -> {}, s -> {});
        runToEnd(executor);

        assertEquals(0, executor.getTally().getSucceeded());
        assertTrue(executor.getTally().warnings().get(0).startsWith("36 of 36 operations were refused"));
    }

    @Test
    @DisplayName("A mod filter that matches nothing is an error, not a silent vanilla run")
    void unmatchedModFilterIsRejected() {
        ExperimentSpec entities = spec(ScenarioId.ENTITIES).toBuilder().includeMods(List.of("typo")).build();
        ExperimentSpec blocks = spec(ScenarioId.BLOCK_ENTITIES).toBuilder().includeMods(List.of("typo")).build();
        MockPlatformAdapter platform = new MockPlatformAdapter();

        assertThrows(IllegalArgumentException.class,
                () -> new EntityScenarioPlanner().plan(entities, platform.getAvailableEntityTypes()));
        assertThrows(IllegalArgumentException.class,
                () -> new BlockEntityScenarioPlanner().plan(blocks, platform.getAvailableBlockEntityTypes()));
    }

    @Test
    @DisplayName("rerun of an entity report plans entity operations, not chunk operations")
    void rerunKeepsTheWorkload(@TempDir Path dir) throws Exception {
        MockPlatformAdapter platform = new MockPlatformAdapter();
        ReportService reports = new ReportService(dir);
        ExperimentPlan original = new EntityScenarioPlanner().plan(spec(ScenarioId.ENTITIES), platform.getAvailableEntityTypes());
        reports.saveReport(new ExperimentReport(original.id(), 0L, 1L, "COMPLETED", original.spec(),
                platform.captureFingerprint(), List.of(),
                new com.dwurdy.heaphammer.detection.TrendAnalyzer().analyze(original.spec(), List.of()),
                null, null, "", List.of()));

        ExperimentPlan rerun = new ReplayService(new ExperimentService(platform), new PlanStorage(dir), reports)
                .rerun(original.id().value()).getPlan();

        assertEquals(original.entityOperations().size(), rerun.entityOperations().size());
        assertTrue(rerun.operations().isEmpty());
    }
}
