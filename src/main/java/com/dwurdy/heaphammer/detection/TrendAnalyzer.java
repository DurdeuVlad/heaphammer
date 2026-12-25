package com.dwurdy.heaphammer.detection;

import com.dwurdy.heaphammer.domain.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.dwurdy.heaphammer.diagnostics.RetentionClassEntry;
import com.dwurdy.heaphammer.diagnostics.RetentionSnapshot;
import com.dwurdy.heaphammer.domain.RunDiagnostics;

/**
 * Retained-heap trend analysis, plateau detection, and leak heuristic engine (BR-004, Section 6, Section 27).
 */
public class TrendAnalyzer {
    // Default threshold: 5 MB/cycle persistent retained growth
    public static final double DEFAULT_SLOPE_THRESHOLD_BYTES = 5.0 * 1024.0 * 1024.0;
    // Default minimum R² for high confidence linearity
    public static final double DEFAULT_MIN_R_SQUARED = 0.70;

    /** Fewest post-warmup cleanup checkpoints a growth verdict may rest on; three points fit almost any line. */
    public static final int MIN_POINTS_FOR_GROWTH_VERDICT = 4;

    /**
     * Growth below the leak threshold that is still worth a second look. A clean server measured
     * 0.03 to 0.12 MB/cycle, while keeping every chunk of the old default batch (9) cost only
     * 1.5 MB/cycle and was reported as PASS.
     */
    public static final double SLOW_GROWTH_BYTES = 0.5 * 1024.0 * 1024.0;
    private static final double SLOW_GROWTH_MIN_R_SQUARED = 0.90;
    /** Objects that should be gone but stay, per cycle. One every other cycle on a straight line is a leak. */
    private static final double MIN_RETAINED_PER_CYCLE = 0.5;
    private static final double RETENTION_MIN_R_SQUARED = 0.80;
    /** A leak's median step is close to its slope; below this share the slope comes from a single jump. */
    private static final double MIN_USUAL_STEP_SHARE = 0.7;
    private static final int MAX_LISTED_SURVIVORS = 4;

    private final double slopeThresholdBytes;
    private final double minRSquared;

    public TrendAnalyzer() {
        this(DEFAULT_SLOPE_THRESHOLD_BYTES, DEFAULT_MIN_R_SQUARED);
    }

    public TrendAnalyzer(double slopeThresholdBytes, double minRSquared) {
        this.slopeThresholdBytes = slopeThresholdBytes;
        this.minRSquared = minRSquared;
    }

    public DetectionResult analyze(ExperimentSpec spec, List<Checkpoint> checkpoints) {
        if (checkpoints == null || checkpoints.isEmpty()) {
            return new DetectionResult(
                    DetectionClassification.INCONCLUSIVE,
                    0.0, 0.0, 0.0, 0L, false,
                    "No checkpoints available for trend analysis."
            );
        }

        // 1. Locate baseline checkpoint
        Checkpoint baseline = null;
        for (Checkpoint cp : checkpoints) {
            if (cp.phase() == CheckpointPhase.BASELINE) {
                baseline = cp;
                break;
            }
        }
        long baselineHeap = (baseline != null) ? baseline.metrics().heapUsedBytes() : checkpoints.get(0).metrics().heapUsedBytes();

        // 2. Filter post-cleanup checkpoints excluding warmup iterations
        int warmup = spec != null ? spec.warmupIterations() : 0;
        List<Checkpoint> evalPoints = new ArrayList<>();
        for (Checkpoint cp : checkpoints) {
            if (cp.phase() == CheckpointPhase.ITERATION_CLEANUP || cp.phase() == CheckpointPhase.FINAL_CLEANUP) {
                if (cp.iteration() >= warmup) {
                    evalPoints.add(cp);
                }
            }
        }

        if (evalPoints.size() < 2) {
            return new DetectionResult(
                    DetectionClassification.INCONCLUSIVE,
                    0.0, 0.0, 0.0, 0L, false,
                    "Insufficient post-warmup evaluation checkpoints (found " + evalPoints.size() + ", requires >= 2)."
            );
        }

        // 3. Verify cleanup integrity
        for (Checkpoint cp : evalPoints) {
            if (!cp.cleanupValid()) {
                return new DetectionResult(
                        DetectionClassification.CLEANUP_FAILED,
                        1.0, 0.0, 0.0, 0L, false,
                        "Cleanup validation failed on iteration " + cp.iteration() + "; cannot measure retained heap reliably."
                );
            }
        }

        // 4. Compute regression on retained heap
        // FINAL_CLEANUP is taken in the same tick as the last ITERATION_CLEANUP, so it repeats that
        // sample. As its own regression point it flattened real leaks: over three measured cycles
        // the repeated value read as a plateau and the leak was reported as PASS.
        long finalHeap = evalPoints.get(evalPoints.size() - 1).metrics().heapUsedBytes();
        boolean hasIterationPoint = evalPoints.stream().anyMatch(cp -> cp.phase() == CheckpointPhase.ITERATION_CLEANUP);
        if (hasIterationPoint) {
            evalPoints.removeIf(cp -> cp.phase() == CheckpointPhase.FINAL_CLEANUP);
        }
        if (evalPoints.size() < 2) {
            return new DetectionResult(
                    DetectionClassification.INCONCLUSIVE,
                    0.0, 0.0, 0.0, finalHeap - baselineHeap, false,
                    "Insufficient post-warmup evaluation checkpoints (found " + evalPoints.size() + ", requires >= 2)."
            );
        }

        // One large release (a cache being dropped, for example) outweighs every other point in a
        // least-squares fit and hides a leak on either side of it, so only judge what follows it.
        int start = 0;
        for (int i = 1; i < evalPoints.size(); i++) {
            long change = evalPoints.get(i).metrics().heapUsedBytes() - evalPoints.get(i - 1).metrics().heapUsedBytes();
            if (change < -slopeThresholdBytes) {
                start = i;
            }
        }
        if (start > 0) {
            long released = evalPoints.get(start - 1).metrics().heapUsedBytes() - evalPoints.get(start).metrics().heapUsedBytes();
            int iteration = evalPoints.get(start).iteration();
            LinearRegression wholeRun = regressionOf(evalPoints);
            evalPoints = new ArrayList<>(evalPoints.subList(start, evalPoints.size()));
            baselineHeap = evalPoints.get(0).metrics().heapUsedBytes();
            if (evalPoints.size() < MIN_POINTS_FOR_GROWTH_VERDICT) {
                return new DetectionResult(
                        DetectionClassification.INCONCLUSIVE,
                        0.0, wholeRun.slope(), wholeRun.rSquared(), finalHeap - baselineHeap, false,
                        String.format(Locale.ROOT,
                                "INCONCLUSIVE: The server released %.2f MB during iteration %d, too close to the end to judge "
                                        + "the trend after it. Run the same command again.",
                                released / (1024.0 * 1024.0), iteration)
                );
            }
        }

        int n = evalPoints.size();
        double[] x = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = evalPoints.get(i).iteration();
            y[i] = evalPoints.get(i).metrics().heapUsedBytes();
        }

        LinearRegression regression = LinearRegression.compute(x, y);
        double slope = regression.slope();
        double rSquared = regression.rSquared();
        long netDeltaBytes = finalHeap - baselineHeap;

        double slopeMb = slope / (1024.0 * 1024.0);
        double netDeltaMb = netDeltaBytes / (1024.0 * 1024.0);

        // 5. Check for Plateau Behavior (Bounded warming cache)
        boolean plateau = detectPlateau(x, y, slopeThresholdBytes);
        if (plateau) {
            double confidence = 0.92;
            String rationale = String.format(Locale.ROOT,
                    "PASS (PLATEAU): Bounded warming pattern detected; early growth plateaued into stable retention (net delta = %+.2f MB).",
                    netDeltaMb);
            return new DetectionResult(
                    DetectionClassification.PASS,
                    confidence, slope, rSquared, netDeltaBytes, true, rationale
            );
        }

        // 6. Evaluate thresholds and classify
        if (slope > slopeThresholdBytes && rSquared >= minRSquared && netDeltaBytes > 0
                && n < MIN_POINTS_FOR_GROWTH_VERDICT) {
            return new DetectionResult(
                    DetectionClassification.INCONCLUSIVE,
                    0.50, slope, rSquared, netDeltaBytes, false,
                    String.format(Locale.ROOT,
                            "INCONCLUSIVE: Growth seen (%+.2f MB/cycle, R² = %.2f, net delta = %+.2f MB) but only %d cleanup checkpoints; "
                                    + "run at least %d measured iterations for a trend verdict.",
                            slopeMb, rSquared, netDeltaMb, n, MIN_POINTS_FOR_GROWTH_VERDICT)
            );
        }

        // A leak adds about the same amount every cycle. When the usual step is far below the fitted
        // slope, one jump made the slope: a server that has just started fills a cache in one go.
        double usualStep = medianStep(y);
        if (slope > slopeThresholdBytes && rSquared >= minRSquared && netDeltaBytes > 0
                && usualStep < slope * MIN_USUAL_STEP_SHARE) {
            return new DetectionResult(
                    DetectionClassification.INCONCLUSIVE,
                    0.50, slope, rSquared, netDeltaBytes, false,
                    String.format(Locale.ROOT,
                            "INCONCLUSIVE: Memory grew by %.2f MB, but mostly in one jump and not a little every cycle "
                                    + "(usual step %+.2f MB). Something filled a cache once, as a server does when it has "
                                    + "just started. Run the same command again: a leak keeps growing.",
                            (y[n - 1] - y[0]) / (1024.0 * 1024.0), usualStep / (1024.0 * 1024.0))
            );
        }

        if (slope > slopeThresholdBytes && rSquared >= minRSquared && netDeltaBytes > 0) {
            // Statistical confidence scoring
            double confidence;
            if (rSquared >= 0.85 && n >= 4) {
                confidence = Math.min(0.99, rSquared);
            } else {
                confidence = Math.max(0.65, Math.min(0.85, rSquared));
            }

            String rationale = String.format(Locale.ROOT,
                    "SUSPICIOUS: Monotonic retained heap growth detected (%+.2f MB/cycle, R² = %.2f, net delta = %+.2f MB).",
                    slopeMb, rSquared, netDeltaMb);
            return new DetectionResult(
                    DetectionClassification.SUSPICIOUS,
                    confidence, slope, rSquared, netDeltaBytes, false, rationale
            );
        }

        if (slope > SLOW_GROWTH_BYTES && slope <= slopeThresholdBytes
                && rSquared >= SLOW_GROWTH_MIN_R_SQUARED && netDeltaBytes > 0) {
            return new DetectionResult(
                    DetectionClassification.INCONCLUSIVE,
                    0.50, slope, rSquared, netDeltaBytes, false,
                    String.format(Locale.ROOT,
                            "INCONCLUSIVE: Slow but steady growth (%+.2f MB/cycle, R² = %.2f). This is either warm-up or a small leak. "
                                    + "Run again on the same server with a larger --batch: warm-up fades, a leak grows with the batch.",
                            slopeMb, rSquared)
            );
        }

        // A shrinking end state only counts as stable when the per-cycle trend is not itself
        // steep growth: a large positive slope with a negative net delta is noise, not a pass.
        if (slope <= slopeThresholdBytes * 0.4 || (netDeltaBytes <= 0 && slope <= slopeThresholdBytes)) {
            double confidence = 0.90;
            String rationale = String.format(Locale.ROOT,
                    "PASS: Retained heap stable across cycles (slope = %.2f MB/cycle, net delta = %.2f MB).",
                    slopeMb, netDeltaMb);
            return new DetectionResult(
                    DetectionClassification.PASS,
                    confidence, slope, rSquared, netDeltaBytes, false, rationale
            );
        }

        // Intermediate / noisy variance without clear trend
        return new DetectionResult(
                DetectionClassification.INCONCLUSIVE,
                0.50, slope, rSquared, netDeltaBytes, false,
                String.format(Locale.ROOT,
                        "INCONCLUSIVE: Heap variance observed (slope = %.2f MB/cycle, R² = %.2f, net delta = %.2f MB) without definitive linear trend. "
                                + "A server that just started still fills its caches: run the same command again, and if "
                                + "it says the same, add --iterations=20.",
                        slopeMb, rSquared, netDeltaMb)
        );
    }

    /**
     * Full verdict for a finished run. Heap samples taken without a confirmed full GC measure
     * garbage as well as retained memory, so neither growth nor stability can be concluded from
     * them; only the weak-reference census still counts as evidence.
     */
    public DetectionResult analyze(ExperimentSpec spec, List<Checkpoint> checkpoints, RunDiagnostics evidence,
                                   boolean heapCollectedAtEveryCheckpoint) {
        DetectionResult result = analyze(spec, checkpoints, evidence);
        // The retention census is no help here either: garbage nobody collected still counts as alive.
        if (heapCollectedAtEveryCheckpoint || result.classification() == DetectionClassification.CLEANUP_FAILED) {
            return result;
        }
        return new DetectionResult(
                DetectionClassification.INCONCLUSIVE,
                0.0, result.slopeBytesPerCycle(), result.rSquared(), result.netDeltaBytes(), false,
                String.format(Locale.ROOT,
                        "INCONCLUSIVE: No full GC ran before the heap samples, so they include uncollected garbage "
                                + "(raw slope = %+.2f MB/cycle). Run again with --explicit-gc=true.",
                        result.slopeBytesPerCycle() / (1024.0 * 1024.0)));
    }

    /** Replaces the verdict of a run in which not one entity or block entity could be placed. */
    public static DetectionResult nothingExercised(DetectionResult result) {
        return new DetectionResult(
                DetectionClassification.INCONCLUSIVE,
                0.0, result.slopeBytesPerCycle(), result.rSquared(), result.netDeltaBytes(), false,
                "INCONCLUSIVE: Not one operation of the workload succeeded, so nothing was tested. See the warnings.");
    }

    private static double medianStep(double[] heap) {
        double[] steps = new double[heap.length - 1];
        for (int i = 1; i < heap.length; i++) {
            steps[i - 1] = heap[i] - heap[i - 1];
        }
        java.util.Arrays.sort(steps);
        int middle = steps.length / 2;
        return steps.length % 2 == 1 ? steps[middle] : (steps[middle - 1] + steps[middle]) / 2.0;
    }

    private static LinearRegression regressionOf(List<Checkpoint> points) {
        double[] x = new double[points.size()];
        double[] y = new double[points.size()];
        for (int i = 0; i < points.size(); i++) {
            x[i] = points.get(i).iteration();
            y[i] = points.get(i).metrics().heapUsedBytes();
        }
        return LinearRegression.compute(x, y);
    }

    private boolean retentionGrew(ExperimentSpec spec, RunDiagnostics evidence) {
        List<RetentionSnapshot> series = measuredRetention(spec, evidence);
        if (series.size() < 3) {
            return false;
        }
        // A leak adds up cycle after cycle. Vanilla holds a dead mob for a while too, as the target
        // of another one for example, but that count drops again. It also keeps the entities of one
        // earlier moment in a spare list (EntityTickList), so the players of the last cycle may still
        // be alive: only objects that outlived two collections show that the pile grows.
        long dropped = 0L;
        int grew = 0;
        for (int i = 1; i < series.size(); i++) {
            long change = held(series.get(i)) - held(series.get(i - 1));
            if (change < 0L) dropped -= change;
            if (change > 0L) grew++;
        }
        long last = held(series.get(series.size() - 1));
        if (dropped * 10L > last || grew * 2 < series.size() - 1) {
            return false;
        }
        LinearRegression regression = retentionRegression(spec, evidence);
        return regression.slope() >= MIN_RETAINED_PER_CYCLE && regression.rSquared() >= RETENTION_MIN_R_SQUARED;
    }

    /**
     * Census of the measured cycles. The series holds one snapshot for the baseline, one per cycle
     * and a final repeat of the last cycle; the step from an empty baseline to a few objects that
     * vanilla itself still holds (the last player who left, for example) is not growth.
     */
    private static List<RetentionSnapshot> measuredRetention(ExperimentSpec spec, RunDiagnostics evidence) {
        if (evidence == null) {
            return new ArrayList<>();
        }
        List<RetentionSnapshot> series = evidence.retentionSeries();
        int warmup = spec == null ? 0 : spec.warmupIterations();
        if (spec != null && series.size() == spec.iterations() + 2 && spec.iterations() - warmup >= 3) {
            return series.subList(1 + warmup, series.size() - 1);
        }
        return series;
    }

    private static long survivors(RetentionSnapshot snapshot) {
        return snapshot.entries().values().stream().mapToLong(RetentionClassEntry::liveCount).sum();
    }

    private static long held(RetentionSnapshot snapshot) {
        return snapshot.entries().values().stream().mapToLong(RetentionClassEntry::heldCount).sum();
    }

    /** Trend of objects per cycle that should be gone but are still in memory. */
    private static LinearRegression retentionRegression(ExperimentSpec spec, RunDiagnostics evidence) {
        List<RetentionSnapshot> series = measuredRetention(spec, evidence);
        double[] x = new double[series.size()];
        double[] y = new double[series.size()];
        for (int i = 0; i < series.size(); i++) {
            x[i] = i;
            y[i] = survivors(series.get(i));
        }
        return LinearRegression.compute(x, y);
    }

    /**
     * Adds weak-reference retention evidence to the ordinary heap verdict. A positive,
     * well-fitted live-reference trend is treated as a stronger signal than GC-noisy heap
     * samples, while histogram/world/event evidence remains attribution-only.
     */
    public DetectionResult analyze(ExperimentSpec spec, List<Checkpoint> checkpoints, RunDiagnostics evidence) {
        DetectionResult heapResult = analyze(spec, checkpoints);
        if (heapResult.classification() == DetectionClassification.CLEANUP_FAILED || !retentionGrew(spec, evidence)) {
            return heapResult;
        }

        LinearRegression retentionRegression = retentionRegression(spec, evidence);
        String rationale = String.format(Locale.ROOT,
                "SUSPICIOUS: %.1f objects per cycle stay in memory after they should be gone (R² = %.2f): %s. "
                        + "Heap trend: %+.2f MB/cycle.",
                retentionRegression.slope(), retentionRegression.rSquared(), describeSurvivors(evidence),
                heapResult.slopeBytesPerCycle() / (1024.0 * 1024.0));
        return new DetectionResult(
                DetectionClassification.SUSPICIOUS,
                Math.max(heapResult.confidence(), Math.min(0.99, retentionRegression.rSquared())),
                heapResult.slopeBytesPerCycle(),
                heapResult.rSquared(),
                heapResult.netDeltaBytes(),
                false,
                rationale
        );
    }

    /** The classes with the most survivors, as "312 of 320 Zombie, 8 of 8 Cow". */
    private static String describeSurvivors(RunDiagnostics evidence) {
        List<RetentionSnapshot> series = evidence.retentionSeries();
        List<RetentionClassEntry> survivors = new ArrayList<>(series.get(series.size() - 1).entries().values());
        survivors.removeIf(entry -> entry.liveCount() == 0L);
        survivors.sort((a, b) -> Long.compare(b.liveCount(), a.liveCount()));
        StringBuilder text = new StringBuilder();
        for (RetentionClassEntry entry : survivors.subList(0, Math.min(MAX_LISTED_SURVIVORS, survivors.size()))) {
            if (text.length() > 0) text.append(", ");
            String name = entry.className();
            text.append(entry.liveCount()).append(" of ").append(entry.observedCount()).append(' ')
                    .append(name.substring(name.lastIndexOf('.') + 1));
        }
        int hidden = survivors.size() - MAX_LISTED_SURVIVORS;
        return hidden > 0 ? text + " and " + hidden + " more classes" : text.toString();
    }

    private boolean detectPlateau(double[] x, double[] y, double threshold) {
        int n = x.length;
        if (n < 4) {
            return false;
        }

        int mid = n / 2;
        double[] xFirst = new double[mid];
        double[] yFirst = new double[mid];
        System.arraycopy(x, 0, xFirst, 0, mid);
        System.arraycopy(y, 0, yFirst, 0, mid);

        int secondLen = n - mid;
        double[] xSecond = new double[secondLen];
        double[] ySecond = new double[secondLen];
        System.arraycopy(x, mid, xSecond, 0, secondLen);
        System.arraycopy(y, mid, ySecond, 0, secondLen);

        LinearRegression regFirst = LinearRegression.compute(xFirst, yFirst);
        LinearRegression regSecond = LinearRegression.compute(xSecond, ySecond);

        // Early half has positive warming slope, second half levels off to near zero / below 25% threshold
        return regFirst.slope() > threshold * 0.4 && regSecond.slope() <= threshold * 0.25;
    }
}
