package anarchy.minesky.core.command;

import anarchy.minesky.core.api.text.DialogComponentUtils;
import anarchy.minesky.core.impl.config.MessagesManager;
import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public final class MercadoCommand implements CommandExecutor {

    private final MessagesManager messages;

    public MercadoCommand(MessagesManager messages) {
        this.messages = messages;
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

        Component message = DialogComponentUtils.applyClickableUrls(
                messages.component("mercado.message"));
        player.sendMessage(message);
        return true;
    }
}