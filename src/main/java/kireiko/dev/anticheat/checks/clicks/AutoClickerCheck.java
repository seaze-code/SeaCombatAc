package kireiko.dev.anticheat.checks.clicks;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.events.PacketEvent;
import kireiko.dev.anticheat.api.PacketCheckHandler;
import kireiko.dev.anticheat.api.data.ConfigLabel;
import kireiko.dev.anticheat.api.events.*;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.managers.CheckManager;
import kireiko.dev.anticheat.services.SimulationFlagService;
import kireiko.dev.anticheat.utils.ConfigCache;
import kireiko.dev.millennium.math.Simplification;
import kireiko.dev.millennium.math.Statistics;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.regex.Pattern;

public final class AutoClickerCheck implements PacketCheckHandler {
    private final PlayerProfile profile;
    private long oldTime = System.currentTimeMillis(),
                    lastMove = System.currentTimeMillis(), lastAttack = System.currentTimeMillis();
    private boolean enabled = false;
    private final List<Long> stack = new ArrayList<>();
    private final Deque<Long> cpsWindow = new ArrayDeque<>();
    private final Deque<Double> recentIntervalsMs = new ArrayDeque<>();
    private long lastArmMs = 0L;
    private double consistencyBuffer = 0.0;
    private boolean entropyQuery = false;
    private Map<String, Object> localCfg = new TreeMap<>();

    @Override
    public ConfigLabel config() {
        localCfg.put("enabled", true);
        localCfg.put("maxCps", 22);
        localCfg.put("checkZeroVariance", true);
        localCfg.put("addGlobalVl", 20);
        return new ConfigLabel("auto_clicker", localCfg);
    }
    @Override
    public void applyConfig(Map<String, Object> params) {
        localCfg = params;
    }

    @Override
    public Map<String, Object> getConfig() {
        return localCfg;
    }


    public AutoClickerCheck(PlayerProfile profile) {
        this.profile = profile;
        if (CheckManager.classCheck(this.getClass()))
            this.localCfg = CheckManager.getConfig(this.getClass());
    }

    @Override
    public void event(Object o) {
        if (!(boolean) localCfg.get("enabled")) return;
        if (o instanceof CPacketEvent) {
            PacketEvent event = ((CPacketEvent) o).getPacketEvent();
            PacketType type = event.getPacket().getType();
            if (type.equals(PacketType.Play.Client.BLOCK_DIG)) {
                enabled = false;
            } else if (type.equals(PacketType.Play.Client.USE_ENTITY)) {
                lastAttack = System.currentTimeMillis();
                enabled = true;
            } else if (type.equals(PacketType.Play.Client.ARM_ANIMATION)) {
                long now = System.currentTimeMillis();
                long delay = (now - oldTime) / 50;
                if (enabled && lastMove + 500 > now && lastAttack + 7000 > now) {
                    checkRealtimeCpsAndVariance(now);
                    if (delay < 25) {
                        stack.add(delay);
                        if (stack.size() > 100) {
                            check();
                        }
                    }
                }
                oldTime = now;
                lastArmMs = now;
            }
        } else if (o instanceof NoRotationEvent || o instanceof RotationEvent || o instanceof MoveEvent) {
            lastMove = System.currentTimeMillis();
        }
    }

    private void checkRealtimeCpsAndVariance(long now) {
        cpsWindow.addLast(now);
        while (!cpsWindow.isEmpty() && now - cpsWindow.peekFirst() > 1000L) {
            cpsWindow.pollFirst();
        }
        int cps = cpsWindow.size();
        int maxCps = ((Number) localCfg.getOrDefault("maxCps", 22)).intValue();
        float vl = ((Number) localCfg.get("addGlobalVl")).floatValue() / 10.0f;

        if (cps > maxCps) {
            if (ConfigCache.PREVENTION > 0) {
                profile.setAttackBlockToTime(now + 400L);
            }
            profile.punish("AutoClicker", "CPS", "cps=" + cps + " > " + maxCps, vl);
        }

        if (lastArmMs > 0L && Boolean.TRUE.equals(localCfg.getOrDefault("checkZeroVariance", true))) {
            long interval = now - lastArmMs;
            if (interval > 0L && interval < 250L) {
                recentIntervalsMs.addLast((double) interval);
                if (recentIntervalsMs.size() > 20) {
                    recentIntervalsMs.pollFirst();
                }
                if (recentIntervalsMs.size() == 20) {
                    double sum = 0.0;
                    for (double v : recentIntervalsMs) sum += v;
                    double mean = sum / 20.0;
                    double var = 0.0;
                    for (double v : recentIntervalsMs) {
                        double d = v - mean;
                        var += d * d;
                    }
                    double stdDev = Math.sqrt(var / 20.0);
                    if (mean < 110.0 && stdDev < 2.0) {
                        consistencyBuffer += 1.0;
                        if (consistencyBuffer >= 2.0) {
                            profile.punish(
                                    "AutoClicker",
                                    "Consistency",
                                    String.format("mean=%.1fms std=%.2fms", mean, stdDev),
                                    vl
                            );
                            consistencyBuffer = 1.0;
                        }
                    } else {
                        consistencyBuffer = Math.max(0.0, consistencyBuffer - 0.5);
                    }
                }
            }
        }
    }

    private void check() {
        { // analysis
            final List<Double> kurtosisStack = new ArrayList<>();
            final List<Double> shannonStack = new ArrayList<>();
            final List<Double> localDeltaStack = new ArrayList<>();
            for (double delay : stack) {
                localDeltaStack.add(delay);
                if (localDeltaStack.size() >= 20) {
                    kurtosisStack.add(Statistics.getKurtosis(localDeltaStack));
                    shannonStack.add(Statistics.getShannonEntropy(localDeltaStack));
                    localDeltaStack.clear();
                }
            }
            final float vl = ((Number) localCfg.get("addGlobalVl")).floatValue() / 10;
            if (Statistics.getMax(kurtosisStack) < 0) {
                profile.punish("AutoClicker", "Kurtosis", "Analysis <negative> [" + kurtosisStack + "]", vl);
            } else {
                final List<Float> jiff = Statistics.getJiffDelta(shannonStack, 2);
                double min = Statistics.getMin(jiff);
                if (min < 0.04 && Statistics.getMax(jiff) < 0.06) {
                    if (!entropyQuery) {
                        entropyQuery = true;
                    } else {
                        profile.punish("AutoClicker", "Entropy", "Analysis <min> (" + jiff + ") => " + min, vl);
                    }
                } else {
                    entropyQuery = false;
                }
            }
        }
        stack.clear();
    }
}
