package com.dwurdy.heaphammer.scenario;

import java.util.function.IntSupplier;

/**
 * Holds a measurement back until the chunks a cycle loaded have left memory.
 *
 * <p>A busy server unloads only a few chunks per tick, and a large modpack was seen taking 20 seconds
 * to drop what one test login had loaded. Measured in between, the queued chunks look like a leak.
 * The wait ends as soon as the count is back where it was before the run. When it stops falling,
 * because players explore or a mod keeps the chunks, the remaining size is accepted and counts as
 * the normal one from the next cycle on.
 */
public final class UnloadWait {
    /** Ends the wait after this long without a single chunk less, once unloading has begun (5 seconds). */
    static final int MAX_STALLED_TICKS = 100;
    /** Ends the wait when unloading has not even begun after this long (20 seconds): some mods delay it. */
    static final int MAX_START_TICKS = 400;
    /** Ends the wait in any case (60 seconds). */
    static final int MAX_TICKS = 1200;

    private final IntSupplier loadedChunks;
    private int normalCount;
    private int lowestCount = Integer.MAX_VALUE;
    private int ticks;
    private int stalledTicks;
    private boolean unloading;

    public UnloadWait(IntSupplier loadedChunks) {
        this.loadedChunks = loadedChunks;
    }

    /** Remembers the current number of loaded chunks as the normal one. Call before the run loads any. */
    public void begin() {
        normalCount = loadedChunks.getAsInt();
    }

    /** Call once per tick before measuring; true while the measurement should still wait. */
    public boolean isWaiting() {
        int loaded = loadedChunks.getAsInt();
        if (loaded > normalCount && ticks++ < MAX_TICKS) {
            if (loaded < lowestCount) {
                unloading = lowestCount != Integer.MAX_VALUE;
                lowestCount = loaded;
                stalledTicks = 0;
            }
            if (stalledTicks++ < (unloading ? MAX_STALLED_TICKS : MAX_START_TICKS)) {
                return true;
            }
        }
        normalCount = Math.max(normalCount, loaded);
        lowestCount = Integer.MAX_VALUE;
        ticks = 0;
        stalledTicks = 0;
        unloading = false;
        return false;
    }
}
