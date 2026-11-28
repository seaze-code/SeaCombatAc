package kireiko.dev.anticheat.checks.combat;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.events.PacketEvent;
import kireiko.dev.anticheat.api.PacketCheckHandler;
import kireiko.dev.anticheat.api.data.ConfigLabel;
import kireiko.dev.anticheat.api.events.CPacketEvent;
import kireiko.dev.anticheat.api.events.MoveEvent;
import kireiko.dev.anticheat.api.events.UseEntityEvent;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.managers.CheckManager;
import kireiko.dev.anticheat.utils.ConfigCache;
import kireiko.dev.anticheat.utils.cache.EntityCache;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Protocol-accurate PvP KillAura packet detector:
 * - MultiAura: hitting two distinct living entities in the exact same client tick (zero lag-burst FPs).
 * - NoSwing: tick-aligned ARM_ANIMATION verification supporting BOTH 1.8 (swing-before-hit)
 *            and 1.9-1.21+ (hit-before-swing) packet orders with zero vanilla FPs.
 * - Angle: lag-compensated 3D AABB ray-angle check that only flags blatant out-of-FOV hits.
 */
public final class KillAuraPacketCheck implements PacketCheckHandler {

    private final PlayerProfile profile;
    private Map<String, Object> localCfg = new TreeMap<>();

    // MultiAura tick state
    private long lastAttackTick = -1L;
    private int lastTargetId = -1;

    // Order-independent NoSwing tick state
    private long lastSwingTick = -1L;
    private boolean pendingSwingCheck = false;
    private double noSwingBuffer = 0.0;

    // Lag-compensated Angle state
    private double fovBuffer = 0.0;

    public KillAuraPacketCheck(PlayerProfile profile) {
        this.profile = profile;
        if (CheckManager.classCheck(this.getClass())) {
            this.localCfg = CheckManager.getConfig(this.getClass());
        }
    }

    @Override
    public ConfigLabel config() {
        localCfg.put("enabled", true);
        localCfg.put("checkMultiAura", true);
        localCfg.put("checkNoSwing", true);
        localCfg.put("checkOutOfFov", true);
        localCfg.put("maxFovAngleDeg", 82.0);
        localCfg.put("addGlobalVl", 25);
        return new ConfigLabel("killaura_packet", localCfg);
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

        // 1. Track ARM_ANIMATION swing on current client tick
        if (o instanceof CPacketEvent) {
            PacketEvent pe = ((CPacketEvent) o).getPacketEvent();
            if (pe.getPacket().getType().equals(PacketType.Play.Client.ARM_ANIMATION)) {
                lastSwingTick = profile.getTickCount();
                pendingSwingCheck = false;
            }
            return;
        }

        // 2. On next client tick (MoveEvent), finalize NoSwing check for the previous tick's attack.
        //    This handles BOTH 1.8 (ARM_ANIMATION -> USE_ENTITY) and 1.9+ (USE_ENTITY -> ARM_ANIMATION)!
        if (o instanceof MoveEvent) {
            if (pendingSwingCheck && Boolean.TRUE.equals(localCfg.get("checkNoSwing"))) {
                pendingSwingCheck = false;
                noSwingBuffer += 1.0;
                if (noSwingBuffer >= 3.0) {
                    noSwingBuffer = 1.0;
                    float vl = ((Number) localCfg.getOrDefault("addGlobalVl", 25)).floatValue() / 10.0f;
                    profile.punish("KillAura", "NoSwing", "attack without ARM_ANIMATION in tick", vl * 0.8f);
                }
            }
            return;
        }

        if (!(o instanceof UseEntityEvent)) return;
        UseEntityEvent event = (UseEntityEvent) o;
        if (!event.isAttack()) return;
        if (profile.isCachedCombatExempt()) return;

        Player attacker = profile.getPlayer();
        if (attacker == null || !attacker.isOnline()) return;

        long now = System.currentTimeMillis();
        if (now - profile.getLastTeleport() < 1000L) return;

        long currentTick = profile.getTickCount();
        float vl = ((Number) localCfg.getOrDefault("addGlobalVl", 25)).floatValue() / 10.0f;
        int targetId = event.getEntityId();
        Entity target = event.getTarget();

        // A. MultiAura: attacking 2 distinct living entities in the exact same client tick
        if (Boolean.TRUE.equals(localCfg.get("checkMultiAura")) && target instanceof LivingEntity) {
            if (lastTargetId != -1 && lastTargetId != targetId && lastAttackTick == currentTick) {
                if (ConfigCache.PREVENTION > 0) event.setCancelled(true);
                profile.punish(
                        "KillAura",
                        "MultiAura",
                        String.format(Locale.US, "2 entities in same tick (%d -> %d)", lastTargetId, targetId),
                        vl
                );
            }
        }
        lastTargetId = targetId;
        lastAttackTick = currentTick;

        // B. Schedule NoSwing verification (if swing wasn't already received on this tick)
        if (Boolean.TRUE.equals(localCfg.get("checkNoSwing"))) {
            if (lastSwingTick == currentTick) {
                pendingSwingCheck = false;
                noSwingBuffer = Math.max(0.0, noSwingBuffer - 0.25);
            } else {
                pendingSwingCheck = true;
            }
        }

        // C. Lag-compensated 3D AABB Out-of-FOV check
        if (Boolean.TRUE.equals(localCfg.get("checkOutOfFov")) && target instanceof LivingEntity) {
            EntityCache.markCombatTarget(targetId, now);
            EntityCache.BoxSnapshot[] history = EntityCache.getBoxHistory(targetId);
            if (history.length == 0) return;

            Location to = profile.getTo();
            Location from = profile.getFrom();
            if (to == null || to.getWorld() == null) return;
            UUID worldUid = to.getWorld().getUID();

            double eyeHeight = profile.getCachedEyeHeight();
            Vector dirTo = to.getDirection();
            boolean hasFrom = (from != null && from.getWorld() != null && from.getWorld().getUID().equals(worldUid));
            Vector dirFrom = hasFrom ? from.getDirection() : dirTo;

            long pingMs = profile.getTransactionPing();
            if (pingMs <= 0L) pingMs = 120L;
            pingMs = Math.max(50L, Math.min(900L, pingMs));
            long windowStart = now - (pingMs + 150L);

            double minAngle = Double.MAX_VALUE;
            double minDist = Double.MAX_VALUE;
            int checked = 0;

            for (EntityCache.BoxSnapshot snap : history) {
                if (snap == null || !worldUid.equals(snap.worldUid)) continue;
                if (checked > 0 && snap.timestamp < windowStart) break;
                checked++;

                double dist = snap.distanceToPoint(to.getX(), to.getY() + eyeHeight, to.getZ(), 0.2);
                if (dist < minDist) minDist = dist;

                double angTo = snap.minAngleToRayDeg(
                        to.getX(), to.getY() + eyeHeight, to.getZ(),
                        dirTo.getX(), dirTo.getY(), dirTo.getZ(), 0.25
                );
                if (angTo < minAngle) minAngle = angTo;

                if (hasFrom) {
                    double angFrom = snap.minAngleToRayDeg(
                            from.getX(), from.getY() + eyeHeight, from.getZ(),
                            dirFrom.getX(), dirFrom.getY(), dirFrom.getZ(), 0.25
                    );
                    if (angFrom < minAngle) minAngle = angFrom;
                }
            }

            // Only evaluate when target isn't overlapping the attacker's body
            if (checked > 0 && minDist > 1.8 && minDist < 8.0) {
                double maxAngle = ((Number) localCfg.getOrDefault("maxFovAngleDeg", 82.0)).doubleValue();
                if (minAngle > maxAngle) {
                    fovBuffer += 1.0;
                    if (fovBuffer >= 3.0) {
                        fovBuffer = 1.0;
                        if (ConfigCache.PREVENTION > 0) event.setCancelled(true);
                        profile.punish(
                                "KillAura",
                                "Angle",
                                String.format(Locale.US, "fov=%.1fdeg dist=%.2fb", minAngle, minDist),
                                vl
                        );
                    }
                } else {
                    fovBuffer = Math.max(0.0, fovBuffer - 0.25);
                }
            }
        }
    }
}
