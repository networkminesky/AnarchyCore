package anarchy.minesky.core.impl.guard;

import com.github.retrooper.packetevents.util.Vector3i;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class GuardSession {

    enum Phase {
        WAITING_RESPONSE,
        FINISHED
    }

    private final UUID playerId;
    private final String trigger;
    private final UUID worldId;
    private final String nonce;
    private final Vector3i signPosition;
    private final List<SignBatch> batches = new ArrayList<>();
    private final List<GuardProbe> detected = new ArrayList<>();
    private volatile int generation;
    private volatile int batchIndex;
    private volatile Phase phase = Phase.WAITING_RESPONSE;
    private volatile ScheduledTask timeoutTask;
    private volatile boolean timeoutCancelled;
    private volatile boolean signSent;
    private volatile boolean signReverted;

    GuardSession(UUID playerId, String trigger, UUID worldId, String nonce, Vector3i signPosition) {
        this.playerId = playerId;
        this.trigger = trigger;
        this.worldId = worldId;
        this.nonce = nonce;
        this.signPosition = signPosition;
    }

    void addBatch(SignBatch batch) {
        batches.add(batch);
    }

    boolean hasMoreBatches() {
        return batchIndex < batches.size();
    }

    SignBatch currentBatch() {
        int index = batchIndex;
        if (index < 0 || index >= batches.size()) {
            return null;
        }
        return batches.get(index);
    }

    boolean matchesSignUpdate(Vector3i position, boolean frontText) {
        if (phase != Phase.WAITING_RESPONSE) {
            return false;
        }
        SignBatch batch = currentBatch();
        if (batch == null) {
            return false;
        }
        return matchesSignPosition(batch.position(), position, frontText);
    }

    /**
     * O CoordinateOffset desloca X/Z dos pacotes por jogador mantendo Y.
     * Aceita também posição com mesmo Y (front=true) durante a resposta da sessão.
     */
    static boolean matchesSignPosition(Vector3i expected, Vector3i actual, boolean frontText) {
        if (expected == null || actual == null || !frontText) {
            return false;
        }
        return expected.equals(actual) || expected.getY() == actual.getY();
    }

    void advanceBatch() {
        batchIndex++;
        phase = Phase.WAITING_RESPONSE;
    }

    int batchIndex() {
        return batchIndex;
    }

    int batchCount() {
        return batches.size();
    }

    UUID playerId() {
        return playerId;
    }

    String trigger() {
        return trigger;
    }

    UUID worldId() {
        return worldId;
    }

    String nonce() {
        return nonce;
    }

    Vector3i signPosition() {
        return signPosition;
    }

    int generation() {
        return generation;
    }

    void assignGeneration(int generation) {
        this.generation = generation;
    }

    Phase phase() {
        return phase;
    }

    void setPhase(Phase phase) {
        this.phase = phase;
    }

    List<GuardProbe> detected() {
        return detected;
    }

    void addDetection(GuardProbe probe) {
        if (detected.stream().noneMatch(p -> p.id().equals(probe.id()))) {
            detected.add(probe);
        }
    }

    synchronized void beginTimeout() {
        ScheduledTask task = timeoutTask;
        timeoutTask = null;
        timeoutCancelled = false;
        if (task != null) {
            task.cancel();
        }
    }

    synchronized void setTimeoutTask(ScheduledTask task) {
        if (timeoutCancelled) {
            if (task != null) {
                task.cancel();
            }
            return;
        }
        this.timeoutTask = task;
    }

    synchronized void cancelTimeout() {
        timeoutCancelled = true;
        ScheduledTask task = timeoutTask;
        timeoutTask = null;
        if (task != null) {
            task.cancel();
        }
    }

    void markSignSent() {
        signSent = true;
        signReverted = false;
    }

    boolean signSent() {
        return signSent;
    }

    boolean signReverted() {
        return signReverted;
    }

    void markSignReverted() {
        signReverted = true;
    }

    record SignBatch(UUID worldId, Vector3i position, List<GuardProbe> probes, String nonce) {}
}
