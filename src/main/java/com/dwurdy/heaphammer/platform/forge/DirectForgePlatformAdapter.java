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
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFalling;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.boss.IBossDisplayData;
import net.minecraft.entity.passive.EntityWaterMob;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentText;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;

import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Works on the live 1.7.10 server. {@link ForgePlatformAdapter} underneath stays as the version that
 * unit tests can run without Minecraft. Only ids and positions are kept here, never a world object.
 */
public class DirectForgePlatformAdapter extends ForgePlatformAdapter {
    /** Marks test mobs, and is saved with them, so they can be found again after a crash. */
    public static final String TEST_ENTITY_TAG = "heaphammer:test";

    private final Map<String, Set<UUID>> testEntities = new ConcurrentHashMap<>();
    /** Position to the block placed there, so a block somebody replaced meanwhile is left alone. */
    private final Map<String, Map<ChunkPosition, Block>> testBlocks = new ConcurrentHashMap<>();
    /** Chunks of dimensions that unload everything without a player; held while a test uses them. */
    private final Map<String, Set<Long>> heldChunks = new ConcurrentHashMap<>();
    private final ForgePlayerLifecyclePort players = new ForgePlayerLifecyclePort();
    private final ForgeEntityLifecyclePort entities = new ForgeEntityLifecyclePort(this);
    private final EventMetricsCounter eventMetrics = new EventMetricsCounter();
    private final AtomicLong chunkUnloads = new AtomicLong();
    /** Work from other threads for the next tick, because this version has no task queue of its own. */
    private final Queue<Runnable> serverTasks = new ConcurrentLinkedQueue<>();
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
        for (Runnable task = serverTasks.poll(); task != null; task = serverTasks.poll()) {
            task.run();
        }
        eventMetrics.recordDispatch("forge:TickEvent.ServerTickEvent");
        super.onServerTick();
    }

    @Override
    public void tellOperators(String message) {
        serverTasks.add(() -> {
            MinecraftServer server = server();
            if (server == null) return;
            for (Object online : server.getConfigurationManager().playerEntityList) {
                EntityPlayerMP player = (EntityPlayerMP) online;
                if (player.canCommandSenderUseCommand(2, "hh")) {
                    player.addChatMessage(new ChatComponentText("\u00a76" + message));
                }
            }
        });
    }

    @Override
    public PlatformCapabilities getCapabilities() {
        return PlatformCapabilities.builder()
                .supported(PlatformCapability.PLAYER_LIFECYCLE)
                .supported(PlatformCapability.PERSISTENT_ENTITIES)
                .unsupported(PlatformCapability.UNTICKED_CHUNKS, "Minecraft 1.7.10 ticks every loaded chunk")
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
        return world == null || world.theChunkProviderServer.chunkExists(chunkX, chunkZ);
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
        return world == null ? 0 : world.theChunkProviderServer.getLoadedChunkCount();
    }

    @Override
    public int getTotalLoadedChunkCount() {
        int total = 0;
        for (WorldServer world : DimensionManager.getWorlds()) {
            total += world.theChunkProviderServer.getLoadedChunkCount();
        }
        return total;
    }

    @Override
    public int getSurfaceY(String dimension, int x, int z) {
        WorldServer world = world(dimension);
        if (world == null) return FALLBACK_SURFACE_Y;
        holdChunk(dimension, world, x, z);
        Chunk chunk = world.getChunkFromBlockCoords(x, z);
        // Down from the sky to the first thing one can stand on, leaves included, or a liquid.
        for (int y = chunk.getTopFilledSegment() + 15; y >= 0; y--) {
            Material material = chunk.getBlock(x & 15, y, z & 15).getMaterial();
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
     * Every registered mob. Most mods have no entry in the game's list of spawn eggs in this version, so
     * that list would miss them. Left out are bosses, which show a health bar to every player and can
     * change the world around them, and mobs that only live in water, which suffocate on land and drop
     * items nobody removes.
     */
    @Override
    public List<String> getAvailableEntityTypes() {
        return new ArrayList<>(mobNames().keySet());
    }

    /**
     * Ids in the "mod:mob" form of newer versions, which --include-mod understands, to the names the
     * game uses here: "Zombie", or "mod.mob" for the mobs of a mod.
     */
    private static Map<String, String> mobNames() {
        Map<String, String> names = new TreeMap<>();
        for (Object entry : EntityList.stringToClassMapping.entrySet()) {
            String name = (String) ((Map.Entry<?, ?>) entry).getKey();
            Class<?> type = (Class<?>) ((Map.Entry<?, ?>) entry).getValue();
            if (name != null && type != null && EntityLiving.class.isAssignableFrom(type)
                    && type != EntityLiving.class && type != net.minecraft.entity.monster.EntityMob.class
                    && !Modifier.isAbstract(type.getModifiers())
                    && !IBossDisplayData.class.isAssignableFrom(type) && !EntityWaterMob.class.isAssignableFrom(type)) {
                names.put(name.indexOf('.') > 0 ? name.replaceFirst("\\.", ":") : "minecraft:" + name, name);
            }
        }
        return names;
    }

    @Override
    public UUID spawnEntity(String dimension, String entityTypeId, double x, double y, double z) {
        return spawn(dimension, entityTypeId, x, y, z, true);
    }

    UUID spawn(String dimension, String entityTypeId, double x, double y, double z, boolean persistent) {
        WorldServer world = world(dimension);
        String name = mobNames().get(entityTypeId);
        if (world == null || name == null) return null;
        holdChunk(dimension, world, (int) Math.floor(x), (int) Math.floor(z));

        Entity entity = EntityList.createEntityByName(name, world);
        if (entity == null) return null;
        entity.setLocationAndAngles(x, y, z, 0.0F, 0.0F);
        if (entity instanceof EntityLiving living) {
            // There is no switch for a mob's mind in this version. Without tasks it stands still, and
            // without burning in daylight it drops nothing.
            living.tasks.taskEntries.clear();
            living.targetTasks.taskEntries.clear();
            living.addPotionEffect(new PotionEffect(Potion.fireResistance.id, Integer.MAX_VALUE, 0, true));
            if (persistent) living.func_110163_bv();
        }
        entity.getEntityData().setBoolean(TEST_ENTITY_TAG, true);
        // Known before it enters the world, because a test mob nobody knows is a leftover to remove.
        UUID id = entity.getUniqueID();
        Set<UUID> tracked = testEntities.computeIfAbsent(dimension, k -> ConcurrentHashMap.newKeySet());
        tracked.add(id);
        if (!world.spawnEntityInWorld(entity)) {
            tracked.remove(id);
            return null;
        }
        observe(entity.getClass().getName(), entity);
        return id;
    }

    /** Players and items are asked too, and reading the data of a mob that has none would create it. */
    static boolean isTestEntity(Entity entity) {
        return entity instanceof EntityLiving && entity.getEntityData().getBoolean(TEST_ENTITY_TAG);
    }

    private static Entity find(WorldServer world, UUID id) {
        for (Object loaded : world.loadedEntityList) {
            if (((Entity) loaded).getUniqueID().equals(id)) return (Entity) loaded;
        }
        return null;
    }

    /** True for a test mob that no current run spawned: a server crash cut its run short. */
    public boolean isLeftover(Entity entity) {
        if (!isTestEntity(entity)) return false;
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

        Entity entity = find(world, entityUuid);
        if (entity == null) return false;
        if ("KILL".equalsIgnoreCase(removeMode)) {
            entity.attackEntityFrom(net.minecraft.util.DamageSource.outOfWorld, Float.MAX_VALUE);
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
                Entity entity = find(world, id);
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
        for (Object key : Block.blockRegistry.getKeys()) {
            Block block = (Block) Block.blockRegistry.getObject(key);
            if (block != null && block.hasTileEntity(0) && !(block instanceof BlockFalling)
                    && Item.getItemFromBlock(block) != null) {
                types.add(key.toString());
            }
        }
        Collections.sort(types);
        return types;
    }

    @Override
    public boolean placeBlockEntity(String dimension, String blockEntityTypeId, int x, int y, int z) {
        WorldServer world = world(dimension);
        Block block = Block.getBlockFromName(blockEntityTypeId);
        if (world == null || block == null || block == Blocks.air) return false;
        holdChunk(dimension, world, x, z);

        // canPlaceBlockAt accepts only air and replaceable plants or fluids, and asks the block
        // whether it can stay there, so neither terrain nor builds are overwritten.
        if (!block.canPlaceBlockAt(world, x, y, z) || !world.setBlock(x, y, z, block, 0, 3)) return false;
        if (world.getTileEntity(x, y, z) == null) {
            if (world.getBlock(x, y, z) == block) world.setBlockToAir(x, y, z);
            return false;
        }
        testBlocks.computeIfAbsent(dimension, k -> new ConcurrentHashMap<>()).put(new ChunkPosition(x, y, z), block);
        return true;
    }

    @Override
    public boolean removeBlockEntity(String dimension, int x, int y, int z) {
        WorldServer world = world(dimension);
        if (world == null) return false;
        ChunkPosition pos = new ChunkPosition(x, y, z);
        Map<ChunkPosition, Block> placed = testBlocks.get(dimension);
        return clearTestBlock(world, pos, placed == null ? null : placed.remove(pos));
    }

    @Override
    public int removeAllTestBlockEntities(String dimension) {
        WorldServer world = world(dimension);
        Map<ChunkPosition, Block> placed = testBlocks.remove(dimension);
        int count = 0;
        if (world != null && placed != null) {
            for (Map.Entry<ChunkPosition, Block> entry : placed.entrySet()) {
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
    private boolean clearTestBlock(WorldServer world, ChunkPosition pos, Block expected) {
        int x = pos.chunkPosX;
        int y = pos.chunkPosY;
        int z = pos.chunkPosZ;
        Block current = world.getBlock(x, y, z);
        TileEntity tileEntity = world.getTileEntity(x, y, z);
        boolean ours = expected != null ? isSameMachine(current, expected, tileEntity) : tileEntity != null;
        if (!ours) return false;
        boolean cleared = world.setBlockToAir(x, y, z);
        if (cleared && tileEntity != null) observe(tileEntity.getClass().getName(), tileEntity);
        return cleared;
    }

    /** Some machines swap to another block while they work, as the furnace does when it is lit. */
    private static boolean isSameMachine(Block current, Block placed, TileEntity tileEntity) {
        return current == placed || tileEntity != null && current != Blocks.air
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
