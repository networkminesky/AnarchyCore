package anarchy.minesky.core.guard;

import anarchy.minesky.core.impl.guard.GuardJoinVerificationGate;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuardJoinVerificationGateTest {

    private GuardJoinVerificationGate gate;

    @AfterEach
    void tearDown() {
        if (gate != null) {
            gate.shutdown();
        }
    }

    @Test
    void manualRecheckAfterCompletionOpensNewGenerationWithoutRegression() {
        gate = new GuardJoinVerificationGate(plugin());
        UUID uuid = UUID.randomUUID();
        Player player = player(uuid, "DragonBR");

        int joinGeneration = gate.prepareJoin(player, true);
        assertEquals(GuardJoinVerificationGate.State.PENDING, gate.currentState(uuid));

        int joinCycle = gate.beginCycle(uuid, player.getName(), "startCheck join");
        assertTrue(joinCycle > joinGeneration);
        assertTrue(gate.complete(uuid, joinCycle, GuardJoinVerificationGate.State.COMPLETED,
                player.getName(), "join concluído"));
        assertEquals(GuardJoinVerificationGate.State.COMPLETED, gate.currentState(uuid));

        int recheck = gate.beginCycle(uuid, player.getName(), "startCheck manual:zBrunoC");
        assertTrue(recheck > joinCycle);
        assertEquals(GuardJoinVerificationGate.State.IN_PROGRESS, gate.currentState(uuid));
        assertTrue(gate.blocksWelcomeDialog(uuid));
    }

    @Test
    void staleGenerationCompletionIsIgnored() {
        gate = new GuardJoinVerificationGate(plugin());
        UUID uuid = UUID.randomUUID();
        Player player = player(uuid, "DragonBR");

        gate.prepareJoin(player, true);
        int first = gate.beginCycle(uuid, player.getName(), "join");
        assertTrue(gate.complete(uuid, first, GuardJoinVerificationGate.State.COMPLETED,
                player.getName(), "primeiro ciclo"));

        int second = gate.beginCycle(uuid, player.getName(), "manual");
        assertFalse(gate.complete(uuid, first, GuardJoinVerificationGate.State.NOT_REQUIRED,
                player.getName(), "tarefa atrasada da geração antiga"));
        assertEquals(GuardJoinVerificationGate.State.IN_PROGRESS, gate.currentState(uuid));

        assertTrue(gate.complete(uuid, second, GuardJoinVerificationGate.State.COMPLETED,
                player.getName(), "geração corrente"));
        assertEquals(GuardJoinVerificationGate.State.COMPLETED, gate.currentState(uuid));
    }

    @Test
    void welcomeCallbackWaitsForCompletionAndRunsOnce() {
        gate = new GuardJoinVerificationGate(plugin());
        UUID uuid = UUID.randomUUID();
        Player player = player(uuid, "DragonBR");
        AtomicInteger runs = new AtomicInteger();

        gate.prepareJoin(player, true);
        gate.runWhenWelcomeAllowed(player, runs::incrementAndGet);
        assertEquals(0, runs.get());

        int generation = gate.beginCycle(uuid, player.getName(), "join");
        assertEquals(0, runs.get());

        assertTrue(gate.complete(uuid, generation, GuardJoinVerificationGate.State.COMPLETED,
                player.getName(), "concluído"));
        assertEquals(1, runs.get());

        assertTrue(gate.complete(uuid, generation, GuardJoinVerificationGate.State.COMPLETED,
                player.getName(), "duplicado"));
        assertEquals(1, runs.get());
    }

    @Test
    void notRequiredReleasesImmediately() {
        gate = new GuardJoinVerificationGate(plugin());
        UUID uuid = UUID.randomUUID();
        Player player = player(uuid, "DragonBR");
        AtomicBoolean ran = new AtomicBoolean();

        gate.prepareJoin(player, false);
        assertTrue(gate.isWelcomeReleased(uuid));
        assertFalse(gate.blocksWelcomeDialog(uuid));

        gate.runWhenWelcomeAllowed(player, () -> ran.set(true));
        assertTrue(ran.get());
    }

    @Test
    void concurrentCyclesProduceDistinctGenerationsAndOnlyLatestCompletes() throws Exception {
        gate = new GuardJoinVerificationGate(plugin());
        UUID uuid = UUID.randomUUID();
        Player player = player(uuid, "DragonBR");
        gate.prepareJoin(player, true);

        int workers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(workers);
        List<Integer> generations = new ArrayList<>();
        for (int i = 0; i < workers; i++) {
            pool.execute(() -> {
                try {
                    start.await(5, TimeUnit.SECONDS);
                    int generation = gate.beginCycle(uuid, "DragonBR", "concurrent");
                    synchronized (generations) {
                        generations.add(generation);
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        pool.shutdownNow();

        assertEquals(workers, generations.size());
        assertEquals(workers, generations.stream().distinct().count());
        int latest = generations.stream().mapToInt(Integer::intValue).max().orElse(0);
        int oldest = generations.stream().mapToInt(Integer::intValue).min().orElse(0);
        assertEquals(latest, gate.currentGeneration(uuid));
        assertEquals(GuardJoinVerificationGate.State.IN_PROGRESS, gate.currentState(uuid));

        assertFalse(gate.complete(uuid, oldest, GuardJoinVerificationGate.State.COMPLETED,
                "DragonBR", "geração antiga"));
        assertTrue(gate.complete(uuid, latest, GuardJoinVerificationGate.State.COMPLETED,
                "DragonBR", "geração corrente"));
    }

    @Test
    void shutdownPreventsNewCyclesAndCallbacks() {
        gate = new GuardJoinVerificationGate(plugin());
        UUID uuid = UUID.randomUUID();
        Player player = player(uuid, "DragonBR");
        AtomicBoolean ran = new AtomicBoolean();

        gate.prepareJoin(player, true);
        gate.shutdown();

        assertEquals(0, gate.beginCycle(uuid, player.getName(), "após shutdown"));
        gate.runWhenWelcomeAllowed(player, () -> ran.set(true));
        assertFalse(ran.get());
        assertNotNull(gate.stateLabel(uuid));
    }

    private static Plugin plugin() {
        Logger logger = Logger.getLogger("guard-gate-test");
        return (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(),
                new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getLogger" -> logger;
                    case "isEnabled" -> true;
                    case "getName" -> "guard-gate-test";
                    case "toString" -> "guard-gate-test-plugin";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> args != null && args.length == 1 && proxy == args[0];
                    default -> primitiveDefault(method.getReturnType());
                });
    }

    private static Player player(UUID uuid, String name) {
        Object scheduler = immediateScheduler();
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "isOnline" -> true;
                    case "getScheduler" -> scheduler;
                    case "toString" -> uuid.toString();
                    case "hashCode" -> uuid.hashCode();
                    case "equals" -> args != null && args.length == 1 && proxy == args[0];
                    default -> primitiveDefault(method.getReturnType());
                });
    }

    private static Object immediateScheduler() {
        return Proxy.newProxyInstance(
                GuardJoinVerificationGateTest.class.getClassLoader(),
                new Class<?>[]{EntityScheduler.class},
                (proxy, method, args) -> {
                    if (("run".equals(method.getName())
                            || "runDelayed".equals(method.getName())
                            || "runAtFixedRate".equals(method.getName()))
                            && args != null) {
                        acceptScheduledWork(args);
                        return scheduledTask();
                    }
                    return primitiveDefault(method.getReturnType());
                });
    }

    private static void acceptScheduledWork(Object[] args) {
        for (Object arg : args) {
            if (arg instanceof Consumer<?> consumer) {
                @SuppressWarnings("unchecked")
                Consumer<ScheduledTask> typed = (Consumer<ScheduledTask>) consumer;
                typed.accept(scheduledTask());
                return;
            }
            if (arg instanceof Runnable runnable) {
                runnable.run();
                return;
            }
        }
    }

    private static ScheduledTask scheduledTask() {
        return (ScheduledTask) Proxy.newProxyInstance(
                GuardJoinVerificationGateTest.class.getClassLoader(),
                new Class<?>[]{ScheduledTask.class},
                (proxy, method, args) -> {
                    if ("isCancelled".equals(method.getName())) {
                        return false;
                    }
                    return primitiveDefault(method.getReturnType());
                });
    }

    private static Object primitiveDefault(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0.0;
        }
        if (type == float.class) {
            return 0.0f;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == char.class) {
            return '\0';
        }
        return null;
    }
}
