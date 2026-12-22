package com.dwurdy.heaphammer.metrics;

import com.dwurdy.heaphammer.diagnostics.ClassHistogramCollector;

import javax.management.ObjectName;
import javax.management.openmbean.CompositeData;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.util.List;

/**
 * Collects lightweight JVM memory and garbage collection metrics via standard MXBeans.
 */
public class JvmMetricsCollector {
    private final MemoryMXBean memoryMXBean;
    private final List<GarbageCollectorMXBean> gcBeans;
    private final java.util.function.LongSupplier heapUsedSupplier;

    public JvmMetricsCollector() {
        this(ManagementFactory.getMemoryMXBean(), ManagementFactory.getGarbageCollectorMXBeans(), null);
    }

    public JvmMetricsCollector(MemoryMXBean memoryMXBean, List<GarbageCollectorMXBean> gcBeans) {
        this(memoryMXBean, gcBeans, null);
    }

    public JvmMetricsCollector(java.util.function.LongSupplier heapUsedSupplier) {
        this(ManagementFactory.getMemoryMXBean(), ManagementFactory.getGarbageCollectorMXBeans(), heapUsedSupplier);
    }

    public JvmMetricsCollector(MemoryMXBean memoryMXBean, List<GarbageCollectorMXBean> gcBeans, java.util.function.LongSupplier heapUsedSupplier) {
        this.memoryMXBean = memoryMXBean;
        this.gcBeans = gcBeans;
        this.heapUsedSupplier = heapUsedSupplier;
    }

    /**
     * Runs a full collection so the next heap sample shows retained memory, not garbage
     * that simply has not been collected yet.
     *
     * <p>{@code System.gc()} alone is not enough: -XX:+DisableExplicitGC (part of the widely
     * copied "Aikar's flags") turns it into a no-op, and -XX:+ExplicitGCInvokesConcurrent makes
     * it a concurrent cycle that leaves garbage behind. In both cases the live-object class
     * histogram is used instead, because HotSpot always runs a stop-the-world full collection
     * before it counts live objects.
     *
     * @return true if a collection is known to have run; false if the next sample may still
     *         contain uncollected garbage
     */
    public boolean requestFullGc() {
        long before = getTotalGcCount();
        if (!isVmFlagSet("DisableExplicitGC") && !isVmFlagSet("ExplicitGCInvokesConcurrent")) {
            System.gc();
            if (getTotalGcCount() > before) {
                return true;
            }
        }
        return new ClassHistogramCollector().capture(1).isPresent() && getTotalGcCount() > before;
    }

    private static boolean isVmFlagSet(String flag) {
        try {
            Object option = ManagementFactory.getPlatformMBeanServer().invoke(
                    new ObjectName("com.sun.management:type=HotSpotDiagnostic"),
                    "getVMOption",
                    new Object[]{flag},
                    new String[]{"java.lang.String"});
            return option instanceof CompositeData
                    && "true".equals(String.valueOf(((CompositeData) option).get("value")));
        } catch (Exception e) {
            return false; // not a HotSpot JVM, or the flag does not exist on this version
        }
    }

    public long getHeapUsedBytes() {
        if (heapUsedSupplier != null) {
            return heapUsedSupplier.getAsLong();
        }
        MemoryUsage usage = memoryMXBean.getHeapMemoryUsage();
        return usage != null ? usage.getUsed() : 0L;
    }

    public long getHeapCommittedBytes() {
        MemoryUsage usage = memoryMXBean.getHeapMemoryUsage();
        return usage != null ? usage.getCommitted() : 0L;
    }

    public long getHeapMaxBytes() {
        MemoryUsage usage = memoryMXBean.getHeapMemoryUsage();
        return usage != null ? usage.getMax() : 0L;
    }

    public long getNonHeapUsedBytes() {
        MemoryUsage usage = memoryMXBean.getNonHeapMemoryUsage();
        return usage != null ? usage.getUsed() : 0L;
    }

    public long getTotalGcCount() {
        long count = 0;
        for (GarbageCollectorMXBean gc : gcBeans) {
            long c = gc.getCollectionCount();
            if (c > 0) count += c;
        }
        return count;
    }

    public long getTotalGcTimeMs() {
        long time = 0;
        for (GarbageCollectorMXBean gc : gcBeans) {
            long t = gc.getCollectionTime();
            if (t > 0) time += t;
        }
        return time;
    }
}
