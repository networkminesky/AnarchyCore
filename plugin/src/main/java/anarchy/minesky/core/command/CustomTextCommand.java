package anarchy.minesky.core.command;

import anarchy.minesky.core.api.text.DialogComponentUtils;
import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.customtext.CustomTextStorage;
import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CustomTextCommand implements CommandExecutor, TabCompleter {

    public static final String USE_PERMISSION = "anarchycore.customtext";
    public static final String ADMIN_PERMISSION = "anarchycore.customtext.admin";

    private final MessagesManager messages;
    private final CustomTextStorage storage;

    public CustomTextCommand(MessagesManager messages, CustomTextStorage storage) {
        this.messages = messages;
        this.storage = storage;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 0) {
            sender.sendMessage(messages.component("customtext.usage"));
            return true;
        }

        if (args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission(ADMIN_PERMISSION)) {
                sender.sendMessage(messages.component("commands.no-permission"));
                return true;
            }
            storage.load();
            sender.sendMessage(messages.component("customtext.reload-success"));
            return true;
        }

        if (args[0].equalsIgnoreCase("list")) {
            if (!sender.hasPermission(ADMIN_PERMISSION)) {
                sender.sendMessage(messages.component("commands.no-permission"));
                return true;
            }
            List<String> ids = storage.ids();
            if (ids.isEmpty()) {
                sender.sendMessage(messages.component("customtext.list-empty"));
                return true;
            }
            sender.sendMessage(messages.component("customtext.list-header", "entries", String.join(", ", ids)));
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.component("commands.player-only"));
            return true;
        }
        if (!player.hasPermission(USE_PERMISSION)) {
            player.sendMessage(messages.component("commands.no-permission"));
            return true;
        }

        String id = args[0].toLowerCase(Locale.ROOT);
        List<String> lines = storage.lines(id);
        if (lines.isEmpty()) {
            player.sendMessage(messages.component("customtext.not-found", "id", id));
            return true;
        }

        for (String line : lines) {
            if (line == null || line.isEmpty()) {
                player.sendMessage(Component.empty());
                continue;
            }
            String resolved = line.replace("{player}", player.getName());
            Component component = DialogComponentUtils.applyClickableUrls(DialogComponentUtils.parse(resolved));
            player.sendMessage(component);
        }
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args) {
        if (args.length != 1) {
            return List.of();
        }

        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> suggestions = new ArrayList<>();
        if (sender.hasPermission(ADMIN_PERMISSION)) {
            for (String admin : List.of("reload", "list")) {
                if (admin.startsWith(prefix)) {
                    suggestions.add(admin);
                }
            }
        }
        if (sender.hasPermission(USE_PERMISSION)) {
            for (String id : storage.ids()) {
                if (id.startsWith(prefix) && suggestions.stream().noneMatch(s -> s.equalsIgnoreCase(id))) {
                    suggestions.add(id);
                }
            }
        }
        return suggestions;
    }
}