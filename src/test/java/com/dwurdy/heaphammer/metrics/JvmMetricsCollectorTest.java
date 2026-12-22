package com.dwurdy.heaphammer.metrics;

import com.dwurdy.heaphammer.detection.CleanupValidator;
import com.dwurdy.heaphammer.domain.Checkpoint;
import com.dwurdy.heaphammer.domain.CheckpointPhase;
import com.dwurdy.heaphammer.platform.MockPlatformAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JvmMetricsCollectorTest {

    @Test
    @DisplayName("JvmMetricsCollector returns valid positive heap metrics")
    void testJvmMetrics() {
        JvmMetricsCollector collector = new JvmMetricsCollector();
        assertTrue(collector.getHeapUsedBytes() > 0, "Heap used must be > 0");
        assertTrue(collector.getHeapCommittedBytes() > 0, "Heap committed must be > 0");
        assertTrue(collector.getNonHeapUsedBytes() > 0, "Non-heap used must be > 0");
        assertTrue(collector.getTotalGcCount() >= 0, "GC count must be >= 0");
    }

    @Test
    @DisplayName("CheckpointService captures baseline and cleanup checkpoints in order")
    void testCheckpointRecording() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        JvmMetricsCollector jvmMetrics = new JvmMetricsCollector();
        MinecraftMetricsCollector mcMetrics = new MinecraftMetricsCollector(mockPlatform);
        CleanupValidator validator = new CleanupValidator(mockPlatform);

        CheckpointService service = new CheckpointService(jvmMetrics, mcMetrics, validator);
        assertEquals(0, service.getCheckpoints().size());

        Checkpoint baseline = service.recordCheckpoint(CheckpointPhase.BASELINE, 0, "minecraft:overworld", false);
        assertEquals(CheckpointPhase.BASELINE, baseline.phase());
        assertEquals(0, baseline.iteration());
        assertTrue(baseline.cleanupValid());

        Checkpoint iter1 = service.recordCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 1, "minecraft:overworld", false);
        assertEquals(CheckpointPhase.ITERATION_CLEANUP, iter1.phase());
        assertEquals(1, iter1.iteration());

        assertEquals(2, service.getCheckpoints().size());
    }

    @Test
    @DisplayName("explicit GC runs before the heap is sampled, so the checkpoint sees the collected heap")
    void testExplicitGcRunsBeforeSample() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        long[] heap = {900L};
        int[] gcCalls = {0};
        JvmMetricsCollector jvmMetrics = new JvmMetricsCollector(() -> heap[0]) {
            @Override
            public boolean requestFullGc() {
                gcCalls[0]++;
                heap[0] = 100L;
                return true;
            }
        };
        CheckpointService service = new CheckpointService(jvmMetrics,
                new MinecraftMetricsCollector(mockPlatform), new CleanupValidator(mockPlatform));

        Checkpoint withoutGc = service.recordCheckpoint(CheckpointPhase.BASELINE, 0, "minecraft:overworld", false);
        assertEquals(900L, withoutGc.metrics().heapUsedBytes());
        assertEquals(0, gcCalls[0], "no GC unless the run asks for it");

        Checkpoint withGc = service.recordCheckpoint(CheckpointPhase.ITERATION_CLEANUP, 1, "minecraft:overworld", true);
        assertEquals(1, gcCalls[0]);
        assertEquals(100L, withGc.metrics().heapUsedBytes(), "sample must be taken after the GC");
    }

    @Test
    @DisplayName("requestFullGc confirms a collection and the heap no longer holds garbage")
    void testRequestFullGcCollects() {
        JvmMetricsCollector collector = new JvmMetricsCollector();
        java.lang.ref.WeakReference<byte[]> garbage = new java.lang.ref.WeakReference<>(new byte[1024 * 1024]);
        long before = collector.getTotalGcCount();

        assertTrue(collector.requestFullGc());

        assertTrue(collector.getTotalGcCount() > before);
        assertNull(garbage.get());
    }

    @Test
    @DisplayName("a run is marked as uncollected when a checkpoint had no confirmed GC, until the next run")
    void testUncollectedCheckpointIsRemembered() {
        MockPlatformAdapter mockPlatform = new MockPlatformAdapter();
        JvmMetricsCollector noGc = new JvmMetricsCollector(() -> 1L) {
            @Override
            public boolean requestFullGc() {
                return false;
            }
        };
        CheckpointService service = new CheckpointService(noGc,
                new MinecraftMetricsCollector(mockPlatform), new CleanupValidator(mockPlatform));

        assertTrue(service.isHeapCollectedAtEveryCheckpoint());
        service.recordCheckpoint(CheckpointPhase.BASELINE, 0, "minecraft:overworld", true);
        assertFalse(service.isHeapCollectedAtEveryCheckpoint());
        assertEquals(1, service.awaitDiagnostics().join().warnings().size());
        service.clear();
        assertTrue(service.isHeapCollectedAtEveryCheckpoint());
    }
}
