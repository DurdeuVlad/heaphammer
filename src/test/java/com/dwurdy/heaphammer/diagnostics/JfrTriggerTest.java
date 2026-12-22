package com.dwurdy.heaphammer.diagnostics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class JfrTriggerTest {
    @Test
    @DisplayName("Records, dumps a file and can be started again after stopping")
    void recordsAndDumps(@TempDir Path directory) throws Exception {
        assumeTrue(JfrTrigger.isAvailable(), "this JVM has no Flight Recorder");
        JfrTrigger trigger = new JfrTrigger();
        assertFalse(trigger.isRecording());
        assertNull(trigger.dump(directory, "nothing"));

        assertTrue(trigger.start("test"));
        assertTrue(trigger.isRecording());
        assertFalse(trigger.start("second"), "only one recording at a time");

        Path file = trigger.dump(directory, "run");
        assertNotNull(file);
        assertEquals("run.jfr", file.getFileName().toString());
        assertTrue(Files.size(file) > 0);

        trigger.stop();
        assertFalse(trigger.isRecording());
        assertTrue(trigger.start("again"));
        trigger.stop();
    }
}
