package anarchy.minesky.core.command;

import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.feedback.FeedbackManager;
import anarchy.minesky.core.impl.guard.GuardHistoryEntry;
import anarchy.minesky.core.impl.guard.GuardManager;
import anarchy.minesky.core.impl.guard.fog.FogOfWarManager;
import anarchy.minesky.core.impl.playerlookup.PlayerLookupResult;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class GuardCommandHandler {

    public static final String PERMISSION = "anarchycore.guard.admin";

    private final GuardManager guardManager;
    private final FogOfWarManager fogOfWar;
    private final MessagesManager messages;
    private final FeedbackManager feedback;

    public GuardCommandHandler(GuardManager guardManager, FogOfWarManager fogOfWar, MessagesManager messages, FeedbackManager feedback) {
        this.guardManager = guardManager;
        this.fogOfWar = fogOfWar;
        this.messages = messages;
        this.feedback = feedback;
    }

    public boolean handle(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            send(sender, messages.component("commands.no-permission"));
            return true;
        }
        if (args.length < 2) {
            send(sender, messages.component("guard.usage"));
            return true;
        }

        String sub = args[1].toLowerCase(Locale.ROOT);
        return switch (sub) {
            case "check" -> handleCheck(sender, args);
            case "info" -> handleInfo(sender, args);
            case "history" -> handleHistory(sender, args);
            case "diag" -> handleDiag(sender, args);
            case "fog" -> handleFog(sender);
            default -> {
                send(sender, messages.component("guard.usage"));
                yield true;
            }
        };
    }

    /**
     * Entrada de {@code /anarchycore fog diag [player]}.
     */
    public boolean handleFog(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            send(sender, messages.component("commands.no-permission"));
            return true;
        }
        if (args.length < 2 || !"diag".equalsIgnoreCase(args[1])) {
            send(sender, Component.text("Uso: /anarchycore fog diag [jogador]"));
            return true;
        }
        if (args.length < 3) {
            send(sender, Component.text(fogOfWar.diagnostics()));
            return true;
        }
        String query = args[2];
        CommandPlayers.resolveAnyAsync(sender, query).whenComplete((result, error) -> {
            PlayerLookupResult resolved = resolveOrReport(sender, query, result, error);
            if (resolved == null) {
                return;
            }
            if (resolved instanceof PlayerLookupResult.Online online) {
                runForSender(sender, () -> send(sender, Component.text(fogOfWar.playerDiagnostics(online.player()))));
                return;
            }
            runForSender(sender, () -> send(sender, Component.text(fogOfWar.diagnostics())));
        });
        return true;
    }

    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return filterPrefix(args[1], List.of("check", "info", "history", "diag", "fog"));
        }
        if (args.length == 3 && ("check".equalsIgnoreCase(args[1]) || "info".equalsIgnoreCase(args[1])
                || "history".equalsIgnoreCase(args[1]) || "diag".equalsIgnoreCase(args[1]))) {
            return PlayerNameTabComplete.onlineNames(sender, args, 2);
        }
        return List.of();
    }

    private boolean handleFog(CommandSender sender) {
        String state = fogOfWar.settings().enabled() ? "ativo" : "desativado";
        send(sender, messages.component(
                "guard.fog-status",
                "state", state,
                "strategy", fogOfWar.settings().strategy().name(),
                "players", Integer.toString(fogOfWar.trackedPlayers()),
                "hidden", Integer.toString(fogOfWar.hiddenPairs())));
        return true;
    }

    private boolean handleDiag(CommandSender sender, String[] args) {
        if (args.length < 3) {
            send(sender, Component.text("Uso: /anarchycore guard diag <jogador>"));
            return true;
        }
        String query = args[2];
        CommandPlayers.resolveAnyAsync(sender, query).whenComplete((result, error) -> {
            PlayerLookupResult resolved = resolveOrReport(sender, query, result, error);
            if (resolved == null) {
                return;
            }
            UUID uuid = resolved.uuidOrNull();
            String name = resolved.displayNameOrNull();
            if (uuid == null || name == null) {
                runForSender(sender, () -> send(sender, messages.component("commands.player-not-found", "player", query)));
                return;
            }
            if (resolved instanceof PlayerLookupResult.Online online) {
                guardManager.runOnPlayer(online.player(), () -> {
                    guardManager.snapshots().refreshFromPlayer(online.player());
                    DiagView view = new DiagView(
                            online.player().getName(),
                            uuid,
                            true,
                            guardManager.welcomeGateStateLabel(uuid),
                            guardManager.gateGeneration(uuid),
                            guardManager.isChecking(uuid),
                            guardManager.sessionDiagnostics(uuid),
                            guardManager.snapshots().clientBrand(uuid),
                            guardManager.snapshots().debugSignals(uuid),
                            online.player().getPing());
                    runForSender(sender, () -> renderDiag(sender, view));
                });
                return;
            }
            DiagView view = new DiagView(
                    name,
                    uuid,
                    false,
                    guardManager.welcomeGateStateLabel(uuid),
                    guardManager.gateGeneration(uuid),
                    false,
                    "sem sessão",
                    guardManager.snapshots().clientBrand(uuid),
                    guardManager.snapshots().debugSignals(uuid),
                    0);
            runForSender(sender, () -> renderDiag(sender, view));
        });
        return true;
    }

    private void renderDiag(CommandSender sender, DiagView view) {
        sender.sendMessage(Component.text("Guard diag — " + view.name(), NamedTextColor.GOLD));
        sender.sendMessage(line("UUID", view.uuid().toString()));
        sender.sendMessage(line("Online", view.online() ? "sim" : "não"));
        sender.sendMessage(line("Gate", view.gateState() + " / generation=" + view.generation()));
        sender.sendMessage(line("Checking", view.checking() ? "sim" : "não"));
        sender.sendMessage(line("Sessão", view.session()));
        sender.sendMessage(line("Brand", view.brand()));
        sender.sendMessage(line("Sinais", view.signals()));
        if (view.online()) {
            sender.sendMessage(line("Ping", view.ping() + "ms"));
        }
    }

    private boolean handleCheck(CommandSender sender, String[] args) {
        if (args.length < 3) {
            send(sender, messages.component("guard.check-usage"));
            return true;
        }
        var targetResult = CommandPlayers.resolveOnline(sender, args[2]);
        if (PlayerLookupMessages.sendResolutionError(sender, targetResult, messages, feedback)) {
            return true;
        }
        Player target = CommandPlayers.resolve(sender, args[2]);
        if (target == null) {
            send(sender, messages.component("guard.skipped", "player", args[2]));
            return true;
        }
        if (guardManager.isChecking(target.getUniqueId())) {
            send(sender, messages.component("guard.already-checking", "player", target.getName()));
            return true;
        }
        if (guardManager.hasGuardBypass(target)) {
            send(sender, messages.component("guard.check-bypass", "player", target.getName()));
            return true;
        }
        boolean started = guardManager.startCheck(target, "manual:" + sender.getName());
        if (!started) {
            send(sender, messages.component("guard.skipped", "player", target.getName()));
            return true;
        }
        send(sender, messages.component("guard.check-started", "player", target.getName()));
        return true;
    }

    private boolean handleInfo(CommandSender sender, String[] args) {
        if (args.length < 3) {
            send(sender, messages.component("guard.info-usage"));
            return true;
        }
        String query = args[2];
        CommandPlayers.resolveAnyAsync(sender, query).whenComplete((result, error) -> {
            PlayerLookupResult resolved = resolveOrReport(sender, query, result, error);
            if (resolved == null) {
                return;
            }
            UUID uuid = resolved.uuidOrNull();
            String name = resolved.displayNameOrNull();
            if (uuid == null || name == null) {
                runForSender(sender, () -> send(sender, messages.component("commands.player-not-found", "player", query)));
                return;
            }
            guardManager.repository().getStrikesAsync(uuid, strikes -> {
                if (resolved instanceof PlayerLookupResult.Online online) {
                    guardManager.runOnPlayer(online.player(), () -> {
                        guardManager.snapshots().refreshFromPlayer(online.player());
                        InfoView view = new InfoView(
                                online.player().getName(),
                                online.player().getUniqueId(),
                                guardManager.snapshots().clientBrand(uuid),
                                guardManager.snapshots().timeoutCount(uuid),
                                strikes,
                                guardManager.isChecking(uuid),
                                guardManager.snapshots().lastCheckAt(uuid),
                                guardManager.snapshots().lastCheckResult(uuid),
                                online.player().getPing(),
                                true);
                        runForSender(sender, () -> renderInfo(sender, view));
                    });
                    return;
                }
                InfoView view = new InfoView(
                        name,
                        uuid,
                        guardManager.snapshots().clientBrand(uuid),
                        guardManager.snapshots().timeoutCount(uuid),
                        strikes,
                        false,
                        guardManager.snapshots().lastCheckAt(uuid),
                        guardManager.snapshots().lastCheckResult(uuid),
                        0,
                        false);
                runForSender(sender, () -> renderInfo(sender, view));
            });
        });
        return true;
    }

    private boolean handleHistory(CommandSender sender, String[] args) {
        if (args.length < 3) {
            send(sender, messages.component("guard.history-usage"));
            return true;
        }
        String query = args[2];
        CommandPlayers.resolveAnyAsync(sender, query).whenComplete((result, error) -> {
            PlayerLookupResult resolved = resolveOrReport(sender, query, result, error);
            if (resolved == null) {
                return;
            }
            UUID uuid = resolved.uuidOrNull();
            String name = resolved.displayNameOrNull();
            if (uuid == null || name == null) {
                runForSender(sender, () -> send(sender, messages.component("commands.player-not-found", "player", query)));
                return;
            }
            guardManager.repository().getHistoryAsync(uuid, history ->
                    runForSender(sender, () -> renderHistory(sender, name, history)));
        });
        return true;
    }

    private PlayerLookupResult resolveOrReport(
            CommandSender sender,
            String query,
            PlayerLookupResult result,
            Throwable error) {
        if (error != null) {
            guardManager.getLogger().warning("[Guard] falha ao resolver " + query + ": " + error.getMessage());
            runForSender(sender, () -> send(sender, messages.component("commands.player-not-found", "player", query)));
            return null;
        }
        if (result == null) {
            runForSender(sender, () -> send(sender, messages.component("commands.player-not-found", "player", query)));
            return null;
        }
        if (result instanceof PlayerLookupResult.Ambiguous || result instanceof PlayerLookupResult.NotFound) {
            runForSender(sender, () -> PlayerLookupMessages.sendResolutionError(sender, result, messages, feedback));
            return null;
        }
        return result;
    }

    private void renderInfo(CommandSender sender, InfoView view) {
        sender.sendMessage(messages.component("guard.info-header", "player", view.name()));
        sender.sendMessage(line("UUID", view.uuid().toString()));
        sender.sendMessage(line("Brand", view.brand()));
        sender.sendMessage(line("Sinais", guardManager.snapshots().debugSignals(view.uuid())));
        sender.sendMessage(line("Strikes", Integer.toString(view.strikes())));
        sender.sendMessage(line("Timeouts", Integer.toString(view.timeouts())));
        sender.sendMessage(line("Verificando agora", view.checking() ? "sim" : "não"));
        sender.sendMessage(line("Última verificação", guardManager.formatTimestamp(view.lastCheckAt())));
        sender.sendMessage(line("Resultado", view.lastCheckResult()));
        if (view.online()) {
            sender.sendMessage(line("Ping", view.ping() + "ms"));
            sender.sendMessage(line("Online", "sim"));
        } else {
            sender.sendMessage(line("Online", "não"));
        }
    }

    private void renderHistory(CommandSender sender, String name, List<GuardHistoryEntry> history) {
        sender.sendMessage(messages.component("guard.history-header", "player", name, "count", Integer.toString(history.size())));

        if (history.isEmpty()) {
            send(sender, messages.component("guard.history-empty"));
            return;
        }

        int from = Math.max(0, history.size() - 15);
        for (int i = history.size() - 1; i >= from; i--) {
            GuardHistoryEntry entry = history.get(i);
            String mods = entry.detectedMods().isEmpty() ? "—" : String.join(", ", entry.detectedMods());
            sender.sendMessage(Component.text(
                            guardManager.formatTimestamp(entry.timestampMillis())
                                    + " | "
                                    + entry.trigger()
                                    + " | "
                                    + (entry.passed() ? "OK" : "NÃO LIMPO")
                                    + " | "
                                    + mods
                                    + " | brand="
                                    + entry.clientBrand()
                                    + " | ping="
                                    + entry.ping()
                                    + "ms",
                    entry.passed() ? NamedTextColor.GREEN : NamedTextColor.RED));
            if (entry.detail() != null && !entry.detail().isBlank()) {
                sender.sendMessage(Component.text("  ↳ " + entry.detail(), NamedTextColor.GRAY));
            }
        }
    }

    private void runForSender(CommandSender sender, Runnable action) {
        if (action == null) {
            return;
        }
        if (sender instanceof Player player) {
            guardManager.runOnPlayer(player, action);
        } else {
            guardManager.runGlobal(action);
        }
    }

    private static Component line(String label, String value) {
        return Component.text(label + ": ", NamedTextColor.GRAY).append(Component.text(value, NamedTextColor.WHITE));
    }

    private static List<String> filterPrefix(String prefix, List<String> values) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(v -> v.startsWith(lower)).toList();
    }

    private void send(CommandSender sender, Component message) {
        if (sender instanceof Player player) {
            feedback.send(player, message);
        } else {
            sender.sendMessage(message);
        }
    }

    private record InfoView(
            String name,
            UUID uuid,
            String brand,
            int timeouts,
            int strikes,
            boolean checking,
            long lastCheckAt,
            String lastCheckResult,
            int ping,
            boolean online) {}

    private record DiagView(
            String name,
            UUID uuid,
            boolean online,
            String gateState,
            int generation,
            boolean checking,
            String session,
            String brand,
            String signals,
            int ping) {}
}
