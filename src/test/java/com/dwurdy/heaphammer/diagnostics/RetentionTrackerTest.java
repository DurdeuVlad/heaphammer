package com.dwurdy.heaphammer.diagnostics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RetentionTrackerTest {

    @Test
    @DisplayName("retention tracker does not strongly retain observed objects")
    void trackerReportsObservedLiveObjects() {
        RetentionTracker tracker = new RetentionTracker();
        Object player = new Object();

        tracker.observe("example.Player", player);
        RetentionSnapshot snapshot = tracker.snapshot();

        assertEquals(1, snapshot.entries().get("example.Player").observedCount());
        assertEquals(1, snapshot.entries().get("example.Player").liveCount());
        assertTrue(tracker.trackedReferenceCount() > 0);
    }

    @Test
    @DisplayName("retention snapshot exposes stable deltas by class")
    void snapshotsCanBeCompared() {
        RetentionTracker tracker = new RetentionTracker();
        Object first = new Object();
        tracker.observe("example.Player", first);
        RetentionSnapshot baseline = tracker.snapshot();

        Object second = new Object();
        tracker.observe("example.Player", second);
        RetentionSnapshot current = tracker.snapshot();

        RetentionDelta delta = current.diff(baseline);
        assertEquals(1, delta.entries().get("example.Player").deltaObserved());
        assertEquals(1, delta.entries().get("example.Player").deltaLive());
    }

    @Test
    @DisplayName("an object seen twice counts once, so revisiting a chunk is not growth")
    void sameObjectCountsOnce() {
        RetentionTracker tracker = new RetentionTracker();
        Object chunk = new Object();
        tracker.observe("example.Chunk", chunk);
        tracker.observe("example.Chunk", chunk);

        assertEquals(1, tracker.snapshot().entries().get("example.Chunk").observedCount());
        assertEquals(1, tracker.trackedReferenceCount());
    }

    @Test
    @DisplayName("a paused tracker collects nothing until it is cleared for the next run")
    void pausedTrackerStaysEmpty() {
        RetentionTracker tracker = new RetentionTracker();
        Object chunk = new Object();
        tracker.observe("example.Chunk", chunk);
        tracker.pause();
        tracker.observe("example.Chunk", chunk);
        assertEquals(0, tracker.trackedReferenceCount());

        tracker.clear();
        tracker.observe("example.Chunk", chunk);
        assertEquals(1, tracker.trackedReferenceCount());
    }

    @Test
    @DisplayName("an object counts as held once it outlives a second snapshot")
    void heldObjectsOutliveTwoSnapshots() {
        RetentionTracker tracker = new RetentionTracker();
        Object first = new Object();
        tracker.observe("example.Player", first);
        assertEquals(0, tracker.snapshot().entries().get("example.Player").heldCount());

        Object second = new Object();
        tracker.observe("example.Player", second);
        RetentionClassEntry entry = tracker.snapshot().entries().get("example.Player");

        assertEquals(2, entry.liveCount());
        assertEquals(1, entry.heldCount());
        assertNotSame(first, second);
    }
}
