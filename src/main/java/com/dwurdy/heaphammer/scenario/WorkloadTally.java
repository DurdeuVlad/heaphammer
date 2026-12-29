package com.dwurdy.heaphammer.scenario;

import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Counts what a workload really did. A modpack holds types that refuse to spawn or throw when
 * they are placed by a machine; one of those must neither end the run nor crash the server, and
 * a run where nothing was exercised must not read as a clean PASS.
 */
public final class WorkloadTally {
    private static final Logger LOGGER = LogManager.getLogger("heaphammer-workload");
    private static final int MAX_LISTED_TYPES = 10;

    private int succeeded;
    private int refused;
    private final TreeSet<String> refusedTypes = new TreeSet<>();
    private final Set<String> notes = new LinkedHashSet<>();
    private final Map<String, String> brokenTypes = new LinkedHashMap<>();

    /** True once this type has thrown; the workload leaves it alone for the rest of the run. */
    public boolean isBroken(String type) {
        return brokenTypes.containsKey(type);
    }

    public void recordSuccess() {
        succeeded++;
    }

    /** The game declined the operation (occupied position, type that cannot stand there, ...). */
    public void recordRefused(String type) {
        refused++;
        refusedTypes.add(type);
    }

    /** Another mod's code threw while handling this type. */
    public void recordError(String type, Throwable error) {
        if (brokenTypes.put(type, String.valueOf(error)) == null) {
            LOGGER.warn("Skipping {} for the rest of this run: it threw when HeapHammer used it", type, error);
        }
    }

    /** Something else the reader must know to judge the verdict. Repeated notes count once. */
    public void addNote(String note) {
        notes.add(note);
    }

    public int getSucceeded() {
        return succeeded;
    }

    public void add(WorkloadTally other) {
        succeeded += other.succeeded;
        refused += other.refused;
        refusedTypes.addAll(other.refusedTypes);
        brokenTypes.putAll(other.brokenTypes);
        notes.addAll(other.notes);
    }

    /** Lines for the report; empty when every operation succeeded. */
    public List<String> warnings() {
        List<String> warnings = new ArrayList<>(notes);
        for (Map.Entry<String, String> broken : brokenTypes.entrySet()) {
            warnings.add("Skipped " + broken.getKey() + " after it threw " + broken.getValue());
        }
        if (refused > 0) {
            List<String> listed = new ArrayList<>(refusedTypes);
            int hidden = listed.size() - MAX_LISTED_TYPES;
            if (hidden > 0) {
                listed = listed.subList(0, MAX_LISTED_TYPES);
            }
            warnings.add(refused + " of " + (refused + succeeded) + " operations were refused: "
                    + String.join(", ", listed) + (hidden > 0 ? " and " + hidden + " more types" : ""));
        }
        return warnings;
    }
}
