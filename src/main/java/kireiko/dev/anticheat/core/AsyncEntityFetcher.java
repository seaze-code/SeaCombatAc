package kireiko.dev.anticheat.core;

import kireiko.dev.anticheat.utils.cache.EntityCache;
import org.bukkit.World;
import org.bukkit.entity.Entity;

import java.util.concurrent.CompletableFuture;

public final class AsyncEntityFetcher {
    public static CompletableFuture<Entity> getEntityFromIDAsync(final World world, final int entityId) {
        return CompletableFuture.completedFuture(EntityCache.get(entityId));
    }
}
