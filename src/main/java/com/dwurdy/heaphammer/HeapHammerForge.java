package com.dwurdy.heaphammer;

import com.dwurdy.heaphammer.application.ExperimentService;
import com.dwurdy.heaphammer.application.ReplayService;
import com.dwurdy.heaphammer.command.LegacyHeapHammerCommands;
import com.dwurdy.heaphammer.detection.CleanupValidator;
import com.dwurdy.heaphammer.infrastructure.config.ConfigManager;
import com.dwurdy.heaphammer.infrastructure.config.HeapHammerConfig;
import com.dwurdy.heaphammer.metrics.CheckpointService;
import com.dwurdy.heaphammer.metrics.JvmMetricsCollector;
import com.dwurdy.heaphammer.metrics.MinecraftMetricsCollector;
import com.dwurdy.heaphammer.platform.forge.DirectForgePlatformAdapter;
import com.dwurdy.heaphammer.platform.forge.DirectForgeTicketBridge;
import com.dwurdy.heaphammer.platform.forge.ForgeChunkTicketManager;
import com.dwurdy.heaphammer.platform.forge.HhCommand1122;
import com.dwurdy.heaphammer.report.PlanStorage;
import com.dwurdy.heaphammer.report.ReportService;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.nio.file.Paths;

/** Forge 1.12.2 entry point: wires the shared services to the server's events and commands. */
// Without a version here Forge takes the one in mcmod.info, which the build fills in.
@Mod(modid = HeapHammerForge.MOD_ID, name = "HeapHammer", acceptableRemoteVersions = "*")
public class HeapHammerForge {
    public static final String MOD_ID = "heaphammer";
    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

    private DirectForgePlatformAdapter platform;
    private ExperimentService experimentService;
    private HhCommand1122 command;

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        LOGGER.info("Initializing HeapHammer (com.dwurdy.heaphammer, Forge)...");
        ConfigManager.load(Paths.get(HeapHammerConfig.DEFAULT_CONFIG_PATH));

        platform = new DirectForgePlatformAdapter(new ForgeChunkTicketManager(new DirectForgeTicketBridge(this)));
        experimentService = new ExperimentService(platform);
        CheckpointService checkpointService = new CheckpointService(new JvmMetricsCollector(),
                new MinecraftMetricsCollector(platform), new CleanupValidator(platform));
        PlanStorage planStorage = new PlanStorage(Paths.get("heaphammer"));
        ReportService reportService = new ReportService(Paths.get("heaphammer"));
        command = new HhCommand1122(new LegacyHeapHammerCommands(platform, experimentService, checkpointService,
                planStorage, reportService, new ReplayService(experimentService, planStorage, reportService)));

        MinecraftForge.EVENT_BUS.register(this);
        LOGGER.info("HeapHammer commands and lifecycle registered successfully (Forge).");
    }

    @Mod.EventHandler
    public void onServerStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(command);
    }

    @Mod.EventHandler
    public void onServerStarted(FMLServerStartedEvent event) {
        platform.setServerReady(true);
        if (ConfigManager.getActiveConfig().isAutoCleanupOnStartup()
                || experimentService.getRecoveryJournal().hasInterruptedRun()) {
            LOGGER.info("Executing startup failure recovery and orphaned test state sweep...");
            int cleaned = experimentService.getRecoveryJournal().recoverIfInterrupted(platform);
            if (cleaned > 0) {
                LOGGER.info("Startup recovery successfully cleaned up {} leftover test objects.", cleaned);
            }
        }
    }

    /** While the worlds still exist, so that test objects are not saved with them. */
    @Mod.EventHandler
    public void onServerStopping(FMLServerStoppingEvent event) {
        experimentService.stop("Server stopping");
        platform.getChunkTicketManager().releaseAllTickets();
        platform.setServerReady(false);
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            platform.onServerTick();
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (!event.getWorld().isRemote) {
            platform.onChunkUnload(event.getChunk());
        }
    }

    /**
     * Mobs of a run that a server crash cut short come back with their chunk, which can be long after
     * startup. Marked dead, they leave the world and the saved chunk on the next tick; cancelling the
     * event instead would keep them in the chunk file.
     */
    @SubscribeEvent
    public void onEntityJoin(EntityJoinWorldEvent event) {
        if (event.getWorld() instanceof WorldServer world
                && event.getEntity().getTags().contains(DirectForgePlatformAdapter.TEST_ENTITY_TAG)
                && !experimentService.isExperimentActive()
                && ConfigManager.getActiveConfig().isAutoCleanupOnStartup()) {
            event.getEntity().setDead();
            world.resetUpdateEntityTick();
            LOGGER.info("Removed test mob {} left over from an interrupted run.", event.getEntity().getUniqueID());
        }
    }
}
