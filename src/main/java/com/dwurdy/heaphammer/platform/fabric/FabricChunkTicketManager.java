package com.dwurdy.heaphammer.platform.fabric;

import com.dwurdy.heaphammer.platform.ChunkTicketManager;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Server-side chunk ticket lifecycle manager for Minecraft 26.x on Fabric.
 */
public class FabricChunkTicketManager implements ChunkTicketManager {
    private static final Logger LOGGER = LogManager.getLogger("heaphammer-tickets");

    // Loads and ticks the chunk, never expires and is not saved with the world. It stays out of the
    // ticket type registry on purpose: only saved tickets need a name, and an extra registry entry
    // could make players without HeapHammer fail to join.
    public static final TicketType HEAPHAMMER_TICKET =
            new TicketType(TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION);

    private final Supplier<MinecraftServer> serverSupplier;
    private final Map<String, Set<Long>> activeTicketsByDimension = new ConcurrentHashMap<>();

    public FabricChunkTicketManager(Supplier<MinecraftServer> serverSupplier) {
        this.serverSupplier = Objects.requireNonNull(serverSupplier, "serverSupplier must not be null");
    }

    @Override
    public boolean acquireTicket(String dimension, int chunkX, int chunkZ) {
        ServerLevel level = getLevel(dimension);
        if (level == null) {
            LOGGER.warn("Cannot acquire ticket: dimension '{}' is not loaded or does not exist", dimension);
            return false;
        }

        ChunkPos pos = new ChunkPos(chunkX, chunkZ);
        ServerChunkCache chunkSource = level.getChunkSource();
        // Distance 1 loads the chunk for processing
        chunkSource.addTicketWithRadius(HEAPHAMMER_TICKET, pos, 1);

        activeTicketsByDimension
                .computeIfAbsent(dimension, k -> ConcurrentHashMap.newKeySet())
                .add(pos.pack());
        return true;
    }

    @Override
    public boolean releaseTicket(String dimension, int chunkX, int chunkZ) {
        Set<Long> set = activeTicketsByDimension.get(dimension);
        ChunkPos pos = new ChunkPos(chunkX, chunkZ);
        long key = pos.pack();

        if (set == null || !set.remove(key)) {
            return false;
        }

        ServerLevel level = getLevel(dimension);
        if (level != null) {
            ServerChunkCache chunkSource = level.getChunkSource();
            chunkSource.removeTicketWithRadius(HEAPHAMMER_TICKET, pos, 1);
        }
        return true;
    }

    @Override
    public int getActiveTicketCount() {
        return activeTicketsByDimension.values().stream().mapToInt(Set::size).sum();
    }

    @Override
    public Set<Long> getActiveTicketChunkKeys(String dimension) {
        Set<Long> set = activeTicketsByDimension.get(dimension);
        return set == null ? Collections.emptySet() : Collections.unmodifiableSet(new HashSet<>(set));
    }

    @Override
    public void releaseAllTickets() {
        MinecraftServer server = serverSupplier.get();
        if (server == null) {
            activeTicketsByDimension.clear();
            return;
        }

        for (Map.Entry<String, Set<Long>> entry : activeTicketsByDimension.entrySet()) {
            String dimension = entry.getKey();
            Set<Long> keys = entry.getValue();
            ServerLevel level = getLevel(dimension);
            if (level != null) {
                ServerChunkCache chunkSource = level.getChunkSource();
                for (Long key : keys) {
                    ChunkPos pos = ChunkPos.unpack(key);
                    chunkSource.removeTicketWithRadius(HEAPHAMMER_TICKET, pos, 1);
                }
            }
            keys.clear();
        }
        activeTicketsByDimension.clear();
        LOGGER.info("All HeapHammer chunk tickets have been released.");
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
