package com.dwurdy.heaphammer.command;

import com.dwurdy.heaphammer.application.ExperimentService;
import com.dwurdy.heaphammer.application.ReplayService;
import com.dwurdy.heaphammer.detection.CleanupValidator;
import com.dwurdy.heaphammer.domain.ScenarioId;
import com.dwurdy.heaphammer.metrics.CheckpointService;
import com.dwurdy.heaphammer.metrics.JvmMetricsCollector;
import com.dwurdy.heaphammer.metrics.MinecraftMetricsCollector;
import com.dwurdy.heaphammer.platform.MockPlatformAdapter;
import com.dwurdy.heaphammer.report.PlanStorage;
import com.dwurdy.heaphammer.report.ReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LegacyHeapHammerCommandsTest {
    private static final class RecordingSender implements LegacyHeapHammerCommands.Sender {
        private final List<String> told = new ArrayList<>();
        private final List<String> failed = new ArrayList<>();

        @Override
        public void tell(String text, char color, boolean toAdmins) {
            told.add(text);
        }

        @Override
        public void fail(String text) {
            failed.add(text);
        }

        @Override
        public double x() {
            return 100;
        }

        @Override
        public double z() {
            return -200;
        }
    }

    private RecordingSender sender;
    private ExperimentService experiments;
    private LegacyHeapHammerCommands commands;

    @BeforeEach
    void setUp(@TempDir Path directory) {
        MockPlatformAdapter platform = new MockPlatformAdapter();
        sender = new RecordingSender();
        experiments = new ExperimentService(platform);
        PlanStorage plans = new PlanStorage(directory);
        ReportService reports = new ReportService(directory);
        commands = new LegacyHeapHammerCommands(platform, experiments,
                new CheckpointService(new JvmMetricsCollector(), new MinecraftMetricsCollector(platform),
                        new CleanupValidator(platform)),
                plans, reports, new ReplayService(experiments, plans, reports));
    }

    private void type(String line) {
        sender.told.clear();
        sender.failed.clear();
        commands.execute(sender, line.isEmpty() ? new String[0] : line.split(" "));
    }

    @Test
    @DisplayName("Every line in /hh help is a command that exists")
    void helpOnlyListsRealCommands() {
        type("");
        String help = String.join("\n", sender.told);
        assertTrue(help.contains("/hh run chunks") || help.contains("/hh plan|run chunks"), help);
        for (String line : Arrays.asList("version", "capabilities", "doctor", "status", "metrics", "inspect mods",
                "scenario list", "scenario describe players", "report list", "config show", "adapters list",
                "checkpoint", "cleanup", "diagnostics histogram", "fixture off", "fixture reset")) {
            type(line);
            assertTrue(sender.failed.isEmpty(), line + " failed: " + sender.failed);
            assertFalse(sender.told.isEmpty(), line + " said nothing");
        }
    }

    @Test
    @DisplayName("A run uses the same defaults as the newer versions and the flags that were typed")
    void runStartsWithFlags() {
        type("run entities --batch=7");
        assertTrue(sender.failed.isEmpty(), sender.failed.toString());
        com.dwurdy.heaphammer.domain.ExperimentSpec spec =
                experiments.getActiveExecutor().get().getPlan().spec();
        assertEquals(ScenarioId.ENTITIES, spec.scenarioId());
        assertEquals(7, spec.batchSize());
        assertEquals(8, spec.iterations());
        assertEquals(100, spec.centerX());
        assertEquals(-200, spec.centerZ());

        type("run chunks");
        assertTrue(sender.failed.get(0).contains("already in progress"), sender.failed.toString());
        type("stop");
        assertFalse(experiments.isExperimentActive());
    }

    @Test
    @DisplayName("Mistakes are answered with what to type instead")
    void mistakesAreExplained() {
        for (String line : Arrays.asList("nonsense", "run", "run cows", "run chunks --center=here", "report",
                "compare one", "fixture leak 5000", "diagnostics", "diagnostics jfr", "scenario describe")) {
            type(line);
            assertEquals(1, sender.failed.size(), line);
            assertTrue(sender.told.isEmpty(), line + " told " + sender.told);
        }
        assertFalse(experiments.isExperimentActive());
    }

    @Test
    @DisplayName("Tab completes commands, workloads and flags")
    void tabCompletion() {
        assertEquals(Arrays.asList("replay", "report", "rerun"), LegacyHeapHammerCommands.complete(new String[]{"re"}));
        assertEquals(Arrays.asList("entities"), LegacyHeapHammerCommands.complete(new String[]{"run", "e"}));
        assertEquals(Arrays.asList("--batch="), LegacyHeapHammerCommands.complete(new String[]{"run", "chunks", "--b"}));
        assertTrue(LegacyHeapHammerCommands.complete(new String[]{"version", "x"}).isEmpty());
    }

    @Test
    @DisplayName("Every command that Tab offers is in /hh help")
    void helpCoversEveryCommand() {
        String help = HelpText.overview();
        for (String command : LegacyHeapHammerCommands.complete(new String[]{""})) {
            boolean shared = Arrays.asList("help", "plan", "run", "abort", "cancel").contains(command);
            assertTrue(shared || help.contains("/hh " + command), "/hh help does not mention /hh " + command);
        }
    }
}
