package kireiko.dev.anticheat.checks.combat;

import kireiko.dev.anticheat.api.PacketCheckHandler;
import kireiko.dev.anticheat.api.data.ConfigLabel;
import kireiko.dev.anticheat.api.events.MoveEvent;
import kireiko.dev.anticheat.api.events.UseEntityEvent;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.managers.CheckManager;
import kireiko.dev.anticheat.utils.ConfigCache;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Packet Criticals & Ground-Spoof Criticals detector.
 *
 * Uses main-thread-synced block/state exemptions (stairs, slabs, carpets, liquids,
 * climbables, ceilings, flying, vehicles) so vanilla PvP never false-flags, while
 * catching real packet-crit modules:
 * 1. GroundSpoof: attacking with onGround=false while deltaY == 0.0 across consecutive air ticks.
 * 2. PacketMicroHop: tiny sub-0.125 upward packet from ground immediately dropping back to ground Y.
 */
public final class CriticalsCheck implements PacketCheckHandler {

    private final PlayerProfile profile;
    private Map<String, Object> localCfg = new TreeMap<>();

    private boolean lastOnGround = true;
    private double groundY = Double.NaN;
    private double lastDeltaY = 0.0;
    private int zeroDeltaAirTicks = 0;
    private boolean sawMicroHopUp = false;
    private long microHopTick = -100L;
    private double buffer = 0.0;

    public CriticalsCheck(PlayerProfile profile) {
        this.profile = profile;
        if (CheckManager.classCheck(this.getClass())) {
            this.localCfg = CheckManager.getConfig(this.getClass());
        }
    }

    @Override
    public ConfigLabel config() {
        localCfg.put("enabled", true);
        localCfg.put("cancelInvalidCrits", true);
        localCfg.put("addGlobalVl", 15);
        return new ConfigLabel("criticals", localCfg);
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

        if (o instanceof MoveEvent) {
            MoveEvent move = (MoveEvent) o;
            boolean onGround = profile.isGround();
            double toY = move.getTo().getY();
            double dy = toY - move.getFrom().getY();

            if (profile.isCachedCritExempt() || System.currentTimeMillis() - profile.getLastTeleport() < 1000L) {
                zeroDeltaAirTicks = 0;
                sawMicroHopUp = false;
                lastOnGround = onGround;
                lastDeltaY = dy;
                return;
            }

            if (onGround) {
                groundY = toY;
                zeroDeltaAirTicks = 0;
                sawMicroHopUp = false;
            } else {
                if (Math.abs(dy) < 1e-6) {
                    zeroDeltaAirTicks = Math.min(20, zeroDeltaAirTicks + 1);
                } else {
                    zeroDeltaAirTicks = 0;
                }

                // Detect packet-crit signature: tiny upward micro-hop (0.0001..0.125) straight from ground
                if (lastOnGround && dy > 0.0001 && dy < 0.125) {
                    sawMicroHopUp = true;
                } else if (sawMicroHopUp && dy < 0.0 && !Double.isNaN(groundY) && Math.abs(toY - groundY) < 0.015) {
                    // Returned to exact ground Y while still claiming airborne -> packet crit!
                    microHopTick = profile.getTickCount();
                    sawMicroHopUp = false;
                } else if (dy >= 0.30) {
                    // Legitimate jump (vanilla jump velocity is ~0.42)
                    sawMicroHopUp = false;
                }
            }

            lastOnGround = onGround;
            lastDeltaY = dy;
            return;
        }

        if (!(o instanceof UseEntityEvent)) return;
        UseEntityEvent event = (UseEntityEvent) o;
        if (!event.isAttack() || !(event.getTarget() instanceof LivingEntity)) return;
        if (profile.isCachedCritExempt()) return;

        Player attacker = profile.getPlayer();
        if (attacker == null || !attacker.isOnline()) return;
        if (System.currentTimeMillis() - profile.getLastTeleport() < 1000L) return;

        boolean groundSpoof = (!profile.isGround() && zeroDeltaAirTicks >= 2);
        boolean packetMicroHop = (!profile.isGround() && (profile.getTickCount() - microHopTick) <= 2L);

        if (groundSpoof || packetMicroHop) {
            buffer += 1.0;
            if (buffer >= 3.0) {
                buffer = 1.0;
                if (Boolean.TRUE.equals(localCfg.get("cancelInvalidCrits")) && ConfigCache.PREVENTION > 0) {
                    event.setCancelled(true);
                }
                float vl = ((Number) localCfg.getOrDefault("addGlobalVl", 15)).floatValue() / 10.0f;
                String sub = groundSpoof ? "GroundSpoof" : "PacketMicroHop";
                profile.punish(
                        "Criticals",
                        sub,
                        String.format(Locale.US, "dy=%.4f airZero=%d", lastDeltaY, zeroDeltaAirTicks),
                        vl
                );
            }
        } else {
            buffer = Math.max(0.0, buffer - 0.35);
        }
    }
}
