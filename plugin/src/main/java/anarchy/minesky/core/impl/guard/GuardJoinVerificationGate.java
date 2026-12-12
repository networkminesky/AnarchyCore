package anarchy.minesky.core.impl.guard;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Rastreia se a verificação de join do GUARD ainda está em andamento.
 * Separado do {@link GuardManager} para evitar acoplar diálogos ao PacketEvents.
 */
public final class GuardJoinVerificationGate {

    public enum State {
        NOT_REQUIRED,
        PENDING,
        IN_PROGRESS,
        COMPLETED
    }

    private final Plugin plugin;
    private final Logger logger;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final Map<UUID, List<Runnable>> completeCallbacks = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> safetyTasks = new ConcurrentHashMap<>();
    private volatile Predicate<UUID> activeSessionCheck = uuid -> false;
    private volatile boolean debugLogging;

    public GuardJoinVerificationGate(Plugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    public void setDebugLogging(boolean debugLogging) {
        this.debugLogging = debugLogging;
    }

    void setActiveSessionCheck(Predicate<UUID> activeSessionCheck) {
        this.activeSessionCheck = activeSessionCheck != null ? activeSessionCheck : uuid -> false;
    }

    public State currentState(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        return states.get(uuid);
    }

    public String stateLabel(UUID uuid) {
        State state = currentState(uuid);
        return state == null ? "none" : state.name();
    }

    public boolean isWelcomeReleased(UUID uuid) {
        if (uuid == null) {
            return true;
        }
        State state = states.get(uuid);
        return state == null || state == State.NOT_REQUIRED || state == State.COMPLETED;
    }

    public void prepareJoin(Player player, boolean verificationRequired) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        cancelSafety(uuid);
        completeCallbacks.remove(uuid);
        if (verificationRequired) {
            if (isTerminal(states.get(uuid))) {
                states.remove(uuid);
            }
            transition(uuid, player.getName(), State.PENDING, "prepareJoin verification required");
            return;
        }
        markNotRequired(uuid, "prepareJoin verification skipped");
    }

    void markNotRequired(UUID uuid) {
        markNotRequired(uuid, "verification not required");
    }

    void markNotRequired(UUID uuid, String reason) {
        if (uuid == null) {
            return;
        }
        cancelSafety(uuid);
        if (transition(uuid, null, State.NOT_REQUIRED, reason)) {
            dispatchComplete(uuid);
        }
    }

    public void markPending(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        cancelSafety(uuid);
        transition(uuid, player.getName(), State.PENDING, "markPending");
    }

    public void markInProgress(UUID uuid) {
        markInProgress(uuid, null, "markInProgress");
    }

    public void markInProgress(UUID uuid, String playerName, String reason) {
        if (uuid == null) {
            return;
        }
        transition(uuid, playerName, State.IN_PROGRESS, reason);
    }

    /**
     * Inicia um novo ciclo de verificação fora do join (ex.: {@code /guard check}).
     * Permite sair de estado terminal sem abrir brecha para tarefas atrasadas de join.
     */
    public void beginRecheck(UUID uuid, String playerName, String reason) {
        if (uuid == null) {
            return;
        }
        cancelSafety(uuid);
        if (isTerminal(states.get(uuid))) {
            states.remove(uuid);
        }
        transition(uuid, playerName, State.IN_PROGRESS, reason);
    }

    public void markCompleted(UUID uuid) {
        markCompleted(uuid, null, "markCompleted");
    }

    public void markCompleted(UUID uuid, String playerName, String reason) {
        if (uuid == null) {
            return;
        }
        if (!transition(uuid, playerName, State.COMPLETED, reason)) {
            return;
        }
        dispatchComplete(uuid);
    }

    public void scheduleSafetyRelease(Player player, long delayTicks, Runnable onRelease) {
        if (player == null || delayTicks < 1L || onRelease == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        cancelSafety(uuid);
        debug(player, "scheduling safety release in " + delayTicks + " tick(s)");
        ScheduledTask task = player.getScheduler().runDelayed(
                plugin,
                scheduled -> {
                    safetyTasks.remove(uuid, scheduled);
                    if (!blocksWelcomeDialog(uuid)) {
                        debug(player, "safety release skipped; gate already open (state=" + stateLabel(uuid) + ")");
                        return;
                    }
                    logger.warning("[GuardGate] "
                            + player.getName()
                            + ": safety release forcing completion (state="
                            + stateLabel(uuid)
                            + ", activeSession="
                            + activeSessionCheck.test(uuid)
                            + ")");
                    onRelease.run();
                    markCompleted(uuid, player.getName(), "safety timeout");
                },
                null,
                delayTicks);
        safetyTasks.put(uuid, task);
    }

    public void clear(UUID uuid) {
        if (uuid == null) {
            return;
        }
        cancelSafety(uuid);
        states.remove(uuid);
        completeCallbacks.remove(uuid);
    }

    public void shutdown() {
        for (ScheduledTask task : safetyTasks.values()) {
            if (task != null) {
                task.cancel();
            }
        }
        safetyTasks.clear();
        states.clear();
        completeCallbacks.clear();
    }

    public boolean blocksWelcomeDialog(UUID uuid) {
        return !isWelcomeReleased(uuid) || activeSessionCheck.test(uuid);
    }

    public void runWhenWelcomeAllowed(Player player, Runnable action) {
        if (player == null || action == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (isWelcomeReleased(uuid) && !activeSessionCheck.test(uuid)) {
            debug(player, "welcome allowed immediately (state=" + stateLabel(uuid) + ")");
            runOnPlayerThread(player, action);
            return;
        }
        debug(player, "welcome waiting for guard (state=" + stateLabel(uuid) + ")");
        completeCallbacks
                .computeIfAbsent(uuid, ignored -> new CopyOnWriteArrayList<>())
                .add(() -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    if (!isWelcomeReleased(uuid) || activeSessionCheck.test(uuid)) {
                        debug(player, "welcome callback deferred; guard still active (state=" + stateLabel(uuid) + ")");
                        return;
                    }
                    debug(player, "welcome callback released (state=" + stateLabel(uuid) + ")");
                    runOnPlayerThread(player, action);
                });
    }

    private boolean transition(UUID uuid, String playerName, State target, String reason) {
        State before = states.get(uuid);
        if (before == target) {
            debug(uuid, playerName, "state unchanged " + target + " (" + reason + ")");
            return target == State.COMPLETED || target == State.NOT_REQUIRED;
        }
        if (isTerminal(before) && (target == State.PENDING || target == State.IN_PROGRESS)) {
            logger.warning("[GuardGate] "
                    + label(uuid, playerName)
                    + ": rejected regression "
                    + stateLabel(uuid)
                    + " -> "
                    + target
                    + " ("
                    + reason
                    + ")");
            return false;
        }
        states.put(uuid, target);
        if (debugLogging) {
            logger.info("[GuardGate] "
                    + label(uuid, playerName)
                    + ": "
                    + formatState(before)
                    + " -> "
                    + target
                    + " ("
                    + reason
                    + ")");
        }
        return true;
    }

    private static boolean isTerminal(State state) {
        return state == State.COMPLETED || state == State.NOT_REQUIRED;
    }

    private static String formatState(State state) {
        return state == null ? "none" : state.name();
    }

    private static String label(UUID uuid, String playerName) {
        if (playerName != null && !playerName.isBlank()) {
            return playerName;
        }
        return uuid != null ? uuid.toString() : "?";
    }

    private void runOnPlayerThread(Player player, Runnable action) {
        player.getScheduler().run(plugin, task -> {
            try {
                action.run();
            } catch (Throwable error) {
                logger.log(Level.SEVERE, "[GuardGate] Falha ao executar callback de welcome", error);
            }
        }, null);
    }

    private void dispatchComplete(UUID uuid) {
        List<Runnable> callbacks = completeCallbacks.remove(uuid);
        if (callbacks == null || callbacks.isEmpty()) {
            debug(uuid, null, "no welcome callbacks to dispatch (state=" + stateLabel(uuid) + ")");
            return;
        }
        debug(uuid, null, "dispatching " + callbacks.size() + " welcome callback(s) (state=" + stateLabel(uuid) + ")");
        for (Runnable callback : callbacks) {
            try {
                callback.run();
            } catch (Throwable error) {
                logger.log(Level.WARNING, "[GuardGate] callback pós-verificação falhou", error);
            }
        }
    }

    private void cancelSafety(UUID uuid) {
        ScheduledTask task = safetyTasks.remove(uuid);
        if (task != null) {
            task.cancel();
            debug(uuid, null, "safety release cancelled");
        }
    }

    private void debug(Player player, String message) {
        if (!debugLogging || player == null) {
            return;
        }
        logger.info("[GuardGate] " + player.getName() + ": " + message);
    }

    private void debug(UUID uuid, String playerName, String message) {
        if (!debugLogging) {
            return;
        }
        logger.info("[GuardGate] " + label(uuid, playerName) + ": " + message);
    }
}