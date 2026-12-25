package com.dwurdy.heaphammer.diagnostics;

import com.github.bsideup.jabel.Desugar;

import java.util.Objects;

/**
 * Weak-reference census for one configured target class. {@code heldCount} is the part of
 * {@code liveCount} that was already alive at the snapshot before, so it outlived two collections.
 */
@Desugar
public record RetentionClassEntry(String className, long observedCount, long liveCount, long heldCount) {
    public RetentionClassEntry {
        Objects.requireNonNull(className, "className must not be null");
    }
}
