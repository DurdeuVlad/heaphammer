package com.dwurdy.heaphammer.platform;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerViewAreaTest {
    @Test
    void coversPlannedPositionAndWorldSpawnWithoutDuplicates() {
        List<int[]> chunks = PlayerViewArea.chunks(10, 8.0, 8.0, -30, 5);
        Set<String> distinct = new HashSet<>();
        for (int[] chunk : chunks) distinct.add(chunk[0] + "," + chunk[1]);

        assertEquals(chunks.size(), distinct.size());
        // 25x25 around chunk 0,0 plus the two columns only the spawn at chunk -2,0 adds.
        assertEquals(25 * 25 + 2 * 25, chunks.size());
        assertTrue(distinct.contains("12,12"));
        assertTrue(distinct.contains("-14,0"));
    }

    @Test
    void largeViewDistanceIsCapped() {
        assertEquals(37 * 37, PlayerViewArea.chunks(32, 0.0, 0.0, 0, 0).size());
    }
}
