package com.dwurdy.heaphammer.application;

import com.dwurdy.heaphammer.domain.ExperimentPlan;
import com.dwurdy.heaphammer.domain.ExperimentSpec;
import com.dwurdy.heaphammer.platform.MockPlatformAdapter;
import com.dwurdy.heaphammer.scenario.chunks.ChunkWorkloadPlanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExperimentServiceTest {
    @TempDir
    Path tempDir;

    /** A server that paused because nobody is online runs no ticks, so the start itself has to wake it. */
    @Test
    void startWakesTheTestDimensionBeforeTheFirstTick() {
        List<String> woken = new ArrayList<>();
        MockPlatformAdapter platform = new MockPlatformAdapter() {
            @Override
            public void keepDimensionTicking(String dimension) {
                woken.add(dimension);
            }
        };
        ExperimentPlan plan = new ChunkWorkloadPlanner().plan(ExperimentSpec.builder().build());

        new ExperimentService(platform, new SafetyCircuitBreaker(), new CrashRecoveryJournal(tempDir.resolve("journal.json")))
                .start(plan);

        assertEquals(List.of("minecraft:overworld"), woken);
    }
}
