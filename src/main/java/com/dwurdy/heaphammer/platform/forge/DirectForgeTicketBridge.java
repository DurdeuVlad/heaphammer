package com.dwurdy.heaphammer.platform.forge;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeChunkManager;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Chunk tickets on Forge 1.7.10, taken with {@link ForgeChunkManager}.
 *
 * <p>In this version a ticket only protects a chunk: it neither loads it nor lets it go. Chunks leave
 * memory when a player walks away from them, so a chunk that only a ticket ever wanted would stay
 * until the server stops. This class therefore loads the chunk itself and asks the server to drop it,
 * with the neighbours that world generation pulled in, once the ticket is gone.
 */
public final class DirectForgeTicketBridge implements ForgeTicketBridge {
    private static final Map<String, Integer> VANILLA_DIMENSIONS = new HashMap<>();

    static {
        VANILLA_DIMENSIONS.put("overworld", 0);
        VANILLA_DIMENSIONS.put("the_nether", -1);
        VANILLA_DIMENSIONS.put("nether", -1);
        VANILLA_DIMENSIONS.put("the_end", 1);
        VANILLA_DIMENSIONS.put("end", 1);
    }

    private final Object modInstance;
    /** Chunks that were loaded before the test took its first ticket in a dimension; never dropped by us. */
    private final Map<Integer, Set<Long>> loadedBefore = new HashMap<>();
    private final Map<Integer, Integer> forcedCount = new HashMap<>();
    /** The ticket that still has room, by dimension. */
    private final Map<Integer, SharedTicket> openTickets = new HashMap<>();

    /** Forge gives a mod 200 tickets of 25 chunks each, so chunks share tickets to allow large batches. */
    private static final class SharedTicket {
        private final ForgeChunkManager.Ticket ticket;
        private int chunks;

        private SharedTicket(ForgeChunkManager.Ticket ticket) {
            this.ticket = ticket;
        }

        private boolean isFull() {
            return chunks >= ticket.getMaxChunkListDepth();
        }
    }

    public DirectForgeTicketBridge(Object modInstance) {
        this.modInstance = modInstance;
        // Tickets are saved with the world. The ones of a run that a crash cut short come back here
        // and are dropped, because a callback that keeps nothing releases all of them.
        ForgeChunkManager.setForcedChunkLoadingCallback(modInstance,
                (tickets, world) -> tickets.forEach(ForgeChunkManager::releaseTicket));
    }

    /** The loaded world of a dimension given by id ("minecraft:the_nether"), type name or number. */
    static WorldServer world(String dimension) {
        Integer id = dimensionId(dimension);
        if (id == null) {
            return null;
        }
        WorldServer world = DimensionManager.getWorld(id);
        if (world == null) {
            // Dimensions nobody visits are unloaded in this version.
            DimensionManager.initDimension(id);
            world = DimensionManager.getWorld(id);
        }
        return world;
    }

    static Integer dimensionId(String dimension) {
        if (dimension == null) {
            return null;
        }
        String name = dimension.toLowerCase(Locale.ROOT);
        name = name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
        Integer vanilla = VANILLA_DIMENSIONS.get(name);
        if (vanilla != null) {
            return vanilla;
        }
        for (Integer id : DimensionManager.getStaticDimensionIDs()) {
            if (name.equals(id.toString()) || name.equals(dimensionName(id))) {
                return id;
            }
        }
        return null;
    }

    /** The name a mod gave its dimension, with underscores because command arguments have no spaces. */
    private static String dimensionName(int id) {
        try {
            String name = DimensionManager.createProviderFor(id).getDimensionName();
            return name == null ? "" : name.toLowerCase(Locale.ROOT).replace(' ', '_');
        } catch (RuntimeException error) {
            return "";
        }
    }

    @Override
    public boolean isDimensionLoaded(String dimension) {
        return dimensionId(dimension) != null;
    }

    @Override
    public Object requestTicket(String dimension) {
        WorldServer world = world(dimension);
        if (world == null) {
            return null;
        }
        int id = world.provider.dimensionId;
        SharedTicket shared = openTickets.get(id);
        if (shared == null || shared.isFull() || shared.ticket.world != world) {
            ForgeChunkManager.Ticket ticket =
                    ForgeChunkManager.requestTicket(modInstance, world, ForgeChunkManager.Type.NORMAL);
            if (ticket == null) {
                return null;
            }
            shared = new SharedTicket(ticket);
            openTickets.put(id, shared);
        }
        shared.chunks++;
        return shared;
    }

    @Override
    public boolean forceChunk(Object ticket, String dimension, int chunkX, int chunkZ) {
        WorldServer world = world(dimension);
        if (world == null) {
            return false;
        }
        int id = world.provider.dimensionId;
        if (forcedCount.merge(id, 1, Integer::sum) == 1) {
            loadedBefore.put(id, loadedChunks(world));
        }
        ForgeChunkManager.forceChunk(((SharedTicket) ticket).ticket, new ChunkCoordIntPair(chunkX, chunkZ));
        loadChunk(world, chunkX, chunkZ);
        return true;
    }

    /** Loads or generates a chunk. */
    static void loadChunk(WorldServer world, int chunkX, int chunkZ) {
        world.theChunkProviderServer.loadChunk(chunkX, chunkZ);
    }

    private static Set<Long> loadedChunks(WorldServer world) {
        Set<Long> positions = new HashSet<>();
        for (Object loaded : world.theChunkProviderServer.loadedChunks) {
            Chunk chunk = (Chunk) loaded;
            positions.add(ChunkCoordIntPair.chunkXZ2Int(chunk.xPosition, chunk.zPosition));
        }
        return positions;
    }

    @Override
    public boolean unforceChunk(Object ticket, String dimension, int chunkX, int chunkZ) {
        ForgeChunkManager.unforceChunk(((SharedTicket) ticket).ticket, new ChunkCoordIntPair(chunkX, chunkZ));
        WorldServer world = world(dimension);
        if (world == null) {
            return false;
        }
        int id = world.provider.dimensionId;
        Set<Long> keep = loadedBefore.get(id);
        for (int x = chunkX - 1; x <= chunkX + 1; x++) {
            for (int z = chunkZ - 1; z <= chunkZ + 1; z++) {
                if (keep == null || !keep.contains(ChunkCoordIntPair.chunkXZ2Int(x, z))) {
                    dropIfUnused(world, x, z);
                }
            }
        }
        if (forcedCount.merge(id, -1, Integer::sum) <= 0) {
            forcedCount.remove(id);
            loadedBefore.remove(id);
        }
        return true;
    }

    /** Queues a chunk for unloading unless a player sees it, another ticket holds it or it is spawn area. */
    static void dropIfUnused(WorldServer world, int chunkX, int chunkZ) {
        ChunkProviderServer provider = world.theChunkProviderServer;
        boolean seenByPlayer = world.getPlayerManager().func_152621_a(chunkX, chunkZ);
        if (provider.chunkExists(chunkX, chunkZ) && !seenByPlayer
                && !world.getPersistentChunks().containsKey(new ChunkCoordIntPair(chunkX, chunkZ))) {
            provider.unloadChunksIfNotNearSpawn(chunkX, chunkZ);
        }
    }

    @Override
    public void releaseTicket(Object ticket) {
        SharedTicket shared = (SharedTicket) ticket;
        if (--shared.chunks <= 0) {
            openTickets.values().remove(shared);
            ForgeChunkManager.releaseTicket(shared.ticket);
        }
    }
}
