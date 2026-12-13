package anarchy.minesky.core.command;

import anarchy.minesky.core.api.player.PlayerPingResolver;
import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.feedback.FeedbackManager;
import anarchy.minesky.core.api.feedback.FeedbackPriority;
import anarchy.minesky.core.api.feedback.UiSoundMode;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

public final class PingCommand implements CommandExecutor, TabCompleter {

    public static final String OTHERS_PERMISSION = "anarchycore.ping.others";

    private final MessagesManager messages;
    private final FeedbackManager feedback;

    public PingCommand(MessagesManager messages, FeedbackManager feedback) {
        this.messages = messages;
        this.feedback = feedback;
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
            showPing(player, player);
            return true;
        }

        if (!player.hasPermission(OTHERS_PERMISSION)) {
            feedback.send(
                    player,
                    messages.component("commands.no-permission"),
                    FeedbackPriority.HIGH,
                    true,
                    UiSoundMode.ERROR);
            return true;
        }

        var result = CommandPlayers.resolveOnline(sender, args[0]);
        if (PlayerLookupMessages.sendResolutionError(sender, result, messages, feedback)) {
            return true;
        }
        Player target = CommandPlayers.resolve(sender, args[0]);
        showPing(player, target);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args) {
        if (args.length != 1 || !(sender instanceof Player player)) {
            return List.of();
        }
        if (!player.hasPermission(OTHERS_PERMISSION)) {
            return List.of();
        }
        return PlayerNameTabComplete.onlineNames(sender, args, 0);
    }

    private void showPing(Player viewer, Player target) {
        int ping = PlayerPingResolver.resolve(target);
        boolean bedrock = PlayerPingResolver.isBedrockPlayer(target);
        String platform = bedrock ? messages.raw("ping.platform.bedrock") : "";

        Component message;
        if (viewer.getUniqueId().equals(target.getUniqueId())) {
            message = messages.component("ping.self",
                    "ping", String.valueOf(ping),
                    "platform", platform);
        } else {
            message = messages.component("ping.other",
                    "target", target.getName(),
                    "ping", String.valueOf(ping),
                    "platform", platform);
        }
        feedback.send(viewer, message, FeedbackPriority.NORMAL, true, UiSoundMode.SUCCESS);
    }

}
