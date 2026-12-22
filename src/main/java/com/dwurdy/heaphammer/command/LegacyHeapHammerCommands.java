package com.dwurdy.heaphammer.command;

import com.dwurdy.heaphammer.application.ExperimentService;
import com.dwurdy.heaphammer.application.ReplayService;
import com.dwurdy.heaphammer.command.argument.FlagParser;
import com.dwurdy.heaphammer.detection.TrendAnalyzer;
import com.dwurdy.heaphammer.diagnostics.*;
import com.dwurdy.heaphammer.domain.*;
import com.dwurdy.heaphammer.metrics.CheckpointService;
import com.dwurdy.heaphammer.platform.PlatformAdapter;
import com.dwurdy.heaphammer.report.PlanStorage;
import com.dwurdy.heaphammer.report.ReportDiff;
import com.dwurdy.heaphammer.report.ReportDiffer;
import com.dwurdy.heaphammer.report.ReportService;
import com.dwurdy.heaphammer.scenario.ScenarioExecutor;
import com.dwurdy.heaphammer.scenario.WorkloadTally;
import com.dwurdy.heaphammer.scenario.blockentities.BlockEntityScenarioPlanner;
import com.dwurdy.heaphammer.scenario.chunks.ChunkWorkloadPlanner;
import com.dwurdy.heaphammer.scenario.entities.EntityScenarioPlanner;
import com.dwurdy.heaphammer.scenario.players.PlayerScenarioPlanner;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The {@code /hh} command for Minecraft versions without Brigadier (1.12.2 and older). Mirrors
 * {@code HeapHammerCommands} without touching a Minecraft class, so both legacy branches share it
 * and it can be unit tested; the loader side only wraps the sender.
 */
public class LegacyHeapHammerCommands {
    /** Whoever typed the command. */
    public interface Sender {
        /** Shows text, which may span lines; with {@code toAdmins} other operators see it too. */
        void tell(String text, char color, boolean toAdmins);

        void fail(String text);

        /** Block coordinates of the sender; the world spawn for the console. */
        double x();

        double z();
    }

    /** Formatting codes of the chat colors the commands use. */
    private static final class Color {
        private static final char GOLD = '6';
        private static final char GRAY = '7';
        private static final char GREEN = 'a';
        private static final char AQUA = 'b';
        private static final char RED = 'c';
        private static final char YELLOW = 'e';
    }

    private static final Map<String, List<String>> SUBCOMMANDS = new TreeMap<>();

    static {
        List<String> workloads = Arrays.asList("blockentities", "chunks", "entities", "players");
        for (String leaf : Arrays.asList("abort", "cancel", "capabilities", "cleanup", "compare", "doctor", "metrics",
                "status", "stop", "version", "help")) {
            SUBCOMMANDS.put(leaf, Collections.emptyList());
        }
        SUBCOMMANDS.put("plan", workloads);
        SUBCOMMANDS.put("run", workloads);
        SUBCOMMANDS.put("inspect", Collections.singletonList("mods"));
        SUBCOMMANDS.put("checkpoint", Collections.singletonList("--diagnostics"));
        SUBCOMMANDS.put("scenario", Arrays.asList("describe", "list"));
        SUBCOMMANDS.put("replay", Collections.singletonList("last"));
        SUBCOMMANDS.put("rerun", Collections.singletonList("last"));
        SUBCOMMANDS.put("report", Arrays.asList("diff", "export", "list", "show"));
        SUBCOMMANDS.put("diagnostics", Arrays.asList("heapdump", "histogram", "jfr"));
        SUBCOMMANDS.put("fixture", Arrays.asList("bounded", "clean", "leak", "off", "reset"));
        SUBCOMMANDS.put("adapters", Collections.singletonList("list"));
        SUBCOMMANDS.put("config", Arrays.asList("reload", "show"));
    }

    private static final List<String> FLAGS = Arrays.asList("--actions=", "--batch=", "--center=", "--cohort=true",
            "--coverage=", "--diagnostics=", "--dimension=", "--exclude-mod=", "--explicit-gc=false", "--hold=",
            "--include-mod=", "--iterations=", "--logins-per-cycle=", "--profile=persistent", "--radius=", "--seed=",
            "--settle=", "--strategy=", "--warmup=");

    private static final Logger LOGGER = LogManager.getLogger("heaphammer-commands");
    private static final String STARTED_HINT = "\nThe verdict appears here when it is done. /hh status shows the progress.";

    private final PlatformAdapter platform;
    private final ExperimentService experimentService;
    private final CheckpointService checkpointService;
    private final PlanStorage planStorage;
    private final ReportService reportService;
    private final ReplayService replayService;
    private final ChunkWorkloadPlanner planner;
    private final EntityScenarioPlanner entityPlanner;
    private final BlockEntityScenarioPlanner blockEntityPlanner;
    private final PlayerScenarioPlanner playerPlanner;
    private final TrendAnalyzer trendAnalyzer;

    private final ClassHistogramCollector histogramCollector;
    private final JfrTrigger jfrTrigger;
    private final HeapDumpService heapDumpService;
    private volatile boolean reportPending = false;

    public LegacyHeapHammerCommands(
            PlatformAdapter platform,
            ExperimentService experimentService,
            CheckpointService checkpointService,
            PlanStorage planStorage,
            ReportService reportService,
            ReplayService replayService
    ) {
        this.platform = platform;
        this.experimentService = experimentService;
        this.checkpointService = checkpointService;
        this.planStorage = planStorage;
        this.reportService = reportService;
        this.replayService = replayService;
        this.planner = new ChunkWorkloadPlanner();
        this.entityPlanner = new EntityScenarioPlanner();
        this.blockEntityPlanner = new BlockEntityScenarioPlanner();
        this.playerPlanner = new PlayerScenarioPlanner();
        this.trendAnalyzer = new TrendAnalyzer();
        this.histogramCollector = new ClassHistogramCollector();
        this.jfrTrigger = new JfrTrigger();
        this.heapDumpService = new HeapDumpService();

        // Wire experiment service callbacks
        experimentService.setCheckpointListener((phase, iter) -> {
            Optional<ScenarioExecutor> active = experimentService.getActiveExecutor();
            String dim = active.map(e -> e.getPlan().spec().dimension()).orElse("minecraft:overworld");
            boolean explicitGc = active.map(e -> e.getPlan().spec().explicitGc()).orElse(false);
            if (phase == CheckpointPhase.ITERATION_CLEANUP || phase == CheckpointPhase.WARMUP) {
                com.dwurdy.heaphammer.fixture.SyntheticLeakFixture.onCycle(iter);
            }
            checkpointService.recordCheckpoint(phase, iter, dim, explicitGc);
        });

        experimentService.setCompletionListener(executor -> {
            onExperimentFinished(executor);
        });

        // Discover external workload adapters
        com.dwurdy.heaphammer.adapter.WorkloadAdapterRegistry.getInstance().loadFromFabricEntrypoints(platform);
    }

    /** Runs one command line, without the leading {@code /hh}. */
    public void execute(Sender sender, String[] args) {
        String command = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        String sub = args.length < 2 ? "" : args[1].toLowerCase(Locale.ROOT);
        String rest = args.length < 3 ? "" : String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        switch (command) {
            case "version" -> cmdVersion(sender);
            case "help" -> cmdHelp(sender);
            case "capabilities" -> cmdCapabilities(sender);
            case "doctor" -> cmdDoctor(sender);
            case "status" -> cmdStatus(sender);
            case "metrics" -> cmdMetrics(sender);
            case "stop", "abort", "cancel" -> cmdStop(sender);
            case "cleanup" -> cmdCleanup(sender);
            case "inspect" -> cmdInspectMods(sender);
            case "adapters" -> cmdAdaptersList(sender);
            case "checkpoint" -> {
                if (sub.equals("--diagnostics")) cmdCheckpointDiagnostics(sender);
                else cmdCheckpoint(sender);
            }
            case "scenario" -> scenario(sender, sub, rest);
            case "plan" -> {
                switch (sub) {
                    case "chunks" -> cmdPlanChunks(sender, rest);
                    case "entities" -> cmdPlanEntities(sender, rest);
                    case "blockentities" -> cmdPlanBlockEntities(sender, rest);
                    case "players" -> cmdPlanPlayers(sender, rest);
                    default -> usage(sender, "plan chunks|entities|blockentities|players [flags]");
                }
            }
            case "run" -> {
                switch (sub) {
                    case "chunks" -> cmdRunChunks(sender, rest);
                    case "entities" -> cmdRunEntities(sender, rest);
                    case "blockentities" -> cmdRunBlockEntities(sender, rest);
                    case "players" -> cmdRunPlayers(sender, rest);
                    default -> usage(sender, "run chunks|entities|blockentities|players [flags]");
                }
            }
            case "replay" -> cmdReplay(sender, args.length < 2 ? "last" : args[1]);
            case "rerun" -> cmdRerun(sender, args.length < 2 ? "last" : args[1]);
            case "compare" -> {
                if (args.length < 3) usage(sender, "compare <run-a> <run-b>");
                else cmdReportDiff(sender, args[1], args[2]);
            }
            case "report" -> report(sender, sub, args);
            case "diagnostics" -> {
                switch (sub) {
                    case "histogram" -> cmdDiagnosticsHistogram(sender);
                    case "heapdump" -> cmdDiagnosticsHeapdump(sender);
                    case "jfr" -> {
                        switch (rest.toLowerCase(Locale.ROOT)) {
                            case "start" -> cmdDiagnosticsJfrStart(sender);
                            case "stop" -> cmdDiagnosticsJfrStop(sender);
                            case "dump" -> cmdDiagnosticsJfrDump(sender);
                            default -> usage(sender, "diagnostics jfr start|stop|dump");
                        }
                    }
                    default -> usage(sender, "diagnostics histogram|heapdump|jfr");
                }
            }
            case "fixture" -> fixture(sender, sub, args);
            case "config" -> {
                if (sub.equals("reload")) cmdConfigReload(sender);
                else cmdConfigShow(sender);
            }
            default -> sender.fail("Unknown command: /hh " + args[0] + ". See /hh help.");
        }
    }

    /** Suggestions for the word that is being typed, which is the last one. */
    public static List<String> complete(String[] args) {
        if (args.length == 0) {
            return Collections.emptyList();
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        String command = args[0].toLowerCase(Locale.ROOT);
        Collection<String> options;
        if (args.length == 1) {
            options = SUBCOMMANDS.keySet();
        } else if (args.length == 2) {
            options = SUBCOMMANDS.getOrDefault(command, Collections.emptyList());
        } else if (command.equals("run") || command.equals("plan")) {
            options = FLAGS;
        } else if (command.equals("diagnostics") && args[1].equalsIgnoreCase("jfr")) {
            options = Arrays.asList("dump", "start", "stop");
        } else if (command.equals("report")) {
            options = Collections.singletonList("last");
        } else if (command.equals("scenario") && args[1].equalsIgnoreCase("describe")) {
            options = SUBCOMMANDS.get("run");
        } else {
            options = Collections.emptyList();
        }
        return options.stream().filter(option -> option.startsWith(typed)).collect(Collectors.toList());
    }

    private static void usage(Sender sender, String usage) {
        sender.fail("Usage: /hh " + usage);
    }

    private void scenario(Sender sender, String sub, String type) {
        if (sub.equals("list")) {
            cmdScenarioList(sender);
            return;
        }
        switch (sub.equals("describe") ? type.toLowerCase(Locale.ROOT) : "") {
            case "chunks" -> cmdScenarioDescribeChunks(sender);
            case "entities" -> cmdScenarioDescribeEntities(sender);
            case "blockentities" -> cmdScenarioDescribeBlockEntities(sender);
            case "players" -> cmdScenarioDescribePlayers(sender);
            default -> usage(sender, "scenario list, or scenario describe chunks|entities|blockentities|players");
        }
    }

    private void report(Sender sender, String sub, String[] args) {
        String target = args.length < 3 ? "last" : args[2];
        switch (sub) {
            case "list" -> cmdReportList(sender);
            case "show" -> cmdReportShow(sender, target);
            case "export" -> cmdReportExport(sender, target);
            case "diff" -> {
                if (args.length < 4) usage(sender, "report diff <run-a> <run-b>");
                else cmdReportDiff(sender, args[2], args[3]);
            }
            default -> usage(sender, "report list|show|export|diff");
        }
    }

    private void fixture(Sender sender, String mode, String[] args) {
        if (mode.equals("reset")) {
            cmdFixtureReset(sender);
            return;
        }
        int sizeMb = 10;
        try {
            if (args.length > 2) sizeMb = Integer.parseInt(args[2]);
        } catch (NumberFormatException e) {
            sizeMb = 0;
        }
        if (mode.isEmpty() || sizeMb < 1 || sizeMb > 100) {
            usage(sender, "fixture off|leak|clean|bounded|reset [1-100 MB]");
            return;
        }
        cmdFixture(sender, mode, sizeMb);
    }

    private int cmdAdaptersList(Sender sender) {
        com.dwurdy.heaphammer.adapter.WorkloadAdapterRegistry.getInstance().loadFromFabricEntrypoints(platform);
        List<com.dwurdy.heaphammer.adapter.WorkloadAdapter> list =
                com.dwurdy.heaphammer.adapter.WorkloadAdapterRegistry.getInstance().getAllAdapters();
        if (list.isEmpty()) {
            sender.tell("No external workload adapters registered.", Color.GRAY, false);
            return 1;
        }

        StringBuilder sb = new StringBuilder("Registered Workload Adapters (" + list.size() + "):\n");
        for (com.dwurdy.heaphammer.adapter.WorkloadAdapter adapter : list) {
            sb.append("- ").append(adapter.displayName()).append(" (ID: ").append(adapter.adapterId())
              .append("): Scenarios: [").append(String.join(", ", adapter.supportedScenarios())).append("]\n");
        }
        sender.tell(sb.toString().trim(), Color.AQUA, false);
        return 1;
    }

    private int cmdFixtureReset(Sender sender) {
        com.dwurdy.heaphammer.fixture.SyntheticLeakFixture.reset();
        sender.tell("Synthetic fixture reset to OFF and storage cleared.", Color.GREEN, true);
        return 1;
    }

    private int cmdFixture(Sender sender, String modeStr, int sizeMb) {
        try {
            var mode = com.dwurdy.heaphammer.fixture.SyntheticLeakFixture.Mode.valueOf(modeStr.trim().toUpperCase(Locale.ROOT));
            com.dwurdy.heaphammer.fixture.SyntheticLeakFixture.configure(mode, sizeMb);
            sender.tell("Synthetic fixture set to " + mode + " (" + sizeMb + " MB/cycle).", Color.GOLD, true);
        } catch (IllegalArgumentException e) {
            sender.fail("Unknown fixture mode: " + modeStr + ". Valid modes: OFF, LEAK, CLEAN, BOUNDED.");
        }
        return 1;
    }

    private int cmdVersion(Sender sender) {
        EnvironmentFingerprint env = platform.captureFingerprint();
        sender.tell(
                String.format(Locale.ROOT, "HeapHammer v%s (Minecraft %s / %s)",
                        env.heapHammerVersion(), env.minecraftVersion(), env.loaderVersion()), Color.GOLD, false);
        return 1;
    }

    private int cmdHelp(Sender sender) {
        sender.tell(HelpText.overview(), Color.YELLOW, false);
        return 1;
    }

    private int cmdCapabilities(Sender sender) {
        Runtime rt = Runtime.getRuntime();
        long maxMb = rt.maxMemory() / (1024 * 1024);
        long totalMb = rt.totalMemory() / (1024 * 1024);
        StringBuilder capabilities = new StringBuilder();
        for (var entry : platform.getCapabilities().statuses().entrySet()) {
            capabilities.append("- ").append(entry.getKey().name().toLowerCase(Locale.ROOT))
                    .append(": ").append(entry.getValue().supported() ? "supported" : "unsupported")
                    .append(" (").append(entry.getValue().reason()).append(")\n");
        }
        sender.tell(
                "HeapHammer Capabilities:\n" +
                "- JVM Max Memory: " + maxMb + " MB (Allocated: " + totalMb + " MB)\n" +
                "- Platform: " + platform.captureFingerprint().loaderVersion() + " (Server-side only)\n" +
                "- Ticket Type: heaphammer (distance 1)\n" + capabilities, Color.GREEN, false);
        return 1;
    }

    private int cmdDoctor(Sender sender) {
        int totalLoaded = platform.getTotalLoadedChunkCount();
        sender.tell(
                "HeapHammer Doctor:\n" +
                "- Server status: READY\n" +
                "- Total loaded chunks: " + totalLoaded + "\n" +
                "- Active tickets owned by HeapHammer: " + platform.getChunkTicketManager().getActiveTicketCount() + "\n" +
                "- Warning: Always run memory experiments on a test world or dedicated staging server!", Color.AQUA, false);
        return 1;
    }

    private int cmdStatus(Sender sender) {
        Optional<ScenarioExecutor> opt = experimentService.getActiveExecutor();
        if (!opt.isPresent() || !opt.get().getStateMachine().getState().isActive()) {
            sender.tell("No experiment currently active.", Color.GRAY, false);
            return 1;
        }

        ScenarioExecutor executor = opt.get();
        ExperimentPlan plan = executor.getPlan();
        int currentIter = executor.getCurrentIteration();
        int totalIter = plan.spec().iterations();
        sender.tell(
                "Active Experiment: " + plan.id() + " (" + plan.spec().scenarioId() + ")\n" +
                "- State: " + executor.getStateMachine().getState() + " (" + executor.getStateMachine().getStatusMessage() + ")\n" +
                "- Iteration: " + currentIter + " / " + totalIter + "\n" +
                "- Active Tickets: " + platform.getChunkTicketManager().getActiveTicketCount(), Color.YELLOW, false);
        return 1;
    }

    private int cmdMetrics(Sender sender) {
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long committedMb = rt.totalMemory() / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);
        int totalChunks = platform.getTotalLoadedChunkCount();

        sender.tell(String.format(Locale.ROOT,
                "Metrics: Heap: %d MB / %d MB (Max %d MB) | Loaded Chunks: %d | Active Tickets: %d",
                usedMb, committedMb, maxMb, totalChunks, platform.getChunkTicketManager().getActiveTicketCount()
        ), Color.AQUA, false);
        return 1;
    }

    private int cmdStop(Sender sender) {
        boolean stopped = experimentService.stop("Cancelled by operator command");
        if (stopped) {
            sender.tell("Experiment cancelled. Releasing all tickets.", Color.RED, true);
        } else {
            sender.fail("No active experiment to stop.");
        }
        return 1;
    }

    private int cmdCleanup(Sender sender) {
        int journalCleaned = experimentService.getRecoveryJournal().recoverIfInterrupted(platform);
        int platformCleaned = platform.cleanupOrphanedState();
        int total = journalCleaned + platformCleaned;
        sender.tell(
                "Cleanup complete: Purged all tickets, removed " + total + " orphaned test entities and block entities across all dimensions.", Color.GREEN, true);
        return 1;
    }

    private int cmdCheckpoint(Sender sender) {
        Checkpoint cp = checkpointService.recordCheckpoint(CheckpointPhase.MANUAL, 0, "minecraft:overworld", false);
        sender.tell("Recorded manual checkpoint: Heap used = " +
                String.format(Locale.ROOT, "%.2f MB", cp.metrics().heapUsedMb()), Color.GREEN, false);
        return 1;
    }

    private int cmdScenarioList(Sender sender) {
        sender.tell(
                "Available Scenarios:\n" +
                "- chunks (v1.0): Deterministic chunk load/unload churn\n" +
                "- entities (v1.0): Deterministic entity lifecycle churn\n" +
                "- blockentities (v1.0): Conservative block entity placement and destruction stress\n" +
                "- players (v1.1): Authentic login/logout and player lifecycle churn (capability-gated)", Color.YELLOW, false);
        return 1;
    }

    private int cmdScenarioDescribeChunks(Sender sender) {
        sender.tell(
                "Scenario: chunks\n" +
                "Acquires, holds, and releases chunk tickets within a specified radius using selectable strategies (SPIRAL, RING, RANDOM_WALK, HOTSPOT_CHURN, GRID_SWEEP).", Color.YELLOW, false);
        return 1;
    }

    private int cmdScenarioDescribeEntities(Sender sender) {
        sender.tell(
                "Scenario: entities\n" +
                "Spawns deterministic entity batches, exercises them for configured lifetime ticks, then discards or kills them to verify complete cleanup.", Color.YELLOW, false);
        return 1;
    }

    private int cmdScenarioDescribeBlockEntities(Sender sender) {
        sender.tell(
                "Scenario: blockentities\n" +
                "Places deterministic block entity states in a test grid, allows conservative tick initialization, then removes blocks to verify lifecycle cleanup.", Color.YELLOW, false);
        return 1;
    }

    private int cmdScenarioDescribePlayers(Sender sender) {
        sender.tell(
                "Scenario: players\n" +
                "Runs deterministic test-player lifecycle actions through the server's real login/logout path. " +
                "Use --logins-per-cycle, --cohort=true, and --actions=join,respawn,teleport,dimchange,lookat,quit; " +
                "the platform must report PLAYER_LIFECYCLE support.", Color.YELLOW, false);
        return 1;
    }

    private int cmdPlanChunks(Sender sender, String flagsString) {
        int chunkX = ((int) Math.floor(sender.x())) >> 4;
        int chunkZ = ((int) Math.floor(sender.z())) >> 4;

        String[] rawTokens = flagsString.trim().isEmpty() ? new String[0] : flagsString.split("\\s+");
        try {
            ExperimentSpec spec = FlagParser.parseSpec(rawTokens, 0, chunkX, chunkZ);
            requireDimension(spec);
            ExperimentPlan plan = planner.plan(spec);
            Path path = planStorage.savePlan(plan);
            sender.tell("Plan Created: " + plan.id() + "\n" +
                    "- Operations: " + plan.totalOperations() + " (Unique chunks: " + plan.uniqueChunksCount() + ")\n" +
                    "- Estimated Ticks: " + plan.estimatedDurationTicks() + "\n" +
                    "- Saved to: " + path.getFileName(), Color.GREEN, false);
        } catch (IllegalArgumentException e) {
            sender.fail("Invalid parameter: " + e.getMessage());
        } catch (IOException e) {
            sender.fail("Failed to persist plan: " + e.getMessage());
        }
        return 1;
    }

    /** One run at a time: starting another would also wipe the checkpoints of the run before it. */
    private boolean isBusy(Sender sender) {
        if (experimentService.isExperimentActive()) {
            sender.fail("An experiment is already in progress. Use /hh stop first.");
            return true;
        }
        if (reportPending) {
            sender.fail("The report of the previous run is still being written. Try again in a few seconds.");
            return true;
        }
        return false;
    }

    private void requireDimension(ExperimentSpec spec) {
        if (!platform.isDimensionAvailable(spec.dimension())) {
            throw new IllegalArgumentException("unknown dimension '" + spec.dimension() + "'");
        }
    }

    private int cmdRunChunks(Sender sender, String flagsString) {
        if (isBusy(sender)) {
            return 0;
        }

        int chunkX = ((int) Math.floor(sender.x())) >> 4;
        int chunkZ = ((int) Math.floor(sender.z())) >> 4;

        String[] rawTokens = flagsString.trim().isEmpty() ? new String[0] : flagsString.split("\\s+");
        try {
            ExperimentSpec spec = FlagParser.parseSpec(rawTokens, 0, chunkX, chunkZ);
            requireDimension(spec);
            checkpointService.clear();
            ExperimentPlan plan = planner.plan(spec);
            planStorage.savePlan(plan);
            checkpointService.configure(plan.spec(), platform);
            experimentService.start(plan);
            sender.tell("Started Experiment: " + plan.id() + " (" + spec.iterations() + " cycles, radius " + spec.radius() + ")" + STARTED_HINT, Color.GOLD, true);
        } catch (IllegalArgumentException e) {
            sender.fail("Invalid parameter: " + e.getMessage());
        } catch (Exception e) {
            sender.fail("Failed to start experiment: " + e.getMessage());
        }
        return 1;
    }

    private int cmdPlanPlayers(Sender sender, String flagsString) {
        String[] rawTokens = flagsString.trim().isEmpty() ? new String[0] : flagsString.split("\\s+");
        try {
            ExperimentSpec spec = FlagParser.parseBlockScopedSpec(rawTokens, 0, ScenarioId.PLAYERS,
                    (int) Math.floor(sender.x()), (int) Math.floor(sender.z()), 1);
            requireDimension(spec);
            ExperimentPlan plan = playerPlanner.plan(spec);
            Path path = planStorage.savePlan(plan);
            sender.tell("Player Plan Created: " + plan.id() + "\n" +
                    "- Operations: " + plan.totalOperations() + "\n" +
                    "- Estimated Ticks: " + plan.estimatedDurationTicks() + "\n" +
                    "- Saved to: " + path.getFileName(), Color.GREEN, false);
        } catch (IllegalArgumentException e) {
            sender.fail("Invalid parameter: " + e.getMessage());
        } catch (IOException e) {
            sender.fail("Failed to persist player plan: " + e.getMessage());
        }
        return 1;
    }

    private int cmdRunPlayers(Sender sender, String flagsString) {
        if (isBusy(sender)) {
            return 0;
        }
        if (!platform.getPlayerLifecyclePort().isPresent()) {
            sender.fail("Player lifecycle is unsupported by this platform: " +
                            platform.getCapabilities().status(PlatformCapability.PLAYER_LIFECYCLE).reason());
            return 0;
        }
        String[] rawTokens = flagsString.trim().isEmpty() ? new String[0] : flagsString.split("\\s+");
        try {
            ExperimentSpec spec = FlagParser.parseBlockScopedSpec(rawTokens, 0, ScenarioId.PLAYERS,
                    (int) Math.floor(sender.x()), (int) Math.floor(sender.z()), 1);
            requireDimension(spec);
            checkpointService.clear();
            ExperimentPlan plan = playerPlanner.plan(spec);
            planStorage.savePlan(plan);
            checkpointService.configure(plan.spec(), platform);
            experimentService.start(plan);
            sender.tell("Started Player Experiment: " + plan.id() + " (" + spec.iterations() + " cycles, " +
                            spec.loginsPerCycle() + " logins/cycle)" + STARTED_HINT, Color.GOLD, true);
        } catch (IllegalArgumentException e) {
            sender.fail("Invalid parameter: " + e.getMessage());
        } catch (Exception e) {
            sender.fail("Failed to start player experiment: " + e.getMessage());
        }
        return 1;
    }

    private int cmdPlanEntities(Sender sender, String flagsString) {
        String[] rawTokens = flagsString.trim().isEmpty() ? new String[0] : flagsString.split("\\s+");
        try {
            ExperimentSpec spec = FlagParser.parseBlockScopedSpec(rawTokens, 0, ScenarioId.ENTITIES,
                    (int) Math.floor(sender.x()), (int) Math.floor(sender.z()), 4);
            requireDimension(spec);

            List<String> available = platform.getAvailableEntityTypes();
            ExperimentPlan plan = entityPlanner.plan(spec, available);
            Path path = planStorage.savePlan(plan);
            sender.tell("Entity Plan Created: " + plan.id() + "\n" +
                    "- Operations: " + plan.totalOperations() + "\n" +
                    "- Estimated Ticks: " + plan.estimatedDurationTicks() + "\n" +
                    "- Saved to: " + path.getFileName(), Color.GREEN, false);
        } catch (IllegalArgumentException e) {
            sender.fail("Invalid parameter: " + e.getMessage());
        } catch (IOException e) {
            sender.fail("Failed to persist entity plan: " + e.getMessage());
        }
        return 1;
    }

    private int cmdRunEntities(Sender sender, String flagsString) {
        if (isBusy(sender)) {
            return 0;
        }

        String[] rawTokens = flagsString.trim().isEmpty() ? new String[0] : flagsString.split("\\s+");
        try {
            ExperimentSpec spec = FlagParser.parseBlockScopedSpec(rawTokens, 0, ScenarioId.ENTITIES,
                    (int) Math.floor(sender.x()), (int) Math.floor(sender.z()), 4);
            requireDimension(spec);

            checkpointService.clear();
            List<String> available = platform.getAvailableEntityTypes();
            ExperimentPlan plan = entityPlanner.plan(spec, available);
            planStorage.savePlan(plan);
            checkpointService.configure(plan.spec(), platform);
            experimentService.start(plan);
            sender.tell("Started Entity Experiment: " + plan.id() + " (" + spec.iterations() + " cycles, " + spec.batchSize() + " entities/batch)" + STARTED_HINT, Color.GOLD, true);
        } catch (IllegalArgumentException e) {
            sender.fail("Invalid parameter: " + e.getMessage());
        } catch (Exception e) {
            sender.fail("Failed to start entity experiment: " + e.getMessage());
        }
        return 1;
    }

    private int cmdPlanBlockEntities(Sender sender, String flagsString) {
        String[] rawTokens = flagsString.trim().isEmpty() ? new String[0] : flagsString.split("\\s+");
        try {
            ExperimentSpec spec = FlagParser.parseBlockScopedSpec(rawTokens, 0, ScenarioId.BLOCK_ENTITIES,
                    (int) Math.floor(sender.x()), (int) Math.floor(sender.z()), 1);
            requireDimension(spec);

            List<String> available = platform.getAvailableBlockEntityTypes();
            ExperimentPlan plan = blockEntityPlanner.plan(spec, available);
            Path path = planStorage.savePlan(plan);
            sender.tell("Block Entity Plan Created: " + plan.id() + "\n" +
                    "- Operations: " + plan.totalOperations() + "\n" +
                    "- Estimated Ticks: " + plan.estimatedDurationTicks() + "\n" +
                    "- Saved to: " + path.getFileName(), Color.GREEN, false);
        } catch (IllegalArgumentException e) {
            sender.fail("Invalid parameter: " + e.getMessage());
        } catch (IOException e) {
            sender.fail("Failed to persist block entity plan: " + e.getMessage());
        }
        return 1;
    }

    private int cmdRunBlockEntities(Sender sender, String flagsString) {
        if (isBusy(sender)) {
            return 0;
        }

        String[] rawTokens = flagsString.trim().isEmpty() ? new String[0] : flagsString.split("\\s+");
        try {
            ExperimentSpec spec = FlagParser.parseBlockScopedSpec(rawTokens, 0, ScenarioId.BLOCK_ENTITIES,
                    (int) Math.floor(sender.x()), (int) Math.floor(sender.z()), 1);
            requireDimension(spec);

            checkpointService.clear();
            List<String> available = platform.getAvailableBlockEntityTypes();
            ExperimentPlan plan = blockEntityPlanner.plan(spec, available);
            planStorage.savePlan(plan);
            checkpointService.configure(plan.spec(), platform);
            experimentService.start(plan);
            sender.tell("Started Block Entity Experiment: " + plan.id() + " (" + spec.iterations() + " cycles, " + spec.batchSize() + " block entities/batch)" + STARTED_HINT, Color.GOLD, true);
        } catch (IllegalArgumentException e) {
            sender.fail("Invalid parameter: " + e.getMessage());
        } catch (Exception e) {
            sender.fail("Failed to start block entity experiment: " + e.getMessage());
        }
        return 1;
    }

    private int cmdReplay(Sender sender, String target) {
        if (isBusy(sender)) {
            return 0;
        }
        try {
            checkpointService.clear();
            ScenarioExecutor executor = replayService.replay(target);
            checkpointService.configure(executor.getPlan().spec(), platform);
            sender.tell("Replaying plan: " + executor.getPlan().id(), Color.GOLD, true);
        } catch (Exception e) {
            sender.fail("Replay failed: " + e.getMessage());
        }
        return 1;
    }

    private int cmdRerun(Sender sender, String target) {
        if (isBusy(sender)) {
            return 0;
        }
        try {
            checkpointService.clear();
            ScenarioExecutor executor = replayService.rerun(target);
            checkpointService.configure(executor.getPlan().spec(), platform);
            sender.tell("Rerunning spec for: " + executor.getPlan().id(), Color.GOLD, true);
        } catch (Exception e) {
            sender.fail("Rerun failed: " + e.getMessage());
        }
        return 1;
    }

    private int cmdReportList(Sender sender) {
        try {
            List<String> reports = reportService.listReportIds();
            if (reports.isEmpty()) {
                sender.tell("No reports found.", Color.GRAY, false);
            } else {
                sender.tell("Saved Reports (" + reports.size() + "):\n- " +
                        String.join("\n- ", reports.stream().limit(10).collect(Collectors.toList())), Color.YELLOW, false);
            }
        } catch (IOException e) {
            sender.fail("Error listing reports: " + e.getMessage());
        }
        return 1;
    }

    private int cmdReportShow(Sender sender, String target) {
        try {
            Optional<ExperimentReport> repOpt = "last".equalsIgnoreCase(target) ?
                    reportService.loadLatestReport() : reportService.loadReport(ExperimentId.of(target));
            if (!repOpt.isPresent()) {
                sender.fail("Report not found: " + target);
            } else {
                String summary = reportService.formatSummary(repOpt.get());
                sender.tell(summary, Color.YELLOW, false);
            }
        } catch (IllegalArgumentException e) {
            sender.fail(e.getMessage());
        } catch (IOException e) {
            sender.fail("Error loading report: " + e.getMessage());
        }
        return 1;
    }

    private int cmdReportExport(Sender sender, String target) {
        cmdReportShow(sender, target);
        return 1;
    }

    private int cmdReportDiff(Sender sender, String targetA, String targetB) {
        try {
            Optional<ExperimentReport> repA = "last".equalsIgnoreCase(targetA) ?
                    reportService.loadLatestReport() : reportService.loadReport(ExperimentId.of(targetA));
            Optional<ExperimentReport> repB = "last".equalsIgnoreCase(targetB) ?
                    reportService.loadLatestReport() : reportService.loadReport(ExperimentId.of(targetB));

            if (!repA.isPresent()) {
                sender.fail("Report A not found: " + targetA);
                return 0;
            }
            if (!repB.isPresent()) {
                sender.fail("Report B not found: " + targetB);
                return 0;
            }

            ReportDiff diff = ReportDiffer.diff(repA.get(), repB.get());
            sender.tell("--- Report Diff (" + diff.runA().value() + " vs " + diff.runB().value() + ") ---\n" +
                    "Environment: " + diff.environmentComparison() + "\n" +
                    String.format(Locale.ROOT, "Initial Heap: %.2f MB -> %.2f MB\n",
                            diff.initialHeapA() / (1024.0 * 1024.0), diff.initialHeapB() / (1024.0 * 1024.0)) +
                    String.format(Locale.ROOT, "Final Heap:   %.2f MB -> %.2f MB\n",
                            diff.finalHeapA() / (1024.0 * 1024.0), diff.finalHeapB() / (1024.0 * 1024.0)) +
                    String.format(Locale.ROOT, "Net Delta:    %+.2f MB vs %+.2f MB (Diff: %+.2f MB)\n",
                            diff.netDeltaA() / (1024.0 * 1024.0), diff.netDeltaB() / (1024.0 * 1024.0), diff.netDeltaDiffMb()) +
                    String.format(Locale.ROOT, "Retained Slope: %+.2f MB/cyc vs %+.2f MB/cyc (Diff: %+.2f MB/cyc)\n",
                            diff.slopeA() / (1024.0 * 1024.0), diff.slopeB() / (1024.0 * 1024.0), diff.slopeDiffMb()) +
                    String.format(Locale.ROOT, "R²: %.3f vs %.3f (Diff: %+.3f)\n",
                            diff.rSquaredA(), diff.rSquaredB(), diff.rSquaredDifference()) +
                    "Classification: " + diff.classificationA() + " -> " + diff.classificationB() +
                    (diff.classificationChanged() ? " (CHANGED)" : "") +
                    (diff.warnings().isEmpty() ? "" : "\nWarnings: " + String.join("; ", diff.warnings())), Color.AQUA, false);
        } catch (IOException e) {
            sender.fail("Error reading reports: " + e.getMessage());
        }
        return 1;
    }

    private int cmdCheckpointDiagnostics(Sender sender) {
        cmdCheckpoint(sender);
        if (!histogramCollector.isSupported()) {
            sender.tell("Diagnostics: Histogram capture unsupported on this JVM.", Color.GRAY, false);
            return 1;
        }
        Optional<ClassHistogram> hist = histogramCollector.capture(5);
        if (hist.isPresent() && !hist.get().entries().isEmpty()) {
            StringBuilder sb = new StringBuilder("Top 5 Classes:\n");
            for (ClassHistogramEntry e : hist.get().entries()) {
                sb.append(String.format(Locale.ROOT, "- #%d %s: %d (%.2f MB)\n",
                        e.rank(), e.className(), e.instances(), e.bytesMb()));
            }
            sender.tell(sb.toString(), Color.GOLD, false);
        }
        return 1;
    }

    private int cmdDiagnosticsHistogram(Sender sender) {
        if (!histogramCollector.isSupported()) {
            sender.fail("Class histogram capture is not supported on this JVM.");
            return 0;
        }
        sender.tell("Capturing JVM class histogram...", Color.GRAY, false);
        Optional<ClassHistogram> histOpt = histogramCollector.capture(10);
        if (!histOpt.isPresent() || histOpt.get().entries().isEmpty()) {
            sender.fail("Failed to capture class histogram.");
            return 0;
        }
        ClassHistogram hist = histOpt.get();
        StringBuilder sb = new StringBuilder("--- JVM Class Histogram Top 10 ---\n");
        for (ClassHistogramEntry entry : hist.entries()) {
            sb.append(String.format(Locale.ROOT, "#%d %s: %d instances (%.2f MB)\n",
                    entry.rank(), entry.className(), entry.instances(), entry.bytesMb()));
        }
        sb.append(String.format(Locale.ROOT, "Total: %d instances, %.2f MB",
                hist.totalInstances(), hist.totalBytes() / (1024.0 * 1024.0)));
        sender.tell(sb.toString(), Color.GOLD, false);
        return 1;
    }

    private int cmdDiagnosticsHeapdump(Sender sender) {
        if (!heapDumpService.isSupported()) {
            sender.fail("Heap dumping is not supported on this JVM (HotSpotDiagnosticMXBean missing).");
            return 0;
        }
        Path dumpDir = Paths.get("heaphammer", "reports", "heapdumps");
        String filename = "manual-" + System.currentTimeMillis() + ".hprof";
        sender.tell("Triggering async heap dump to " + filename + " (Warning: temporary STW pause possible)...", Color.RED, true);
        heapDumpService.dumpHeapAsync(dumpDir, filename, true)
                .thenAccept(path -> LOGGER.info("Manual heap dump written to {}", path))
                .exceptionally(ex -> {
                    LOGGER.error("Manual heap dump failed", ex);
                    return null;
                });
        return 1;
    }

    private int cmdDiagnosticsJfrStart(Sender sender) {
        if (!JfrTrigger.isAvailable()) {
            sender.fail("Java Flight Recorder is not available on this JVM.");
            return 0;
        }
        boolean started = jfrTrigger.start("HeapHammer-Manual-" + System.currentTimeMillis());
        if (started) {
            sender.tell("JFR recording started.", Color.GREEN, true);
        } else {
            sender.fail("Failed to start JFR recording (may already be active).");
        }
        return 1;
    }

    private int cmdDiagnosticsJfrStop(Sender sender) {
        if (!jfrTrigger.isRecording()) {
            sender.fail("No active JFR recording.");
            return 0;
        }
        jfrTrigger.stop();
        sender.tell("JFR recording stopped.", Color.YELLOW, true);
        return 1;
    }

    private int cmdDiagnosticsJfrDump(Sender sender) {
        if (!jfrTrigger.isRecording()) {
            sender.fail("No active JFR recording to dump.");
            return 0;
        }
        Path dir = Paths.get("heaphammer", "reports", "jfr");
        Path dumped = jfrTrigger.dump(dir, "manual-" + System.currentTimeMillis());
        if (dumped != null) {
            sender.tell("Dumped JFR to: " + dumped, Color.GOLD, true);
        } else {
            sender.fail("Failed to dump JFR recording.");
        }
        return 1;
    }

    private int cmdInspectMods(Sender sender) {
        EnvironmentFingerprint env = platform.captureFingerprint();
        sender.tell(
                "Installed Mods (" + env.installedMods().size() + "):\n" +
                "Hash: " + env.modpackHash() + "\n" +
                String.join(", ", env.installedMods().keySet().stream().limit(15).collect(Collectors.toList())) + "...", Color.AQUA, false);
        return 1;
    }

    private int cmdConfigShow(Sender sender) {
        com.dwurdy.heaphammer.infrastructure.config.HeapHammerConfig cfg =
                com.dwurdy.heaphammer.infrastructure.config.ConfigManager.getActiveConfig();
        StringBuilder sb = new StringBuilder("=== HeapHammer Configuration ===\n");
        sb.append("- Max Radius: ").append(cfg.getMaxRadius()).append(" chunks\n");
        sb.append("- Max Iterations: ").append(cfg.getMaxIterations()).append("\n");
        sb.append("- Max Batch Size: ").append(cfg.getMaxBatchSize()).append("\n");
        sb.append("- Max Warmup: ").append(cfg.getMaxWarmupIterations()).append("\n");
        sb.append("- Max Hold/Settle: ").append(cfg.getMaxHoldTicks()).append(" / ").append(cfg.getMaxSettleTicks()).append(" ticks\n");
        sb.append("- Max Ops/Tick: ").append(cfg.getMaxOperationsPerTick()).append(" ops (max ").append(cfg.getMaxMillisPerTick()).append(" ms)\n");
        sb.append("- Circuit Breaker: ").append(cfg.isCircuitBreakerEnabled() ? "ENABLED (min free " + cfg.getMinFreeMemoryMb() + " MB)" : "DISABLED").append("\n");
        sb.append("- Auto Cleanup on Startup: ").append(cfg.isAutoCleanupOnStartup() ? "YES" : "NO");
        sender.tell(sb.toString(), Color.AQUA, false);
        return 1;
    }

    private int cmdConfigReload(Sender sender) {
        com.dwurdy.heaphammer.infrastructure.config.ConfigManager.reload();
        sender.tell("HeapHammer configuration reloaded successfully from disk.", Color.GREEN, true);
        return 1;
    }

    private void onExperimentFinished(ScenarioExecutor executor) {
        ExperimentPlan plan = executor.getPlan();
        EnvironmentFingerprint env = platform.captureFingerprint();
        WorkloadTally tally = executor.getTally();
        boolean heapCollected = checkpointService.isHeapCollectedAtEveryCheckpoint();
        reportPending = true;
        checkpointService.awaitDiagnostics().thenAccept(evidence -> {
            List<Checkpoint> cps = checkpointService.getCheckpoints();
            DetectionResult detection = trendAnalyzer.analyze(plan.spec(), cps, evidence, heapCollected);
            List<String> warnings = new ArrayList<>(evidence.warnings());
            if (tally != null) {
                warnings.addAll(tally.warnings());
                if (tally.getSucceeded() == 0) {
                    detection = TrendAnalyzer.nothingExercised(detection);
                }
            }
            String canonical = ReportService.buildCanonicalCommand(plan.spec());
            ExperimentReport report = new ExperimentReport(
                    plan.id(),
                    plan.createdAtEpochMs(),
                    System.currentTimeMillis(),
                    executor.getStateMachine().getState().name(),
                    plan.spec(),
                    env,
                    cps,
                    detection,
                    DiagnosticRefs.EMPTY,
                    evidence,
                    canonical,
                    warnings
            );

            try {
                Path path = reportService.saveReport(report);
                LOGGER.info("Report saved successfully: {}", path.toAbsolutePath());
            } catch (IOException e) {
                LOGGER.error("Failed to save experiment report", e);
            }
            for (String line : ReportService.formatVerdict(report)) {
                LOGGER.info(line);
                platform.tellOperators(line);
            }
        }).exceptionally(error -> {
            LOGGER.error("Asynchronous diagnostic capture failed; report not written", error);
            return null;
        }).whenComplete((ignored, error) -> reportPending = false);
    }
}
