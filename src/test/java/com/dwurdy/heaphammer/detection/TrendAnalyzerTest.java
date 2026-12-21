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
        assertTrue(result.rationale().toLowerCase(java.util.Locale.ROOT).contains("weak-reference retention census"));
    }

    private RetentionSnapshot retention(long live) {
        return new RetentionSnapshot(System.currentTimeMillis(),
                java.util.Map.of("fixture.Target", new RetentionClassEntry("fixture.Target", live, live)));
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
}
