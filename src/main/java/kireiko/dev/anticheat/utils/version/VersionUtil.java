package kireiko.dev.anticheat.utils.version;

import lombok.Getter;
import org.bukkit.Bukkit;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Version utility supporting both legacy (1.21.11) and year-based (26.1 - 26.3)
 * Minecraft versions, enforcing SeaCombatAC's strict Java 25 + MC 1.21.11 - 26.3 gate.
 */
public final class VersionUtil {

    private static final Pattern VERSION_PATTERN = Pattern.compile("MC: ([0-9]+(?:\\.[0-9]+)+)");
    private static final Pattern BUKKIT_FALLBACK = Pattern.compile("^([0-9]+(?:\\.[0-9]+)+)");

    @Getter
    private static final String version = extractVersion();

    private static String extractVersion() {
        try {
            String fullVersion = Bukkit.getVersion();
            if (fullVersion != null) {
                Matcher matcher = VERSION_PATTERN.matcher(fullVersion);
                if (matcher.find()) {
                    return matcher.group(1);
                }
            }
            String bukkitVer = Bukkit.getBukkitVersion();
            if (bukkitVer != null) {
                Matcher fallback = BUKKIT_FALLBACK.matcher(bukkitVer);
                if (fallback.find()) {
                    return fallback.group(1);
                }
            }
        } catch (Throwable ignored) {}
        return "0.0.0";
    }

    public static int getJavaFeatureVersion() {
        return Runtime.version().feature();
    }

    public static boolean isJava25OrAbove() {
        return getJavaFeatureVersion() >= 25;
    }

    /**
     * Strictly enforces Minecraft 1.21.11 through 26.3 (inclusive).
     * Versions below 1.21.11 or above 26.3 are rejected.
     */
    public static boolean isSupportedMinecraftVersion() {
        String[] parts = version.split("\\.");
        if (parts.length < 2) return false;
        int major = parseIntSafe(parts[0]);
        int minor = parseIntSafe(parts[1]);
        int patch = parts.length >= 3 ? parseIntSafe(parts[2]) : 0;

        if (major == 1) {
            return (minor == 21 && patch >= 11) || minor > 21;
        }
        if (major == 26) {
            return minor >= 1 && minor <= 3;
        }
        return false;
    }

    public static String getBukkitVersion() {
        String[] parts = Bukkit.getServer().getClass().getPackage().getName().split("\\.");
        return parts.length > 3 ? parts[3] : version;
    }

    public static boolean is1_8() { return false; }
    public static boolean is1_8orAbove() { return true; }
    public static boolean is1_9orAbove() { return true; }
    public static boolean is1_12orAbove() { return true; }
    public static boolean is1_13orAbove() { return true; }
    public static boolean is1_14orAbove() { return true; }
    public static boolean is1_15orAbove() { return true; }
    public static boolean is1_16orAbove() { return true; }
    public static boolean is1_17orAbove() { return true; }
    public static boolean is1_18orAbove() { return true; }
    public static boolean is1_19orAbove() { return true; }
    public static boolean is1_20orAbove() { return true; }
    public static boolean is1_21orAbove() { return true; }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
