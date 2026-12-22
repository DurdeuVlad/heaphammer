package com.dwurdy.heaphammer.scenario;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UnloadWaitTest {
    private int loaded = 100;
    private final UnloadWait wait = new UnloadWait(() -> loaded);

    private int ticksWaited(int fallingPerTick) {
        int ticks = 0;
        while (wait.isWaiting()) {
            loaded = Math.max(100, loaded - fallingPerTick);
            ticks++;
            assertTrue(ticks <= UnloadWait.MAX_TICKS, "the wait never ended");
        }
        return ticks;
    }

    @Test
    @DisplayName("Waits exactly until the chunks of the cycle are gone")
    void waitsUntilChunksAreGone() {
        wait.begin();
        assertEquals(0, ticksWaited(0));
        loaded = 3100;
        assertEquals(300, ticksWaited(10));
        assertEquals(100, loaded);
    }

    @Test
    @DisplayName("Chunks that stay loaded cost one short wait and are the normal size afterwards")
    void givesUpWhenNothingUnloads() {
        wait.begin();
        loaded = 150;
        assertEquals(UnloadWait.MAX_STALLED_TICKS, ticksWaited(0));
        assertEquals(0, ticksWaited(0));
    }

    @Test
    @DisplayName("A server that sheds chunks endlessly slowly does not hold the run forever")
    void waitIsBounded() {
        wait.begin();
        loaded = 1_000_000;
        assertEquals(UnloadWait.MAX_TICKS, ticksWaited(1));
    }
}
