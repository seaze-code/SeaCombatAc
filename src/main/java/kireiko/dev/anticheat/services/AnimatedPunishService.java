package kireiko.dev.anticheat.services;

import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.core.AsyncScheduler;
import kireiko.dev.anticheat.core.FoliaScheduler;
import kireiko.dev.millennium.vectors.Pair;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

public final class AnimatedPunishService {
    private static final List<PlayerProfile> punished = new CopyOnWriteArrayList<>();
    private static final List<Object[]> endAnim = new CopyOnWriteArrayList<>();

    public static void punish(PlayerProfile profile, Pair<String, String> bane) {
        profile.setBanAnimPositions(new Pair<>(profile.getTo().clone(), profile.getTo().clone()));
        profile.setBanAnimInfo(bane);
        punished.add(profile);
    }

    public static void init() {
        FoliaScheduler.runGlobalTimer(() -> AsyncScheduler.run(() -> {
            punishAnim();
            outAnim();
        }), 1L, 1L);
    }

    private static void punishAnim() {
        Set<PlayerProfile> rm = new HashSet<>();
        for (PlayerProfile profile : punished) {
            if (profile.punishAnimation > 100) {
                Player player = profile.getPlayer();
                FoliaScheduler.runEntity(player, () -> {
                    for (int i = 0; i < 10; i++) {
                        p(player.getWorld(), profile.getTo(), Particle.FLAME, 10);
                    }
                    endAnim.add(new Object[]{profile.getTo(), 0, player.getWorld()});
                    FoliaScheduler.teleport(player, profile.getBanAnimPositions().getY());
                    FoliaScheduler.runEntityDelayed(player, () -> {
                        if (profile.getBanAnimInfo() != null) {
                            player.damage(900);
                            profile.forcePunish(profile.getBanAnimInfo().getX(), profile.getBanAnimInfo().getY());
                        }
                    }, 1L);
                });
                rm.add(profile);
            } else {
                playAnimation(profile, profile.punishAnimation);
            }
            profile.punishAnimation += 2;
        }
        punished.removeAll(rm);
    }

    private static void outAnim() {
        List<Object[]> toRemove = new ArrayList<>();
        for (Object[] object : endAnim) {
            Location l = (Location) object[0];
            World w = (World) object[2];
            int progress = (int) object[1];
            double d = circIn(0, 20, progress);
            if (progress > 100) {
                toRemove.add(object);
            } else {
                for (int i = 0; i < 360; i += 30) {
                    double angle = Math.toRadians(i);
                    for (double y = -7; y < 4; y++) {
                        p(w, new Location(w, l.getX() + -Math.sin(angle) * d,
                                        l.getY() + y, l.getZ() + Math.cos(angle) * d),
                                Particle.ENCHANTED_HIT, 1);
                    }
                }
                object[1] = progress + 4;
            }
        }
        endAnim.removeAll(toRemove);
    }

    private static void playAnimation(PlayerProfile iPlayer, int percent) {
        World w = iPlayer.getPlayer().getWorld();
        Location l = iPlayer.getBanAnimPositions().getY().clone().add(0, circOut(0, 5, percent), 0);
        l.setWorld(w);
        {
            Location l1 = l.clone().add(0, -0.4, 0);
            Particle p = Particle.DRIPPING_LAVA;
            double d = 2.5 - circOut(0, 2, percent);
            double circular = 2;
            double angle1 = Math.toRadians(percent * (3.6 * circular));
            double angle2 = Math.toRadians((percent * (3.6 * circular)) + 180);
            p(w, new Location(w, l1.getX() + -Math.sin(angle1) * d, l1.getY(), l1.getZ() + Math.cos(angle1) * d), p, 1);
            p(w, new Location(w, l1.getX() + -Math.sin(angle2) * d, l1.getY(), l1.getZ() + Math.cos(angle2) * d), p, 1);
        }

        {
            Location l1 = l.clone().add(0, 1, 0);
            Particle p = Particle.ANGRY_VILLAGER;
            double d = 12 - circOut(0, 11.9, percent);
            double circular = 1;
            double angle1 = Math.toRadians(percent * (3.6 * circular));
            double angle2 = Math.toRadians((percent * (3.6 * circular)) + 180);
            p(w, new Location(w, l1.getX() + -Math.sin(angle1) * d, l1.getY(), l1.getZ() + Math.cos(angle1) * d), p, 2);
            p(w, new Location(w, l1.getX() + -Math.sin(angle2) * d, l1.getY(), l1.getZ() + Math.cos(angle2) * d), p, 2);
        }

        {
            for (double d = 0; d < 5; d += 0.4) {
                Location l1 = l.clone().add(0, d, 0);
                p(w, l1, Particle.ENCHANT, 1);
            }
        }
        FoliaScheduler.teleport(iPlayer.getPlayer(), l);
    }

    private static void p(World w, Location l, Particle p, int c) {
        FoliaScheduler.runRegion(l, () -> w.spawnParticle(p, l, c));
    }

    private static double circOut(double from, double to, int percent) {
        percent = Math.max(0, Math.min(100, percent));
        double change = to - from;
        double progress = percent / 100.0;
        return from + change * Math.sqrt(1 - Math.pow(progress - 1, 2));
    }

    public static double circIn(double from, double to, int percent) {
        percent = Math.max(0, Math.min(100, percent));
        double change = to - from;
        double progress = percent / 100.0;
        return from - change * (Math.sqrt(1 - Math.pow(progress, 2)) - 1);
    }
}
