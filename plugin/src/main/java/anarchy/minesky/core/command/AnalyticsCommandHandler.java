package anarchy.minesky.core.command;

import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.referral.PlayerAnalytics;
import anarchy.minesky.core.impl.referral.ReferralAnalyticsReport;
import anarchy.minesky.core.impl.referral.ReferralAnalyticsRepository;
import anarchy.minesky.core.impl.referral.ReferralMenuUi;
import anarchy.minesky.core.impl.referral.ReferralStatus;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;

public final class AnalyticsCommandHandler {

    public static final String PERMISSION = "anarchycore.analytics";

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT);
    private static final long DAY_MS = 86_400_000L;

    private final Plugin plugin;
    private final MessagesManager messages;
    private final ReferralAnalyticsRepository analytics;

    public AnalyticsCommandHandler(Plugin plugin, MessagesManager messages, ReferralAnalyticsRepository analytics) {
        this.plugin = plugin;
        this.messages = messages;
        this.analytics = analytics;
    }

    public boolean handle(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            send(sender, messages.component("commands.no-permission"));
            return true;
        }
        if (!analytics.isActive()) {
            send(sender, messages.component("analytics.unavailable"));
            return true;
        }
        if (args.length >= 2 && isPlayerSubcommand(args[1])) {
            if (args.length < 3) {
                send(sender, messages.component("analytics.usage"));
                return true;
            }
            UUID uuid = resolvePlayer(args[2]);
            if (uuid == null) {
                send(sender, messages.component("analytics.player-not-found", "player", args[2]));
                return true;
            }
            String name = args[2];
            analytics.loadPlayerAsync(uuid).whenComplete((report, error) -> deliver(sender, () -> {
                if (error != null || report == null) {
                    send(sender, messages.component("analytics.unavailable"));
                    return;
                }
                renderPlayer(sender, name, report);
            }));
            return true;
        }

        Long since = windowStart(args);
        if (since == null) {
            send(sender, messages.component("analytics.usage"));
            return true;
        }
        String window = windowLabel(args);
        analytics.loadAsync(since).whenComplete((report, error) -> deliver(sender, () -> {
            if (error != null || report == null) {
                logFailure(error);
                send(sender, messages.component("analytics.unavailable"));
                return;
            }
            renderSummary(sender, window, report);
        }));
        return true;
    }

    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            return List.of();
        }
        if (args.length == 2) {
            return filterPrefix(args[1], List.of("7d", "30d", "tudo", "jogador"));
        }
        if (args.length == 3 && isPlayerSubcommand(args[1])) {
            return PlayerNameTabComplete.onlineNames(sender, args, 2);
        }
        return List.of();
    }

    private void renderSummary(CommandSender sender, String window, ReferralAnalyticsReport report) {
        send(sender, messages.component("analytics.header", "window", window));
        send(sender, messages.component("analytics.origin-header"));
        send(sender, messages.component(
                "analytics.origin-summary",
                "joined", Integer.toString(report.joined()),
                "seen", Integer.toString(report.dialogSeen()),
                "answered", Integer.toString(report.answered()),
                "unanswered", Integer.toString(report.withoutOrigin())));
        if (report.sources().isEmpty()) {
            send(sender, messages.component("analytics.origin-empty"));
        } else {
            for (Map.Entry<String, Integer> entry : report.sources().entrySet()) {
                send(sender, messages.component(
                        "analytics.origin-line",
                        "source", entry.getKey(),
                        "count", Integer.toString(entry.getValue()),
                        "percent", percent(entry.getValue(), report.answered())));
            }
        }
        send(sender, messages.component("analytics.referral-header"));
        send(sender, messages.component(
                "analytics.referral-summary",
                "codes", Integer.toString(report.codes()),
                "blocked", Integer.toString(report.blocked()),
                "redemptions", Integer.toString(report.redemptions())));
        for (ReferralStatus status : ReferralStatus.values()) {
            int count = report.referralStatuses().getOrDefault(status.dbValue(), 0);
            send(sender, messages.component(
                    "analytics.referral-line",
                    "status", ReferralMenuUi.statusDisplayName(status),
                    "count", Integer.toString(count)));
        }
    }

    private void renderPlayer(CommandSender sender, String name, PlayerAnalytics report) {
        send(sender, messages.component("analytics.player-header", "player", name));
        send(sender, messages.component(
                "analytics.player-origin",
                "source", blankToDash(report.discoverySource()),
                "when", formatTime(report.discoveryRecordedAt())));
        send(sender, messages.component(
                "analytics.player-dialog",
                "seen", report.dialogSeen() ? "sim" : "não",
                "joined", formatTime(report.firstJoinAt())));
        if (report.redemptionStatus() == null) {
            send(sender, messages.component("analytics.player-no-referral"));
        } else {
            send(sender, messages.component(
                    "analytics.player-referral",
                    "status", ReferralMenuUi.statusDisplayNameDb(report.redemptionStatus()),
                    "code", blankToDash(report.redemptionCode())));
        }
        send(sender, messages.component(
                "analytics.player-referred",
                "count", Integer.toString(report.referredCount())));
    }

    private Long windowStart(String[] args) {
        if (args.length <= 1) {
            return 0L;
        }
        return switch (args[1].toLowerCase(Locale.ROOT)) {
            case "tudo", "all" -> 0L;
            case "7d" -> System.currentTimeMillis() - 7L * DAY_MS;
            case "30d" -> System.currentTimeMillis() - 30L * DAY_MS;
            default -> null;
        };
    }

    private static String windowLabel(String[] args) {
        if (args.length <= 1) {
            return "tudo";
        }
        return switch (args[1].toLowerCase(Locale.ROOT)) {
            case "7d" -> "7 dias";
            case "30d" -> "30 dias";
            default -> "tudo";
        };
    }

    private static boolean isPlayerSubcommand(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        return "jogador".equals(lower) || "player".equals(lower);
    }

    private static UUID resolvePlayer(String targetName) {
        if (targetName == null || targetName.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(targetName);
        } catch (IllegalArgumentException ignored) {
            // nome, não UUID
        }
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null) {
            return online.getUniqueId();
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(targetName);
        return cached != null ? cached.getUniqueId() : null;
    }

    private void deliver(CommandSender sender, Runnable action) {
        if (sender instanceof Player player) {
            player.getScheduler().run(plugin, task -> {
                if (player.isOnline()) {
                    action.run();
                }
            }, null);
            return;
        }
        plugin.getServer().getGlobalRegionScheduler().run(plugin, task -> action.run());
    }

    private void logFailure(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (cause != null) {
            plugin.getLogger().warning("[Analytics] Falha ao consultar: " + cause.getMessage());
        }
    }

    private void send(CommandSender sender, Component message) {
        sender.sendMessage(message);
    }

    private static String percent(int count, int total) {
        if (total <= 0) {
            return "0";
        }
        return Integer.toString((int) Math.round(count * 100.0 / total));
    }

    private static String blankToDash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    private static String formatTime(Long millis) {
        if (millis == null || millis <= 0L) {
            return "—";
        }
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime().format(TIMESTAMP);
    }

    private static List<String> filterPrefix(String prefix, List<String> values) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.startsWith(lower)).toList();
    }
}
