package com.dwurdy.heaphammer.command;

import com.dwurdy.heaphammer.command.argument.FlagParser;
import com.dwurdy.heaphammer.domain.DiagnosticCollector;
import com.dwurdy.heaphammer.domain.EntityWorkloadProfile;
import com.dwurdy.heaphammer.domain.ExperimentSpec;
import com.dwurdy.heaphammer.domain.ScenarioId;
import com.dwurdy.heaphammer.domain.PlayerAction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FlagParserTest {

    @Test
    @DisplayName("FlagParser parses raw flags accurately")
    void testRawFlags() {
        String[] args = {"--seed=12345", "--radius=12", "--strategy=ring", "ignoreMe"};
        Map<String, String> flags = FlagParser.parseRawFlags(args, 0);

        assertEquals("12345", flags.get("seed"));
        assertEquals("12", flags.get("radius"));
        assertEquals("ring", flags.get("strategy"));
        assertFalse(flags.containsKey("ignoreMe"));
    }

    @Test
    @DisplayName("FlagParser builds ExperimentSpec with overrides and defaults")
    void testSpecParsing() {
        String[] args = {"--seed=999", "--center=10,-20", "--radius=7", "--iterations=15", "--batch=8", "--explicit-gc=true"};
        ExperimentSpec spec = FlagParser.parseSpec(args, 0, 0, 0);

        assertEquals(999L, spec.seed());
        assertEquals(10, spec.centerX());
        assertEquals(-20, spec.centerZ());
        assertEquals(7, spec.radius());
        assertEquals(15, spec.iterations());
        assertEquals(8, spec.batchSize());
        assertTrue(spec.explicitGc());
    }

    @Test
    @DisplayName("FlagParser delegates excessive inputs to ExperimentSpec which throws IllegalArgumentException explaining config modification")
    void testExcessiveInputsRejectedWithExplanation() {
        String[] args = {"--radius=9999"};
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> FlagParser.parseSpec(args, 0, 0, 0));
        assertTrue(ex.getMessage().contains("exceeds configured safety ceiling"));
        assertTrue(ex.getMessage().contains("config/heaphammer.json"));
        assertTrue(ex.getMessage().contains("/hh config reload"));
    }

    @Test
    @DisplayName("FlagParser parses 1.1 workload profiles, lifecycle actions, durations, and diagnostics")
    void parsesRelease110Flags() {
        ExperimentSpec spec = FlagParser.parseSpec(new String[]{
                "--profile=persistent", "--logins-per-cycle=3", "--actions=join,respawn,quit",
                "--duration=2m", "--interval=30s", "--diagnostics=histogram,world-store",
                "--track-classes=java.lang.String,com.example.Test"
        }, 0, 0, 0);

        assertEquals(EntityWorkloadProfile.PERSISTENT, spec.entityProfile());
        assertEquals(3, spec.loginsPerCycle());
        assertEquals(java.util.List.of(PlayerAction.JOIN, PlayerAction.RESPAWN, PlayerAction.QUIT), spec.playerActions());
        assertEquals(120L, spec.durationSeconds());
        assertEquals(30L, spec.intervalSeconds());
        assertEquals(java.util.List.of(DiagnosticCollector.HISTOGRAM, DiagnosticCollector.WORLD_STORE), spec.diagnosticCollectors());
        assertEquals(java.util.List.of("java.lang.String", "com.example.Test"), spec.trackedClasses());
    }

    @Test
    @DisplayName("FlagParser parses cohort mode and the lookat action")
    void parsesCohortAndLookAt() {
        ExperimentSpec spec = FlagParser.parseSpec(new String[]{
                "--cohort=true", "--logins-per-cycle=4", "--actions=join,lookat,quit"
        }, 0, 0, 0);

        assertTrue(spec.playerCohort());
        assertEquals(4, spec.loginsPerCycle());
        assertEquals(java.util.List.of(PlayerAction.JOIN, PlayerAction.LOOKAT, PlayerAction.QUIT),
                spec.playerActions());
    }

    @Test
    @DisplayName("FlagParser rejects unknown player actions with the full valid-value list")
    void rejectsUnknownPlayerAction() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> FlagParser.parseSpec(new String[]{"--actions=join,fly"}, 0, 0, 0));
        assertTrue(ex.getMessage().contains("lookat"));
    }

    @Test
    @DisplayName("Block-scoped workloads honor --center and --radius in blocks (1.2.1 ignored both)")
    void testBlockScopedCenterAndRadius() {
        String[] args = {"--center=1200,-845", "--radius=40", "--iterations=3"};
        ExperimentSpec spec = FlagParser.parseBlockScopedSpec(args, 0,
                com.dwurdy.heaphammer.domain.ScenarioId.ENTITIES, 10, 20, 4);

        assertEquals(com.dwurdy.heaphammer.domain.ScenarioId.ENTITIES, spec.scenarioId());
        assertEquals(1200, spec.centerX(), "--center X must win over the player position");
        assertEquals(-845, spec.centerZ(), "--center Z must win over the player position");
        assertEquals(40, spec.radius(), "--radius must be used as given");
        assertEquals(3, spec.iterations());
    }

    @Test
    @DisplayName("Block-scoped workloads default to the source position and a scaled default radius")
    void testBlockScopedDefaults() {
        ExperimentSpec spec = FlagParser.parseBlockScopedSpec(new String[0], 0,
                com.dwurdy.heaphammer.domain.ScenarioId.ENTITIES, -37, 91, 4);

        assertEquals(-37, spec.centerX());
        assertEquals(91, spec.centerZ());
        assertEquals(ExperimentSpec.DEFAULT_RADIUS * 4, spec.radius());

        ExperimentSpec blocks = FlagParser.parseBlockScopedSpec(new String[0], 0,
                com.dwurdy.heaphammer.domain.ScenarioId.BLOCK_ENTITIES, 5, 6, 1);
        assertEquals(com.dwurdy.heaphammer.domain.ScenarioId.BLOCK_ENTITIES, blocks.scenarioId());
        assertEquals(5, blocks.centerX());
        assertEquals(6, blocks.centerZ());
        assertEquals(ExperimentSpec.DEFAULT_RADIUS, blocks.radius());
    }

    @Test
    @DisplayName("Entity radius above the chunk ceiling but inside the block ceiling is accepted")
    void testEntityRadiusUsesBlockCeiling() {
        // The chunk ceiling defaults to 32; entities allow 4x that in blocks.
        ExperimentSpec spec = FlagParser.parseBlockScopedSpec(new String[]{"--radius=100"}, 0,
                com.dwurdy.heaphammer.domain.ScenarioId.ENTITIES, 0, 0, 4);
        assertEquals(100, spec.radius());
    }

    @Test
    @DisplayName("Plain run commands get defaults that can carry a verdict")
    void plainCommandDefaults() {
        ExperimentSpec chunks = FlagParser.parseSpec(new String[0], 0, 100, -7);
        assertEquals(8, chunks.iterations());
        assertEquals(2, chunks.warmupIterations());
        assertEquals(40, chunks.batchSize());
        assertTrue(chunks.explicitGc());
        assertTrue(chunks.diagnosticCollectors().contains(DiagnosticCollector.RETENTION));
        // Clear of the chunks a player with view distance 32 keeps loaded, even at the near edge.
        assertTrue(chunks.centerX() - chunks.radius() >= 100 + 45, "center " + chunks.centerX());
        assertEquals(-7, chunks.centerZ());

        ExperimentSpec entities = FlagParser.parseBlockScopedSpec(new String[0], 0, ScenarioId.ENTITIES, 5, 6, 4);
        assertEquals(40, entities.batchSize());
        assertEquals(5, entities.centerX());
        assertTrue(FlagParser.parseSpec(new String[]{"--diagnostics=none"}, 0, 0, 0).diagnosticCollectors().isEmpty());
    }

    @Test
    @DisplayName("A center that cannot be read is an error, not a silent default")
    void malformedCenterIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> FlagParser.parseSpec(new String[]{"--center=abc,1"}, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> FlagParser.parseSpec(new String[]{"--center=5"}, 0, 0, 0));
    }
}
