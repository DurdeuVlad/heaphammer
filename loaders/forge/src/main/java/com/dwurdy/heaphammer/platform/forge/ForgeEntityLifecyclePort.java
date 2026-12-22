package com.dwurdy.heaphammer.platform.forge;

import com.dwurdy.heaphammer.diagnostics.RetentionTracker;
import com.dwurdy.heaphammer.domain.EntityWorkloadProfile;
import com.dwurdy.heaphammer.platform.EntityLifecyclePort;
import net.minecraft.util.registry.Registry;
import net.minecraft.util.RegistryKey;
import net.minecraft.util.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.server.ServerWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MobEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Profile-aware live entity operations on Forge. Calls Minecraft directly because names looked up
 * by reflection do not exist in a released Forge jar (see {@link ForgePlayerLifecyclePort}).
 */
public final class ForgeEntityLifecyclePort implements EntityLifecyclePort {
    private final Supplier<MinecraftServer> serverSupplier;
    private volatile RetentionTracker retentionTracker;

    public ForgeEntityLifecyclePort(Supplier<MinecraftServer> serverSupplier) {
        this.serverSupplier = serverSupplier;
    }

    public void attach(RetentionTracker tracker) {
        retentionTracker = tracker;
    }

    @Override
    public UUID spawn(String dimension, String entityTypeId, double x, double y, double z, EntityWorkloadProfile profile) {
        ServerWorld level = level(dimension);
        ResourceLocation id = ResourceLocation.tryParse(entityTypeId);
        if (level == null || id == null) return null;
        EntityType<?> type = Registry.ENTITY_TYPE.get(id);
        if (type == null || type == EntityType.PLAYER || !type.canSummon()) return null;

        Entity entity = type.create(level);
        if (entity == null) return null;
        entity.moveTo(x, y, z, 0.0F, 0.0F);
        if (entity instanceof MobEntity) {
            MobEntity mob = (MobEntity) entity;
            mob.setNoAi(true);
            if (profile == EntityWorkloadProfile.PERSISTENT) mob.setPersistenceRequired();
        }
        entity.addTag(DirectForgePlatformAdapter.TEST_ENTITY_TAG);
        if (!level.addFreshEntity(entity)) return null;

        RetentionTracker tracker = retentionTracker;
        if (tracker != null) tracker.observe(entity.getClass().getName(), entity);
        return entity.getUUID();
    }

    @Override
    public boolean cycleChunk(String dimension, int chunkX, int chunkZ, EntityWorkloadProfile profile) {
        // Forge has no stable public per-entity chunk unload/reload contract.
        return false;
    }

    @Override
    public long countMaterializedTestEntities(String dimension) {
        ServerWorld level = level(dimension);
        return level == null ? 0L : testEntities(level).size();
    }

    @Override
    public int cleanupTestEntities() {
        MinecraftServer server = serverSupplier.get();
        if (server == null) return 0;
        int count = 0;
        for (ServerWorld level : server.getAllLevels()) {
            for (Entity entity : testEntities(level)) {
                entity.remove();
                count++;
            }
        }
        return count;
    }

    private static List<Entity> testEntities(ServerWorld level) {
        List<Entity> entities = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity != null && entity.getTags().contains(DirectForgePlatformAdapter.TEST_ENTITY_TAG)) entities.add(entity);
        }
        return entities;
    }

    private ServerWorld level(String dimension) {
        MinecraftServer server = serverSupplier.get();
        ResourceLocation id = dimension == null ? null : ResourceLocation.tryParse(dimension);
        return server == null || id == null ? null : server.getLevel(RegistryKey.create(Registry.DIMENSION_REGISTRY, id));
    }
}
