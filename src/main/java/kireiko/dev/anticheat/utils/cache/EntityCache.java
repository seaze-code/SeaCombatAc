package kireiko.dev.anticheat.utils.cache;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import kireiko.dev.anticheat.MX;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 100% Folia & Paper thread-safe entity cache + per-entity EntityScheduler 20 TPS
 * BoundingBox ring buffer for true lag-compensated combat checks.
 *
 * Each player and active combat target is sampled exclusively on its OWN owning
 * region thread via {@code entity.getScheduler().runAtFixedRate(...)}, so Folia
 * never throws cross-region exceptions.
 */
public final class EntityCache {

    private static final int HISTORY_CAPACITY = 25; // 1.25s at 20 TPS
    private static final long ACTIVE_MOB_TTL_MS = 10_000L;

    public static final class BoxSnapshot {
        public final long timestamp;
        public final UUID worldUid;
        public final double minX, minY, minZ, maxX, maxY, maxZ;

        public BoxSnapshot(long timestamp, UUID worldUid, BoundingBox box) {
            this.timestamp = timestamp;
            this.worldUid = worldUid;
            this.minX = box.getMinX();
            this.minY = box.getMinY();
            this.minZ = box.getMinZ();
            this.maxX = box.getMaxX();
            this.maxY = box.getMaxY();
            this.maxZ = box.getMaxZ();
        }

        public double distanceToPoint(double x, double y, double z, double expand) {
            double dx = Math.max(0.0, Math.max((minX - expand) - x, x - (maxX + expand)));
            double dy = Math.max(0.0, Math.max((minY - expand) - y, y - (maxY + expand)));
            double dz = Math.max(0.0, Math.max((minZ - expand) - z, z - (maxZ + expand)));
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        public double minAngleToRayDeg(double ex, double ey, double ez, double dirX, double dirY, double dirZ, double expand) {
            double x0 = minX - expand, x1 = maxX + expand;
            double y0 = minY - expand, y1 = maxY + expand;
            double z0 = minZ - expand, z1 = maxZ + expand;

            if (ex >= x0 && ex <= x1 && ey >= y0 && ey <= y1 && ez >= z0 && ez <= z1) {
                return 0.0;
            }
            if (rayIntersects(ex, ey, ez, dirX, dirY, dirZ, x0, y0, z0, x1, y1, z1)) {
                return 0.0;
            }

            double bestDot = -1.0;
            double cx = (x0 + x1) * 0.5;
            double cy = (y0 + y1) * 0.5;
            double cz = (z0 + z1) * 0.5;
            bestDot = Math.max(bestDot, dotToPoint(ex, ey, ez, dirX, dirY, dirZ, cx, cy, cz));

            double[] xs = {x0, x1};
            double[] ys = {y0, y1};
            double[] zs = {z0, z1};
            for (double px : xs) {
                for (double py : ys) {
                    for (double pz : zs) {
                        double d = dotToPoint(ex, ey, ez, dirX, dirY, dirZ, px, py, pz);
                        if (d > bestDot) bestDot = d;
                    }
                }
            }
            return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, bestDot))));
        }

        private static double dotToPoint(double ex, double ey, double ez,
                                         double dirX, double dirY, double dirZ,
                                         double px, double py, double pz) {
            double vx = px - ex;
            double vy = py - ey;
            double vz = pz - ez;
            double lenSq = vx * vx + vy * vy + vz * vz;
            if (lenSq < 1e-8) return 1.0;
            return (vx * dirX + vy * dirY + vz * dirZ) / Math.sqrt(lenSq);
        }

        private static boolean rayIntersects(double ex, double ey, double ez,
                                             double dx, double dy, double dz,
                                             double x0, double y0, double z0,
                                             double x1, double y1, double z1) {
            double tmin = 0.0;
            double tmax = 12.0;

            if (Math.abs(dx) < 1e-8) {
                if (ex < x0 || ex > x1) return false;
            } else {
                double inv = 1.0 / dx;
                double t1 = (x0 - ex) * inv;
                double t2 = (x1 - ex) * inv;
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                tmin = Math.max(tmin, t1);
                tmax = Math.min(tmax, t2);
                if (tmin > tmax) return false;
            }

            if (Math.abs(dy) < 1e-8) {
                if (ey < y0 || ey > y1) return false;
            } else {
                double inv = 1.0 / dy;
                double t1 = (y0 - ey) * inv;
                double t2 = (y1 - ey) * inv;
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                tmin = Math.max(tmin, t1);
                tmax = Math.min(tmax, t2);
                if (tmin > tmax) return false;
            }

            if (Math.abs(dz) < 1e-8) {
                if (ez < z0 || ez > z1) return false;
            } else {
                double inv = 1.0 / dz;
                double t1 = (z0 - ez) * inv;
                double t2 = (z1 - ez) * inv;
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                tmin = Math.max(tmin, t1);
                tmax = Math.min(tmax, t2);
                if (tmin > tmax) return false;
            }
            return tmax >= 0.0;
        }
    }

    public static final class BoxRingBuffer {
        private final BoxSnapshot[] ring = new BoxSnapshot[HISTORY_CAPACITY];
        private volatile int writeIdx = 0;
        private volatile int count = 0;

        void push(BoxSnapshot snapshot) {
            int idx = writeIdx;
            ring[idx] = snapshot;
            writeIdx = (idx + 1) % HISTORY_CAPACITY;
            if (count < HISTORY_CAPACITY) count++;
        }

        public BoxSnapshot[] snapshot() {
            int c = count;
            if (c == 0) return new BoxSnapshot[0];
            BoxSnapshot[] out = new BoxSnapshot[c];
            int idx = writeIdx;
            for (int i = 0; i < c; i++) {
                int pos = (idx - 1 - i + HISTORY_CAPACITY) % HISTORY_CAPACITY;
                out[i] = ring[pos];
            }
            return out;
        }
    }

    private EntityCache() {}

    private static final Map<Integer, WeakReference<Entity>> CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, BoxRingBuffer> BOX_HISTORY = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> ACTIVE_MOB_EXPIRY = new ConcurrentHashMap<>();
    private static final Map<Integer, ScheduledTask> ACTIVE_SAMPLERS = new ConcurrentHashMap<>();

    public static Entity get(int entityId) {
        WeakReference<Entity> ref = CACHE.get(entityId);
        if (ref == null) return null;
        Entity e = ref.get();
        if (e == null) {
            untrack(entityId);
            return null;
        }
        return e;
    }

    public static void track(Entity entity) {
        if (entity == null) return;
        CACHE.put(entity.getEntityId(), new WeakReference<>(entity));
    }

    public static void untrack(int entityId) {
        CACHE.remove(entityId);
        BOX_HISTORY.remove(entityId);
        ACTIVE_MOB_EXPIRY.remove(entityId);
        ScheduledTask task = ACTIVE_SAMPLERS.remove(entityId);
        if (task != null) {
            try { task.cancel(); } catch (Throwable ignored) {}
        }
    }

    /**
     * Attaches a 20 TPS EntityScheduler sampler to a player.
     * Runs strictly on the player's owning region thread in Folia and auto-follows teleports.
     */
    public static void attachPlayerSampler(Player player, PlayerProfile profile) {
        if (player == null || profile == null) return;
        int id = player.getEntityId();
        track(player);

        ScheduledTask prev = ACTIVE_SAMPLERS.remove(id);
        if (prev != null) {
            try { prev.cancel(); } catch (Throwable ignored) {}
        }

        ScheduledTask task = player.getScheduler().runAtFixedRate(MX.getInstance(), scheduledTask -> {
            if (!player.isOnline() || !player.isValid()) {
                scheduledTask.cancel();
                ACTIVE_SAMPLERS.remove(id);
                return;
            }
            if (!player.isDead()) {
                BOX_HISTORY.computeIfAbsent(id, k -> new BoxRingBuffer())
                        .push(new BoxSnapshot(System.currentTimeMillis(), player.getWorld().getUID(), player.getBoundingBox()));
            }
            profile.syncMainThreadState(player);
        }, () -> ACTIVE_SAMPLERS.remove(id), 1L, 1L);

        if (task != null) {
            ACTIVE_SAMPLERS.put(id, task);
        }
    }

    /**
     * Marks a non-player living entity as an active combat target and attaches a region-safe
     * EntityScheduler sampler on that entity's owning thread.
     */
    public static void markCombatTarget(int entityId, long nowMs) {
        Entity e = get(entityId);
        if (!(e instanceof LivingEntity) || e instanceof Player) return;

        ACTIVE_MOB_EXPIRY.put(entityId, nowMs + ACTIVE_MOB_TTL_MS);
        if (ACTIVE_SAMPLERS.containsKey(entityId)) return;

        LivingEntity mob = (LivingEntity) e;
        ScheduledTask task = mob.getScheduler().runAtFixedRate(MX.getInstance(), scheduledTask -> {
            Long expiry = ACTIVE_MOB_EXPIRY.get(entityId);
            long now = System.currentTimeMillis();
            if (expiry == null || now > expiry || !mob.isValid() || mob.isDead()) {
                scheduledTask.cancel();
                ACTIVE_SAMPLERS.remove(entityId);
                ACTIVE_MOB_EXPIRY.remove(entityId);
                return;
            }
            BOX_HISTORY.computeIfAbsent(entityId, k -> new BoxRingBuffer())
                    .push(new BoxSnapshot(now, mob.getWorld().getUID(), mob.getBoundingBox()));
        }, () -> {
            ACTIVE_SAMPLERS.remove(entityId);
            ACTIVE_MOB_EXPIRY.remove(entityId);
        }, 1L, 1L);

        if (task != null) {
            ACTIVE_SAMPLERS.put(entityId, task);
        }
    }

    public static BoxSnapshot[] getBoxHistory(int entityId) {
        BoxRingBuffer buf = BOX_HISTORY.get(entityId);
        return buf != null ? buf.snapshot() : new BoxSnapshot[0];
    }

    public static void clear() {
        for (ScheduledTask task : ACTIVE_SAMPLERS.values()) {
            try { task.cancel(); } catch (Throwable ignored) {}
        }
        ACTIVE_SAMPLERS.clear();
        ACTIVE_MOB_EXPIRY.clear();
        BOX_HISTORY.clear();
        CACHE.clear();
    }
}
