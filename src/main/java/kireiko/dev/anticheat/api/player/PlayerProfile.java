package kireiko.dev.anticheat.api.player;

import kireiko.dev.anticheat.MX;
import kireiko.dev.anticheat.api.CheckPacketRegister;
import kireiko.dev.anticheat.api.PacketCheckHandler;
import kireiko.dev.anticheat.api.data.CombatEvidence;
import kireiko.dev.anticheat.api.events.MXFlagEvent;
import kireiko.dev.anticheat.core.FoliaScheduler;
import kireiko.dev.anticheat.managers.CheckManager;
import kireiko.dev.anticheat.services.AnimatedPunishService;
import kireiko.dev.anticheat.utils.ConfigCache;
import kireiko.dev.anticheat.utils.MessageUtils;
import kireiko.dev.anticheat.utils.protocol.ProtocolLib;
import kireiko.dev.millennium.math.Statistics;
import kireiko.dev.millennium.types.EvictingList;
import kireiko.dev.millennium.vectors.Pair;
import lombok.Data;
import lombok.SneakyThrows;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.*;

@Data
public final class PlayerProfile {

    private static final Attribute ENTITY_INTERACTION_RANGE_ATTR = resolveEntityRangeAttribute();

    private static Attribute resolveEntityRangeAttribute() {
        for (String name : new String[]{"ENTITY_INTERACTION_RANGE", "PLAYER_ENTITY_INTERACTION_RANGE"}) {
            try {
                return Attribute.valueOf(name);
            } catch (IllegalArgumentException ignored) {}
        }
        return null;
    }

    private final Player player;
    private final Set<PacketCheckHandler> checks = new HashSet<>();
    private final List<Location> pastLoc = new EvictingList<>(20);
    private final List<Long> ping = new EvictingList<>(10);
    private final List<Integer> sensitivity = new EvictingList<>(14);
    private final SensitivityProcessor sensitivityProcessor = new SensitivityProcessor(this);
    private final CinematicComponent cinematicComponent = new CinematicComponent(this);
    private final List<String> logs = Collections.synchronizedList(new ArrayList<>());
    private final CombatEvidence combatEvidence = new CombatEvidence();
    public volatile boolean transactionSentKeep;
    public volatile boolean transactionBoot = true;
    public volatile long transactionTime, transactionLastTime, transactionPing;
    public volatile short transactionId;
    public volatile int airTicks, flagCount, punishAnimation, teleportTicks;
    public volatile long tickCount = 0L;
    public volatile boolean sneaking = false, sprinting = false, ground = false;
    private volatile boolean cinematic = false;
    private volatile Location to;
    private volatile Location from;
    private volatile float vl;
    private volatile long attackBlockToTime, lastTeleport = 0;
    private volatile boolean alerts, debug, ignoreExitBan, ignoreFirstTick = true;

    // Main-thread synced snapshot fields (read safely from Netty threads with zero Bukkit calls)
    private volatile double cachedEyeHeight = 1.62;
    private volatile double cachedEntityReach = 3.0;
    private volatile boolean cachedCombatExempt = false;
    private volatile boolean cachedCritExempt = false;

    private Pair<String, String> banAnimInfo;
    private Pair<Location, Location> banAnimPositions;
    private final Object instance;

    public PlayerProfile(Player player) {
        this.player = player;
        this.to = this.from = player.getLocation();
        this.instance = this;
        syncMainThreadState(player);
    }

    /** Called on the main server thread every tick (20 TPS) to safely cache Bukkit state for async checks. */
    public void syncMainThreadState(Player p) {
        GameMode gm = p.getGameMode();
        this.cachedCombatExempt = (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR);
        this.cachedEyeHeight = p.getEyeHeight();

        double reach = 3.0;
        if (ENTITY_INTERACTION_RANGE_ATTR != null) {
            AttributeInstance inst = p.getAttribute(ENTITY_INTERACTION_RANGE_ATTR);
            if (inst != null && inst.getValue() > 0.0) {
                reach = inst.getValue();
            }
        }
        this.cachedEntityReach = reach;

        boolean critExempt = this.cachedCombatExempt
                || p.isFlying()
                || p.isGliding()
                || p.isInsideVehicle()
                || p.isSwimming()
                || p.isInWater();

        if (!critExempt) {
            Location loc = p.getLocation();
            int bx = loc.getBlockX();
            int by = loc.getBlockY();
            int bz = loc.getBlockZ();
            if (loc.getWorld() != null && loc.getWorld().isChunkLoaded(bx >> 4, bz >> 4)) {
                // Check blocks at feet, below feet, and head ceiling for stairs/slabs/liquids/climbables/head-hitter
                Block feet = loc.getWorld().getBlockAt(bx, by, bz);
                Block below = loc.getWorld().getBlockAt(bx, by - 1, bz);
                Block head = loc.getWorld().getBlockAt(bx, by + 2, bz);
                if (isSpecialCritBlock(feet.getType()) || isSpecialCritBlock(below.getType()) || head.getType().isSolid()) {
                    critExempt = true;
                }
            }
        }
        this.cachedCritExempt = critExempt;
    }

    private static boolean isSpecialCritBlock(Material m) {
        if (m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR) return false;
        String n = m.name();
        return n.contains("STAIR") || n.contains("SLAB") || n.contains("CARPET")
                || n.contains("SNOW") || n.contains("WATER") || n.contains("LAVA")
                || n.contains("WEB") || n.contains("LADDER") || n.contains("VINE")
                || n.contains("SCAFFOLD") || n.contains("SOUL_SAND") || n.contains("HONEY")
                || n.contains("SLIME") || n.contains("BOAT") || n.contains("BED")
                || n.contains("FENCE") || n.contains("WALL") || n.contains("TRAPDOOR")
                || n.contains("LILY") || n.contains("BUBBLE") || n.contains("BERRY")
                || n.contains("POWDER_SNOW");
    }

    public void punish(final String check, final String component, final String info, final float m) {
        if (!ConfigCache.BYPASS.equalsIgnoreCase("none")
                && this.player.hasPermission(ConfigCache.BYPASS)) {
            return;
        }
        // this.vl += 10.0f * m;
        final float addedVl = 10.0f * m;
        final float tempVl = this.vl + addedVl;
        final double vlLimit = ConfigCache.VL_LIMIT;
        MXFlagEvent event = new MXFlagEvent(this.player, check, component, info, tempVl, vlLimit);
        Bukkit.getPluginManager().callEvent(event); // forget to call event?
        if (event.isCancelled()) {
            return;
        }
        this.vl = tempVl;
        this.flagCount += (m == 0.0) ? 0 : 1;
        String builder = this.wrapString(ConfigCache.ALERT_MSG
                .replace("%check%", check)
                .replace("%component%", component)
                .replace("%info%", info));
        MessageUtils.sendMessagesToPlayers(MX.permission, builder);
        Set<CombatEvidence.Signal> review = combatEvidence.record(
                check, component, info, addedVl, tempVl, getTransactionPing(), System.nanoTime());
        if (review != null) {
            MessageUtils.sendMessagesToPlayers(MX.permission,
                    "&6[Combat review] &f" + player.getName() + " &7" + review
                            + " &8· &f/" + MX.command + " evidence " + player.getName());
        }
        if (ConfigCache.LOG_IN_FILES) {
            logs.add("[" + MessageUtils.getDate() + "] "
                    + this.getPlayer().getName()
                    + " >> " + check + " (" + component + ") " + info + " ["
                    + ((int) this.vl) + "/"
                    + ConfigCache.VL_LIMIT
                    + "]");
        }
        if (this.vl >= vlLimit) {
            if (ConfigCache.PUNISH_EFFECT) {
                AnimatedPunishService.punish(this, new Pair<>(check, info));
            } else {
                forcePunish(check, info);
            }
        } else if (this.vl >= vlLimit / 1.8) {
            if (flagCount > 2 && !ConfigCache.SUSPECTED.isEmpty()) {
                MessageUtils.sendMessagesToPlayersNative(
                        MX.permissionHead + "personal",
                        MX.permission,
                        this.wrapString(ConfigCache.SUSPECTED
                                .replace("%check%", check)
                                .replace("%info%", info))
                );
                this.flagCount = 0;
            }
        } else if (flagCount == 2 && !ConfigCache.UNUSUAL.isEmpty()) {
            MessageUtils.sendMessagesToPlayersNative(
                    MX.permissionHead + "personal",
                    MX.permission,
                    this.wrapString(ConfigCache.UNUSUAL
                            .replace("%check%", check)
                            .replace("%info%", info))
            );
        }
    }

    public void fade(float vl) {
        this.vl -= vl;
        if (this.vl < 0) this.vl = 0;
    }

    @SneakyThrows
    public void initChecks(Object dependency) {
        for (Class<? extends PacketCheckHandler> checkHandler : CheckManager.getChecks()) {
            this.checks.add(checkHandler.getConstructor(dependency.getClass()).newInstance(this));
        }
    }

    public void run(Object handler) {
        CheckPacketRegister.runCustom(handler, checks);
    }

    private String wrapString(String v) {
        return MessageUtils.wrapColors(v.replace("%player%", this.getPlayer().getName())
                .replace("%vl%", String.valueOf(this.vl))
                .replace("%vlLimit%", String.valueOf(ConfigCache.VL_LIMIT))
        );
    }

    public boolean ignoreCinematic() {
        return cinematic && ConfigCache.IGNORE_CINEMATIC;
    }

    public boolean toggleAlerts() {
        this.alerts = !this.alerts;
        return this.alerts;
    }

    public boolean toggleDebug() {
        this.debug = !this.debug;
        return this.debug;
    }

    public void forcePunish(String check, String info) {
        MX.bannedPerMinuteCount++;
        this.ignoreExitBan = true;
        this.vl = 0;
        FoliaScheduler.runGlobal(() -> {
            String banMsg = this.wrapString(ConfigCache.BAN_COMMAND
                    .replace("%check%", check)
                    .replace("%info%", info));
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), banMsg);
            this.setBanAnimInfo(null);
        });
    }

    public void debug(String msg) {
        if (debug)
            this.player.sendMessage(wrapString("&9&l[Debug] &f" + msg));
    }

    public void setAttackBlockToTime(long time) {
        if (time < System.currentTimeMillis() + 10) return;
        if (!ConfigCache.BYPASS.equalsIgnoreCase("none")
                && this.player.hasPermission(ConfigCache.BYPASS)) {
            return;
        }
        this.attackBlockToTime = time;
    }

    public int getEntityId() {
        return ProtocolLib.isTemporary(this.getPlayer())
                ? new Random().nextInt()
                : this.getPlayer().getEntityId();
    }

    public int calculateSensitivity() {
        if (Statistics.getDistinct(getSensitivity()) != getSensitivity().size()) {
            final Set<Integer> prev = new HashSet<>();
            for (int i : getSensitivity()) {
                if (prev.contains(i / 5)) {
                    return i;
                } else {
                    prev.add(i / 5);
                }
            }
        }
        return -1;
    }
    @Override public int hashCode() {
        return System.identityHashCode(this);
    }
    @Override public boolean equals(Object o) {
        return this == o;
    }
}
