package anarchy.minesky.core.command;

import anarchy.minesky.core.impl.playerlookup.PlayerLookup;
import org.bukkit.command.CommandSender;

import java.util.List;

final class PlayerNameTabComplete {

    private static volatile PlayerLookup lookup = new PlayerLookup(null);

    private PlayerNameTabComplete() {}

    static void bind(PlayerLookup playerLookup) {
        lookup = playerLookup;
    }

    static List<String> onlineNames(CommandSender sender, String[] args, int argIndex) {
        if (args.length != argIndex + 1) {
            return List.of();
        }
        return lookup.tabOnlineNames(sender, args[argIndex]);
    }

    /** @deprecated use {@link #onlineNames(CommandSender, String[], int)} */
    static List<String> onlineNames(String[] args, int argIndex) {
        return onlineNames(null, args, argIndex);
    }
}