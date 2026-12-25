package com.dwurdy.heaphammer.diagnostics;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Weak-reference-only retention tracker. The tracker deliberately never stores a
 * strong reference to an observed object.
 */
public final class RetentionTracker {
    private final Map<String, Observed> observed = new ConcurrentHashMap<>();
    private volatile Set<String> trackedClasses = Collections.emptySet();
    private volatile boolean paused;

    public void setTrackedClasses(java.util.Collection<String> classNames) {
        if (classNames == null || classNames.isEmpty()) {
            trackedClasses = Collections.emptySet();
        } else {
            trackedClasses = Collections.unmodifiableSet(new HashSet<>(classNames));
        }
        clear();
    }

    /** Starts watching an object. Observing the same object again changes nothing. */
    public void observe(String className, Object value) {
        Objects.requireNonNull(className, "className must not be null");
        Objects.requireNonNull(value, "value must not be null");
        if (paused || (!trackedClasses.isEmpty() && !trackedClasses.contains(className))) return;
        observed.computeIfAbsent(className, ignored -> new Observed()).add(value);
    }

    public RetentionSnapshot snapshot() {
        Map<String, RetentionClassEntry> entries = new LinkedHashMap<>();
        for (Map.Entry<String, Observed> entry : observed.entrySet()) {
            entries.put(entry.getKey(), entry.getValue().snapshot(entry.getKey()));
        }
        return new RetentionSnapshot(System.currentTimeMillis(), entries);
    }

    public int trackedReferenceCount() {
        int count = 0;
        for (Observed objects : observed.values()) {
            count += objects.size();
        }
        return count;
    }

    /** Ignores everything until the next {@link #clear()}, so a finished run leaves nothing growing. */
    public void pause() {
        paused = true;
        observed.clear();
    }

    public void clear() {
        observed.clear();
        paused = false;
    }

    /** Objects of one class. References that died are dropped at every snapshot. */
    private static final class Observed {
        private final Map<Integer, Set<Reference>> byIdentity = new HashMap<>();
        private long total;

        private synchronized void add(Object value) {
            Set<Reference> sameHash =
                    byIdentity.computeIfAbsent(System.identityHashCode(value), ignored -> new HashSet<>(2));
            for (Reference reference : sameHash) {
                if (reference.get() == value) return;
            }
            sameHash.add(new Reference(value));
            total++;
        }

        private synchronized RetentionClassEntry snapshot(String className) {
            int held = 0;
            for (Iterator<Set<Reference>> sets = byIdentity.values().iterator(); sets.hasNext(); ) {
                Set<Reference> references = sets.next();
                references.removeIf(reference -> reference.get() == null);
                if (references.isEmpty()) sets.remove();
                for (Reference reference : references) {
                    if (reference.counted) held++;
                    reference.counted = true;
                }
            }
            return new RetentionClassEntry(className, total, size(), held);
        }

        private synchronized int size() {
            int count = 0;
            for (Set<Reference> references : byIdentity.values()) count += references.size();
            return count;
        }
    }

    private static final class Reference extends WeakReference<Object> {
        /** Already alive at an earlier snapshot. */
        private boolean counted;

        private Reference(Object value) {
            super(value);
        }
    }
}
