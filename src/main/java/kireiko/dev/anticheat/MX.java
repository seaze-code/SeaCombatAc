package kireiko.dev.anticheat;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import kireiko.dev.anticheat.api.data.PlayerContainer;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.commands.MXCommandHandler;
import kireiko.dev.anticheat.core.AsyncScheduler;
import kireiko.dev.anticheat.core.FoliaScheduler;
import kireiko.dev.anticheat.listeners.*;
import kireiko.dev.anticheat.managers.CheckManager;
import kireiko.dev.anticheat.services.AnimatedPunishService;
import kireiko.dev.anticheat.services.FunThingsService;
import kireiko.dev.anticheat.services.SimulationFlagService;
import kireiko.dev.anticheat.utils.ConfigCache;
import kireiko.dev.anticheat.utils.cache.EntityCache;
import kireiko.dev.anticheat.utils.version.VersionUtil;
import kireiko.dev.millennium.ml.ClientML;
import kireiko.dev.millennium.types.EvictingList;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MX extends JavaPlugin {

    public static final String
            command = "seacombatac",
            name = "SeaCombatAC",
            permissionHead = "seacombatac.",
            permission = permissionHead + "admin";
    public static volatile int bannedPerMinuteCount = 0;
    public static List<Integer> bannedPerMinuteList = new EvictingList<>(60);
    public static volatile int blockedPerMinuteCount = 0;
    public static List<Integer> blockedPerMinuteList = new EvictingList<>(60);
    @Getter
    private static MX instance;
    private boolean enabledCleanly = false;

    @Override
    public void onEnable() {
        instance = this;

        // Hard runtime gate: Java 25+ and Minecraft 1.21.11 - 26.3 ONLY
        if (!VersionUtil.isJava25OrAbove()) {
            getLogger().severe("============================================================");
            getLogger().severe("SeaCombatAC requires Java 25 or newer!");
            getLogger().severe("Detected Java: " + VersionUtil.getJavaFeatureVersion());
            getLogger().severe("Plugin will now disable.");
            getLogger().severe("============================================================");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        if (!VersionUtil.isSupportedMinecraftVersion()) {
            getLogger().severe("============================================================");
            getLogger().severe("SeaCombatAC ONLY supports Minecraft 1.21.11 - 26.3!");
            getLogger().severe("Detected Minecraft version: " + VersionUtil.getVersion());
            getLogger().severe("Servers below 1.21.11 or above 26.3 are NOT supported.");
            getLogger().severe("Plugin will now disable.");
            getLogger().severe("============================================================");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        CheckManager.init();
        saveDefaultConfig();
        ConfigCache.loadConfig();
        kireiko.dev.anticheat.managers.DatasetManager.init();

        getLogger().info("Loading listeners (Platform: " + (FoliaScheduler.isFolia() ? "Folia" : "Paper")
                + ", MC " + VersionUtil.getVersion() + ", Java " + VersionUtil.getJavaFeatureVersion() + ")...");
        loadListeners();

        // Attach Folia-safe per-entity samplers for any players already online (e.g. reload)
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerContainer.init(p);
            PlayerProfile profile = PlayerContainer.getProfile(p);
            if (profile != null) {
                EntityCache.attachPlayerSampler(p, profile);
            }
        }

        getLogger().info("Booting timers...");
        punishTimer();
        getLogger().info("Initializing commands...");
        PluginCommand pCommand = this.getCommand(command);
        if (pCommand != null) {
            MXCommandHandler handler = new MXCommandHandler();
            pCommand.setExecutor(handler);
            pCommand.setTabCompleter(handler);
        }
        getLogger().info("Launching ML (Millennium 5)...");
        ClientML.run();
        enabledCleanly = true;

        getLogger().info("SeaCombatAC v" + getDescription().getVersion() + " enabled!\n"
                + "  ____             ____                _           _      _    ____\n"
                + " / ___|  ___  __ _/ ___|___  _ __ ___ | |__   __ _| |_   / \\  / ___|\n"
                + " \\___ \\ / _ \\/ _` | |   / _ \\| '_ ` _ \\| '_ \\ / _` | __| / _ \\| |\n"
                + "  ___) |  __/ (_| | |__| (_) | | | | | | |_) | (_| | |_ / ___ \\ |___\n"
                + " |____/ \\___|\\__,_|\\____\\___/|_| |_| |_|_.__/ \\__,_|\\__/_/   \\_\\____|\n"
                + "\nAuthors: sea, pawsashatoy (Kireiko Oleksandr)\n"
                + "Runtime: " + (FoliaScheduler.isFolia() ? "Folia (Regionized)" : "Paper")
                + " | MC " + VersionUtil.getVersion() + " | Java " + VersionUtil.getJavaFeatureVersion() + "\n"
        );
    }

    private void punishTimer() {
        AnimatedPunishService.init();
        FunThingsService.init();
        SimulationFlagService.init();

        // Reset VL every minute (Folia-safe AsyncScheduler)
        FoliaScheduler.runAsyncTimer(() -> {
            float r = ConfigCache.VL_RESET;
            bannedPerMinuteList.add(bannedPerMinuteCount);
            bannedPerMinuteCount = 0;
            blockedPerMinuteList.add(blockedPerMinuteCount);
            blockedPerMinuteCount = 0;
            for (PlayerProfile profile : PlayerContainer.getUuidPlayerProfileMap().values()) {
                profile.fade(r);
                profile.setFlagCount(0);
            }
        }, 1_000L, 60_000L);
    }

    private void loadListeners() {
        Bukkit.getPluginManager().registerEvents(new InteractSpellListener(), this);
        Bukkit.getPluginManager().registerEvents(new JoinQuitListener(), this);
        ProtocolManager protocolManager = ProtocolLibrary.getProtocolManager();
        EntityTrackerListener.register();
        protocolManager.addPacketListener(new RawMovementListener());
        protocolManager.addPacketListener(new UseEntityListener());
        protocolManager.addPacketListener(new LatencyHandler());
        protocolManager.addPacketListener(new VelocityListener());
        protocolManager.addPacketListener(new EntityActionListener());
        protocolManager.addPacketListener(new VehicleTeleportListener());

        // Only intercept the exact client packets needed by combat checks (cuts Netty overhead by >85%)
        final Set<PacketType> combatPackets = new HashSet<>();
        for (PacketType pt : Arrays.asList(
                PacketType.Play.Client.ARM_ANIMATION,
                PacketType.Play.Client.BLOCK_DIG,
                PacketType.Play.Client.USE_ENTITY
        )) {
            if (pt.isSupported()) combatPackets.add(pt);
        }
        protocolManager.addPacketListener(new OmniPacketListener(combatPackets));
    }

    @Override
    public void onDisable() {
        if (!enabledCleanly) return;
        FoliaScheduler.cancelAll();
        EntityCache.clear();
        AsyncScheduler.shutdown();
    }
}
