package com.dwurdy.heaphammer;

import com.dwurdy.heaphammer.application.ExperimentService;
import com.dwurdy.heaphammer.application.ReplayService;
import com.dwurdy.heaphammer.command.ForgeHeapHammerCommands;
import com.dwurdy.heaphammer.detection.CleanupValidator;
import com.dwurdy.heaphammer.infrastructure.config.ConfigManager;
import com.dwurdy.heaphammer.infrastructure.config.HeapHammerConfig;
import com.dwurdy.heaphammer.metrics.CheckpointService;
import com.dwurdy.heaphammer.metrics.JvmMetricsCollector;
import com.dwurdy.heaphammer.metrics.MinecraftMetricsCollector;
import com.dwurdy.heaphammer.platform.forge.DirectForgePlatformAdapter;
import com.dwurdy.heaphammer.platform.forge.DirectForgeTicketBridge;
import com.dwurdy.heaphammer.platform.forge.ForgeChunkTicketManager;
import com.dwurdy.heaphammer.report.PlanStorage;
import com.dwurdy.heaphammer.report.ReportService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.event.server.FMLServerStartedEvent;
import net.minecraftforge.fml.event.server.FMLServerStartingEvent;
import net.minecraftforge.fml.event.server.FMLServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.nio.file.Paths;

/**
 * MinecraftForge 1.17-1.20.1 entry point. Mirrors the Fabric {@code HeapHammer}
 * initializer, wiring the shared domain services onto the Forge game event bus.
 */
@Mod(HeapHammerForge.MOD_ID)
public class HeapHammerForge {
	public static final String MOD_ID = "heaphammer";
	public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

	private volatile MinecraftServer currentServer = null;

	private final DirectForgePlatformAdapter platform;
	private final ExperimentService experimentService;
	private final CheckpointService checkpointService;
	private final PlanStorage planStorage;
	private final ReportService reportService;
	private final ReplayService replayService;
	private final ForgeHeapHammerCommands commands;

	public HeapHammerForge() {
		LOGGER.info("Initializing HeapHammer (com.dwurdy.heaphammer, Forge)...");

		// Load or generate configuration from config/heaphammer.json
		ConfigManager.load(Paths.get(HeapHammerConfig.DEFAULT_CONFIG_PATH));

		DirectForgeTicketBridge bridge = new DirectForgeTicketBridge(() -> currentServer);
		ForgeChunkTicketManager ticketManager = new ForgeChunkTicketManager(bridge);
		this.platform = new DirectForgePlatformAdapter(ticketManager, () -> currentServer);
		this.experimentService = new ExperimentService(platform);

		JvmMetricsCollector jvmMetrics = new JvmMetricsCollector();
		MinecraftMetricsCollector mcMetrics = new MinecraftMetricsCollector(platform);
		CleanupValidator cleanupValidator = new CleanupValidator(platform);

		this.checkpointService = new CheckpointService(jvmMetrics, mcMetrics, cleanupValidator);
		this.planStorage = new PlanStorage(Paths.get("heaphammer"));
		this.reportService = new ReportService(Paths.get("heaphammer"));
		this.replayService = new ReplayService(experimentService, planStorage, reportService);

		this.commands = new ForgeHeapHammerCommands(
				platform,
				experimentService,
				checkpointService,
				planStorage,
				reportService,
				replayService
		);

		IEventBus gameBus = MinecraftForge.EVENT_BUS;

		gameBus.addListener((FMLServerStartingEvent event) -> {
			currentServer = event.getServer();
			platform.setServerReady(true);
		});

		gameBus.addListener((FMLServerStartedEvent event) -> {
			boolean autoCleanup = ConfigManager.getActiveConfig().isAutoCleanupOnStartup();
			if (autoCleanup || experimentService.getRecoveryJournal().hasInterruptedRun()) {
				LOGGER.info("Executing startup failure recovery and orphaned test state sweep...");
				int cleaned = experimentService.getRecoveryJournal().recoverIfInterrupted(platform);
				if (cleaned > 0) {
					LOGGER.info("Startup recovery successfully cleaned up {} leftover test objects.", cleaned);
				}
			}
		});

		// Mobs of a run that a server crash cut short come back with their chunk, which can be long
		// after startup. Keep them out of the world.
		gameBus.addListener((EntityJoinWorldEvent event) -> {
			if (!event.getWorld().isClientSide()
					&& event.getEntity().getTags().contains(DirectForgePlatformAdapter.TEST_ENTITY_TAG)
					&& !experimentService.isExperimentActive()
					&& ConfigManager.getActiveConfig().isAutoCleanupOnStartup()) {
				event.setCanceled(true);
				LOGGER.info("Removed test mob {} left over from an interrupted run.", event.getEntity().getUUID());
			}
		});

		gameBus.addListener((ChunkEvent.Unload event) -> {
			if (!event.getWorld().isClientSide() && event.getChunk() instanceof Chunk) {
				platform.onChunkUnload(event.getChunk());
			}
		});

		gameBus.addListener((FMLServerStoppingEvent event) -> {
			if (currentServer == event.getServer()) {
				experimentService.stop("Server stopping");
				platform.getChunkTicketManager().releaseAllTickets();
				platform.setServerReady(false);
				currentServer = null;
			}
		});

		gameBus.addListener((TickEvent.ServerTickEvent event) -> {
			if (event.phase == TickEvent.Phase.END) {
				platform.onServerTick();
			}
		});

		gameBus.addListener((RegisterCommandsEvent event) -> commands.register(event.getDispatcher()));

		LOGGER.info("HeapHammer commands and lifecycle registered successfully (Forge).");
	}
}
