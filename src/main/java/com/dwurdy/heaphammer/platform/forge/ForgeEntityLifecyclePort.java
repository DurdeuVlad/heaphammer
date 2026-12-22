package com.dwurdy.heaphammer.platform.forge;

import com.dwurdy.heaphammer.domain.EntityWorkloadProfile;
import com.dwurdy.heaphammer.platform.EntityLifecyclePort;
import net.minecraft.entity.Entity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Mob profiles on Forge 1.7.10. */
public final class ForgeEntityLifecyclePort implements EntityLifecyclePort {
    private final DirectForgePlatformAdapter adapter;

    ForgeEntityLifecyclePort(DirectForgePlatformAdapter adapter) {
        this.adapter = adapter;
    }

    @Override
    public UUID spawn(String dimension, String entityTypeId, double x, double y, double z, EntityWorkloadProfile profile) {
        return adapter.spawn(dimension, entityTypeId, x, y, z, profile == EntityWorkloadProfile.PERSISTENT);
    }

    @Override
    public boolean cycleChunk(String dimension, int chunkX, int chunkZ, EntityWorkloadProfile profile) {
        return false;
    }

    @Override
    public long countMaterializedTestEntities(String dimension) {
        WorldServer world = DirectForgePlatformAdapter.world(dimension);
        return world == null ? 0L : testEntities(world).size();
    }

    @Override
    public int cleanupTestEntities() {
        int count = 0;
        for (WorldServer world : DimensionManager.getWorlds()) {
            for (Entity entity : testEntities(world)) {
                entity.setDead();
                count++;
            }
        }
        return count;
    }

    private static List<Entity> testEntities(WorldServer world) {
        List<Entity> entities = new ArrayList<>();
        for (Object loaded : world.loadedEntityList) {
            Entity entity = (Entity) loaded;
            if (!entity.isDead && DirectForgePlatformAdapter.isTestEntity(entity)) {
                entities.add(entity);
            }
        }
        return entities;
    }
}
