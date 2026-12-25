package com.dwurdy.heaphammer.platform.neoforge;

import com.dwurdy.heaphammer.command.CommandPermissions;
import com.dwurdy.heaphammer.diagnostics.EventMetricsCounter;
import com.dwurdy.heaphammer.diagnostics.RetentionTracker;
import com.dwurdy.heaphammer.domain.EnvironmentFingerprint;
import com.dwurdy.heaphammer.domain.PlatformCapabilities;
import com.dwurdy.heaphammer.domain.PlatformCapability;
import com.dwurdy.heaphammer.infrastructure.worldstore.AnvilWorldStoreScanner;
import com.dwurdy.heaphammer.mixin.MinecraftServerAccessor;
import com.google.common.collect.Iterables;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Fallable;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Production NeoForge 26.x platform adapter backed by a live {@link MinecraftServer}.
 * Extends the headless {@link NeoForgePlatformAdapter} (kept as the unit-testable base)
 * and overrides every operation with real server behavior while preserving the
 * zero-leaked-reference invariant: only UUIDs, {@link BlockPos} values and packed
 * chunk keys are retained.
 */
public class DirectNeoForgePlatformAdapter extends NeoForgePlatformAdapter {
    public static final String TEST_ENTITY_TAG = "heaphammer:test";
    private static final TagKey<EntityType<?>> COMMON_BOSSES =
            TagKey.create(Registries.ENTITY_TYPE, Identifier.tryParse("c:bosses"));
    private static final TagKey<EntityType<?>> FORGE_BOSSES =
            TagKey.create(Registries.ENTITY_TYPE, Identifier.tryParse("forge:bosses"));

    private final Supplier<MinecraftServer> serverSupplier;
    private final Map<String, Set<UUID>> liveTestEntitiesByDimension = new ConcurrentHashMap<>();
    // Position -> block we placed there. Block is a registry singleton, so holding it is not a
    // world reference; it lets removal skip a position whose block changed since placement.
    private final Map<String, Map<BlockPos, Block>> liveTestBlockEntitiesByDimension = new ConcurrentHashMap<>();
    private final NeoForgePlayerLifecyclePort playerLifecyclePort;
    private final NeoForgeEntityLifecyclePort entityLifecyclePort;
    private final EventMetricsCounter eventMetrics = new EventMetricsCounter();
    private volatile RetentionTracker retentionTracker;
    private final AtomicLong chunkUnloads = new AtomicLong();

    public DirectNeoForgePlatformAdapter(NeoForgeChunkTicketManager ticketManager,
                                         Supplier<MinecraftServer> serverSupplier) {
        super(ticketManager);
        this.serverSupplier = Objects.requireNonNull(serverSupplier, "serverSupplier must not be null");
        this.playerLifecyclePort = new NeoForgePlayerLifecyclePort(serverSupplier);
        this.entityLifecyclePort = new NeoForgeEntityLifecyclePort(serverSupplier);
        eventMetrics.recordRegistration("neoforge:ServerTickEvent.Post");
    }

    @Override
    public boolean isChunkLoaded(String dimension, int chunkX, int chunkZ) {
        ServerLevel level = getLevel(dimension);
        return level == null || level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }

    @Override
    public void keepDimensionTicking(String dimension) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return;
        level.resetEmptyTime();
        ((MinecraftServerAccessor) level.getServer()).heaphammer$setEmptyTicks(0);
    }

    @Override
    public long getChunkUnloadCount() {
        return chunkUnloads.get();
    }

    /** Called for every chunk the server drops, so a mod that keeps it shows up in the census. */
    public void onChunkUnload(Object chunk) {
        chunkUnloads.incrementAndGet();
        observe(com.dwurdy.heaphammer.platform.RetentionObservationPort.UNLOADED_CHUNK, chunk);
    }

    @Override
    public void onServerTick() {
        eventMetrics.recordDispatch("neoforge:ServerTickEvent.Post");
        super.onServerTick();
    }

    @Override
    public PlatformCapabilities getCapabilities() {
        return PlatformCapabilities.builder()
                .supported(PlatformCapability.PLAYER_LIFECYCLE)
                .supported(PlatformCapability.PERSISTENT_ENTITIES)
                .unsupported(PlatformCapability.UNTICKED_CHUNKS, "NeoForge has no stable public per-entity unticked-chunk contract")
                .supported(PlatformCapability.HISTOGRAM)
                .supported(PlatformCapability.RETENTION)
                .supported(PlatformCapability.WORLD_STORE)
                .supported(PlatformCapability.EVENT_METRICS)
                .supported(PlatformCapability.SOAK)
                .build();
    }

    @Override
    public Optional<com.dwurdy.heaphammer.platform.PlayerLifecyclePort> getPlayerLifecyclePort() {
        return Optional.of(playerLifecyclePort);
    }

    @Override
    public Optional<com.dwurdy.heaphammer.platform.EntityLifecyclePort> getEntityLifecyclePort() {
        return Optional.of(entityLifecyclePort);
    }

    @Override
    public Optional<com.dwurdy.heaphammer.platform.WorldStoreMetricsPort> getWorldStoreMetricsPort() {
        return Optional.of(() -> {
            MinecraftServer server = serverSupplier.get();
            return server == null ? com.dwurdy.heaphammer.diagnostics.WorldStoreSnapshot.empty()
                    : new AnvilWorldStoreScanner(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)).capture();
        });
    }

    @Override
    public Optional<com.dwurdy.heaphammer.platform.EventMetricsPort> getEventMetricsPort() {
        return Optional.of(eventMetrics);
    }

    @Override
    public Optional<com.dwurdy.heaphammer.platform.RetentionObservationPort> getRetentionObservationPort() {
        return Optional.of(tracker -> {
            playerLifecyclePort.attach(tracker);
            entityLifecyclePort.attach(tracker);
            retentionTracker = tracker;
        });
    }

    @Override
    public EnvironmentFingerprint captureFingerprint() {
        String heapHammerVersion = modVersion("heaphammer", "1.1.1");
        String mcVersion = modVersion("minecraft", "unknown");
        String loaderVersion = "neoforge-" + modVersion("neoforge", "unknown");
        String javaVersion = System.getProperty("java.version", "unknown");

        MinecraftServer server = serverSupplier.get();
        long worldSeed = 0L;
        if (server != null && server.overworld() != null) {
            worldSeed = server.overworld().getSeed();
        }

        Map<String, String> mods = new TreeMap<>();
        ModList modList = ModList.get();
        if (modList != null) {
            for (net.neoforged.neoforgespi.language.IModInfo info : modList.getMods()) {
                mods.put(info.getModId(), info.getVersion().toString());
            }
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

    private static String modVersion(String modId, String fallback) {
        ModList modList = ModList.get();
        if (modList == null) return fallback;
        return modList.getModContainerById(modId)
                .map(c -> c.getModInfo().getVersion().toString())
                .orElse(fallback);
    }

    @Override
    public int getLoadedChunkCount(String dimension) {
        ServerLevel level = getLevel(dimension);
        return level != null ? level.getChunkSource().getLoadedChunksCount() : 0;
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
                    player.sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.GOLD));
                }
            }
        });
    }

    @Override
    public List<String> getAvailableEntityTypes() {
        List<String> types = new ArrayList<>();
        for (Identifier key : BuiltInRegistries.ENTITY_TYPE.keySet()) {
            EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getValue(key);
            // Only living mobs: a spawn egg is the registry's own marker for "a mob a player
            // may place". This drops projectiles, dropped items, vehicles, lightning, primed TNT,
            // falling blocks and display entities, which either remove themselves, alter the
            // world, or are not the churn this workload measures.
            // Water-only mobs are left out too: placed on land they suffocate during the hold,
            // and their death drops are entities HeapHammer never tracked.
            if (type != null && type.canSummon()
                    && SpawnEggItem.byId(type).isPresent()
                    && SpawnPlacements.getPlacementType(type) != SpawnPlacementTypes.IN_WATER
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
        return type.builtInRegistryHolder().is(COMMON_BOSSES)
                || type.builtInRegistryHolder().is(FORGE_BOSSES);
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

        Identifier loc = Identifier.tryParse(entityTypeId);
        if (loc == null) return null;

        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getValue(loc);
        if (type == null || !type.canSummon()) {
            return null;
        }

        Entity entity = type.create(level, EntitySpawnReason.COMMAND);
        if (entity == null) return null;

        entity.snapTo(x, y, z, 0.0f, 0.0f);
        if (entity instanceof Mob mob) {
            mob.setNoAi(true);
            mob.setPersistenceRequired();
        }
        entity.addTag(TEST_ENTITY_TAG);

        boolean added = level.addFreshEntity(entity);
        if (!added) return null;

        UUID uuid = entity.getUUID();
        liveTestEntitiesByDimension.computeIfAbsent(dimension, k -> ConcurrentHashMap.newKeySet()).add(uuid);
        observe(entity.getClass().getName(), entity);
        return uuid;
    }

    @Override
    public boolean removeEntity(String dimension, UUID entityUuid, String removeMode) {
        ServerLevel level = getLevel(dimension);
        if (level == null || entityUuid == null) return false;

        Set<UUID> set = liveTestEntitiesByDimension.get(dimension);
        if (set != null) {
            set.remove(entityUuid);
        }

        Entity entity = level.getEntity(entityUuid);
        if (entity == null) return false;

        if ("KILL".equalsIgnoreCase(removeMode)) {
            entity.kill(level);
        } else {
            entity.discard();
        }
        return true;
    }

    @Override
    public int removeAllTestEntities(String dimension) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return 0;

        Set<UUID> set = liveTestEntitiesByDimension.remove(dimension);
        if (set == null || set.isEmpty()) return 0;

        int count = 0;
        for (UUID uuid : set) {
            Entity entity = level.getEntity(uuid);
            if (entity != null) {
                entity.discard();
                count++;
            }
        }
        return count;
    }

    @Override
    public List<String> getAvailableBlockEntityTypes() {
        List<String> types = new ArrayList<>();
        for (Identifier key : BuiltInRegistries.BLOCK_ENTITY_TYPE.keySet()) {
            types.add(key.toString());
        }
        Collections.sort(types);
        return types;
    }

    @Override
    public boolean placeBlockEntity(String dimension, String blockEntityTypeId, int x, int y, int z) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return false;

        Identifier loc = Identifier.tryParse(blockEntityTypeId);
        if (loc == null) return false;

        BlockEntityType<?> type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getValue(loc);
        if (type == null) return false;

        BlockPos pos = new BlockPos(x, y, z);
        // Never overwrite terrain or builds: only fill air or replaceable plants/fluids.
        if (!level.getBlockState(pos).canBeReplaced()) {
            return false;
        }

        // Find a block for this type that stays where it is put. Gravity blocks (suspicious
        // sand/gravel) fell away from the tracked position and blocks that cannot survive
        // there (floating signs, banners, comparators) popped off, so removal missed them and
        // /hh stop left them behind in 1.2.1.
        BlockState validState = null;
        for (Block block : BuiltInRegistries.BLOCK) {
            BlockState defaultState = block.defaultBlockState();
            if (type.isValid(defaultState) && !(block instanceof Fallable)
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
            liveTestBlockEntitiesByDimension.computeIfAbsent(dimension, k -> new ConcurrentHashMap<>()).put(pos, validState.getBlock());
        }
        return placed;
    }

    @Override
    public boolean removeBlockEntity(String dimension, int x, int y, int z) {
        ServerLevel level = getLevel(dimension);
        if (level == null) return false;

        BlockPos pos = new BlockPos(x, y, z);
        Map<BlockPos, Block> placed = liveTestBlockEntitiesByDimension.get(dimension);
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

        Map<BlockPos, Block> placed = liveTestBlockEntitiesByDimension.remove(dimension);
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
        getChunkTicketManager().releaseAllTickets();

        // 2. Revert any tracked block entities
        for (String dim : new ArrayList<>(liveTestBlockEntitiesByDimension.keySet())) {
            cleaned += removeAllTestBlockEntities(dim);
        }

        // 3. Discard any tracked test entities
        for (String dim : new ArrayList<>(liveTestEntitiesByDimension.keySet())) {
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
                    if (entity != null && entity.entityTags().contains(TEST_ENTITY_TAG)) {
                        leftovers.add(entity);
                    }
                }
                for (Entity entity : leftovers) {
                    entity.discard();
                    cleaned++;
                }
            }
        }

        cleaned += playerLifecyclePort.cleanupTestPlayers();

        return cleaned;
    }

    private ServerLevel getLevel(String dimension) {
        MinecraftServer server = serverSupplier.get();
        if (server == null) return null;

        Identifier loc = Identifier.tryParse(dimension);
        if (loc == null) return null;

        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, loc);
        return server.getLevel(key);
    }
}
