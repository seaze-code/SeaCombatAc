package kireiko.dev.anticheat.core;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import kireiko.dev.anticheat.MX;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.util.concurrent.TimeUnit;

/**
 * 100% Folia & Paper unified scheduler bridge.
 * Never calls legacy {@code Bukkit.getScheduler()}, which throws
 * {@code UnsupportedOperationException} on Folia.
 */
public final class FoliaScheduler {

    private static final boolean FOLIA = detectFolia();

    private FoliaScheduler() {}

    private static boolean detectFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    public static boolean isFolia() {
        return FOLIA;
    }

    public static void runGlobal(Runnable task) {
        Bukkit.getGlobalRegionScheduler().run(MX.getInstance(), t -> task.run());
    }

    public static ScheduledTask runGlobalTimer(Runnable task, long delayTicks, long periodTicks) {
        long delay = Math.max(1L, delayTicks);
        long period = Math.max(1L, periodTicks);
        return Bukkit.getGlobalRegionScheduler().runAtFixedRate(MX.getInstance(), t -> task.run(), delay, period);
    }

    public static void runAsync(Runnable task) {
        Bukkit.getAsyncScheduler().runNow(MX.getInstance(), t -> task.run());
    }

    public static void runAsyncDelayed(Runnable task, long delayMs) {
        Bukkit.getAsyncScheduler().runDelayed(MX.getInstance(), t -> task.run(), Math.max(1L, delayMs), TimeUnit.MILLISECONDS);
    }

    public static ScheduledTask runAsyncTimer(Runnable task, long initialDelayMs, long periodMs) {
        return Bukkit.getAsyncScheduler().runAtFixedRate(
                MX.getInstance(),
                t -> task.run(),
                Math.max(1L, initialDelayMs),
                Math.max(1L, periodMs),
                TimeUnit.MILLISECONDS
        );
    }

    public static void runEntity(Entity entity, Runnable task) {
        if (entity == null) return;
        entity.getScheduler().run(MX.getInstance(), t -> task.run(), null);
    }

    public static void runEntityDelayed(Entity entity, Runnable task, long delayTicks) {
        if (entity == null) return;
        entity.getScheduler().runDelayed(MX.getInstance(), t -> task.run(), null, Math.max(1L, delayTicks));
    }

    public static ScheduledTask runEntityTimer(Entity entity, Runnable task, long delayTicks, long periodTicks) {
        if (entity == null) return null;
        return entity.getScheduler().runAtFixedRate(
                MX.getInstance(),
                t -> task.run(),
                null,
                Math.max(1L, delayTicks),
                Math.max(1L, periodTicks)
        );
    }

    public static void runRegion(Location location, Runnable task) {
        if (location == null || location.getWorld() == null) return;
        Bukkit.getRegionScheduler().run(MX.getInstance(), location, t -> task.run());
    }

    public static void teleport(Entity entity, Location location) {
        if (entity == null || location == null || location.getWorld() == null) return;
        entity.teleportAsync(location);
    }

    public static void cancelAll() {
        Bukkit.getGlobalRegionScheduler().cancelTasks(MX.getInstance());
        Bukkit.getAsyncScheduler().cancelTasks(MX.getInstance());
    }
}
