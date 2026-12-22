package com.dwurdy.heaphammer.application;

import com.github.bsideup.jabel.Desugar;

import com.dwurdy.heaphammer.infrastructure.config.ConfigManager;
import com.dwurdy.heaphammer.infrastructure.config.HeapHammerConfig;

import com.dwurdy.heaphammer.metrics.JvmMetricsCollector;

import java.util.Objects;

/**
 * Runtime watchdog circuit breaker that halts running experiments if JVM heap
 * memory drops below critical thresholds, preventing OutOfMemoryError and server watchdog crashes.
 */
public class SafetyCircuitBreaker {

    public interface MemoryProvider {
        long getAvailableMemoryBytes();
        long getMaxMemoryBytes();

        /** Collects garbage so {@link #getAvailableMemoryBytes()} reflects memory that is really in use. */
        default void collectGarbage() {
        }
    }

    public static class SystemMemoryProvider implements MemoryProvider {
        @Override
        public long getAvailableMemoryBytes() {
            long max = Runtime.getRuntime().maxMemory();
            long total = Runtime.getRuntime().totalMemory();
            long free = Runtime.getRuntime().freeMemory();
            return (max - total) + free;
        }

        @Override
        public long getMaxMemoryBytes() {
            return Runtime.getRuntime().maxMemory();
        }

        @Override
        public void collectGarbage() {
            new JvmMetricsCollector().requestFullGc();
        }
    }

    @Desugar
public record TripResult(boolean tripped, String reason) {}

    private final MemoryProvider memoryProvider;

    private static final long MIN_RECOVERY_FACTOR = 2L;

    public SafetyCircuitBreaker() {
        this(new SystemMemoryProvider());
    }

    public SafetyCircuitBreaker(MemoryProvider memoryProvider) {
        this.memoryProvider = Objects.requireNonNull(memoryProvider, "memoryProvider must not be null");
    }

    public TripResult evaluate() {
        HeapHammerConfig config = ConfigManager.getActiveConfig();
        if (config == null || !config.isCircuitBreakerEnabled()) {
            return new TripResult(false, null);
        }

        long available = memoryProvider.getAvailableMemoryBytes();
        long thresholdBytes = config.getMinFreeMemoryMb() * 1024L * 1024L;
        boolean tripped = false;

        if (available < thresholdBytes) {
            // A nearly full heap is normal just before a collection. Only abort when the memory is
            // still in use afterwards. It has to free more than the bare threshold, or the next few
            // ticks would land here again and the server would do nothing but collect.
            memoryProvider.collectGarbage();
            available = memoryProvider.getAvailableMemoryBytes();
            tripped = available < thresholdBytes * MIN_RECOVERY_FACTOR;
        }

        if (tripped) {
            long availableMb = available / (1024L * 1024L);
            String reason = String.format(
                    "Safety circuit breaker tripped: Available JVM heap is dangerously low (%d MB free after a full collection, threshold %d MB). Workload aborted to prevent OutOfMemoryError.",
                    availableMb, config.getMinFreeMemoryMb()
            );
            return new TripResult(true, reason);
        }

        return new TripResult(false, null);
    }
}
