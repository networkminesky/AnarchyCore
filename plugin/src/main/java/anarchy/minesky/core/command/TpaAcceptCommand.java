package anarchy.minesky.core.command;

import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.tpa.TpaManager;
import anarchy.minesky.core.api.dialogapi.PlayerPickerDialogs;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class TpaAcceptCommand implements CommandExecutor, TabCompleter {

    private final MessagesManager messages;
    private final TpaManager tpa;

    public TpaAcceptCommand(MessagesManager messages, TpaManager tpa) {
        this.messages = messages;
        this.tpa = tpa;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.component("commands.player-only"));
            return true;
        }
        if (args.length == 0) {
            int pending = tpa.pendingRequestCount(player);
            if (pending == 0) {
                player.sendMessage(messages.component("tpa.error.no-request"));
                return true;
            }
            if (pending == 1) {
                tpa.acceptRequest(player, null);
                return true;
            }
            PlayerPickerDialogs.open(
                    player,
                    messages.component("tpa.picker.accept-title"),
                    tpa.pendingRequesterFilter(player),
                    nick -> tpa.acceptRequest(player, nick));
            return true;
        }
        tpa.acceptRequest(player, args[0]);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args) {
        return PlayerNameTabComplete.onlineNames(sender, args, 0);
    }
}
