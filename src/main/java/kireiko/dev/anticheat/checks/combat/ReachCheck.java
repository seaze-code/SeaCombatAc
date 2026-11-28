package kireiko.dev.anticheat.checks.combat;

import kireiko.dev.anticheat.api.PacketCheckHandler;
import kireiko.dev.anticheat.api.data.ConfigLabel;
import kireiko.dev.anticheat.api.events.UseEntityEvent;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.managers.CheckManager;
import kireiko.dev.anticheat.utils.ConfigCache;
import kireiko.dev.anticheat.utils.cache.EntityCache;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Lag-compensated 3D BoundingBox Reach & Hitbox detector.
 *
 * Uses main-thread 20 TPS BoundingBox history from {@link EntityCache}, evaluates
 * both pre-tick (from) and post-tick (to) attacker eye positions across the player's
 * transaction ping window, and respects 1.20.5+ ENTITY_INTERACTION_RANGE attributes.
 */
public final class ReachCheck implements PacketCheckHandler {

    private final PlayerProfile profile;
    private Map<String, Object> localCfg = new TreeMap<>();
    private double buffer = 0.0;
    private long lastFlagTime = 0L;

    public ReachCheck(PlayerProfile profile) {
        this.profile = profile;
        if (CheckManager.classCheck(this.getClass())) {
            this.localCfg = CheckManager.getConfig(this.getClass());
        }
    }

    @Override
    public ConfigLabel config() {
        localCfg.put("enabled", true);
        // Vanilla survival reach is 3.00b; +0.12b tolerance covers client 0.03 movement lerp
        // and sub-tick interpolation without letting 3.3b+ reach bypass.
        localCfg.put("reachBuffer", 0.12);
        // Standard 1.8 hitbox border (0.10) + slight entity velocity interpolation (0.05)
        localCfg.put("hitboxMargin", 0.15);
        localCfg.put("cancelInvalidHits", true);
        localCfg.put("bufferThreshold", 3.0);
        localCfg.put("addGlobalVl", 20);
        return new ConfigLabel("reach", localCfg);
    }

    @Override
    public void applyConfig(Map<String, Object> params) {
        this.localCfg = params;
    }

    @Override
    public Map<String, Object> getConfig() {
        return localCfg;
    }

    @Override
    public void event(Object o) {
        if (!Boolean.TRUE.equals(localCfg.get("enabled"))) return;
        if (!(o instanceof UseEntityEvent)) return;

        UseEntityEvent event = (UseEntityEvent) o;
        if (!event.isAttack()) return;
        if (profile.isCachedCombatExempt()) return;

        // Skip shortly after teleport to avoid desync false positives
        long now = System.currentTimeMillis();
        if (now - profile.getLastTeleport() < 1000L) return;

        Player attacker = profile.getPlayer();
        if (attacker == null || !attacker.isOnline()) return;

        Entity target = event.getTarget();
        if (!(target instanceof LivingEntity)) return;

        int targetId = event.getEntityId();
        EntityCache.markCombatTarget(targetId, now);

        EntityCache.BoxSnapshot[] history = EntityCache.getBoxHistory(targetId);
        // If we don't have tick-sampled history yet (e.g. first hit on a freshly-attacked mob),
        // skip rather than false-flagging without lag compensation.
        if (history.length == 0) return;

        Location to = profile.getTo();
        Location from = profile.getFrom();
        if (to == null || to.getWorld() == null) return;
        UUID attackerWorldUid = to.getWorld().getUID();

        double eyeHeight = profile.getCachedEyeHeight();
        double toEx = to.getX(), toEy = to.getY() + eyeHeight, toEz = to.getZ();
        boolean hasFrom = (from != null && from.getWorld() != null && from.getWorld().getUID().equals(attackerWorldUid));
        double fromEx = hasFrom ? from.getX() : toEx;
        double fromEy = hasFrom ? from.getY() + eyeHeight : toEy;
        double fromEz = hasFrom ? from.getZ() : toEz;

        // Ping window: transactionPing + 150ms (3 ticks of client entity interpolation)
        long pingMs = profile.getTransactionPing();
        if (pingMs <= 0L) pingMs = 120L;
        pingMs = Math.max(50L, Math.min(900L, pingMs));
        long windowStart = now - (pingMs + 150L);

        double margin = ((Number) localCfg.getOrDefault("hitboxMargin", 0.15)).doubleValue();
        double minDistance = Double.MAX_VALUE;
        int checkedSnapshots = 0;

        for (EntityCache.BoxSnapshot snap : history) {
            if (snap == null || !attackerWorldUid.equals(snap.worldUid)) continue;
            // Always include the newest snapshot plus all snapshots within the ping window
            if (checkedSnapshots > 0 && snap.timestamp < windowStart) break;
            checkedSnapshots++;

            double dTo = snap.distanceToPoint(toEx, toEy, toEz, margin);
            if (dTo < minDistance) minDistance = dTo;
            if (hasFrom) {
                double dFrom = snap.distanceToPoint(fromEx, fromEy, fromEz, margin);
                if (dFrom < minDistance) minDistance = dFrom;
            }
        }

        if (checkedSnapshots == 0 || minDistance == Double.MAX_VALUE) return;

        double baseReach = profile.getCachedEntityReach();
        double reachBuffer = ((Number) localCfg.getOrDefault("reachBuffer", 0.12)).doubleValue();
        double maxReach = baseReach + reachBuffer;

        if (minDistance > maxReach && minDistance < 10.0) {
            double excess = minDistance - maxReach;
            // Scale buffer by how blatant the reach excess is (small borderline hits need multiple consecutive hits)
            buffer += Math.min(1.8, 0.5 + excess * 1.4);

            double threshold = ((Number) localCfg.getOrDefault("bufferThreshold", 3.0)).doubleValue();
            if (buffer >= threshold) {
                if (Boolean.TRUE.equals(localCfg.get("cancelInvalidHits")) && ConfigCache.PREVENTION > 0) {
                    event.setCancelled(true);
                }
                buffer = Math.max(0.0, buffer - 1.2);
                lastFlagTime = now;
                float vl = ((Number) localCfg.getOrDefault("addGlobalVl", 20)).floatValue() / 10.0f;
                profile.punish(
                        "Reach",
                        "LagComp",
                        String.format(Locale.US, "dist=%.2fb max=%.2fb ping=%dms", minDistance, maxReach, pingMs),
                        vl
                );
            }
        } else {
            if (now - lastFlagTime > 600L) {
                buffer = Math.max(0.0, buffer - 0.25);
            }
        }
    }
}
