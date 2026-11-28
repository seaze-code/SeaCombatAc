package kireiko.dev.anticheat.services;

import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.core.FoliaScheduler;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Getter;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class SimulationFlagService {

    @Getter
    private static final List<Flag> flags = new CopyOnWriteArrayList<>();

    public static void init() {
        FoliaScheduler.runGlobalTimer(() -> {
            for (Flag flag : flags) {
                final Location nextLoc = flag.getLocation().clone().add(flag.getVector());
                FoliaScheduler.runRegion(nextLoc, () -> {
                    if (!isPointWall(nextLoc, 0.3)) {
                        flag.setLocation(nextLoc);
                        FoliaScheduler.teleport(flag.getProfile().getPlayer(), nextLoc);
                        flag.setVector(new Vector(
                                flag.vector.getX() * 0.91,
                                flag.vector.getY() - (0.08 * 0.98),
                                flag.vector.getZ() * 0.91));
                    } else {
                        flags.remove(flag);
                    }
                });
            }
        }, 1L, 1L);
    }

    private static boolean isPointWall(Location location, final double scale) {
        if (location.getWorld() == null) return true;
        final double x = location.getX();
        final double y = location.getY() + 0.1;
        final double z = location.getZ();
        for (int dx = -1; dx <= 1; ++dx) {
            for (int dy = -1; dy <= 1; ++dy) {
                for (int dz = -1; dz <= 1; ++dz) {
                    final Material material = new Location(location.getWorld(),
                            x + (double) dx * scale,
                            y + (double) dy * scale,
                            z + (double) dz * scale).getBlock().getType();
                    if (!material.isAir()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Data
    @AllArgsConstructor
    public static class Flag {
        private final PlayerProfile profile;
        private Location location;
        private Vector vector;
    }
}
