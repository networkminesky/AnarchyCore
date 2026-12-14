package anarchy.minesky.core.command;

import anarchy.minesky.core.impl.playerlookup.PlayerLookup;
import anarchy.minesky.core.impl.playerlookup.PlayerLookupResult;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

public final class CommandPlayers {

    private static volatile PlayerLookup lookup = new PlayerLookup(null);

    private CommandPlayers() {}

    public static void bind(PlayerLookup playerLookup) {
        lookup = playerLookup;
        PlayerNameTabComplete.bind(playerLookup);
    }

    public static @Nullable Player resolve(CommandSender sender, String name) {
        return lookup.findOnline(sender, name);
    }

    /** Compatível com chamadas legadas (sem filtro de vanish explícito — console vê todos). */
    public static Player resolve(String name) {
        return lookup.findOnline(null, name);
    }

    public static PlayerLookupResult resolveOnline(CommandSender sender, String name) {
        return lookup.resolveOnline(sender, name);
    }

    public static CompletableFuture<PlayerLookupResult> resolveAnyAsync(CommandSender sender, String name) {
        return lookup.resolveAnyAsync(sender, name);
    }

    public static @Nullable OfflinePlayer resolveOffline(String name) {
        PlayerLookupResult result = lookup.resolveCached(null, name);
        if (result instanceof PlayerLookupResult.Online online) {
            return online.player();
        }
        if (result instanceof PlayerLookupResult.Offline offline) {
            return org.bukkit.Bukkit.getOfflinePlayer(offline.uuid());
        }
        if (result instanceof PlayerLookupResult.Ambiguous || result instanceof PlayerLookupResult.NotFound) {
            return null;
        }
        return null;
    }
}