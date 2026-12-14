package anarchy.minesky.core.impl.guard;

import com.github.retrooper.packetevents.util.Vector3i;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GuardSessionTimeoutTest {

    @Test
    void onlyOneTimeoutTaskIsLivePerSession() {
        GuardSession session = new GuardSession(
                UUID.randomUUID(),
                "test",
                UUID.randomUUID(),
                "nonce",
                new Vector3i(0, 64, 0));

        AtomicInteger cancelled = new AtomicInteger();
        ScheduledTask first = task(cancelled);
        ScheduledTask second = task(cancelled);

        session.beginTimeout();
        session.setTimeoutTask(first);
        session.beginTimeout();
        session.setTimeoutTask(second);
        assertEquals(1, cancelled.get());

        session.cancelTimeout();
        assertEquals(2, cancelled.get());
    }

    @Test
    void lateTimeoutTaskIsCancelledAfterSessionFinished() {
        GuardSession session = new GuardSession(
                UUID.randomUUID(),
                "test",
                UUID.randomUUID(),
                "nonce",
                new Vector3i(0, 64, 0));

        AtomicInteger cancelled = new AtomicInteger();
        session.cancelTimeout();
        session.setTimeoutTask(task(cancelled));
        assertEquals(1, cancelled.get());
    }

    private static ScheduledTask task(AtomicInteger cancelled) {
        return (ScheduledTask) Proxy.newProxyInstance(
                GuardSessionTimeoutTest.class.getClassLoader(),
                new Class<?>[]{ScheduledTask.class},
                (proxy, method, args) -> {
                    if ("cancel".equals(method.getName())) {
                        cancelled.incrementAndGet();
                        return null;
                    }
                    if ("isCancelled".equals(method.getName())) {
                        return false;
                    }
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) {
                        return false;
                    }
                    if (type == int.class) {
                        return 0;
                    }
                    if (type == long.class) {
                        return 0L;
                    }
                    return null;
                });
    }
}
