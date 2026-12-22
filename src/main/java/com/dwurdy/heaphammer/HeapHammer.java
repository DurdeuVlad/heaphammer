package com.dwurdy.heaphammer;

import com.dwurdy.heaphammer.application.ExperimentService;
import com.dwurdy.heaphammer.application.ReplayService;
import com.dwurdy.heaphammer.command.HeapHammerCommands;
import com.dwurdy.heaphammer.detection.CleanupValidator;
import com.dwurdy.heaphammer.metrics.CheckpointService;
import com.dwurdy.heaphammer.metrics.JvmMetricsCollector;
import com.dwurdy.heaphammer.metrics.MinecraftMetricsCollector;
import com.dwurdy.heaphammer.platform.fabric.FabricPlatformAdapter;
import com.dwurdy.heaphammer.report.PlanStorage;
import com.dwurdy.heaphammer.report.ReportService;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.nio.file.Paths;

public class HeapHammer implements ModInitializer {
	public static final String MOD_ID = "heaphammer";
	public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

	private static MinecraftServer currentServer = null;

	private FabricPlatformAdapter platform;
	private ExperimentService experimentService;
	private CheckpointService checkpointService;
	private PlanStorage planStorage;
	private ReportService reportService;
	private ReplayService replayService;
	private HeapHammerCommands commands;

	@Override
	public void onInitialize() {
		LOGGER.info("Initializing HeapHammer (com.dwurdy.heaphammer)...");

		// Load or generate configuration from config/heaphammer.json
		com.dwurdy.heaphammer.infrastructure.config.ConfigManager.load(
				java.nio.file.Paths.get(com.dwurdy.heaphammer.infrastructure.config.HeapHammerConfig.DEFAULT_CONFIG_PATH)
		);

		ServerLifecycleEvents.SERVER_STARTING.register(server -> {
			currentServer = server;
		});

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			if (experimentService != null && platform != null) {
				boolean autoCleanup = com.dwurdy.heaphammer.infrastructure.config.ConfigManager.getActiveConfig().isAutoCleanupOnStartup();
				if (autoCleanup || experimentService.getRecoveryJournal().hasInterruptedRun()) {
					LOGGER.info("Executing startup failure recovery and orphaned test state sweep...");
					int cleaned = experimentService.getRecoveryJournal().recoverIfInterrupted(platform);
					if (cleaned > 0) {
						LOGGER.info("Startup recovery successfully cleaned up {} leftover test objects.", cleaned);
					}
				}
			}
		});

		// Mobs of a run that a server crash cut short come back with their chunk, which can be long
		// after startup. Removed on the next tick, because the level is still adding them here.
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			if (entity.getTags().contains(FabricPlatformAdapter.TEST_ENTITY_TAG)
					&& experimentService != null && !experimentService.isExperimentActive()
					&& com.dwurdy.heaphammer.infrastructure.config.ConfigManager.getActiveConfig().isAutoCleanupOnStartup()) {
				MinecraftServer server = level.getServer();
				server.tell(new TickTask(server.getTickCount(), () -> {
					entity.discard();
					LOGGER.info("Removed test mob {} left over from an interrupted run.", entity.getUUID());
				}));
			}
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (currentServer == server) {
				if (experimentService != null) {
					experimentService.stop("Server stopping");
				}
				if (platform != null) {
					platform.getChunkTicketManager().releaseAllTickets();
				}
				currentServer = null;
			}
		});

		this.platform = new FabricPlatformAdapter(() -> currentServer);
		this.experimentService = new ExperimentService(platform);

		JvmMetricsCollector jvmMetrics = new JvmMetricsCollector();
		MinecraftMetricsCollector mcMetrics = new MinecraftMetricsCollector(platform);
		CleanupValidator cleanupValidator = new CleanupValidator(platform);

		this.checkpointService = new CheckpointService(jvmMetrics, mcMetrics, cleanupValidator);
		this.planStorage = new PlanStorage(Paths.get("heaphammer"));
		this.reportService = new ReportService(Paths.get("heaphammer"));
		this.replayService = new ReplayService(experimentService, planStorage, reportService);

		this.commands = new HeapHammerCommands(
				platform,
				experimentService,
				checkpointService,
				planStorage,
				reportService,
				replayService
		);

		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			commands.register(dispatcher);
		});

		LOGGER.info("HeapHammer commands and lifecycle registered successfully.");
	}

	public static ResourceLocation id(String path) {
		try {
			java.lang.reflect.Method m = ResourceLocation.class.getMethod("fromNamespaceAndPath", String.class, String.class);
			return (ResourceLocation) m.invoke(null, MOD_ID, path);
		} catch (ReflectiveOperationException ignored) {
			try {
				java.lang.reflect.Constructor<ResourceLocation> c = ResourceLocation.class.getConstructor(String.class, String.class);
				return c.newInstance(MOD_ID, path);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException("Cannot create ResourceLocation for " + MOD_ID + ":" + path, e);
			}
		}
	}
}
