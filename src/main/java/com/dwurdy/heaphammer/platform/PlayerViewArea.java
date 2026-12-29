package com.dwurdy.heaphammer.platform;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Works out which chunks test players will see, so they can be generated before anything is measured. */
public final class PlayerViewArea {
    /** Covers the ring the server loads past the view distance and the random offset around the world spawn. */
    private static final int MARGIN_CHUNKS = 2;
    private static final int MAX_RADIUS = 18;

    private PlayerViewArea() {
    }

    /**
     * New players appear at the world spawn before they are moved to the planned position, so both
     * places count.
     *
     * @return distinct {chunkX, chunkZ} pairs
     */
    public static List<int[]> chunks(int viewDistance, double x, double z, int spawnX, int spawnZ) {
        int radius = Math.min(MAX_RADIUS, viewDistance + MARGIN_CHUNKS);
        Map<Long, int[]> chunks = new LinkedHashMap<>();
        addSquare(chunks, (int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4, radius);
        addSquare(chunks, spawnX >> 4, spawnZ >> 4, radius);
        return new ArrayList<>(chunks.values());
    }

    private static void addSquare(Map<Long, int[]> chunks, int centerX, int centerZ, int radius) {
        for (int chunkX = centerX - radius; chunkX <= centerX + radius; chunkX++) {
            for (int chunkZ = centerZ - radius; chunkZ <= centerZ + radius; chunkZ++) {
                chunks.put(((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL), new int[]{chunkX, chunkZ});
            }
        }
    }
}
