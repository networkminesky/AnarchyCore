package anarchy.minesky.core.command;

import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.feedback.FeedbackManager;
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

public final class TpaCommand implements CommandExecutor, TabCompleter {

    private final MessagesManager messages;
    private final FeedbackManager feedback;
    private final TpaManager tpa;

    public TpaCommand(MessagesManager messages, FeedbackManager feedback, TpaManager tpa) {
        this.messages = messages;
        this.feedback = feedback;
        this.tpa = tpa;
    }

    private FeedbackManager feedback() {
        return feedback;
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
            PlayerPickerDialogs.open(
                    player,
                    messages.component("tpa.picker.tpa-title"),
                    TpaManager.visibleOnline(player),
                    nick -> {
                        Player target = CommandPlayers.resolve(nick);
                        if (target != null) {
                            tpa.requestTpa(player, target);
                        }
                    });
            return true;
        }
        var result = CommandPlayers.resolveOnline(sender, args[0]);
        if (PlayerLookupMessages.sendResolutionError(sender, result, messages, feedback())) {
            return true;
        }
        Player target = CommandPlayers.resolve(sender, args[0]);
        tpa.requestTpa(player, target);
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
