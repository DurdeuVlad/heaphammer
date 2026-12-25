package com.dwurdy.heaphammer.platform.fabric;

import com.dwurdy.heaphammer.command.CommandPermissions;
import com.dwurdy.heaphammer.domain.EnvironmentFingerprint;
import com.dwurdy.heaphammer.domain.PlatformCapabilities;
import com.dwurdy.heaphammer.domain.PlatformCapability;
import com.dwurdy.heaphammer.diagnostics.EventMetricsCounter;
import com.dwurdy.heaphammer.diagnostics.RetentionTracker;
import com.dwurdy.heaphammer.infrastructure.worldstore.AnvilWorldStoreScanner;
import com.dwurdy.heaphammer.platform.ChunkTicketManager;
import com.dwurdy.heaphammer.platform.EntityLifecyclePort;
import com.dwurdy.heaphammer.platform.EventMetricsPort;
import com.dwurdy.heaphammer.platform.PlatformAdapter;
import com.dwurdy.heaphammer.platform.PlayerLifecyclePort;
import com.dwurdy.heaphammer.platform.RetentionObservationPort;
import com.dwurdy.heaphammer.platform.WorldStoreMetricsPort;
import com.google.common.collect.Iterables;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.Util;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.Tag;
import net.minecraft.world.level.Level;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;


/**
 * Platform adapter implementing Minecraft 1.21.1 and Fabric Loader integration.
 */
public class FabricPlatformAdapter implements PlatformAdapter {
    private final Supplier<MinecraftServer> serverSupplier;
    private final FabricChunkTicketManager ticketManager;
    private final List<Consumer<Long>> tickListeners = new CopyOnWriteArrayList<>();
    private final FabricPlayerLifecyclePort playerLifecyclePort;
    private final FabricEntityLifecyclePort entityLifecyclePort;
    private final EventMetricsCounter eventMetrics = new EventMetricsCounter();
    private volatile RetentionTracker retentionTracker;
    private final AtomicLong chunkUnloads = new AtomicLong();
    private long serverTickCounter = 0;

    public FabricPlatformAdapter(Supplier<MinecraftServer> serverSupplier) {
        this.serverSupplier = Objects.requireNonNull(serverSupplier, "serverSupplier must not be null");
        this.ticketManager = new FabricChunkTicketManager(serverSupplier);
        this.playerLifecyclePort = new FabricPlayerLifecyclePort(serverSupplier);
        this.entityLifecyclePort = new FabricEntityLifecyclePort(serverSupplier);
        eventMetrics.recordRegistration("fabric:ServerTickEvents.END_SERVER_TICK");

        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            chunkUnloads.incrementAndGet();
            observe(RetentionObservationPort.UNLOADED_CHUNK, chunk);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server == serverSupplier.get()) {
                serverTickCounter++;
                eventMetrics.recordDispatch("fabric:ServerTickEvents.END_SERVER_TICK");
                for (Consumer<Long> listener : tickListeners) {
                    try {
                        listener.accept(serverTickCounter);
                    } catch (Exception e) {
                        // Suppress listener failure from crashing the server tick
                    }
                }
            }
        });
    }

    @Override
    public ChunkTicketManager getChunkTicketManager() {
        return ticketManager;
    }

    @Override
    public EnvironmentFingerprint captureFingerprint() {
        String heapHammerVersion = FabricLoader.getInstance()
                .getModContainer("heaphammer")
                .map(m -> m.getMetadata().getVersion().getFriendlyString())
                .orElse("1.1.1");

        String mcVersion = FabricLoader.getInstance()
                .getModContainer("minecraft")
                .map(m -> m.getMetadata().getVersion().getFriendlyString())
                .orElse("1.21.1");

        String loaderVersion = FabricLoader.getInstance()
                .getModContainer("fabricloader")
                .map(m -> m.getMetadata().getVersion().getFriendlyString())
                .orElse("0.19.5");

        String javaVersion = System.getProperty("java.version", "21");

        MinecraftServer server = serverSupplier.get();
        long worldSeed = 0L;
        if (server != null && server.getWorldData() != null && server.getWorldData().worldGenSettings() != null) {
            worldSeed = server.getWorldData().worldGenSettings().seed();
        }

        Map<String, String> mods = new TreeMap<>();
        for (ModContainer container : FabricLoader.getInstance().getAllMods()) {
            mods.put(container.getMetadata().getId(), container.getMetadata().getVersion().getFriendlyString());
        }

        String modpackHash = Integer.toHexString(mods.hashCode());

        return new EnvironmentFingerprint(
                heapHammerVersion,
                mcVersion,
                loaderVersion,
                javaVersion,
                worldSeed,
                modpackHash,
                mods
        );
    }

    @Override
    public int getLoadedChunkCount(String dimension) {
        ServerLevel level = getLevel(dimension);
        return level != null ? level.getChunkSource().getLoadedChunksCount() : 0;
    }

    @Override
    public boolean isChunkLoaded(String dimension, int chunkX, int chunkZ) {
        ServerLevel level = getLevel(dimension);
        return level == null || level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }

    @Override
    public void keepDimensionTicking(String dimension) {
        ServerLevel level = getLevel(dimension);
        if (level != null) level.resetEmptyTime();
    }

    @Override
    public long getChunkUnloadCount() {
        return chunkUnloads.get();
    }

    @Override
    public int getTotalLoadedChunkCount() {
        MinecraftServer server = serverSupplier.get();
        if (server == null) return 0;
        int total = 0;
        for (ServerLevel level : server.getAllLevels()) {
            total += level.getChunkSource().getLoadedChunksCount();
        }
        return total;
    }

    @Override
    public int getActiveEntityCount(String dimension) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return 0;
        return Iterables.size(level.getAllEntities());
    }

    @Override
    public boolean isDimensionAvailable(String dimension) {
        return getLevel(dimension) != null;
    }

    @Override
    public void registerServerTickHook(Consumer<Long> tickConsumer) {
        tickListeners.add(Objects.requireNonNull(tickConsumer, "tickConsumer must not be null"));
    }

    @Override
    public boolean isServerReady() {
        MinecraftServer server = serverSupplier.get();
        return server != null && server.isRunning();
    }

    @Override
    public void tellOperators(String message) {
        MinecraftServer server = serverSupplier.get();
        if (server == null) return;
        server.execute(() -> {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (CommandPermissions.check(player.createCommandSourceStack(), CommandPermissions.PERM_USE)) {
                    player.sendMessage(new TextComponent(message).withStyle(ChatFormatting.GOLD), Util.NIL_UUID);
                }
            }
        });
    }

    @Override
    public PlatformCapabilities getCapabilities() {
        return PlatformCapabilities.builder()
                .supported(PlatformCapability.PLAYER_LIFECYCLE)
                .supported(PlatformCapability.PERSISTENT_ENTITIES)
                .unsupported(PlatformCapability.UNTICKED_CHUNKS, "Fabric 1.16.5 has no stable public per-entity unticked-chunk contract")
                .supported(PlatformCapability.HISTOGRAM)
                .supported(PlatformCapability.RETENTION)
                .supported(PlatformCapability.WORLD_STORE)
                .supported(PlatformCapability.EVENT_METRICS)
                .supported(PlatformCapability.SOAK)
                .build();
    }

    @Override
    public java.util.Optional<PlayerLifecyclePort> getPlayerLifecyclePort() {
        return java.util.Optional.of(playerLifecyclePort);
    }

    @Override
    public java.util.Optional<EntityLifecyclePort> getEntityLifecyclePort() {
        return java.util.Optional.of(entityLifecyclePort);
    }

    @Override
    public java.util.Optional<WorldStoreMetricsPort> getWorldStoreMetricsPort() {
        return java.util.Optional.of(() -> {
            MinecraftServer server = serverSupplier.get();
            return server == null ? com.dwurdy.heaphammer.diagnostics.WorldStoreSnapshot.empty()
                    : new AnvilWorldStoreScanner(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)).capture();
        });
    }

    @Override
    public java.util.Optional<EventMetricsPort> getEventMetricsPort() {
        return java.util.Optional.of(eventMetrics);
    }

    @Override
    public java.util.Optional<RetentionObservationPort> getRetentionObservationPort() {
        return java.util.Optional.of(tracker -> {
            playerLifecyclePort.attach(tracker);
            entityLifecyclePort.attach(tracker);
            retentionTracker = tracker;
        });
    }

    public static final String TEST_ENTITY_TAG = "heaphammer:test";
    private static final ResourceLocation COMMON_BOSSES = new ResourceLocation("c", "bosses");
    private static final ResourceLocation FORGE_BOSSES = new ResourceLocation("forge", "bosses");
    private final Map<String, Set<UUID>> testEntitiesByDimension = new ConcurrentHashMap<>();
    // Position -> block we placed there. Block is a registry singleton, so holding it is not a
    // world reference; it lets removal skip a position whose block changed since placement.
    private final Map<String, Map<BlockPos, Block>> testBlockEntitiesByDimension = new ConcurrentHashMap<>();

    @Override
    public List<String> getAvailableEntityTypes() {
        List<String> types = new ArrayList<>();
        // Not SpawnEggItem.byId: Minecraft 1.16.5 leaves that method out of the dedicated server.
        Set<EntityType<?>> typesWithEgg = new HashSet<>();
        for (SpawnEggItem egg : SpawnEggItem.eggs()) typesWithEgg.add(egg.getType(null));
        for (ResourceLocation key : Registry.ENTITY_TYPE.keySet()) {
            EntityType<?> type = Registry.ENTITY_TYPE.get(key);
            // Only living mobs: a spawn egg is the registry's own marker for "a mob a player
            // may place". This drops projectiles, dropped items, vehicles, lightning, primed TNT,
            // falling blocks and display entities, which either remove themselves, alter the
            // world, or are not the churn this workload measures.
            // Water-only mobs are left out too: placed on land they suffocate during the hold,
            // and their death drops are entities HeapHammer never tracked.
            if (type != null && type.canSummon() && type != EntityType.PLAYER
                    && typesWithEgg.contains(type)
                    && SpawnPlacements.getPlacementType(type) != SpawnPlacements.Type.IN_WATER
                    && !isBoss(type)) {
                types.add(key.toString());
            }
        }
        Collections.sort(types);
        return types;
    }

    /**
     * Modded bosses join the vanilla ones the planner leaves out: they show boss bars to every
     * player and can change the world around them. Mods mark them with these shared tags.
     */
    private static boolean isBoss(EntityType<?> type) {
        return hasTag(type, COMMON_BOSSES) || hasTag(type, FORGE_BOSSES);
    }

    private static boolean hasTag(EntityType<?> type, ResourceLocation id) {
        Tag<EntityType<?>> tag = EntityTypeTags.getAllTags().getTag(id);
        return tag != null && tag.contains(type);
    }

    @Override
    public int getSurfaceY(String dimension, int x, int z) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return FALLBACK_SURFACE_Y;
        // getChunk loads the chunk if needed; Level#getHeight would return the bottom of the
        // world for an unloaded chunk.
        ChunkAccess chunk = level.getChunk(x >> 4, z >> 4);
        // Leaves count: below a tree the test block would have to replace them, which it refuses.
        return chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
    }

    @Override
    public UUID spawnEntity(String dimension, String entityTypeId, double x, double y, double z) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return null;

        ResourceLocation loc = ResourceLocation.tryParse(entityTypeId);
        if (loc == null) return null;

        EntityType<?> type = Registry.ENTITY_TYPE.get(loc);
        if (type == null || !type.canSummon() || type == EntityType.PLAYER) {
            return null;
        }

        Entity entity = type.create(level);
        if (entity == null) return null;

        entity.moveTo(x, y, z, 0.0f, 0.0f);
        if (entity instanceof Mob mob) {
            mob.setNoAi(true);
        }
        entity.addTag(TEST_ENTITY_TAG);

        boolean added = level.addFreshEntity(entity);
        if (!added) return null;

        UUID uuid = entity.getUUID();
        testEntitiesByDimension.computeIfAbsent(dimension, k -> ConcurrentHashMap.newKeySet()).add(uuid);
        observe(entity.getClass().getName(), entity);
        return uuid;
    }

    @Override
    public boolean removeEntity(String dimension, UUID entityUuid, String removeMode) {
        ServerLevel level = getLevel(dimension);
        if (level == null || entityUuid == null) return false;

        Set<UUID> set = testEntitiesByDimension.get(dimension);
        if (set != null) {
            set.remove(entityUuid);
        }

        Entity entity = level.getEntity(entityUuid);
        if (entity == null) return false;

        if ("KILL".equalsIgnoreCase(removeMode)) {
            entity.kill();
        } else {
            entity.remove();
        }
        return true;
    }

    @Override
    public int removeAllTestEntities(String dimension) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return 0;

        Set<UUID> set = testEntitiesByDimension.remove(dimension);
        if (set == null || set.isEmpty()) return 0;

        int count = 0;
        for (UUID uuid : set) {
            Entity entity = level.getEntity(uuid);
            if (entity != null) {
                entity.remove();
                count++;
            }
        }
        return count;
    }

    @Override
    public List<String> getAvailableBlockEntityTypes() {
        List<String> types = new ArrayList<>();
        for (ResourceLocation key : Registry.BLOCK_ENTITY_TYPE.keySet()) {
            types.add(key.toString());
        }
        Collections.sort(types);
        return types;
    }

    @Override
    public boolean placeBlockEntity(String dimension, String blockEntityTypeId, int x, int y, int z) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return false;

        ResourceLocation loc = ResourceLocation.tryParse(blockEntityTypeId);
        if (loc == null) return false;

        BlockEntityType<?> type = Registry.BLOCK_ENTITY_TYPE.get(loc);
        if (type == null) return false;

        BlockPos pos = new BlockPos(x, y, z);
        // Never overwrite terrain or builds: only fill air or replaceable plants/fluids.
        if (!level.getBlockState(pos).getMaterial().isReplaceable()) {
            return false;
        }

        // Find a block for this type that stays where it is put. Gravity blocks (suspicious
        // sand/gravel) fell away from the tracked position and blocks that cannot survive
        // there (floating signs, banners, comparators) popped off, so removal missed them and
        // /hh stop left them behind in 1.2.1.
        BlockState validState = null;
        for (Block block : Registry.BLOCK) {
            BlockState defaultState = block.defaultBlockState();
            if (type.isValid(block) && !(block instanceof FallingBlock)
                    && defaultState.canSurvive(level, pos)) {
                validState = defaultState;
                break;
            }
        }

        if (validState == null) {
            return false;
        }

        boolean placed = level.setBlockAndUpdate(pos, validState);
        if (placed) {
            testBlockEntitiesByDimension.computeIfAbsent(dimension, k -> new ConcurrentHashMap<>()).put(pos, validState.getBlock());
        }
        return placed;
    }

    @Override
    public boolean removeBlockEntity(String dimension, int x, int y, int z) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return false;

        BlockPos pos = new BlockPos(x, y, z);
        Map<BlockPos, Block> placed = testBlockEntitiesByDimension.get(dimension);
        Block expected = placed != null ? placed.remove(pos) : null;
        return clearTestBlock(level, pos, expected);
    }

    /**
     * Sets a test block position back to air. With a known placed block, only clears the
     * position while that block is still there. Without one (crash-journal recovery after a
     * restart), only clears it if it still holds a block entity.
     */
    private boolean clearTestBlock(ServerLevel level, BlockPos pos, Block expected) {
        BlockState current = level.getBlockState(pos);
        if (current.isAir()) {
            return false;
        }
        boolean ours = expected != null ? current.is(expected) : level.getBlockEntity(pos) != null;
        if (!ours) {
            return false;
        }
        BlockEntity blockEntity = level.getBlockEntity(pos);
        boolean cleared = level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        if (cleared && blockEntity != null) observe(blockEntity.getClass().getName(), blockEntity);
        return cleared;
    }

    /** Remembers, weakly, an object that must be gone after the next garbage collection. */
    private void observe(String className, Object value) {
        RetentionTracker tracker = retentionTracker;
        if (tracker != null) tracker.observe(className, value);
    }

    @Override
    public int removeAllTestBlockEntities(String dimension) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return 0;

        Map<BlockPos, Block> placed = testBlockEntitiesByDimension.remove(dimension);
        if (placed == null || placed.isEmpty()) return 0;

        int count = 0;
        for (Map.Entry<BlockPos, Block> entry : placed.entrySet()) {
            if (clearTestBlock(level, entry.getKey(), entry.getValue())) {
                count++;
            }
        }
        return count;
    }

    @Override
    public int cleanupOrphanedState() {
        int cleaned = 0;

        // 1. Release all chunk tickets
        ticketManager.releaseAllTickets();

        // 2. Revert any tracked block entities
        for (String dim : new ArrayList<>(testBlockEntitiesByDimension.keySet())) {
            cleaned += removeAllTestBlockEntities(dim);
        }

        // 3. Discard any tracked test entities
        for (String dim : new ArrayList<>(testEntitiesByDimension.keySet())) {
            cleaned += removeAllTestEntities(dim);
        }

        // 4. Sweep all server levels for any orphaned entity bearing TEST_ENTITY_TAG
        MinecraftServer server = serverSupplier.get();
        if (server != null) {
            for (ServerLevel level : server.getAllLevels()) {
                // Collected first: discarding while walking the live list throws, which made
                // /hh cleanup fail exactly when there was something to clean.
                List<Entity> leftovers = new ArrayList<>();
                for (Entity entity : level.getAllEntities()) {
                    if (entity != null && entity.getTags().contains(TEST_ENTITY_TAG)) {
                        leftovers.add(entity);
                    }
                }
                for (Entity entity : leftovers) {
                    entity.remove();
                    cleaned++;
                }
            }
        }

        // 5. Remove any test players that survived an interrupted lifecycle run.
        cleaned += playerLifecyclePort.cleanupTestPlayers();

        return cleaned;
    }

    private ServerLevel getLevel(String dimension) {
        MinecraftServer server = serverSupplier.get();
        if (server == null) return null;

        ResourceLocation loc = ResourceLocation.tryParse(dimension);
        if (loc == null) return null;

        ResourceKey<Level> key = ResourceKey.create(Registry.DIMENSION_REGISTRY, loc);
        return server.getLevel(key);
    }
}
