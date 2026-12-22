package com.dwurdy.heaphammer.platform.forge;

import com.dwurdy.heaphammer.domain.EnvironmentFingerprint;
import com.dwurdy.heaphammer.domain.PlatformCapabilities;
import com.dwurdy.heaphammer.domain.PlatformCapability;
import com.dwurdy.heaphammer.diagnostics.EventMetricsCounter;
import com.dwurdy.heaphammer.diagnostics.RetentionTracker;
import com.dwurdy.heaphammer.infrastructure.worldstore.AnvilWorldStoreScanner;
import com.google.common.collect.Iterables;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.StringTextComponent;
import net.minecraft.util.Util;
import net.minecraft.entity.player.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.registry.Registry;
import net.minecraft.util.RegistryKey;
import net.minecraft.util.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.server.ServerWorld;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.ITag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MobEntity;
import net.minecraft.entity.EntitySpawnPlacementRegistry;
import net.minecraft.world.World;
import net.minecraft.item.SpawnEggItem;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.FallingBlock;
import net.minecraft.world.chunk.IChunk;
import net.minecraft.world.gen.Heightmap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityType;
import net.minecraft.block.BlockState;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModInfo;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Production MinecraftForge platform adapter backed by a live {@link MinecraftServer}.
 * Extends the headless {@link ForgePlatformAdapter} (kept as the unit-testable base)
 * and overrides every operation with real server behavior while preserving the
 * zero-leaked-reference invariant: only UUIDs, {@link BlockPos} values and packed
 * chunk keys are retained.
 */
public class DirectForgePlatformAdapter extends ForgePlatformAdapter {
    public static final String TEST_ENTITY_TAG = "heaphammer:test";
    private static final ResourceLocation COMMON_BOSSES = new ResourceLocation("c", "bosses");
    private static final ResourceLocation FORGE_BOSSES = new ResourceLocation("forge", "bosses");

    private final Supplier<MinecraftServer> serverSupplier;
    private final Map<String, Set<UUID>> liveTestEntitiesByDimension = new ConcurrentHashMap<>();
    // Position -> block we placed there. Block is a registry singleton, so holding it is not a
    // world reference; it lets removal skip a position whose block changed since placement.
    private final Map<String, Map<BlockPos, Block>> liveTestBlockEntitiesByDimension = new ConcurrentHashMap<>();
    private final ForgePlayerLifecyclePort playerLifecyclePort;
    private final ForgeEntityLifecyclePort entityLifecyclePort;
    private final EventMetricsCounter eventMetrics = new EventMetricsCounter();
    private volatile RetentionTracker retentionTracker;
    private final AtomicLong chunkUnloads = new AtomicLong();

    public DirectForgePlatformAdapter(ForgeChunkTicketManager ticketManager,
                                         Supplier<MinecraftServer> serverSupplier) {
        super(ticketManager);
        this.serverSupplier = Objects.requireNonNull(serverSupplier, "serverSupplier must not be null");
        this.playerLifecyclePort = new ForgePlayerLifecyclePort(serverSupplier);
        this.entityLifecyclePort = new ForgeEntityLifecyclePort(serverSupplier);
        eventMetrics.recordRegistration("forge:TickEvent.ServerTickEvent");
    }

    @Override
    public boolean isChunkLoaded(String dimension, int chunkX, int chunkZ) {
        ServerWorld level = getLevel(dimension);
        return level == null || level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }

    @Override
    public void keepDimensionTicking(String dimension) {
        ServerWorld level = getLevel(dimension);
        if (level != null) level.resetEmptyTime();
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
        eventMetrics.recordDispatch("forge:TickEvent.ServerTickEvent");
        super.onServerTick();
    }

    @Override
    public PlatformCapabilities getCapabilities() {
        return PlatformCapabilities.builder()
                .supported(PlatformCapability.PLAYER_LIFECYCLE)
                .supported(PlatformCapability.PERSISTENT_ENTITIES)
                .unsupported(PlatformCapability.UNTICKED_CHUNKS, "Forge has no stable public per-entity unticked-chunk contract")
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
                    : new AnvilWorldStoreScanner(server.getWorldPath(net.minecraft.world.storage.FolderName.ROOT)).capture();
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
        String heapHammerVersion = modVersion("heaphammer", "1.0.2");
        String mcVersion = modVersion("minecraft", "1.16.5");
        String loaderVersion = "forge-" + modVersion("forge", "36.2.42");
        String javaVersion = System.getProperty("java.version", "17");

        MinecraftServer server = serverSupplier.get();
        long worldSeed = 0L;
        if (server != null && server.getWorldData() != null && server.getWorldData().worldGenSettings() != null) {
            worldSeed = server.getWorldData().worldGenSettings().seed();
        }

        Map<String, String> mods = new TreeMap<>();
        ModList modList = ModList.get();
        if (modList != null) {
            for (IModInfo info : modList.getMods()) {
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
        ServerWorld level = getLevel(dimension);
        return level != null ? level.getChunkSource().getLoadedChunksCount() : 0;
    }

    @Override
    public int getTotalLoadedChunkCount() {
        MinecraftServer server = serverSupplier.get();
        if (server == null) return 0;
        int total = 0;
        for (ServerWorld level : server.getAllLevels()) {
            total += level.getChunkSource().getLoadedChunksCount();
        }
        return total;
    }

    @Override
    public int getActiveEntityCount(String dimension) {
        ServerWorld level = getLevel(dimension);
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
            for (ServerPlayerEntity player : server.getPlayerList().getPlayers()) {
                if (player.hasPermissions(2)) {
                    player.sendMessage(new StringTextComponent(message).withStyle(TextFormatting.GOLD), Util.NIL_UUID);
                }
            }
        });
    }

    @Override
    public List<String> getAvailableEntityTypes() {
        List<String> types = new ArrayList<>();
        for (ResourceLocation key : Registry.ENTITY_TYPE.keySet()) {
            EntityType<?> type = Registry.ENTITY_TYPE.get(key);
            // Only living mobs: a spawn egg is the registry's own marker for "a mob a player
            // may place". This drops projectiles, dropped items, vehicles, lightning, primed TNT,
            // falling blocks and display entities, which either remove themselves, alter the
            // world, or are not the churn this workload measures.
            // Water-only mobs are left out too: placed on land they suffocate during the hold,
            // and their death drops are entities HeapHammer never tracked.
            if (type != null && type.canSummon() && type != EntityType.PLAYER
                    && SpawnEggItem.byId(type) != null
                    && EntitySpawnPlacementRegistry.getPlacementType(type) != EntitySpawnPlacementRegistry.PlacementType.IN_WATER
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
        ITag<EntityType<?>> tag = EntityTypeTags.getAllTags().getTag(id);
        return tag != null && tag.contains(type);
    }

    @Override
    public int getSurfaceY(String dimension, int x, int z) {
        ServerWorld level = getLevel(dimension);
        if (level == null) return FALLBACK_SURFACE_Y;
        // getChunk loads the chunk if needed; World#getHeight would return the bottom of the
        // world for an unloaded chunk.
        IChunk chunk = level.getChunk(x >> 4, z >> 4);
        return chunk.getHeight(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
    }

    @Override
    public UUID spawnEntity(String dimension, String entityTypeId, double x, double y, double z) {
        ServerWorld level = getLevel(dimension);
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
        if (entity instanceof MobEntity mob) {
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
        ServerWorld level = getLevel(dimension);
        if (level == null || entityUuid == null) return false;

        Set<UUID> set = liveTestEntitiesByDimension.get(dimension);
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
        ServerWorld level = getLevel(dimension);
        if (level == null) return 0;

        Set<UUID> set = liveTestEntitiesByDimension.remove(dimension);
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
        ServerWorld level = getLevel(dimension);
        if (level == null) return false;

        ResourceLocation loc = ResourceLocation.tryParse(blockEntityTypeId);
        if (loc == null) return false;

        TileEntityType<?> type = Registry.BLOCK_ENTITY_TYPE.get(loc);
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
            liveTestBlockEntitiesByDimension.computeIfAbsent(dimension, k -> new ConcurrentHashMap<>()).put(pos, validState.getBlock());
        }
        return placed;
    }

    @Override
    public boolean removeBlockEntity(String dimension, int x, int y, int z) {
        ServerWorld level = getLevel(dimension);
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
    private boolean clearTestBlock(ServerWorld level, BlockPos pos, Block expected) {
        BlockState current = level.getBlockState(pos);
        if (current.isAir()) {
            return false;
        }
        boolean ours = expected != null ? current.is(expected) : level.getBlockEntity(pos) != null;
        if (!ours) {
            return false;
        }
        TileEntity blockEntity = level.getBlockEntity(pos);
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
        ServerWorld level = getLevel(dimension);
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
            for (ServerWorld level : server.getAllLevels()) {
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

        cleaned += playerLifecyclePort.cleanupTestPlayers();

        return cleaned;
    }

    private ServerWorld getLevel(String dimension) {
        MinecraftServer server = serverSupplier.get();
        if (server == null) return null;

        ResourceLocation loc = ResourceLocation.tryParse(dimension);
        if (loc == null) return null;

        RegistryKey<World> key = RegistryKey.create(Registry.DIMENSION_REGISTRY, loc);
        return server.getLevel(key);
    }
}
