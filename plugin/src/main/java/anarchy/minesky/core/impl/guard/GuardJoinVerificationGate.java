package anarchy.minesky.core.impl.guard;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Rastreia se a verificação de join do GUARD ainda está em andamento.
 * Separado do {@link GuardManager} para evitar acoplar diálogos ao PacketEvents.
 *
 * <p>Toda transição é feita sob o monitor do {@link PlayerGate} e carrega uma
 * geração monotônica. Uma conclusão de uma geração antiga nunca altera o estado
 * da geração corrente; isso elimina as regressões {@code COMPLETED -> IN_PROGRESS}
 * causadas por tarefas atrasadas de join/safety.</p>
 */
public final class GuardJoinVerificationGate {

    public enum State {
        NOT_REQUIRED,
        PENDING,
        IN_PROGRESS,
        COMPLETED
    }

    private static final int MAX_DEFER_ATTEMPTS = 60;
    private static final long DEFER_INTERVAL_TICKS = 10L;

    private static final class PlayerGate {
        private final UUID uuid;
        private final AtomicInteger generation = new AtomicInteger();
        private final AtomicReference<ScheduledTask> safetyTask = new AtomicReference<>();
        private final CopyOnWriteArrayList<WelcomeCallback> callbacks = new CopyOnWriteArrayList<>();
        private volatile State state;
        private volatile String playerName;

        private PlayerGate(UUID uuid) {
            this.uuid = uuid;
        }
    }

    private record WelcomeCallback(Player player, Runnable action) {}

    private final Plugin plugin;
    private final Logger logger;
    private final Map<UUID, PlayerGate> gates = new ConcurrentHashMap<>();
    private volatile Predicate<UUID> activeSessionCheck = uuid -> false;
    private volatile boolean debugLogging;
    private volatile boolean shuttingDown;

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
        PlayerGate gate = gates.get(uuid);
        return gate != null ? gate.state : null;
    }

    public int currentGeneration(UUID uuid) {
        if (uuid == null) {
            return 0;
        }
        PlayerGate gate = gates.get(uuid);
        return gate != null ? gate.generation.get() : 0;
    }

    public String stateLabel(UUID uuid) {
        State state = currentState(uuid);
        return state == null ? "none" : state.name();
    }

    public boolean isWelcomeReleased(UUID uuid) {
        if (uuid == null) {
            return true;
        }
        PlayerGate gate = gates.get(uuid);
        if (gate == null) {
            return true;
        }
        State state = gate.state;
        return state == null || state == State.NOT_REQUIRED || state == State.COMPLETED;
    }

    /**
     * Prepara o gate para um novo join. Abre uma geração nova, invalidando
     * qualquer sessão/safety de uma conexão anterior.
     *
     * @return geração aberta (0 se ignorado)
     */
    public int prepareJoin(Player player, boolean verificationRequired) {
        if (player == null || shuttingDown) {
            return 0;
        }
        PlayerGate gate = gate(player.getUniqueId());
        synchronized (gate) {
            cancelSafetyLocked(gate);
            gate.callbacks.clear();
            int generation = gate.generation.incrementAndGet();
            gate.playerName = player.getName();
            gate.state = verificationRequired ? State.PENDING : State.NOT_REQUIRED;
            debug(gate, "prepareJoin -> " + gate.state + " (generation=" + generation + ")");
            return generation;
        }
    }

    public void markNotRequired(UUID uuid) {
        markNotRequired(uuid, "verification not required");
    }

    public void markNotRequired(UUID uuid, String reason) {
        if (uuid == null) {
            return;
        }
        complete(uuid, currentGeneration(uuid), State.NOT_REQUIRED, null, reason);
    }

    public void markPending(Player player) {
        if (player == null || shuttingDown) {
            return;
        }
        PlayerGate gate = gate(player.getUniqueId());
        synchronized (gate) {
            cancelSafetyLocked(gate);
            int generation = gate.generation.incrementAndGet();
            gate.playerName = player.getName();
            gate.state = State.PENDING;
            debug(gate, "markPending -> PENDING (generation=" + generation + ")");
        }
    }

    /**
     * Abre um ciclo novo de verificação (join ou {@code /guard check}).
     * Sai de qualquer estado, inclusive {@code COMPLETED}, sem passar por
     * {@code null} — estado ausente libera o welcome.
     *
     * @return geração do ciclo, usada para ignorar conclusões/safety antigas
     */
    public int beginCycle(UUID uuid, String playerName, String reason) {
        if (uuid == null || shuttingDown) {
            return currentGeneration(uuid);
        }
        PlayerGate gate = gate(uuid);
        synchronized (gate) {
            cancelSafetyLocked(gate);
            int generation = gate.generation.incrementAndGet();
            gate.playerName = playerName;
            gate.state = State.IN_PROGRESS;
            debug(gate, "beginCycle -> IN_PROGRESS (generation=" + generation + ", " + reason + ")");
            return generation;
        }
    }

    public int cycle(UUID uuid) {
        return currentGeneration(uuid);
    }

    /**
     * Conclui a geração informada. Só aplica se {@code generation} ainda for a
     * geração corrente do jogador.
     *
     * @return {@code true} se a conclusão pertence à geração corrente
     */
    public boolean complete(UUID uuid, int generation, State target, String playerName, String reason) {
        if (uuid == null || shuttingDown) {
            return false;
        }
        if (target != State.COMPLETED && target != State.NOT_REQUIRED) {
            return false;
        }
        PlayerGate gate = gate(uuid);
        synchronized (gate) {
            int current = gate.generation.get();
            if (current != generation) {
                debug(gate, "complete ignored; generation " + generation + " superseded by " + current
                        + " (" + reason + ")");
                return false;
            }
            if (gate.state != target) {
                State before = gate.state;
                gate.state = target;
                if (playerName != null && !playerName.isBlank()) {
                    gate.playerName = playerName;
                }
                debug(gate, formatState(before) + " -> " + target + " (generation=" + generation + ", " + reason + ")");
            } else {
                debug(gate, "state unchanged " + target + " (generation=" + generation + ", " + reason + ")");
            }
            // Uma conclusão terminal torna o safety desnecessário; evita tasks órfãs.
            cancelSafetyLocked(gate);
        }
        drainCallbacks(gate);
        return true;
    }

    public void markCompleted(UUID uuid) {
        markCompleted(uuid, null, "markCompleted");
    }

    public void markCompleted(UUID uuid, String playerName, String reason) {
        if (uuid == null) {
            return;
        }
        complete(uuid, currentGeneration(uuid), State.COMPLETED, playerName, reason);
    }

    public void scheduleSafetyRelease(Player player, long delayTicks, int expectedGeneration, Runnable onRelease) {
        if (player == null || delayTicks < 1L || onRelease == null || shuttingDown) {
            return;
        }
        UUID uuid = player.getUniqueId();
        PlayerGate gate = gate(uuid);
        synchronized (gate) {
            cancelSafetyLocked(gate);
            debug(gate, "scheduling safety release in " + delayTicks + " tick(s) generation=" + expectedGeneration);
            ScheduledTask task;
            try {
                task = player.getScheduler().runDelayed(
                        plugin,
                        scheduled -> {
                            gate.safetyTask.compareAndSet(scheduled, null);
                            if (shuttingDown) {
                                return;
                            }
                            if (gate.generation.get() != expectedGeneration) {
                                debug(gate, "safety release skipped; generation " + expectedGeneration
                                        + " superseded by " + gate.generation.get());
                                return;
                            }
                            if (!blocksWelcomeDialog(uuid)) {
                                debug(gate, "safety release skipped; gate already open (state=" + stateLabel(uuid) + ")");
                                return;
                            }
                            logger.warning("[GuardGate] " + label(gate, player.getName())
                                    + ": safety release forcing completion (state=" + stateLabel(uuid)
                                    + ", generation=" + expectedGeneration
                                    + ", activeSession=" + activeSessionCheck.test(uuid) + ")");
                            onRelease.run();
                            complete(uuid, expectedGeneration, State.COMPLETED, player.getName(), "safety timeout");
                        },
                        null,
                        delayTicks);
            } catch (Throwable error) {
                logger.log(Level.WARNING, "[GuardGate] falha ao agendar safety release", error);
                return;
            }
            gate.safetyTask.set(task);
        }
    }

    public void clear(UUID uuid) {
        if (uuid == null) {
            return;
        }
        PlayerGate gate = gates.remove(uuid);
        if (gate != null) {
            synchronized (gate) {
                cancelSafetyLocked(gate);
                gate.callbacks.clear();
            }
        }
    }

    public void shutdown() {
        shuttingDown = true;
        for (PlayerGate gate : gates.values()) {
            synchronized (gate) {
                cancelSafetyLocked(gate);
                gate.callbacks.clear();
            }
        }
        gates.clear();
    }

    public boolean blocksWelcomeDialog(UUID uuid) {
        return !isWelcomeReleased(uuid) || activeSessionCheck.test(uuid);
    }

    public void runWhenWelcomeAllowed(Player player, Runnable action) {
        if (player == null || action == null || shuttingDown) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (isWelcomeReleased(uuid) && !activeSessionCheck.test(uuid)) {
            debug(uuid, player.getName(), "welcome allowed immediately (state=" + stateLabel(uuid) + ")");
            runOnPlayerThread(player, action);
            return;
        }
        debug(uuid, player.getName(), "welcome waiting for guard (state=" + stateLabel(uuid) + ")");
        gate(uuid).callbacks.add(new WelcomeCallback(player, action));
    }

    private void drainCallbacks(PlayerGate gate) {
        List<WelcomeCallback> pending = new ArrayList<>(gate.callbacks);
        gate.callbacks.clear();
        if (pending.isEmpty()) {
            return;
        }
        debug(gate, "dispatching " + pending.size() + " welcome callback(s) (state=" + formatState(gate.state) + ")");
        for (WelcomeCallback callback : pending) {
            runOnPlayerThread(callback.player(), () -> tryRunWelcome(callback, 0));
        }
    }

    private void tryRunWelcome(WelcomeCallback callback, int attempt) {
        if (shuttingDown) {
            return;
        }
        Player player = callback.player();
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (isWelcomeReleased(uuid) && !activeSessionCheck.test(uuid)) {
            try {
                callback.action().run();
            } catch (Throwable error) {
                logger.log(Level.SEVERE, "[GuardGate] Falha ao executar callback de welcome", error);
            }
            return;
        }
        if (attempt >= MAX_DEFER_ATTEMPTS) {
            logger.warning("[GuardGate] " + player.getName()
                    + ": welcome callback descartado após " + attempt
                    + " tentativas (state=" + stateLabel(uuid)
                    + ", activeSession=" + activeSessionCheck.test(uuid) + ")");
            return;
        }
        deferWelcome(callback, attempt + 1);
    }

    private void deferWelcome(WelcomeCallback callback, int attempt) {
        Player player = callback.player();
        if (player == null || !player.isOnline() || shuttingDown) {
            return;
        }
        try {
            player.getScheduler().runDelayed(
                    plugin,
                    task -> tryRunWelcome(callback, attempt),
                    null,
                    DEFER_INTERVAL_TICKS);
        } catch (Throwable error) {
            logger.log(Level.WARNING, "[GuardGate] falha ao reagendar callback de welcome", error);
        }
    }

    private void runOnPlayerThread(Player player, Runnable action) {
        if (player == null || action == null || shuttingDown) {
            return;
        }
        try {
            player.getScheduler().run(plugin, task -> {
                if (shuttingDown || !player.isOnline()) {
                    return;
                }
                try {
                    action.run();
                } catch (Throwable error) {
                    logger.log(Level.SEVERE, "[GuardGate] Falha ao executar callback de welcome", error);
                }
            }, null);
        } catch (Throwable error) {
            logger.log(Level.WARNING, "[GuardGate] falha ao agendar callback de welcome", error);
        }
    }

    private void cancelSafetyLocked(PlayerGate gate) {
        ScheduledTask task = gate.safetyTask.getAndSet(null);
        if (task != null) {
            task.cancel();
            debug(gate, "safety release cancelled");
        }
    }

    private PlayerGate gate(UUID uuid) {
        return gates.computeIfAbsent(uuid, PlayerGate::new);
    }

    private void debug(UUID uuid, String playerName, String message) {
        if (!debugLogging) {
            return;
        }
        logger.info("[GuardGate] " + (playerName != null && !playerName.isBlank()
                ? playerName
                : uuid != null ? uuid.toString() : "?") + ": " + message);
    }

    private void debug(PlayerGate gate, String message) {
        debug(gate.uuid, gate.playerName, message);
    }

    private static String label(PlayerGate gate, String playerName) {
        if (playerName != null && !playerName.isBlank()) {
            return playerName;
        }
        if (gate != null && gate.playerName != null && !gate.playerName.isBlank()) {
            return gate.playerName;
        }
        return gate != null ? gate.uuid.toString() : "?";
    }

    private static String formatState(State state) {
        return state == null ? "none" : state.name();
    }
}
