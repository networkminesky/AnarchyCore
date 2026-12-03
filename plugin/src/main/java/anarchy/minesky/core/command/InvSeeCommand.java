package anarchy.minesky.core.command;

import anarchy.minesky.core.api.feedback.FeedbackPriority;
import anarchy.minesky.core.api.feedback.UiSoundMode;
import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.feedback.FeedbackManager;
import anarchy.minesky.core.impl.playerlookup.PlayerLookup;
import anarchy.minesky.core.impl.playerlookup.PlayerLookupResult;
import anarchy.minesky.core.impl.staffinventory.StaffInventoryService;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class InvSeeCommand implements CommandExecutor, TabCompleter {

    public static final String PERMISSION = "anarchycore.invsee";
    public static final String OTHERS_PERMISSION = "anarchycore.invsee.others";
    public static final String EDIT_PERMISSION = "anarchycore.invsee.edit";

    private final Plugin plugin;
    private final MessagesManager messages;
    private final FeedbackManager feedback;
    private final PlayerLookup lookup;
    private final StaffInventoryService staffInventory;

    public InvSeeCommand(
            Plugin plugin,
            MessagesManager messages,
            FeedbackManager feedback,
            PlayerLookup lookup,
            StaffInventoryService staffInventory) {
        this.plugin = plugin;
        this.messages = messages;
        this.feedback = feedback;
        this.lookup = lookup;
        this.staffInventory = staffInventory;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (!(sender instanceof Player viewer)) {
            sender.sendMessage(messages.component("commands.player-only"));
            return true;
        }
        if (!viewer.hasPermission(PERMISSION)) {
            deny(viewer);
            return true;
        }

        if (args.length == 0) {
            if (viewer.hasPermission(OTHERS_PERMISSION)
                    && staffInventory.reopenLastInv(viewer, viewer.hasPermission(EDIT_PERMISSION))) {
                return true;
            }
            staffInventory.openOwnInvSee(viewer);
            return true;
        }

        boolean others = viewer.hasPermission(OTHERS_PERMISSION);
        boolean edit = viewer.hasPermission(EDIT_PERMISSION);
        String query = args[0];

        if (isSelfQuery(viewer, query)) {
            staffInventory.openOwnInvSee(viewer);
            return true;
        }

        if (!others) {
            deny(viewer);
            return true;
        }

        lookup.resolveAnyAsync(sender, query).whenComplete((result, error) -> viewer.getScheduler().run(plugin, task -> {
            if (!viewer.isOnline()) {
                return;
            }
            if (error != null) {
                plugin.getLogger().warning("[InvSee] " + error.getMessage());
                feedback.send(
                        viewer,
                        messages.component("staffinventory.load-error", "player", query),
                        FeedbackPriority.HIGH,
                        true,
                        UiSoundMode.ERROR);
                return;
            }
            if (PlayerLookupMessages.sendResolutionError(viewer, result, messages, feedback)) {
                return;
            }
            if (!viewer.hasPermission(OTHERS_PERMISSION)) {
                deny(viewer);
                return;
            }
            staffInventory.openInvSee(viewer, result, edit);
        }, null));
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 1 || !sender.hasPermission(PERMISSION)) {
            return List.of();
        }
        if (!(sender instanceof Player player)) {
            return List.of();
        }

        List<String> suggestions = new ArrayList<>();
        String partial = args[0].toLowerCase(Locale.ROOT);
        if ("self".startsWith(partial)) {
            suggestions.add("self");
        }
        if (player.getName().toLowerCase(Locale.ROOT).startsWith(partial)) {
            suggestions.add(player.getName());
        }
        if (sender.hasPermission(OTHERS_PERMISSION)) {
            for (String name : lookup.tabAnyNames(sender, args[0])) {
                if (!suggestions.contains(name)) {
                    suggestions.add(name);
                }
            }
        }
        return suggestions;
    }

    private static boolean isSelfQuery(Player viewer, String query) {
        return query.equalsIgnoreCase(viewer.getName()) || query.equalsIgnoreCase("self");
    }

    private void deny(Player player) {
        feedback.send(
                player,
                messages.component("commands.no-permission"),
                FeedbackPriority.HIGH,
                true,
                UiSoundMode.ERROR);
    }
}