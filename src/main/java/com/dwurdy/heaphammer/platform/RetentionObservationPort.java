package com.dwurdy.heaphammer.platform;

import com.dwurdy.heaphammer.diagnostics.RetentionTracker;

/** Loader hook that registers lifecycle objects without retaining them strongly. */
public interface RetentionObservationPort {
    /** Name used for unloaded chunks on every loader, whatever the running jar calls the class. */
    String UNLOADED_CHUNK = "net.minecraft.world.level.chunk.LevelChunk";

    void attach(RetentionTracker tracker);
}
