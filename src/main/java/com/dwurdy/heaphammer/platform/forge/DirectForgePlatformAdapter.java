package com.dwurdy.heaphammer.platform.forge;

import com.dwurdy.heaphammer.diagnostics.EventMetricsCounter;
import com.dwurdy.heaphammer.diagnostics.RetentionTracker;
import com.dwurdy.heaphammer.diagnostics.WorldStoreSnapshot;
import com.dwurdy.heaphammer.domain.EnvironmentFingerprint;
import com.dwurdy.heaphammer.domain.PlatformCapabilities;
import com.dwurdy.heaphammer.domain.PlatformCapability;
import com.dwurdy.heaphammer.infrastructure.worldstore.AnvilWorldStoreScanner;
import com.dwurdy.heaphammer.platform.EntityLifecyclePort;
import com.dwurdy.heaphammer.platform.EventMetricsPort;
import com.dwurdy.heaphammer.platform.PlayerLifecyclePort;
import com.dwurdy.heaphammer.platform.RetentionObservationPort;
import com.dwurdy.heaphammer.platform.WorldStoreMetricsPort;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFalling;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntitySpawnPlacementRegistry;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Works on the live 1.12.2 server. {@link ForgePlatformAdapter} underneath stays as the version that
 * unit tests can run without Minecraft. Only ids and positions are kept here, never a world object.
 */
public class DirectForgePlatformAdapter extends ForgePlatformAdapter {
    /** Marks test mobs, and is saved with them, so they can be found again after a crash. */
    public static final String TEST_ENTITY_TAG = "heaphammer:test";

    private final Map<String, Set<UUID>> testEntities = new ConcurrentHashMap<>();
    /** Position to the block placed there, so a block somebody replaced meanwhile is left alone. */
    private final Map<String, Map<BlockPos, Block>> testBlocks = new ConcurrentHashMap<>();
    /** Chunks of dimensions that unload everything without a player; held while a test uses them. */
    private final Map<String, Set<Long>> heldChunks = new ConcurrentHashMap<>();
    private final ForgePlayerLifecyclePort players = new ForgePlayerLifecyclePort();
    private final ForgeEntityLifecyclePort entities = new ForgeEntityLifecyclePort(this);
    private final EventMetricsCounter eventMetrics = new EventMetricsCounter();
    private final AtomicLong chunkUnloads = new AtomicLong();
    private volatile RetentionTracker retentionTracker;

    public DirectForgePlatformAdapter(ForgeChunkTicketManager ticketManager) {
        super(ticketManager);
        eventMetrics.recordRegistration("forge:TickEvent.ServerTickEvent");
    }

    static MinecraftServer server() {
        return FMLCommonHandler.instance().getMinecraftServerInstance();
    }

    static WorldServer world(String dimension) {
        return server() == null ? null : DirectForgeTicketBridge.world(dimension);
    }

    // ---- Server and environment ----

    @Override
    public void onServerTick() {
        eventMetrics.recordDispatch("forge:TickEvent.ServerTickEvent");
        super.onServerTick();
    }

    @Override
    public void tellOperators(String message) {
        MinecraftServer server = server();
        if (server == null) return;
        server.addScheduledTask(() -> {
            for (EntityPlayerMP player : server.getPlayerList().getPlayers()) {
                if (player.canUseCommand(2, "hh")) {
                    player.sendMessage(new TextComponentString("\u00a76" + message));
                }
            }
        });
    }

    @Override
    public PlatformCapabilities getCapabilities() {
        return PlatformCapabilities.builder()
                .supported(PlatformCapability.PLAYER_LIFECYCLE)
                .supported(PlatformCapability.PERSISTENT_ENTITIES)
                .unsupported(PlatformCapability.UNTICKED_CHUNKS, "Minecraft 1.12.2 ticks every loaded chunk")
                .supported(PlatformCapability.HISTOGRAM)
                .supported(PlatformCapability.RETENTION)
                .supported(PlatformCapability.WORLD_STORE)
                .supported(PlatformCapability.EVENT_METRICS)
                .supported(PlatformCapability.SOAK)
                .build();
    }

    @Override
    public Optional<PlayerLifecyclePort> getPlayerLifecyclePort() {
        return Optional.of(players);
    }

    @Override
    public Optional<EntityLifecyclePort> getEntityLifecyclePort() {
        return Optional.of(entities);
    }

    @Override
    public Optional<WorldStoreMetricsPort> getWorldStoreMetricsPort() {
        return Optional.of(() -> {
            java.io.File world = DimensionManager.getCurrentSaveRootDirectory();
            return world == null ? WorldStoreSnapshot.empty() : new AnvilWorldStoreScanner(world.toPath()).capture();
        });
    }

    @Override
    public Optional<EventMetricsPort> getEventMetricsPort() {
        return Optional.of(eventMetrics);
    }

    @Override
    public Optional<RetentionObservationPort> getRetentionObservationPort() {
        return Optional.of(tracker -> {
            retentionTracker = tracker;
            players.attach(tracker);
        });
    }

    @Override
    public EnvironmentFingerprint captureFingerprint() {
        Map<String, String> mods = new TreeMap<>();
        for (ModContainer mod : Loader.instance().getActiveModList()) {
            mods.put(mod.getModId(), mod.getVersion());
        }
        WorldServer overworld = world("0");
        return new EnvironmentFingerprint(
                heapHammerVersion(),
                Loader.MC_VERSION,
                "forge-" + ForgeVersion.getVersion(),
                System.getProperty("java.version", "8"),
                overworld == null ? 0L : overworld.getSeed(),
                Integer.toHexString(mods.hashCode()),
                mods);
    }

    // ---- Chunks ----

    @Override
    public boolean isChunkLoaded(String dimension, int chunkX, int chunkZ) {
        WorldServer world = world(dimension);
        return world == null || world.getChunkProvider().getLoadedChunk(chunkX, chunkZ) != null;
    }

    @Override
    public void keepDimensionTicking(String dimension) {
        WorldServer world = world(dimension);
        if (world != null) world.resetUpdateEntityTick();
    }

    @Override
    public long getChunkUnloadCount() {
        return chunkUnloads.get();
    }

    /** Called for every chunk the server drops, so a mod that keeps it shows up in the census. */
    public void onChunkUnload(Chunk chunk) {
        chunkUnloads.incrementAndGet();
        observe(RetentionObservationPort.UNLOADED_CHUNK, chunk);
    }

    @Override
    public int getLoadedChunkCount(String dimension) {
        WorldServer world = world(dimension);
        return world == null ? 0 : world.getChunkProvider().getLoadedChunkCount();
    }

    @Override
    public int getTotalLoadedChunkCount() {
        int total = 0;
        for (WorldServer world : DimensionManager.getWorlds()) {
            total += world.getChunkProvider().getLoadedChunkCount();
        }
        return total;
    }

    @Override
    public int getSurfaceY(String dimension, int x, int z) {
        WorldServer world = world(dimension);
        if (world == null) return FALLBACK_SURFACE_Y;
        holdChunk(dimension, world, x, z);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, 0, z);
        Chunk chunk = world.getChunk(pos);
        // Down from the sky to the first thing one can stand on, leaves included, or a liquid.
        for (int y = chunk.getTopFilledSegment() + 15; y >= 0; y--) {
            net.minecraft.block.material.Material material = chunk.getBlockState(pos.setPos(x, y, z)).getMaterial();
            if (material.blocksMovement() || material.isLiquid()) {
                return y + 1;
            }
        }
        return FALLBACK_SURFACE_Y;
    }

    /**
     * Outside the overworld this version unloads every chunk of a dimension while no player is in it,
     * and the test objects with them, so those chunks need a ticket for the time of the test.
     */
    private void holdChunk(String dimension, WorldServer world, int x, int z) {
        if (world.provider.canRespawnHere()) return;
        int chunkX = x >> 4;
        int chunkZ = z >> 4;
        if (heldChunks.computeIfAbsent(dimension, k -> ConcurrentHashMap.newKeySet())
                .add(ForgeChunkTicketManager.packChunkPos(chunkX, chunkZ))) {
            getChunkTicketManager().acquireTicket(dimension, chunkX, chunkZ);
        }
    }

    private void releaseHeldChunks(String dimension) {
        Set<Long> held = heldChunks.remove(dimension);
        if (held == null) return;
        for (long key : held) {
            getChunkTicketManager().releaseTicket(dimension, ForgeChunkTicketManager.unpackChunkX(key),
                    ForgeChunkTicketManager.unpackChunkZ(key));
        }
    }

    // ---- Mobs ----

    @Override
    public int getActiveEntityCount(String dimension) {
        WorldServer world = world(dimension);
        return world == null ? 0 : world.loadedEntityList.size();
    }

    /**
     * Mobs with a spawn egg, the game's own mark for "a player may place this". Left out are mobs
     * that only live in water, because on land they suffocate and drop items nobody removes.
     */
    @Override
    public List<String> getAvailableEntityTypes() {
        List<String> types = new ArrayList<>();
        for (ResourceLocation id : EntityList.ENTITY_EGGS.keySet()) {
            Class<? extends Entity> type = EntityList.getClass(id);
            if (type != null && EntityLiving.class.isAssignableFrom(type)
                    && EntitySpawnPlacementRegistry.getPlacementForEntity(type) != EntityLiving.SpawnPlacementType.IN_WATER) {
                types.add(id.toString());
            }
        }
        Collections.sort(types);
        return types;
    }

    @Override
    public UUID spawnEntity(String dimension, String entityTypeId, double x, double y, double z) {
        return spawn(dimension, entityTypeId, x, y, z, true);
    }

    UUID spawn(String dimension, String entityTypeId, double x, double y, double z, boolean persistent) {
        WorldServer world = world(dimension);
        EntityEntry type = ForgeRegistries.ENTITIES.getValue(new ResourceLocation(entityTypeId));
        if (world == null || type == null) return null;
        holdChunk(dimension, world, (int) Math.floor(x), (int) Math.floor(z));

        Entity entity = type.newInstance(world);
        // Bosses show a health bar to every player and can change the world around them.
        if (entity == null || !entity.isNonBoss()) return null;
        entity.setLocationAndAngles(x, y, z, 0.0F, 0.0F);
        if (entity instanceof EntityLiving living) {
            living.setNoAI(true);
            if (persistent) living.enablePersistence();
        }
        entity.addTag(TEST_ENTITY_TAG);

        // Known before it enters the world, because a test mob nobody knows is a leftover to remove.
        UUID id = entity.getUniqueID();
        Set<UUID> tracked = testEntities.computeIfAbsent(dimension, k -> ConcurrentHashMap.newKeySet());
        tracked.add(id);
        if (!world.spawnEntity(entity)) {
            tracked.remove(id);
            return null;
        }
        observe(entity.getClass().getName(), entity);
        return id;
    }

    /** True for a test mob that no current run spawned: a server crash cut its run short. */
    public boolean isLeftover(Entity entity) {
        if (!entity.getTags().contains(TEST_ENTITY_TAG)) return false;
        for (Set<UUID> tracked : testEntities.values()) {
            if (tracked.contains(entity.getUniqueID())) return false;
        }
        return true;
    }

    @Override
    public boolean removeEntity(String dimension, UUID entityUuid, String removeMode) {
        WorldServer world = world(dimension);
        if (world == null || entityUuid == null) return false;
        Set<UUID> tracked = testEntities.get(dimension);
        if (tracked != null) tracked.remove(entityUuid);

        Entity entity = world.getEntityFromUuid(entityUuid);
        if (entity == null) return false;
        if ("KILL".equalsIgnoreCase(removeMode)) {
            entity.onKillCommand();
        } else {
            entity.setDead();
        }
        return true;
    }

    @Override
    public int removeAllTestEntities(String dimension) {
        WorldServer world = world(dimension);
        Set<UUID> tracked = testEntities.remove(dimension);
        int count = 0;
        if (world != null && tracked != null) {
            for (UUID id : tracked) {
                Entity entity = world.getEntityFromUuid(id);
                if (entity != null) {
                    entity.setDead();
                    count++;
                }
            }
        }
        releaseHeldChunks(dimension);
        return count;
    }

    // ---- Blocks with a tile entity ----

    /**
     * Tile entity types cannot be asked which block they belong to in this version, so the types are
     * the blocks themselves: every block with a tile entity that exists as an item.
     */
    @Override
    public List<String> getAvailableBlockEntityTypes() {
        List<String> types = new ArrayList<>();
        for (Block block : ForgeRegistries.BLOCKS) {
            ResourceLocation id = block.getRegistryName();
            if (id != null && block.hasTileEntity(block.getDefaultState()) && !(block instanceof BlockFalling)
                    && Item.getItemFromBlock(block) != Items.AIR) {
                types.add(id.toString());
            }
        }
        Collections.sort(types);
        return types;
    }

    @Override
    public boolean placeBlockEntity(String dimension, String blockEntityTypeId, int x, int y, int z) {
        WorldServer world = world(dimension);
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(blockEntityTypeId));
        if (world == null || block == null || block == Blocks.AIR) return false;
        holdChunk(dimension, world, x, z);

        // canPlaceBlockAt accepts only air and replaceable plants or fluids, and asks the block
        // whether it can stay there, so neither terrain nor builds are overwritten.
        BlockPos pos = new BlockPos(x, y, z);
        if (!block.canPlaceBlockAt(world, pos) || !world.setBlockState(pos, block.getDefaultState())) return false;
        if (world.getTileEntity(pos) == null) {
            if (world.getBlockState(pos).getBlock() == block) world.setBlockToAir(pos);
            return false;
        }
        testBlocks.computeIfAbsent(dimension, k -> new ConcurrentHashMap<>()).put(pos, block);
        return true;
    }

    @Override
    public boolean removeBlockEntity(String dimension, int x, int y, int z) {
        WorldServer world = world(dimension);
        if (world == null) return false;
        BlockPos pos = new BlockPos(x, y, z);
        Map<BlockPos, Block> placed = testBlocks.get(dimension);
        return clearTestBlock(world, pos, placed == null ? null : placed.remove(pos));
    }

    @Override
    public int removeAllTestBlockEntities(String dimension) {
        WorldServer world = world(dimension);
        Map<BlockPos, Block> placed = testBlocks.remove(dimension);
        int count = 0;
        if (world != null && placed != null) {
            for (Map.Entry<BlockPos, Block> entry : placed.entrySet()) {
                if (clearTestBlock(world, entry.getKey(), entry.getValue())) count++;
            }
        }
        releaseHeldChunks(dimension);
        return count;
    }

    /**
     * Sets a test position back to air: with a known block only while it is still there, and without
     * one (recovery after a crash) only while it still holds a tile entity.
     */
    private boolean clearTestBlock(WorldServer world, BlockPos pos, Block expected) {
        IBlockState current = world.getBlockState(pos);
        TileEntity tileEntity = world.getTileEntity(pos);
        boolean ours = expected != null ? isSameMachine(current.getBlock(), expected, tileEntity) : tileEntity != null;
        if (!ours) return false;
        boolean cleared = world.setBlockToAir(pos);
        if (cleared && tileEntity != null) observe(tileEntity.getClass().getName(), tileEntity);
        return cleared;
    }

    /** Some machines swap to another block while they work, as the furnace does when it is lit. */
    private static boolean isSameMachine(Block current, Block placed, TileEntity tileEntity) {
        return current == placed || tileEntity != null && current != Blocks.AIR
                && current.getClass() == placed.getClass();
    }

    // ---- Cleanup ----

    @Override
    public int cleanupOrphanedState() {
        int cleaned = 0;
        for (String dimension : new ArrayList<>(testBlocks.keySet())) {
            cleaned += removeAllTestBlockEntities(dimension);
        }
        for (String dimension : new ArrayList<>(testEntities.keySet())) {
            cleaned += removeAllTestEntities(dimension);
        }
        getChunkTicketManager().releaseAllTickets();
        cleaned += entities.cleanupTestEntities();
        cleaned += players.cleanupTestPlayers();
        return cleaned;
    }

    /** Remembers, weakly, an object that must be gone after the next garbage collection. */
    private void observe(String className, Object value) {
        RetentionTracker tracker = retentionTracker;
        if (tracker != null) tracker.observe(className, value);
    }
}
