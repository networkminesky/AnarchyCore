package anarchy.minesky.core.impl.guard;

import anarchy.minesky.core.api.text.DialogComponentUtils;
import anarchy.minesky.core.impl.dialogapi.BedrockPlatformDetector;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.nbt.NBTByte;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import com.github.retrooper.packetevents.protocol.nbt.NBTList;
import com.github.retrooper.packetevents.protocol.nbt.NBTString;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.blockentity.BlockEntityTypes;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockEntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCloseWindow;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenSignEditor;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class GuardManager {

    public static final String PROXY_KICK_CHANNEL = "minesky:kick";
    private static final long PROXY_KICK_FALLBACK_TICKS = 10L;
    private static final int MAX_CHUNK_WAIT_ATTEMPTS = 10;
    private static final long CHUNK_WAIT_RETRY_TICKS = 10L;
    private static final long SIGN_REVERT_DELAY_TICKS = 5L;

    private enum Outcome {
        CLEAN,
        DETECTED,
        TIMEOUT,
        INCONCLUSIVE,
        QUIT,
        WORLD_CHANGE,
        RESPAWN,
        ABANDONED
    }

    private static final GuardProbe TIMEOUT_PROBE =
            new GuardProbe("timeout", "Timeout", "anarchyguard.timeout", "acguard:timeout");

    private final Plugin plugin;
    private final GuardSettings settings;
    private final GuardRepository repository;
    private final GuardPlayerSnapshot snapshots;
    private final Map<UUID, GuardSession> sessions = new ConcurrentHashMap<>();
    private final GuardJoinVerificationGate welcomeGate;
    private final GuardAlertPolicy alertPolicy = new GuardAlertPolicy();
    private final GuardWebhookNotifier webhook;
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    public GuardManager(
            Plugin plugin,
            GuardSettings settings,
            GuardRepository repository,
            GuardPlayerSnapshot snapshots) {
        this.plugin = plugin;
        this.settings = settings;
        this.repository = repository;
        this.snapshots = snapshots;
        this.welcomeGate = new GuardJoinVerificationGate(plugin);
        this.welcomeGate.setActiveSessionCheck(sessions::containsKey);
        this.webhook = new GuardWebhookNotifier(plugin);
    }

    public GuardSettings settings() {
        return settings;
    }

    public GuardRepository repository() {
        return repository;
    }

    public GuardPlayerSnapshot snapshots() {
        return snapshots;
    }

    public java.util.logging.Logger getLogger() {
        return plugin.getLogger();
    }

    public boolean shouldSkip(Player player) {
        if (player == null || !player.isOnline() || shuttingDown.get()) {
            return true;
        }
        if (!settings.enabled()) {
            return true;
        }
        if (BedrockPlatformDetector.isBedrock(player)) {
            return true;
        }
        if (BedrockPlatformDetector.isMathematicallyBedrock(player.getUniqueId())) {
            return true;
        }
        return player.hasPermission(settings.bypassPermission());
    }

    public boolean hasGuardBypass(Player player) {
        return player != null && player.hasPermission(settings.bypassPermission());
    }

    public void scheduleJoinCheck(Player player) {
        if (player == null || shuttingDown.get()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        welcomeGate.setDebugLogging(settings.debugConsole());
        if (PacketEvents.getAPI() == null) {
            plugin.getLogger().severe("[AnarchyGuard] PacketEvents indisponível; verificação degradada (sem punição).");
            welcomeGate.prepareJoin(player, false);
            recordUnstarted(player, "join", "PacketEvents indisponível");
            return;
        }
        if (shouldSkip(player)) {
            welcomeGate.prepareJoin(player, false);
            return;
        }
        int joinGeneration = welcomeGate.prepareJoin(player, true);
        long safetyDelay = settings.joinDelayTicks() + settings.responseTimeoutTicks() + 60L;
        welcomeGate.scheduleSafetyRelease(player, safetyDelay, joinGeneration, () -> {
            GuardSession active = sessions.get(uuid);
            if (active != null && active.generation() == joinGeneration) {
                sessions.remove(uuid, active);
            }
        });
        try {
            player.getScheduler().runDelayed(
                    plugin,
                    task -> {
                        if (!player.isOnline()) {
                            welcomeGate.clear(uuid);
                            return;
                        }
                        if (shuttingDown.get()) {
                            return;
                        }
                        if (shouldSkip(player)) {
                            abandonSession(player, "join ignorado");
                            welcomeGate.prepareJoin(player, false);
                            return;
                        }
                        snapshots.refreshFromPlayer(player);
                        if (!startCheck(player, "join") && !isChecking(uuid)) {
                            welcomeGate.markCompleted(uuid, player.getName(), "join check not started");
                        }
                    },
                    null,
                    settings.joinDelayTicks());
        } catch (Throwable error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao agendar join check", error);
            welcomeGate.markCompleted(uuid, player.getName(), "falha ao agendar join check");
        }
    }

    public void setWelcomeGateDebug(boolean debugLogging) {
        welcomeGate.setDebugLogging(debugLogging);
    }

    public boolean isWelcomeReleased(UUID uuid) {
        return welcomeGate.isWelcomeReleased(uuid);
    }

    /**
     * {@code true} enquanto o GUARD ainda não concluiu (agendado, em andamento ou sessão ativa).
     * Diálogos sensíveis a {@code CloseWindow} devem esperar {@link #runWhenWelcomeAllowed(Player, Runnable)}.
     */
    public boolean blocksWelcomeDialog(UUID uuid) {
        return welcomeGate.blocksWelcomeDialog(uuid);
    }

    public String welcomeGateStateLabel(UUID uuid) {
        return welcomeGate.stateLabel(uuid);
    }

    /**
     * Executa {@code action} na thread do jogador quando o GUARD não bloqueia mais o welcome.
     */
    public void runWhenWelcomeAllowed(Player player, Runnable action) {
        welcomeGate.runWhenWelcomeAllowed(player, action);
    }

    /**
     * Agenda uma verificação na thread dona do jogador. Retorna {@code true} se
     * a execução foi aceita (as checagens de estado são repetidas na thread).
     */
    public boolean startCheck(Player player, String trigger) {
        if (player == null || shuttingDown.get() || shouldSkip(player)) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        if (sessions.containsKey(uuid)) {
            return false;
        }
        if (PacketEvents.getAPI() == null) {
            recordUnstarted(player, trigger, "PacketEvents indisponível");
            return false;
        }
        if (settings.probes().isEmpty()) {
            recordUnstarted(player, trigger, "nenhum probe configurado");
            return false;
        }
        try {
            player.getScheduler().run(plugin, task -> {
                if (shuttingDown.get() || !player.isOnline()) {
                    return;
                }
                startCheckOwned(player, trigger, 0);
            }, null);
            return true;
        } catch (Throwable error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao agendar verificação", error);
            return false;
        }
    }

    private void startCheckOwned(Player player, String trigger, int chunkWaitAttempts) {
        if (shuttingDown.get() || !player.isOnline()) {
            return;
        }
        if (shouldSkip(player)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (sessions.containsKey(uuid)) {
            debug(player, "ignorando check concorrente (" + trigger + ")");
            return;
        }
        if (PacketEvents.getAPI() == null) {
            recordUnstarted(player, trigger, "PacketEvents indisponível");
            return;
        }
        Location currentLocation = player.getLocation();
        long chunkKey = Chunk.getChunkKey(currentLocation.getBlockX() >> 4, currentLocation.getBlockZ() >> 4);
        if (!player.isChunkSent(chunkKey)) {
            if (chunkWaitAttempts >= MAX_CHUNK_WAIT_ATTEMPTS) {
                plugin.getLogger().warning("[AnarchyGuard] " + player.getName()
                        + ": chunk do jogador não foi enviado ao cliente; verificação inconclusiva.");
                recordUnstarted(player, trigger, "chunk do jogador não enviado ao cliente");
                return;
            }
            debug(player, "Aguardando chunk ser enviado ao cliente (tentativa "
                    + (chunkWaitAttempts + 1) + "/" + MAX_CHUNK_WAIT_ATTEMPTS + ") chunkKey=" + chunkKey);
            try {
                player.getScheduler().runDelayed(
                        plugin,
                        task -> startCheckOwned(player, trigger, chunkWaitAttempts + 1),
                        null,
                        CHUNK_WAIT_RETRY_TICKS);
            } catch (Throwable error) {
                plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao reagendar verificação aguardando chunk", error);
                recordUnstarted(player, trigger, "falha ao reagendar verificação");
            }
            return;
        }
        snapshots.refreshFromPlayer(player);
        String brand = snapshots.clientBrand(uuid);
        if (settings.isSuspiciousBrand(brand)) {
            snapshots.addSignal(uuid, "brand=" + brand);
        }

        Map<String, GuardProbe> configured = settings.probes();
        List<GuardProbe> enabledProbes = new ArrayList<>(configured.values());
        if (enabledProbes.isEmpty()) {
            recordUnstarted(player, trigger, "nenhum probe configurado");
            return;
        }

        Vector3i signPosition = findSafeSignPosition(player);
        if (signPosition == null) {
            plugin.getLogger().warning("[AnarchyGuard] " + player.getName()
                    + ": sem bloco de ar seguro para a placa virtual; verificação inconclusiva.");
            recordUnstarted(player, trigger, "sem posição segura para a placa");
            return;
        }

        int chunkSize = settings.linesPerSign();
        List<List<GuardProbe>> chunks = new ArrayList<>();
        List<GuardProbe> current = new ArrayList<>();
        for (GuardProbe probe : enabledProbes) {
            current.add(probe);
            if (current.size() >= chunkSize) {
                chunks.add(List.copyOf(current));
                current = new ArrayList<>();
            }
        }
        if (!current.isEmpty()) {
            chunks.add(List.copyOf(current));
        }

        UUID worldId = player.getWorld().getUID();
        String nonce = GuardSignTokens.newSessionNonce(ThreadLocalRandom.current().nextLong());
        GuardSession session = new GuardSession(uuid, trigger, worldId, nonce, signPosition);
        for (int i = 0; i < chunks.size(); i++) {
            session.addBatch(new GuardSession.SignBatch(
                    worldId,
                    signPosition,
                    List.copyOf(chunks.get(i)),
                    GuardSignTokens.batchNonce(nonce, i + 1)));
        }

        GuardSession existing = sessions.putIfAbsent(uuid, session);
        if (existing != null) {
            debug(player, "ignorando check concorrente (sessão já ativa)");
            return;
        }
        if (shuttingDown.get()) {
            sessions.remove(uuid, session);
            return;
        }

        int generation;
        try {
            generation = welcomeGate.beginCycle(uuid, player.getName(), "startCheck " + trigger);
            if (generation <= 0) {
                sessions.remove(uuid, session);
                return;
            }
            session.assignGeneration(generation);
            long safetyDelay = settings.responseTimeoutTicks() + 60L;
            welcomeGate.scheduleSafetyRelease(player, safetyDelay, generation, () -> sessions.remove(uuid, session));
        } catch (Throwable error) {
            sessions.remove(uuid, session);
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao abrir ciclo de verificação", error);
            welcomeGate.markCompleted(uuid, player.getName(), "falha ao abrir ciclo");
            return;
        }

        // Corrida com quit/clear: se a sessão já não é a atual, libera o gate e sai.
        if (!player.isOnline() || shuttingDown.get() || sessions.get(uuid) != session) {
            session.cancelTimeout();
            sessions.remove(uuid, session);
            welcomeGate.complete(uuid, generation, GuardJoinVerificationGate.State.COMPLETED,
                    player.getName(), "sessão abandonada no início");
            return;
        }

        plugin.getLogger().info("[AnarchyGuard] "
                + player.getName()
                + ": verificação iniciada ("
                + trigger
                + ", batches="
                + chunks.size()
                + ", generation="
                + generation
                + ")");
        debug(player, "Iniciando check (" + trigger + ") batches=" + chunks.size()
                + " probes=" + enabledProbes.size() + " sign=" + signPosition);
        try {
            sendCurrentBatch(player, session);
            scheduleTimeout(player, session);
        } catch (Throwable error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao enviar a placa virtual", error);
            finishSession(player, session, session.detected(), Outcome.INCONCLUSIVE,
                    "falha ao enviar a placa virtual");
        }
    }

    private void scheduleTimeout(Player player, GuardSession session) {
        if (sessions.get(session.playerId()) != session || shuttingDown.get()) {
            return;
        }
        session.beginTimeout();
        long ticks = settings.responseTimeoutTicks();
        ScheduledTask task = player.getScheduler().runDelayed(
                plugin,
                scheduled -> {
                    if (shuttingDown.get()) {
                        return;
                    }
                    GuardSession active = sessions.get(player.getUniqueId());
                    if (active != session || session.phase() != GuardSession.Phase.WAITING_RESPONSE) {
                        return;
                    }
                    if (welcomeGate.currentGeneration(player.getUniqueId()) != session.generation()) {
                        return;
                    }
                    finishSession(
                            player,
                            session,
                            session.detected(),
                            Outcome.TIMEOUT,
                            "cliente não respondeu à placa virtual");
                },
                null,
                ticks);
        session.setTimeoutTask(task);
    }

    private void sendCurrentBatch(Player player, GuardSession session) {
        GuardSession.SignBatch batch = session.currentBatch();
        if (batch == null) {
            finishSession(player, session, session.detected(), Outcome.INCONCLUSIVE, "batch ausente");
            return;
        }
        if (PacketEvents.getAPI() == null) {
            finishSession(player, session, session.detected(), Outcome.INCONCLUSIVE, "PacketEvents indisponível");
            return;
        }
        User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        if (user == null) {
            finishSession(player, session, session.detected(), Outcome.INCONCLUSIVE, "PacketEvents user indisponível");
            return;
        }

        Vector3i pos = batch.position();
        WrappedBlockState signState = WrappedBlockState.getDefaultState(StateTypes.OAK_SIGN);
        WrappedBlockState airState = WrappedBlockState.getDefaultState(StateTypes.AIR);
        session.markSignSent();

        debug(
                player,
                "Enviando batch "
                        + (session.batchIndex() + 1)
                        + "/"
                        + session.batchCount()
                        + " pos="
                        + pos
                        + " probes="
                        + batch.probes().stream().map(GuardProbe::id).toList());

        if (settings.instantPacketBurst()) {
            sendInstantSignBurst(player, user, pos, batch.probes(), batch.nonce(), signState);
            scheduleSignRevert(player, session, batch, airState);
            return;
        }

        debug(player, "→ BlockChange oak_sign pos=" + pos);
        user.sendPacket(new WrapperPlayServerBlockChange(pos, signState));
        debug(player, "→ BlockEntityData sign pos=" + pos + " lines=" + batch.probes().size());
        user.sendPacket(new WrapperPlayServerBlockEntityData(
                pos,
                BlockEntityTypes.SIGN,
                buildSignNbt(batch.probes(), batch.nonce())));

        player.getScheduler().runDelayed(
                plugin,
                openTask -> {
                    if (!player.isOnline() || shuttingDown.get()) {
                        return;
                    }
                    GuardSession active = sessions.get(player.getUniqueId());
                    if (active != session
                            || session.phase() != GuardSession.Phase.WAITING_RESPONSE
                            || session.currentBatch() != batch) {
                        return;
                    }
                    debug(player, "→ OpenSignEditor pos=" + pos + " front=true");
                    user.sendPacket(new WrapperPlayServerOpenSignEditor(pos, true));
                    player.getScheduler().runDelayed(
                            plugin,
                            closeTask -> {
                                if (!player.isOnline()) {
                                    return;
                                }
                                GuardSession current = sessions.get(player.getUniqueId());
                                if (current != session
                                        || session.phase() != GuardSession.Phase.WAITING_RESPONSE
                                        || session.currentBatch() != batch) {
                                    return;
                                }
                                debug(player, "→ CloseWindow id=0 pos=" + pos);
                                user.sendPacket(new WrapperPlayServerCloseWindow(0));
                                scheduleSignRevert(player, session, batch, airState);
                            },
                            null,
                            settings.closeDelayTicks());
                },
                null,
                settings.openDelayTicks());
    }

    /**
     * Sequência SNITCH/Donut: todos os clientbound no mesmo tick — editor abre e fecha antes de renderizar.
     */
    private void sendInstantSignBurst(
            Player player,
            User user,
            Vector3i pos,
            List<GuardProbe> probes,
            String nonce,
            WrappedBlockState signState) {
        debug(player, "→ BlockChange oak_sign pos=" + pos + " (instant burst)");
        user.sendPacket(new WrapperPlayServerBlockChange(pos, signState));
        debug(player, "→ BlockEntityData sign pos=" + pos + " lines=" + probes.size() + " (instant burst)");
        user.sendPacket(new WrapperPlayServerBlockEntityData(pos, BlockEntityTypes.SIGN, buildSignNbt(probes, nonce)));
        debug(player, "→ OpenSignEditor pos=" + pos + " front=true (instant burst)");
        user.sendPacket(new WrapperPlayServerOpenSignEditor(pos, true));
        debug(player, "→ CloseWindow id=0 pos=" + pos + " (instant burst)");
        user.sendPacket(new WrapperPlayServerCloseWindow(0));
    }

    private void scheduleSignRevert(
            Player player,
            GuardSession session,
            GuardSession.SignBatch batch,
            WrappedBlockState airState) {
        if (player == null || session == null || batch == null) {
            return;
        }
        debug(player, "Agendando revert (Air) pos=" + batch.position() + " em " + SIGN_REVERT_DELAY_TICKS + " ticks");
        try {
            player.getScheduler().runDelayed(
                    plugin,
                    task -> {
                        if (!player.isOnline() || shuttingDown.get()) {
                            return;
                        }
                        if (sessions.get(player.getUniqueId()) != session
                                || session.currentBatch() != batch
                                || session.phase() != GuardSession.Phase.WAITING_RESPONSE) {
                            debug(player, "Revert atrasado ignorado (sessão/batch mudou) pos=" + batch.position());
                            return;
                        }
                        revertVirtualSign(player, session, airState);
                    },
                    null,
                    SIGN_REVERT_DELAY_TICKS);
        } catch (Throwable error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao agendar revert da placa virtual", error);
        }
    }

    private void revertVirtualSign(Player player, GuardSession session, WrappedBlockState airState) {
        if (player == null || session == null || shuttingDown.get()) {
            return;
        }
        if (!player.isOnline() || !session.signSent() || session.signReverted()) {
            return;
        }
        if (!player.getWorld().getUID().equals(session.worldId())) {
            return;
        }
        if (PacketEvents.getAPI() == null) {
            return;
        }
        User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        if (user == null) {
            return;
        }
        debug(player, "→ BlockChange air (revert) pos=" + session.signPosition());
        user.sendPacket(new WrapperPlayServerBlockChange(session.signPosition(), airState));
        session.markSignReverted();
    }

    /**
     * Sign text since 1.20.5 is a list of NBT compounds, not JSON strings.
     * A JSON string is literal text, so the client echoes it unchanged and never resolves translate/fallback.
     */
    private static NBTCompound buildSignNbt(List<GuardProbe> probes, String nonce) {
        NBTList<NBTCompound> messages = NBTList.createCompoundList();
        for (int line = 0; line < 4; line++) {
            if (line < probes.size()) {
                GuardProbe probe = probes.get(line);
                NBTCompound component = new NBTCompound();
                component.setTag("translate", new NBTString(probe.translationKey()));
                component.setTag("fallback", new NBTString(GuardSignTokens.effectiveFallback(probe, nonce)));
                messages.addTag(component);
            } else {
                NBTCompound empty = new NBTCompound();
                empty.setTag("text", new NBTString(""));
                messages.addTag(empty);
            }
        }

        NBTList<NBTCompound> backMessages = NBTList.createCompoundList();
        for (int line = 0; line < 4; line++) {
            NBTCompound empty = new NBTCompound();
            empty.setTag("text", new NBTString(""));
            backMessages.addTag(empty);
        }

        NBTCompound frontText = new NBTCompound();
        frontText.setTag("messages", messages);
        frontText.setTag("color", new NBTString("black"));
        frontText.setTag("has_glowing_text", new NBTByte(false));

        NBTCompound backText = new NBTCompound();
        backText.setTag("messages", backMessages);
        backText.setTag("color", new NBTString("black"));
        backText.setTag("has_glowing_text", new NBTByte(false));

        NBTCompound root = new NBTCompound();
        root.setTag("is_waxed", new NBTByte(false));
        root.setTag("front_text", frontText);
        root.setTag("back_text", backText);
        return root;
    }

    /**
     * Checagem thread-safe usada pelo listener inbound (thread Netty) para decidir
     * se o UPDATE_SIGN pertence à sessão antes de cancelar o pacote.
     */
    public boolean isSignUpdateAcceptedFor(UUID uuid, Vector3i position, boolean frontText) {
        if (shuttingDown.get() || uuid == null || position == null) {
            return false;
        }
        GuardSession session = sessions.get(uuid);
        if (session == null || session.phase() != GuardSession.Phase.WAITING_RESPONSE) {
            return false;
        }
        if (welcomeGate.currentGeneration(uuid) != session.generation()) {
            return false;
        }
        return session.matchesSignUpdate(position, frontText);
    }

    public void handleSignUpdate(Player player, Vector3i position, String[] lines) {
        handleSignUpdate(player, position, lines, true);
    }

    public void handleSignUpdate(Player player, Vector3i position, String[] lines, boolean frontText) {
        if (shuttingDown.get() || player == null || position == null) {
            return;
        }
        if (lines == null) {
            lines = new String[0];
        }
        GuardSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            debug(player, "UPDATE_SIGN descartado: sem sessão ativa (pos=" + position + ") ");
            return;
        }
        if (session.phase() != GuardSession.Phase.WAITING_RESPONSE) {
            debug(player, "UPDATE_SIGN descartado: fase=" + session.phase() + " (pos=" + position + ")");
            return;
        }
        if (welcomeGate.currentGeneration(player.getUniqueId()) != session.generation()) {
            debug(player, "UPDATE_SIGN descartado: geração antiga ganhou sessionGen=" + session.generation()
                    + " gateGen=" + welcomeGate.currentGeneration(player.getUniqueId()));
            return;
        }
        if (!session.worldId().equals(player.getWorld().getUID())) {
            finishSession(player, session, session.detected(), Outcome.WORLD_CHANGE, "mundo mudou durante o UPDATE_SIGN");
            return;
        }

        GuardSession.SignBatch batch = session.currentBatch();
        if (batch == null || !GuardSession.matchesSignPosition(batch.position(), position, frontText)) {
            debug(player, "UPDATE_SIGN descartado: posição divergente pos=" + position
                    + " front=" + frontText + " (batch esperado="
                    + (batch != null ? batch.position() : "null") + ")");
            return;
        }
        if (!batch.position().equals(position)) {
            debug(player, "UPDATE_SIGN aceito por offset CoordinateOffset pos=" + position
                    + " esperado=" + batch.position()
                    + " dx=" + (position.getX() - batch.position().getX())
                    + " dz=" + (position.getZ() - batch.position().getZ()));
        }

        session.cancelTimeout();
        session.setPhase(GuardSession.Phase.FINISHED);

        WrappedBlockState airState = WrappedBlockState.getDefaultState(StateTypes.AIR);
        revertVirtualSign(player, session, airState);

        for (int line = 0; line < batch.probes().size(); line++) {
            GuardProbe probe = batch.probes().get(line);
            String raw = line < lines.length ? lines[line] : "";
            EchoInterpretation echo = interpretEcho(raw, probe, batch.nonce());
            if (echo.unresolvedComponent()) {
                // Sinal (não punição): cliente devolveu o componente sem resolver o translate.
                snapshots.addSignal(player.getUniqueId(), "unresolved-echo");
            }
            boolean detected = isModDetected(probe, echo, batch.nonce());
            debugProbeLine(player, session, line, probe, raw, echo, detected);
            if (detected) {
                session.addDetection(probe);
            }
        }

        session.advanceBatch();
        if (session.hasMoreBatches()) {
            session.setPhase(GuardSession.Phase.WAITING_RESPONSE);
            try {
                sendCurrentBatch(player, session);
                scheduleTimeout(player, session);
            } catch (Throwable error) {
                plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao enviar o próximo batch", error);
                finishSession(player, session, session.detected(), Outcome.INCONCLUSIVE,
                        "falha ao enviar o próximo batch");
            }
        } else {
            finishSession(
                    player,
                    session,
                    session.detected(),
                    session.detected().isEmpty() ? Outcome.CLEAN : Outcome.DETECTED,
                    "verificação concluída");
        }
    }

    private boolean isModDetected(GuardProbe probe, EchoInterpretation echo, String nonce) {
        return isModDetected(probe, echo, nonce, settings.acceptTranslationKeyEcho());
    }

    static boolean isModDetected(
            GuardProbe probe,
            EchoInterpretation echo,
            String nonce,
            boolean acceptTranslationKeyEcho) {
        if (echo.unresolvedComponent()) {
            // JSON devolvido intacto: comportamento de cliente que não aplicou o translate.
            return false;
        }
        if (echo.plain().isBlank()) {
            // Linha vazia / linha ausente não prova que o cliente renderizou o probe.
            return true;
        }
        if (isAcceptedVanillaEcho(probe, echo.plain(), nonce, acceptTranslationKeyEcho)) {
            return false;
        }
        return true;
    }

    private static boolean isAcceptedVanillaEcho(
            GuardProbe probe,
            String plain,
            String nonce,
            boolean acceptTranslationKeyEcho) {
        if (equalsNormalized(plain, GuardSignTokens.effectiveFallback(probe, nonce))) {
            return true;
        }
        if ((nonce == null || nonce.isBlank()) && equalsNormalized(plain, probe.fallback())) {
            return true;
        }
        return acceptTranslationKeyEcho && equalsNormalized(plain, probe.translationKey());
    }

    private EchoInterpretation interpretEcho(String raw, GuardProbe probe, String nonce) {
        return interpretEcho(raw, probe, nonce, settings.acceptTranslationKeyEcho());
    }

    static EchoInterpretation interpretEcho(
            String raw,
            GuardProbe probe,
            String nonce,
            boolean acceptTranslationKeyEcho) {
        if (raw == null || raw.isBlank()) {
            return EchoInterpretation.empty();
        }
        String trimmed = raw.trim();
        String effective = GuardSignTokens.effectiveFallback(probe, nonce);

        if (equalsNormalized(trimmed, effective)
                || ((nonce == null || nonce.isBlank()) && equalsNormalized(trimmed, probe.fallback()))
                || equalsNormalized(trimmed, probe.translationKey())) {
            return EchoInterpretation.resolved(trimmed);
        }

        if (trimmed.startsWith("{")) {
            try {
                JsonObject obj = JsonParser.parseString(trimmed).getAsJsonObject();
                if (obj.has("text") && obj.get("text").isJsonPrimitive()) {
                    return EchoInterpretation.resolved(obj.get("text").getAsString().trim());
                }
                if (obj.has("translate") && obj.get("translate").isJsonPrimitive()) {
                    String translate = obj.get("translate").getAsString();
                    String jsonFallback = obj.has("fallback") && obj.get("fallback").isJsonPrimitive()
                            ? obj.get("fallback").getAsString()
                            : null;

                    if (equalsNormalized(translate, probe.translationKey())) {
                        if (jsonFallback != null
                                && (equalsNormalized(jsonFallback, effective)
                                || ((nonce == null || nonce.isBlank())
                                && equalsNormalized(jsonFallback, probe.fallback())))) {
                            // Cliente devolveu o componente JSON intacto (não resolveu tradução) — vanilla/timing.
                            return EchoInterpretation.unresolvedEcho();
                        }
                        if (acceptTranslationKeyEcho) {
                            return EchoInterpretation.resolved(translate);
                        }
                    }
                }
            } catch (Exception ignored) {
                // fall through
            }
        }

        if (equalsNormalized(trimmed, translatableComponentJson(probe.translationKey(), effective))
                || ((nonce == null || nonce.isBlank())
                && equalsNormalized(trimmed, translatableComponentJson(probe.translationKey(), probe.fallback())))) {
            return EchoInterpretation.unresolvedEcho();
        }

        try {
            Component component = DialogComponentUtils.parse(raw);
            String plain = PlainTextComponentSerializer.plainText()
                    .serialize(component)
                    .trim();
            return EchoInterpretation.resolved(plain);
        } catch (Exception ignored) {
            return EchoInterpretation.resolved(trimmed);
        }
    }

    private static String translatableComponentJson(String translationKey, String fallback) {
        return "{\"translate\":\""
                + escapeJsonString(translationKey)
                + "\",\"fallback\":\""
                + escapeJsonString(fallback)
                + "\"}";
    }

    private static String escapeJsonString(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    record EchoInterpretation(boolean unresolvedComponent, String plain) {
        static EchoInterpretation empty() {
            return new EchoInterpretation(false, "");
        }

        static EchoInterpretation unresolvedEcho() {
            return new EchoInterpretation(true, "");
        }

        static EchoInterpretation resolved(String plain) {
            return new EchoInterpretation(false, plain != null ? plain : "");
        }
    }

    private static boolean equalsNormalized(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return a.trim().equalsIgnoreCase(b.trim());
    }

    private void recordUnstarted(Player player, String trigger, String reason) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        String detail = "inconclusivo — " + reason;
        repository.appendHistoryAsync(
                uuid,
                new GuardHistoryEntry(
                        System.currentTimeMillis(),
                        trigger,
                        false,
                        List.of(),
                        snapshots.clientBrand(uuid),
                        0,
                        detail),
                (ignored, error) -> {
                    if (error != null) {
                        plugin.getLogger().warning("Guard: falha ao gravar histórico: " + error.getMessage());
                    }
                });
        snapshots.recordCheck(uuid, "inconclusivo: " + reason);
        welcomeGate.markCompleted(uuid, player.getName(), reason);
        debug(player, detail);
    }

    private void finishSession(
            Player player,
            GuardSession session,
            List<GuardProbe> detected,
            Outcome outcome,
            String detail) {
        if (player == null || session == null || outcome == null) {
            return;
        }
        session.cancelTimeout();
        UUID uuid = player.getUniqueId();

        GuardSession current = sessions.get(uuid);
        if (current != session) {
            return;
        }
        if (welcomeGate.currentGeneration(uuid) != session.generation()) {
            sessions.remove(uuid, session);
            return;
        }
        sessions.remove(uuid, session);
        if (outcome != Outcome.QUIT) {
            revertVirtualSign(
                    player,
                    session,
                    WrappedBlockState.getDefaultState(StateTypes.AIR));
        }

        List<String> detectedNames = detected.stream().map(GuardProbe::displayName).toList();
        boolean passed = outcome == Outcome.CLEAN && detected.isEmpty();
        String brand = snapshots.clientBrand(uuid);
        List<String> signals = snapshots.signals(uuid);
        String historyDetail = formatHistoryDetail(outcome, detail, detectedNames, signals);

        GuardHistoryEntry historyEntry = new GuardHistoryEntry(
                System.currentTimeMillis(),
                session.trigger(),
                passed,
                detectedNames,
                brand,
                safePing(player),
                historyDetail);
        repository.appendHistoryAsync(uuid, historyEntry, (ignored, error) -> {
            if (error != null) {
                plugin.getLogger().warning("Guard: falha ao gravar histórico: " + error.getMessage());
            }
        });

        String summary;
        switch (outcome) {
            case CLEAN -> {
                summary = "limpo" + (detail == null || detail.isBlank() ? "" : " (" + detail + ")");
                snapshots.clearTimeout(uuid);
            }
            case DETECTED -> {
                summary = detectedNames.isEmpty()
                        ? "inconclusivo: detecção sem probe"
                        : "detectado: " + String.join(", ", detectedNames);
                snapshots.clearTimeout(uuid);
            }
            case TIMEOUT -> summary = detectedNames.isEmpty()
                    ? "timeout"
                    : "detectado: " + String.join(", ", detectedNames);
            case INCONCLUSIVE -> summary = detectedNames.isEmpty()
                    ? "inconclusivo: " + detail
                    : "detectado: " + String.join(", ", detectedNames);
            case QUIT -> summary = "quit";
            case WORLD_CHANGE -> summary = "troca de mundo";
            case RESPAWN -> summary = "respawn";
            case ABANDONED -> summary = "abandonada: " + detail;
            default -> summary = outcome.name().toLowerCase(Locale.ROOT);
        }
        snapshots.recordCheck(uuid, summary);

        plugin.getLogger().info("[AnarchyGuard] "
                + player.getName()
                + ": verificação finalizada ("
                + session.trigger()
                + ") "
                + (passed ? "limpo" : outcome.name().toLowerCase(Locale.ROOT))
                + " — "
                + historyDetail);
        debug(player, "Finalizado (" + session.trigger() + ") outcome=" + outcome
                + " detail=" + historyDetail + " brand=" + brand);

        if (outcome != Outcome.QUIT) {
            welcomeGate.complete(uuid, session.generation(), GuardJoinVerificationGate.State.COMPLETED,
                    player.getName(), historyDetail);
        }

        if (!detected.isEmpty()) {
            if (outcome == Outcome.QUIT) {
                plugin.getLogger().warning("[AnarchyGuard] " + player.getName()
                        + ": desconectou durante a verificação com detecções parciais ["
                        + String.join(", ", detectedNames) + "]");
            }
            punishDetection(player, detected, detectedNames);
            return;
        }
        if (outcome == Outcome.TIMEOUT && settings.alertsNotifyOnTimeout()) {
            alertStaff(player, GuardAlertPolicy.Kind.TIMEOUT, "timeout", "timeout sem resposta",
                    "Timeout", "Sem resposta (timeout)", "—", "Alerta apenas");
        }
        if (outcome == Outcome.TIMEOUT
                || outcome == Outcome.QUIT
                || outcome == Outcome.WORLD_CHANGE
                || outcome == Outcome.RESPAWN) {
            applyTimeoutPolicy(player, uuid, outcome);
        }
    }

    private void punishDetection(Player player, List<GuardProbe> detected, List<String> detectedNames) {
        GuardProbe primary = detected.isEmpty() ? TIMEOUT_PROBE : detected.getFirst();
        repository.incrementStrikesAsync(
                player.getUniqueId(),
                strike -> {
                    String action = describePunishment(player, strike);
                    alertStaffWithStrikes(player, GuardAlertPolicy.Kind.DETECTION,
                            "probes:" + String.join(",", detectedNames),
                            "detectado: " + String.join(", ", detectedNames),
                            primary.displayName(),
                            "Probe MC-265322",
                            primary.translationKey(),
                            action,
                            strike);
                    applyPunishment(player, primary, detectedNames, strike);
                });
    }

    /** Descrição curta da punição que será aplicada no strike atual. */
    private String describePunishment(Player player, int strike) {
        List<GuardPunishmentStep> steps = settings.punishmentSteps();
        if (steps.isEmpty()) {
            return "Alerta apenas";
        }
        int index = Math.min(Math.max(1, strike) - 1, steps.size() - 1);
        GuardPunishmentStep step = steps.get(index);
        if (step.type() == GuardPunishmentStep.Type.KICK) {
            return "Kick";
        }
        String command = step.consoleCommands().isEmpty() ? "" : step.consoleCommands().getFirst();
        if (command.isBlank()) {
            return "Comandos de console";
        }
        String description = "Console: " + command.replace("{player}", player.getName());
        return description.length() <= 160 ? description : description.substring(0, 157) + "...";
    }

    private void applyTimeoutPolicy(Player player, UUID uuid, Outcome outcome) {
        int count = snapshots.recordTimeout(uuid);
        GuardSettings.TimeoutAction action = settings.timeoutAction();
        if (action == GuardSettings.TimeoutAction.IGNORE) {
            debug(player, "timeout ignorado por política (" + outcome + ", count=" + count + ")");
            return;
        }
        if (action == GuardSettings.TimeoutAction.FLAG_ONLY) {
            plugin.getLogger().warning("[AnarchyGuard] " + player.getName()
                    + ": " + outcome.name().toLowerCase(Locale.ROOT)
                    + " sem resposta (flag-only, count=" + count + "/" + settings.timeoutPunishAfter() + ")");
            return;
        }
        int threshold = settings.timeoutPunishAfter();
        if (count < threshold) {
            plugin.getLogger().warning("[AnarchyGuard] " + player.getName()
                    + ": " + outcome.name().toLowerCase(Locale.ROOT)
                    + " sem resposta (count=" + count + "/" + threshold + ")");
            return;
        }
        int strike = Math.max(1, count - threshold + 1);
        applyPunishment(player, TIMEOUT_PROBE, List.of("timeout"), strike);
    }

    private void applyPunishment(Player player, GuardProbe primary, List<String> detectedNames, int strike) {
        List<GuardPunishmentStep> steps = settings.punishmentSteps();
        if (steps.isEmpty()) {
            return;
        }
        int index = Math.min(Math.max(1, strike) - 1, steps.size() - 1);
        GuardPunishmentStep step = steps.get(index);

        String reason = applyPlaceholders(
                settings.punishmentReason(),
                player,
                primary,
                detectedNames,
                strike);

        if (step.type() == GuardPunishmentStep.Type.KICK) {
            String kick = applyPlaceholders(settings.kickMessage(), player, primary, detectedNames, strike);
            Component message = DialogComponentUtils.parse(kick.replace("{reason}", reason));
            if (settings.proxyKick()) {
                runOnPlayer(player, () -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    sendProxyKick(player, message);
                    scheduleProxyKickFallback(player, message);
                });
            } else {
                runOnPlayer(player, () -> {
                    if (player.isOnline()) {
                        player.kick(message);
                    }
                });
            }
            return;
        }

        List<String> commands = new ArrayList<>(step.consoleCommands().size());
        for (String command : step.consoleCommands()) {
            commands.add(applyPlaceholders(command, player, primary, detectedNames, strike)
                    .replace("{reason}", reason));
        }
        runGlobal(() -> {
            for (String parsed : commands) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
            }
        });
    }

    private void sendProxyKick(Player player, Component message) {
        try {
            String json = GsonComponentSerializer.gson().serialize(message);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeBoolean(true);
                out.writeLong(player.getUniqueId().getMostSignificantBits());
                out.writeLong(player.getUniqueId().getLeastSignificantBits());
                out.writeUTF(player.getName());
                out.writeUTF(json);
            }
            player.sendPluginMessage(plugin, PROXY_KICK_CHANNEL, bytes.toByteArray());
        } catch (IOException | RuntimeException error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao enviar proxy kick", error);
        }
    }

    private void scheduleProxyKickFallback(Player player, Component message) {
        try {
            player.getScheduler().runDelayed(plugin, task -> {
                if (player.isOnline()) {
                    player.kick(message);
                }
            }, null, PROXY_KICK_FALLBACK_TICKS);
        } catch (RuntimeException error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao agendar fallback de kick", error);
        }
    }

    private static String applyPlaceholders(
            String template,
            Player player,
            GuardProbe probe,
            List<String> detectedNames,
            int strike) {
        return template
                .replace("{player}", player.getName())
                .replace("{uuid}", player.getUniqueId().toString())
                .replace("{probe}", probe.displayName())
                .replace("{detections}", String.join(", ", detectedNames))
                .replace("{strike}", Integer.toString(strike));
    }

    private static String formatHistoryDetail(
            Outcome outcome,
            String detail,
            List<String> detectedNames,
            List<String> signals) {
        String label = switch (outcome) {
            case CLEAN -> "limpo";
            case DETECTED -> "detectado";
            case TIMEOUT -> "timeout";
            case INCONCLUSIVE -> "inconclusivo";
            case QUIT -> "quit";
            case WORLD_CHANGE -> "troca de mundo";
            case RESPAWN -> "respawn";
            case ABANDONED -> "abandonada";
        };
        StringBuilder builder = new StringBuilder(label);
        if (detail != null && !detail.isBlank()) {
            builder.append(" — ").append(detail);
        }
        if (!detectedNames.isEmpty()) {
            builder.append(" [").append(String.join(", ", detectedNames)).append(']');
        }
        if (!signals.isEmpty()) {
            builder.append(" | sinais: ").append(String.join(", ", signals));
        }
        return builder.toString();
    }

    private Vector3i findSafeSignPosition(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return null;
        }
        int blockX = loc.getBlockX();
        int blockZ = loc.getBlockZ();
        int chunkMinX = (blockX >> 4) << 4;
        int chunkMinZ = (blockZ >> 4) << 4;
        int chunkMaxX = chunkMinX + 15;
        int chunkMaxZ = chunkMinZ + 15;
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight() - 1;
        int preferredY = Math.max(minY, Math.min(maxY, loc.getBlockY() + settings.virtualSignYOffset()));
        int eyeY = (int) Math.floor(player.getEyeLocation().getY());
        Vector3i feet = new Vector3i(blockX, loc.getBlockY(), blockZ);
        Vector3i eye = new Vector3i(blockX, Math.max(minY, Math.min(maxY, eyeY)), blockZ);

        List<Vector3i> candidates = new ArrayList<>(24);
        List<Vector3i> fallback = new ArrayList<>(4);
        for (int dy = 0; dy <= 12 && candidates.size() < 24; dy++) {
            int[] rows = dy == 0 ? new int[]{preferredY} : new int[]{preferredY + dy, preferredY - dy};
            for (int y : rows) {
                if (y < minY || y > maxY) {
                    continue;
                }
                for (int dx = -2; dx <= 2 && candidates.size() < 24; dx++) {
                    int x = blockX + dx;
                    if (x < chunkMinX || x > chunkMaxX) {
                        continue;
                    }
                    for (int dz = -2; dz <= 2 && candidates.size() < 24; dz++) {
                        int z = blockZ + dz;
                        if (z < chunkMinZ || z > chunkMaxZ) {
                            continue;
                        }
                        Vector3i candidate = new Vector3i(x, y, z);
                        if (!world.getBlockAt(x, y, z).getType().isAir()) {
                            continue;
                        }
                        if (candidate.equals(feet) || candidate.equals(eye)) {
                            fallback.add(candidate);
                        } else {
                            candidates.add(candidate);
                        }
                    }
                }
            }
        }
        if (!candidates.isEmpty()) {
            return candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        }
        if (!fallback.isEmpty()) {
            return fallback.get(ThreadLocalRandom.current().nextInt(fallback.size()));
        }
        return null;
    }

    public void recordSignal(Player player, String signal) {
        if (player == null || signal == null || signal.isBlank()) {
            return;
        }
        snapshots.addSignal(player.getUniqueId(), signal);
        debug(player, "sinal adicional: " + signal);
    }

    /**
     * Canal de plugin explicitamente proibido (minecraft:register/unregister).
     * Registra o sinal e alerta a staff respeitando o cooldown por UUID+motivo.
     */
    public void recordForbiddenChannel(Player player, String channel) {
        if (player == null || channel == null || channel.isBlank()) {
            return;
        }
        snapshots.addSignal(player.getUniqueId(), "channels=" + channel);
        debug(player, "canal proibido: " + channel);
        alertStaff(player, GuardAlertPolicy.Kind.CHANNEL,
                "channel:" + channel, "canal proibido: " + channel,
                "Canal proibido", "Canal minecraft:register", channel, "Alerta apenas");
    }

    /**
     * Brand do cliente. Por padrão NÃO gera alerta (fabric/forge/quilt também
     * são usados por Sodium/OptiFine/Iris); fica só nos sinais de /guard info e
     * /guard diag. Pode ser habilitado em alerts.notify-on-brand.
     */
    public void recordBrandSignal(Player player, String brand) {
        if (player == null || brand == null || brand.isBlank()) {
            return;
        }
        snapshots.addSignal(player.getUniqueId(), "brand=" + brand);
        debug(player, "sinal adicional: brand=" + brand);
        if (settings.alertsNotifyOnBrand()) {
            alertStaff(player, GuardAlertPolicy.Kind.BRAND,
                    "brand:" + brand, "brand suspeita: " + brand,
                    "Brand suspeita", "minecraft:brand", brand, "Alerta apenas");
        }
    }

    /**
     * Emite alerta para a staff (chat + console WARNING) e para o webhook do
     * Discord, com rate-limit compartilhado por UUID + motivo. Pode ser chamado
     * de qualquer thread: só lê UUID/nome do alvo e despacha permissão/mensagem
     * para a região dona de cada staff.
     */
    private void alertStaff(Player player, GuardAlertPolicy.Kind kind, String reason, String detail,
                            String detectionName, String method, String keyOrChannel, String action) {
        if (!allowAlert(player, kind, reason)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        repository.getStrikesAsync(uuid, strikes -> emitAlert(
                uuid, name, kind, detail, detectionName, method, keyOrChannel, action, strikes));
    }

    /**
     * Igual a {@link #alertStaff}, mas quando o Strike já é conhecido (evita
     * uma segunda consulta ao banco no caminho de detecção).
     */
    private void alertStaffWithStrikes(Player player, GuardAlertPolicy.Kind kind, String reason, String detail,
                                       String detectionName, String method, String keyOrChannel, String action,
                                       int strikes) {
        if (!allowAlert(player, kind, reason)) {
            return;
        }
        emitAlert(player.getUniqueId(), player.getName(), kind, detail,
                detectionName, method, keyOrChannel, action, strikes);
    }

    private boolean allowAlert(Player player, GuardAlertPolicy.Kind kind, String reason) {
        if (player == null || shuttingDown.get()) {
            return false;
        }
        GuardAlertPolicy.Settings alertSettings = new GuardAlertPolicy.Settings(
                settings.alertsEnabled(),
                settings.alertsCooldownMillis(),
                settings.alertsNotifyOnTimeout(),
                settings.alertsNotifyOnBrand());
        return alertPolicy.allow(player.getUniqueId(), kind, reason, System.currentTimeMillis(), alertSettings);
    }

    private void emitAlert(UUID uuid, String name, GuardAlertPolicy.Kind kind, String detail,
                           String detectionName, String method, String keyOrChannel, String action,
                           int strikes) {
        if (detail == null || detail.isBlank()) {
            return;
        }
        plugin.getLogger().warning("[AnarchyGuard] ALERTA: " + name + " — " + detail
                + " (strikes=" + strikes + ")");
        broadcastStaff(Component.text("[Guard] ", NamedTextColor.RED)
                .append(Component.text(name, NamedTextColor.GOLD))
                .append(Component.text(" — " + detail, NamedTextColor.YELLOW))
                .append(Component.text(" | strikes: " + strikes, NamedTextColor.GRAY)));
        sendWebhook(uuid, name, kind, detail, detectionName, method, keyOrChannel, action);
    }

    private void sendWebhook(UUID uuid, String name, GuardAlertPolicy.Kind kind, String detail,
                             String detectionName, String method, String keyOrChannel, String action) {
        GuardSettings.WebhookSettings webhookSettings = settings.webhook();
        if (webhookSettings == null || !webhookSettings.enabled()) {
            return;
        }
        if (kind == GuardAlertPolicy.Kind.TIMEOUT && !webhookSettings.includeTimeout()) {
            return;
        }
        if (kind == GuardAlertPolicy.Kind.BRAND && !webhookSettings.includeBrand()) {
            return;
        }
        String brand = snapshots.clientBrand(uuid);
        List<String> signals = snapshots.signals(uuid);
        String signalsText = signals == null || signals.isEmpty() ? "nenhum" : String.join(", ", signals);
        GuardWebhookNotifier.Alert alert = new GuardWebhookNotifier.Alert(
                name,
                uuid,
                webhookTitle(kind),
                detectionName == null || detectionName.isBlank() ? detail : detectionName,
                method,
                keyOrChannel,
                brand == null || brand.isBlank() ? "desconhecida" : brand,
                signalsText,
                action,
                System.currentTimeMillis());
        webhook.send(webhookSettings, alert);
    }

    private static String webhookTitle(GuardAlertPolicy.Kind kind) {
        return switch (kind) {
            case DETECTION -> "Cliente/Mod Proibido Detectado";
            case CHANNEL -> "Canal Suspeito Detectado";
            case TIMEOUT -> "Timeout na Verificação do Guard";
            case BRAND -> "Brand Suspeita Detectada";
        };
    }

    /** Permissão e sendMessage sempre na thread da região de cada staff. */
    private void broadcastStaff(Component message) {
        if (message == null || shuttingDown.get() || !settings.alertsEnabled()) {
            return;
        }
        String permission = settings.alertsPermission();
        boolean unrestricted = permission == null || permission.isBlank();
        for (Player staff : Bukkit.getOnlinePlayers()) {
            try {
                staff.getScheduler().run(plugin, task -> {
                    if (shuttingDown.get() || !staff.isOnline()) {
                        return;
                    }
                    if (unrestricted || staff.hasPermission(permission)) {
                        staff.sendMessage(message);
                    }
                }, null);
            } catch (RuntimeException ignored) {
                // Entidade aposentada (quit/troca de mundo): ignora este staff.
            }
        }
    }

    public void runOnPlayer(Player player, Runnable action) {
        if (player == null || action == null || shuttingDown.get()) {
            return;
        }
        if (!player.isOnline()) {
            return;
        }
        try {
            player.getScheduler().run(plugin, task -> {
                if (shuttingDown.get() || !player.isOnline()) {
                    return;
                }
                try {
                    action.run();
                } catch (Throwable error) {
                    plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha em task de jogador", error);
                }
            }, null);
        } catch (Throwable error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao agendar task de jogador", error);
        }
    }

    public void runGlobal(Runnable action) {
        if (action == null || shuttingDown.get()) {
            return;
        }
        try {
            Bukkit.getGlobalRegionScheduler().execute(plugin, action);
        } catch (Throwable error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] falha ao agendar task global", error);
        }
    }

    public void onPlayerChangedWorld(Player player) {
        if (player == null) {
            return;
        }
        GuardSession session = sessions.get(player.getUniqueId());
        if (session != null) {
            finishSession(player, session, session.detected(), Outcome.WORLD_CHANGE, "troca de mundo");
        }
    }

    public void onPlayerRespawn(Player player) {
        if (player == null) {
            return;
        }
        GuardSession session = sessions.get(player.getUniqueId());
        if (session != null) {
            finishSession(player, session, session.detected(), Outcome.RESPAWN, "respawn");
        }
    }

    private void abandonSession(Player player, String reason) {
        GuardSession session = sessions.get(player.getUniqueId());
        if (session != null) {
            finishSession(player, session, session.detected(), Outcome.ABANDONED, reason);
        }
    }

    public void shutdown() {
        if (!shuttingDown.compareAndSet(false, true)) {
            return;
        }
        for (GuardSession session : sessions.values()) {
            session.cancelTimeout();
        }
        sessions.clear();
        welcomeGate.shutdown();
        webhook.close();
    }

    public void shutdownPartial(UUID uuid) {
        if (uuid == null) {
            return;
        }
        GuardSession session = sessions.remove(uuid);
        if (session != null) {
            session.cancelTimeout();
        }
        welcomeGate.clear(uuid);
    }

    public void onPlayerQuit(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        GuardSession session = sessions.get(uuid);
        if (session != null) {
            finishSession(player, session, session.detected(), Outcome.QUIT, "jogador desconectou");
        }
        welcomeGate.clear(uuid);
        alertPolicy.clear(uuid);
    }

    public void onPlayerQuit(UUID uuid) {
        if (uuid == null) {
            return;
        }
        GuardSession session = sessions.remove(uuid);
        if (session != null) {
            session.cancelTimeout();
        }
        welcomeGate.clear(uuid);
        alertPolicy.clear(uuid);
    }

    public boolean isChecking(UUID uuid) {
        return uuid != null && sessions.containsKey(uuid);
    }

    public int gateGeneration(UUID uuid) {
        return welcomeGate.currentGeneration(uuid);
    }

    /**
     * Somente leitura/diagnóstico; chamar na thread dona do jogador.
     */
    public String sessionDiagnostics(UUID uuid) {
        if (uuid == null) {
            return "sem uuid";
        }
        GuardSession session = sessions.get(uuid);
        if (session == null) {
            return "sem sessão";
        }
        return "generation=" + session.generation()
                + " trigger=" + session.trigger()
                + " batch=" + (session.batchIndex() + 1) + "/" + session.batchCount()
                + " phase=" + session.phase()
                + " world=" + session.worldId()
                + " sign=" + session.signPosition()
                + " detected=" + session.detected().stream().map(GuardProbe::id).toList();
    }

    private static int safePing(Player player) {
        try {
            return player.getPing();
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    public String formatTimestamp(long millis) {
        if (millis <= 0L) {
            return "—";
        }
        return java.time.Instant.ofEpochMilli(millis)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalDateTime()
                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss", Locale.ROOT));
    }

    private void debug(Player player, String message) {
        if (!settings.debugConsole() || player == null) {
            return;
        }
        plugin.getLogger().info("[AnarchyGuard] " + player.getName() + ": " + message);
    }

    private void debugProbeLine(
            Player player,
            GuardSession session,
            int line,
            GuardProbe probe,
            String raw,
            EchoInterpretation echo,
            boolean detected) {
        if (!settings.debugConsole()) {
            return;
        }
        String status = detected
                ? "DETECTADO"
                : (echo.unresolvedComponent() ? "ok (json não resolvido)" : "ok");
        plugin.getLogger()
                .info("[AnarchyGuard] "
                        + player.getName()
                        + " batch "
                        + (session.batchIndex() + 1)
                        + "/"
                        + session.batchCount()
                        + " linha "
                        + line
                        + " probe="
                        + probe.id()
                        + " raw='"
                        + sanitizeDebug(raw)
                        + "' plain='"
                        + sanitizeDebug(echo.plain())
                        + "' fallback='"
                        + probe.fallback()
                        + "' key='"
                        + probe.translationKey()
                        + "' -> "
                        + status);
    }

    static String sanitizeDebug(String value) {
        if (value == null) {
            return "";
        }
        if (value.length() > 120) {
            return value.substring(0, 120) + "…";
        }
        return value;
    }
}
