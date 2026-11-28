package kireiko.dev.anticheat.commands.subcommands;

import kireiko.dev.anticheat.MX;
import kireiko.dev.anticheat.api.data.CombatEvidence;
import kireiko.dev.anticheat.api.data.PlayerContainer;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.commands.MXSubCommand;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static kireiko.dev.anticheat.utils.MessageUtils.wrapColors;

public final class EvidenceCommand extends MXSubCommand {
    public EvidenceCommand() {
        super("evidence");
    }

    @Override
    public String getDescription() {
        return "Review a player's recent combat flags";
    }

    @Override
    public String getUsage() {
        return "/" + MX.command + " evidence <player>";
    }

    @Override
    public int getMinArgs() {
        return 1;
    }

    @Override
    public int getMaxArgs() {
        return 1;
    }

    @Override
    public boolean onlyPlayerCanUse() {
        return false;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, String[] args) {
        PlayerProfile profile = PlayerContainer.getProfileByName(args[0]);
        if (profile == null) {
            sender.sendMessage("§cPlayer not found online.");
            return true;
        }
        long now = System.nanoTime();
        List<CombatEvidence.Entry> entries = profile.getCombatEvidence().recent(now, 8);
        sender.sendMessage(wrapColors("&6Combat evidence &8» &f" + profile.getPlayer().getName()));
        if (entries.isEmpty()) {
            sender.sendMessage("§7No combat flags recorded in the last two minutes.");
        }
        for (CombatEvidence.Entry entry : entries) {
            String ping = entry.ping > 0 ? entry.ping + "ms" : "ping unavailable";
            sender.sendMessage(wrapColors(String.format(Locale.ROOT,
                    "&8%ss ago &f%s/%s &8· &7%s &8· &e+%.1f VL &7(total %.1f)",
                    entry.ageSeconds(now), entry.check, entry.component, ping, entry.addedVl, entry.totalVl)));
            sender.sendMessage(wrapColors("&7  " + entry.detail));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return args.length == 1 ? null : Collections.emptyList();
    }
}
