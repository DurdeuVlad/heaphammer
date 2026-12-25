package com.dwurdy.heaphammer.detection;

import com.dwurdy.heaphammer.domain.*;
import com.dwurdy.heaphammer.diagnostics.RetentionClassEntry;
import com.dwurdy.heaphammer.diagnostics.RetentionSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrendAnalyzerTest {

    @Test
    @DisplayName("LinearRegression accurately computes slope, r-squared, standard error, and prediction")
    void testLinearRegression() {
        double[] x = {1, 2, 3, 4, 5};
        double[] y = {10, 20, 30, 40, 50}; // Perfect line slope 10, r^2 = 1.0

        LinearRegression reg = LinearRegression.compute(x, y);
        assertEquals(10.0, reg.slope(), 1e-6);
        assertEquals(0.0, reg.intercept(), 1e-6);
        assertEquals(1.0, reg.rSquared(), 1e-6);
        assertEquals(0.0, reg.standardError(), 1e-6);
        assertEquals(60.0, reg.predict(6), 1e-6);
    }

    @Test
    @DisplayName("TrendAnalyzer detects monotonic synthetic leak as SUSPICIOUS with high confidence")
    void testLeakingClassification() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(1).iterations(5).build();
        List<Checkpoint> checkpoints = new ArrayList<>();

        long baseHeap = 100L * 1024 * 1024; // 100 MB
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, baseHeap, true));

        // Leaking: +10 MB retained per cycle
        for (int i = 0; i <= 5; i++) {
            long heap = baseHeap + (i * 10L * 1024 * 1024);
            checkpoints.add(createCheckpoint(i == 0 ? CheckpointPhase.WARMUP : CheckpointPhase.ITERATION_CLEANUP, i, heap, true));
        }

        TrendAnalyzer analyzer = new TrendAnalyzer();
        DetectionResult result = analyzer.analyze(spec, checkpoints);

        assertEquals(DetectionClassification.SUSPICIOUS, result.classification());
        assertTrue(result.confidence() >= 0.90);
        assertTrue(result.rSquared() > 0.95);
        assertTrue(result.slopeBytesPerCycle() > 8 * 1024 * 1024);
        assertFalse(result.plateauDetected());
    }

    @Test
    @DisplayName("TrendAnalyzer classifies stable flat heap as PASS")
    void testStableClassification() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(1).iterations(5).build();
        List<Checkpoint> checkpoints = new ArrayList<>();

        long baseHeap = 100L * 1024 * 1024;
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, baseHeap, true));

        // Stable flat heap across cycles
        for (int i = 0; i <= 5; i++) {
            checkpoints.add(createCheckpoint(i == 0 ? CheckpointPhase.WARMUP : CheckpointPhase.ITERATION_CLEANUP, i, baseHeap, true));
        }

        TrendAnalyzer analyzer = new TrendAnalyzer();
        DetectionResult result = analyzer.analyze(spec, checkpoints);

        assertEquals(DetectionClassification.PASS, result.classification());
        assertFalse(result.plateauDetected());
    }

    @Test
    @DisplayName("TrendAnalyzer excludes warmup cycles and passes bounded cache")
    void testWarmupExclusion() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(2).iterations(6).build();
        List<Checkpoint> checkpoints = new ArrayList<>();

        long baseHeap = 100L * 1024 * 1024;
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, baseHeap, true));

        // Cycles 0 and 1 warm cache by +20 MB each
        checkpoints.add(createCheckpoint(CheckpointPhase.WARMUP, 0, baseHeap + 20 * 1024 * 1024, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.WARMUP, 1, baseHeap + 40 * 1024 * 1024, true));

        // Cycles 2 through 6 are completely flat
        long warmedHeap = baseHeap + 40 * 1024 * 1024;
        for (int i = 2; i <= 6; i++) {
            checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, i, warmedHeap, true));
        }

        TrendAnalyzer analyzer = new TrendAnalyzer();
        DetectionResult result = analyzer.analyze(spec, checkpoints);

        assertEquals(DetectionClassification.PASS, result.classification(), "Warm cache should not be classified as suspicious when warmup is excluded");
    }

    @Test
    @DisplayName("TrendAnalyzer detects bounded warming plateau even without warmup exclusion")
    void testPlateauDetection() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(0).iterations(6).build();
        List<Checkpoint> checkpoints = new ArrayList<>();

        long baseHeap = 100L * 1024 * 1024;
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, baseHeap, true));

        // Cycles 0, 1, 2 warm up steeply (+15 MB each)
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 0, baseHeap + 15 * 1024 * 1024, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 1, baseHeap + 30 * 1024 * 1024, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 2, baseHeap + 45 * 1024 * 1024, true));

        // Cycles 3, 4, 5 plateau and remain completely flat
        long plateauHeap = baseHeap + 45 * 1024 * 1024;
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 3, plateauHeap, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 4, plateauHeap, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 5, plateauHeap, true));

        TrendAnalyzer analyzer = new TrendAnalyzer();
        DetectionResult result = analyzer.analyze(spec, checkpoints);

        assertEquals(DetectionClassification.PASS, result.classification());
        assertTrue(result.plateauDetected(), "Plateau should be detected when early growth levels off");
        assertTrue(result.rationale().contains("PLATEAU"));
    }

    @Test
    @DisplayName("TrendAnalyzer flags CLEANUP_FAILED if cleanup was invalid")
    void testCleanupFailed() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(0).iterations(3).build();
        List<Checkpoint> checkpoints = List.of(
                createCheckpoint(CheckpointPhase.BASELINE, 0, 100L * 1024 * 1024, true),
                createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 0, 100L * 1024 * 1024, true),
                createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 1, 100L * 1024 * 1024, false) // Failed cleanup!
        );

        TrendAnalyzer analyzer = new TrendAnalyzer();
        DetectionResult result = analyzer.analyze(spec, checkpoints);

        assertEquals(DetectionClassification.CLEANUP_FAILED, result.classification());
    }

    @Test
    @DisplayName("TrendAnalyzer promotes a fitted weak-reference retention trend")
    void testRetentionEvidenceClassification() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(0).iterations(3).build();
        long heap = 100L * 1024 * 1024;
        List<Checkpoint> checkpoints = List.of(
                createCheckpoint(CheckpointPhase.BASELINE, 0, heap, true),
                createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 0, heap, true),
                createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 1, heap, true),
                createCheckpoint(CheckpointPhase.FINAL_CLEANUP, 2, heap, true)
        );
        List<RetentionSnapshot> retention = List.of(
                retention(0), retention(1), retention(2), retention(3)
        );
        RunDiagnostics evidence = new RunDiagnostics(null, null, null,
                retention.get(0), retention.get(3), retention, null, null, null, null, List.of());

        DetectionResult result = new TrendAnalyzer().analyze(spec, checkpoints, evidence);
        assertEquals(DetectionClassification.SUSPICIOUS, result.classification());
        assertTrue(result.rationale().startsWith("SUSPICIOUS: 1.0 objects per cycle stay in memory"), result.rationale());
        assertTrue(result.rationale().contains("3 of 3 Target"), result.rationale());
    }

    @Test
    @DisplayName("Objects that appear once and stay are not a growing census")
    void testConstantRetentionIsNotGrowth() {
        assertEquals(DetectionClassification.PASS, verdictFor(0, 5, 5, 6, 5, 5, 6, 5, 5, 5));
        // Measured on a clean vanilla server: dead mobs held by living ones, then let go.
        assertEquals(DetectionClassification.PASS, verdictFor(0, 0, 0, 0, 0, 0, 29, 29, 20, 20));
        // A mod that leaks only some mob types grows in some cycles only.
        assertEquals(DetectionClassification.SUSPICIOUS, verdictFor(0, 1, 2, 2, 3, 5, 5, 6, 8, 8));
        assertEquals(DetectionClassification.SUSPICIOUS, verdictFor(0, 40, 80, 120, 160, 200, 240, 280, 320, 320));
    }

    @Test
    @DisplayName("Players of the last cycle that vanilla still holds are not a growing census")
    void testSurvivorsOfTheLastCycleAloneAreNotGrowth() {
        // Measured on a clean 26.1.2 server: EntityTickList keeps the entities of one earlier moment.
        long[] live = {0, 3, 1, 1, 1, 2, 3, 3};
        List<RetentionSnapshot> series = new java.util.ArrayList<>();
        for (long count : live) {
            series.add(new RetentionSnapshot(0L, java.util.Map.of("fixture.Target",
                    new RetentionClassEntry("fixture.Target", 18L, count, 0L))));
        }
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(2).iterations(6).build();
        List<Checkpoint> checkpoints = new java.util.ArrayList<>();
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, 100L * 1024 * 1024, true));
        for (int i = 0; i < 6; i++) {
            checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, i, 100L * 1024 * 1024, true));
        }
        RunDiagnostics evidence = new RunDiagnostics(null, null, null,
                series.get(0), series.get(7), series, null, null, null, null, List.of());

        assertEquals(DetectionClassification.PASS, new TrendAnalyzer().analyze(spec, checkpoints, evidence).classification());
    }

    /** Verdict for a flat heap and these survivors: baseline, 2 warm-up cycles, 6 measured ones, final. */
    @Test
    @DisplayName("Survivors counted without a collection are only garbage that nobody removed yet")
    void testRetentionWithoutCollectionIsInconclusive() {
        assertEquals(DetectionClassification.INCONCLUSIVE,
                verdictFor(false, 0, 40, 80, 120, 160, 200, 240, 280, 320, 320));
    }

    private DetectionClassification verdictFor(long... survivors) {
        return verdictFor(true, survivors);
    }

    private DetectionClassification verdictFor(boolean heapCollected, long... survivors) {
        ExperimentSpec spec = ExperimentSpec.builder().iterations(8).warmupIterations(2).build();
        long heap = 100L * 1024 * 1024;
        List<Checkpoint> checkpoints = new ArrayList<>();
        List<RetentionSnapshot> series = new ArrayList<>();
        for (int i = 0; i < survivors.length; i++) {
            CheckpointPhase phase = i == 0 ? CheckpointPhase.BASELINE
                    : i <= 2 ? CheckpointPhase.WARMUP
                    : i == survivors.length - 1 ? CheckpointPhase.FINAL_CLEANUP : CheckpointPhase.ITERATION_CLEANUP;
            checkpoints.add(createCheckpoint(phase, Math.max(0, i - 1), heap, true));
            series.add(retention(survivors[i]));
        }
        RunDiagnostics evidence = new RunDiagnostics(null, null, null, series.get(0), series.get(series.size() - 1),
                series, null, null, null, null, List.of());
        return new TrendAnalyzer().analyze(spec, checkpoints, evidence, heapCollected).classification();
    }

    private RetentionSnapshot retention(long live) {
        return new RetentionSnapshot(System.currentTimeMillis(),
                java.util.Map.of("fixture.Target", new RetentionClassEntry("fixture.Target", live, live, live)));
    }

    private Checkpoint createCheckpoint(CheckpointPhase phase, int iteration, long heapUsed, boolean cleanupValid) {
        MetricSample sample = new MetricSample(
                System.currentTimeMillis(), 0L, heapUsed, heapUsed * 2, heapUsed * 4,
                10L * 1024 * 1024, 100, 10, 1L, 10L
        );
        return new Checkpoint(phase, iteration, System.currentTimeMillis(), sample, cleanupValid);
    }

    @Test
    @DisplayName("Plateau rationale prints a negative net delta as -X, not +-X")
    void testNegativeNetDeltaIsFormattedWithOneSign() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(0).iterations(6).build();
        List<Checkpoint> checkpoints = new ArrayList<>();

        long mb = 1024L * 1024;
        // Baseline taken on a fuller heap than every post-cleanup sample (GC ran during the run).
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, 600 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 0, 100 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 1, 115 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 2, 130 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 3, 130 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 4, 130 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 5, 130 * mb, true));

        DetectionResult result = new TrendAnalyzer().analyze(spec, checkpoints);

        assertTrue(result.plateauDetected());
        assertFalse(result.rationale().contains("+-"), result.rationale());
        assertTrue(result.rationale().contains("net delta = -470.00 MB"), result.rationale());
    }

    @Test
    @DisplayName("Positive deltas keep their explicit plus sign")
    void testPositiveNetDeltaKeepsPlusSign() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(1).iterations(5).build();
        List<Checkpoint> checkpoints = new ArrayList<>();
        long baseHeap = 100L * 1024 * 1024;
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, baseHeap, true));
        for (int i = 0; i <= 5; i++) {
            long heap = baseHeap + (i * 10L * 1024 * 1024);
            checkpoints.add(createCheckpoint(i == 0 ? CheckpointPhase.WARMUP : CheckpointPhase.ITERATION_CLEANUP, i, heap, true));
        }
        DetectionResult result = new TrendAnalyzer().analyze(spec, checkpoints);
        assertEquals(DetectionClassification.SUSPICIOUS, result.classification());
        assertTrue(result.rationale().contains("(+10.00 MB/cycle"), result.rationale());
        assertTrue(result.rationale().contains("net delta = +50.00 MB"), result.rationale());
    }

    @Test
    @DisplayName("Steep growth over only three cleanup checkpoints is INCONCLUSIVE, not SUSPICIOUS")
    void testThreePointsAreTooFewForGrowthVerdict() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(0).iterations(3).build();
        List<Checkpoint> checkpoints = new ArrayList<>();
        long mb = 1024L * 1024;
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, 100 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 0, 110 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 1, 150 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 2, 160 * mb, true));

        DetectionResult result = new TrendAnalyzer().analyze(spec, checkpoints);

        assertEquals(DetectionClassification.INCONCLUSIVE, result.classification(), result.rationale());
        assertTrue(result.rationale().contains("only 3 cleanup checkpoints"), result.rationale());
    }

    @Test
    @DisplayName("A steep positive slope is never reported as a stable PASS just because net delta is negative")
    void testSteepSlopeWithNegativeNetDeltaIsNotPass() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(0).iterations(5).build();
        List<Checkpoint> checkpoints = new ArrayList<>();
        long mb = 1024L * 1024;
        // Baseline on a fuller heap, then noisy cleanups that climb ~30 MB per cycle.
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, 900 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 0, 300 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 1, 420 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 2, 310 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 3, 460 * mb, true));
        checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 4, 400 * mb, true));

        DetectionResult result = new TrendAnalyzer().analyze(spec, checkpoints);

        assertTrue(result.slopeBytesPerCycle() > 5 * mb, "fixture must have a steep slope");
        assertNotEquals(DetectionClassification.PASS, result.classification(), result.rationale());
    }

    /** Same checkpoints a real run records: baseline, warmup, iterations, then a repeat of the last one. */
    private List<Checkpoint> leakRun(int iterations, long mbPerCycle) {
        long mb = 1024L * 1024;
        List<Checkpoint> checkpoints = new ArrayList<>();
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, 200 * mb, true));
        long heap = 200 * mb;
        for (int i = 0; i < iterations; i++) {
            heap += mbPerCycle * mb;
            checkpoints.add(createCheckpoint(i == 0 ? CheckpointPhase.WARMUP : CheckpointPhase.ITERATION_CLEANUP, i, heap, true));
        }
        checkpoints.add(createCheckpoint(CheckpointPhase.FINAL_CLEANUP, iterations, heap, true));
        return checkpoints;
    }

    @Test
    @DisplayName("A steady leak over four iterations is not mistaken for a plateau because of the final checkpoint")
    void testShortLeakIsNotAPlateau() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(1).iterations(4).build();
        DetectionResult result = new TrendAnalyzer().analyze(spec, leakRun(4, 12));

        assertNotEquals(DetectionClassification.PASS, result.classification(), result.rationale());
        assertFalse(result.plateauDetected());
    }

    @Test
    @DisplayName("The final checkpoint does not dilute the measured leak rate")
    void testFinalCheckpointDoesNotDiluteSlope() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(1).iterations(5).build();
        DetectionResult result = new TrendAnalyzer().analyze(spec, leakRun(5, 12));

        assertEquals(DetectionClassification.SUSPICIOUS, result.classification(), result.rationale());
        assertEquals(12.0, result.slopeBytesPerCycle() / (1024 * 1024), 0.001);
    }

    @Test
    @DisplayName("Without a confirmed full GC neither growth nor stability is a verdict")
    void testUncollectedHeapIsInconclusive() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(1).iterations(6).build();
        TrendAnalyzer analyzer = new TrendAnalyzer();

        DetectionResult growth = analyzer.analyze(spec, leakRun(6, 12), RunDiagnostics.EMPTY, false);
        DetectionResult flat = analyzer.analyze(spec, leakRun(6, 0), RunDiagnostics.EMPTY, false);

        assertEquals(DetectionClassification.INCONCLUSIVE, growth.classification());
        assertEquals(DetectionClassification.INCONCLUSIVE, flat.classification());
        assertTrue(growth.rationale().contains("--explicit-gc=true"), growth.rationale());
        assertEquals(DetectionClassification.SUSPICIOUS,
                analyzer.analyze(spec, leakRun(6, 12), RunDiagnostics.EMPTY, true).classification());
        assertEquals(DetectionClassification.PASS,
                analyzer.analyze(spec, leakRun(6, 0), RunDiagnostics.EMPTY, true).classification());
    }

    @Test
    @DisplayName("A small steady leak is flagged for a second run instead of passing")
    void testSmallSteadyLeakIsNotPass() {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(1).iterations(7).build();
        List<Checkpoint> checkpoints = leakRun(7, 1); // 1 MB per cycle, perfectly steady

        DetectionResult result = new TrendAnalyzer().analyze(spec, checkpoints);

        assertEquals(DetectionClassification.INCONCLUSIVE, result.classification(), result.rationale());
        assertTrue(result.rationale().contains("--batch"), result.rationale());
    }

    @Test
    @DisplayName("One large release does not hide the leak that follows it")
    void testReleaseDoesNotHideLeak() {
        long mb = 1024L * 1024;
        long[] heaps = {900, 912, 924, 700, 712, 724, 736, 748};
        List<Checkpoint> checkpoints = new ArrayList<>();
        checkpoints.add(createCheckpoint(CheckpointPhase.BASELINE, 0, 890 * mb, true));
        for (int i = 0; i < heaps.length; i++) {
            checkpoints.add(createCheckpoint(CheckpointPhase.ITERATION_CLEANUP, i, heaps[i] * mb, true));
        }
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(0).iterations(8).build();

        DetectionResult leaking = new TrendAnalyzer().analyze(spec, checkpoints);
        assertEquals(DetectionClassification.SUSPICIOUS, leaking.classification(), leaking.rationale());

        DetectionResult tooLate = new TrendAnalyzer().analyze(spec, checkpoints.subList(0, 6));
        assertEquals(DetectionClassification.INCONCLUSIVE, tooLate.classification(), tooLate.rationale());
    }

    @Test
    @DisplayName("One jump while a fresh server warms up is not reported as a leak")
    void testSingleJumpIsNotALeak() {
        // Measured on a Fabric 1.18.2 server whose first run began seconds after the start.
        assertEquals(DetectionClassification.INCONCLUSIVE,
                verdictForHeap(283.5, 291.1, 289.7, 290.6, 293.4, 304.8, 306.7, 306.7));
        // The same command with 25 MB kept per cycle, and a leak whose steps are uneven.
        assertEquals(DetectionClassification.SUSPICIOUS,
                verdictForHeap(314.1, 341.6, 367.7, 393.7, 419.6, 445.6, 471.6, 471.6));
        assertEquals(DetectionClassification.SUSPICIOUS,
                verdictForHeap(300.0, 306.0, 312.0, 315.0, 327.0, 332.0, 345.0, 345.0));
    }

    /** Baseline, two warmup cycles, the measured cycles and the final repeat of the last one, in MB. */
    private DetectionClassification verdictForHeap(double... heapMb) {
        ExperimentSpec spec = ExperimentSpec.builder().warmupIterations(2).iterations(heapMb.length - 2).build();
        List<Checkpoint> checkpoints = new ArrayList<>();
        for (int i = 0; i < heapMb.length; i++) {
            CheckpointPhase phase = i == 0 ? CheckpointPhase.BASELINE
                    : i <= 2 ? CheckpointPhase.WARMUP
                    : i < heapMb.length - 1 ? CheckpointPhase.ITERATION_CLEANUP : CheckpointPhase.FINAL_CLEANUP;
            checkpoints.add(createCheckpoint(phase, Math.max(0, i - 1), (long) (heapMb[i] * 1024 * 1024), true));
        }
        return new TrendAnalyzer().analyze(spec, checkpoints).classification();
    }
}
