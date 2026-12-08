package anarchy.minesky.core.impl.referral;

import anarchy.minesky.core.api.feedback.FeedbackAPI;
import anarchy.minesky.core.api.feedback.FeedbackPriority;
import anarchy.minesky.core.api.feedback.UiSoundMode;
import anarchy.minesky.core.api.sounds.UiSoundsAPI;
import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.feedback.FeedbackManager;
import anarchy.minesky.core.impl.guard.GuardManager;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ReferralManager {

    public static final String PERMISSION = "anarchycore.convite";
    public static final String ADMIN_PERMISSION = "anarchycore.convite.admin";
    public static final String CUSTOM_CODE_PERMISSION = "anarchycore.referral.customcode";

    private final Plugin plugin;
    private final ReferralSettings settings;
    private final ReferralRepository repository;
    private final ReferralAuditRepository audit;
    private final ReferralAntiAltChecker antiAlt;
    private final ReferralQualificationTracker qualification;
    private final ReferralPayoutService payout;
    private final PlayerIdentityRepository identity;
    private final IpHistoryRepository ipHistory;
    private ReferralCodeGenerator codeGenerator;
    private final MessagesManager messages;
    private final FeedbackManager feedback;
    private volatile GuardManager guardManager;
    private final Map<UUID, Long> lastRedeemAttempt = new ConcurrentHashMap<>();
    private final Map<UUID, Object> redeemLocks = new ConcurrentHashMap<>();
    private final Map<UUID, Object> customCodeLocks = new ConcurrentHashMap<>();
    private final Set<UUID> welcomePending = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Object> referrerLocks = new ConcurrentHashMap<>();
    private final Map<String, Object> subnetLocks = new ConcurrentHashMap<>();

    public ReferralManager(
            Plugin plugin,
            ReferralSettings settings,
            ReferralRepository repository,
            ReferralAuditRepository audit,
            ReferralAntiAltChecker antiAlt,
            ReferralQualificationTracker qualification,
            ReferralPayoutService payout,
            PlayerIdentityRepository identity,
            IpHistoryRepository ipHistory,
            MessagesManager messages,
            FeedbackManager feedback) {
        this.plugin = plugin;
        this.settings = settings;
        this.repository = repository;
        this.audit = audit;
        this.antiAlt = antiAlt;
        this.qualification = qualification;
        this.payout = payout;
        this.identity = identity;
        this.ipHistory = ipHistory;
        this.codeGenerator = new ReferralCodeGenerator(settings.codeCharset(), settings.codeLength());
        this.messages = messages;
        this.feedback = feedback;
        qualification.setOnTick(this::tryQualify);
    }

    public void bindGuardManager(GuardManager guardManager) {
        this.guardManager = guardManager;
        syncWelcomeGateDebug();
    }

    private void syncWelcomeGateDebug() {
        if (guardManager == null) {
            return;
        }
        boolean debug = settings.welcomeDialogDebug()
                || guardManager.settings().debugConsole();
        guardManager.setWelcomeGateDebug(debug);
    }

    Plugin plugin() {
        return plugin;
    }

    public boolean isEnabled() {
        return settings.enabled() && repository.isActive();
    }

    public void onPlayerJoin(Player player) {
        if (!isEnabled()) {
            return;
        }
        String brand = player.getClientBrandName();
        identity.ensureFirstJoin(player.getUniqueId(), brand != null ? brand : "");
        if (player.getAddress() != null) {
            ipHistory.recordIpAsync(player.getUniqueId(), player.getAddress().getAddress());
        }
        ReferralRecord pending = repository.getByInvitee(player.getUniqueId());
        if (pending != null && pending.status() == ReferralStatus.PENDING) {
            qualification.bindPending(player, pending);
        }
        if (pending != null && isPayoutQueue(pending.status())) {
            payout.processPayout(pending, () -> notifyReferrerReward(player, pending));
        }
        for (ReferralRecord row : repository.listByReferrer(player.getUniqueId())) {
            if (isPayoutQueue(row.status())) {
                payout.processPayout(row, () -> notifyReferrerReward(player, row));
            }
        }
        notifyPendingRewardOnJoin(player);
        scheduleWelcomeDialog(player);
    }

    public void onPlayerQuit(Player player) {
        welcomePending.remove(player.getUniqueId());
        qualification.unbind(player.getUniqueId());
    }

    public void tickGlobal() {
        if (!isEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        repository.expireStale(now);
        if (!payout.isEconomyAvailable()) {
            return;
        }
        for (ReferralRecord row : repository.listPendingPayoutOrQualification()) {
            if (row.status() == ReferralStatus.QUALIFIED_PENDING_PAYOUT
                    || row.status() == ReferralStatus.PAYOUT_FAILED
                    || row.status() == ReferralStatus.PROCESSING_PAYOUT) {
                payout.processPayout(row, () -> notifyReferrerReward(null, row));
            }
        }
    }

    public void processQualifiedPayouts() {
        if (!isEnabled() || !payout.isEconomyAvailable()) {
            return;
        }
        for (ReferralRecord row : repository.listPendingPayoutOrQualification()) {
            if (row.status() == ReferralStatus.QUALIFIED_PENDING_PAYOUT
                    || row.status() == ReferralStatus.PAYOUT_FAILED
                    || row.status() == ReferralStatus.PROCESSING_PAYOUT) {
                payout.processPayout(row, () -> notifyReferrerReward(null, row));
            }
        }
    }

    public void showOrCreateCode(Player player) {
        openConviteMenu(player);
    }

    public void openConviteMenu(Player player) {
        try {
            if (!isEnabled()) {
                sendError(player, "referral.error.disabled");
                return;
            }
            if (repository.isPlayerBlocked(player.getUniqueId())) {
                sendError(player, "referral.error.blocked");
                return;
            }
            UUID uuid = player.getUniqueId();
            qualification.flush(uuid);
            plugin.getServer().getGlobalRegionScheduler().run(plugin, global -> {
                String code = repository.getOrCreateCode(uuid, codeGenerator, settings.maxCodeGenerationAttempts());
                if (code == null) {
                    deliver(player, () -> sendError(player, "referral.error.code-generation"));
                    return;
                }
                boolean hasRedeemed = repository.hasInviteeEverRedeemed(uuid);
                ReferralRecord asInvitee = repository.getByInvitee(uuid);
                int validCount = ReferralMenuUi.countValidReferrals(repository.listByReferrer(uuid));
                ReferralMenuUi.ReferralMenuSnapshot loaded = new ReferralMenuUi.ReferralMenuSnapshot(
                        code,
                        hasRedeemed,
                        asInvitee,
                        validCount,
                        settings.customCodeEnabled(),
                        player.hasPermission(customCodePermission()));
                player.getScheduler().run(plugin, entity -> {
                    if (!plugin.isEnabled() || !player.isOnline()) {
                        return;
                    }
                    ReferralConviteDialog.open(player, this, feedback, messages, loaded);
                }, null);
            });
        } catch (Throwable error) {
            fail(player, "openConviteMenu", error);
        }
    }

    public void showStatus(Player player) {
        try {
            showStatusUnsafe(player);
        } catch (Throwable error) {
            fail(player, "showStatus", error);
        }
    }

    private void showStatusUnsafe(Player player) {
        if (!isEnabled()) {
            sendError(player, "referral.error.disabled");
            return;
        }
        qualification.flush(player.getUniqueId());
        String code = repository.getCodeByPlayer(player.getUniqueId());
        ReferralRecord row = repository.getByInvitee(player.getUniqueId());
        deliver(player, () -> feedback.send(player, messages.component("referral.status.header"), FeedbackPriority.NORMAL, true,
                UiSoundMode.SUCCESS));
        deliver(player, () -> feedback.send(player, messages.component("referral.status.code", "code", code != null ? code : "-"),
                FeedbackPriority.NORMAL, false, UiSoundMode.NONE));
        if (row == null) {
            deliver(player, () -> feedback.send(player, messages.component("referral.status.none"), FeedbackPriority.NORMAL, false,
                    UiSoundMode.NONE));
            return;
        }
        long minutes = row.activePlaytimeMs() / 60_000L;
        long needMinutes = settings.minActivePlaytimeMs() / 60_000L;
        deliver(player, () -> feedback.send(player, messages.component(
                "referral.status.progress",
                "status", row.status().name(),
                "minutes", String.valueOf(minutes),
                "needMinutes", String.valueOf(needMinutes),
                "distance", String.valueOf((int) row.distanceTraveled()),
                "needDistance", String.valueOf((int) settings.minDistanceTraveled()),
                "mined", String.valueOf(row.blocksMined()),
                "needMined", String.valueOf(settings.minBlocksMined()),
                "placed", String.valueOf(row.blocksPlaced()),
                "needPlaced", String.valueOf(settings.minBlocksPlaced())),
                FeedbackPriority.NORMAL, false, UiSoundMode.NONE));
    }

    public String customCodePermission() {
        String permission = settings.customCodePermission();
        return permission == null || permission.isBlank() ? CUSTOM_CODE_PERMISSION : permission;
    }

    public void setCustomCode(Player player, String rawCode) {
        try {
            setCustomCodeUnsafe(player, rawCode);
        } catch (Throwable error) {
            fail(player, "setCustomCode", error);
        }
    }

    private void setCustomCodeUnsafe(Player player, String rawCode) {
        if (!isEnabled()) {
            sendError(player, "referral.error.disabled");
            return;
        }
        if (!settings.customCodeEnabled()) {
            sendText(player, "referral.custom.disabled", "&cCódigos personalizados estão desativados.",
                    UiSoundMode.ERROR);
            return;
        }
        if (!player.hasPermission(customCodePermission())) {
            sendText(player, "referral.custom.no-permission",
                    "&cVocê não pode definir um código personalizado.", UiSoundMode.ERROR);
            return;
        }
        if (repository.isPlayerBlocked(player.getUniqueId())) {
            sendText(player, "referral.custom.blocked",
                    "&cVocê está bloqueado no sistema de convites.", UiSoundMode.ERROR);
            return;
        }
        ReferralCustomCodeRules rules = settings.customCodeRules();
        String code = rules.normalize(rawCode);
        ReferralCustomCodeRules.Problem problem = rules.validate(code);
        if (problem == ReferralCustomCodeRules.Problem.RESERVED) {
            sendText(player, "referral.custom.reserved", "&cEsse código é reservado.", UiSoundMode.ERROR);
            return;
        }
        if (problem == ReferralCustomCodeRules.Problem.BLACKLISTED) {
            sendText(player, "referral.custom.blacklist", "&cEsse código não é permitido.", UiSoundMode.ERROR);
            return;
        }
        if (problem != null || code == null) {
            sendText(player, "referral.custom.invalid",
                    "&cCódigo inválido. Use 3 a 16 caracteres: A-Z, 0-9, _ ou -.", UiSoundMode.ERROR);
            return;
        }
        UUID uuid = player.getUniqueId();
        Object lock = customCodeLocks.computeIfAbsent(uuid, ignored -> new Object());
        synchronized (lock) {
            ReferralRepository.CodeState state = repository.codeState(uuid);
            int changes = state == null ? 0 : state.changeCount();
            long changedAt = state == null ? 0L : state.changedAt();
            boolean same = state != null && state.code() != null && state.code().equalsIgnoreCase(code);
            if (!same) {
                ReferralCustomCodeRules.ChangeProblem change = rules.checkChange(changes, changedAt, System.currentTimeMillis());
                if (change == ReferralCustomCodeRules.ChangeProblem.LIMIT) {
                    sendText(player, "referral.custom.limit",
                            "&cVocê atingiu o limite de trocas de código.", UiSoundMode.ERROR);
                    return;
                }
                if (change == ReferralCustomCodeRules.ChangeProblem.COOLDOWN) {
                    sendText(player, "referral.custom.cooldown",
                            "&cAguarde antes de trocar seu código novamente.", UiSoundMode.ERROR);
                    return;
                }
            }
            ReferralRepository.AssignResult result = repository.assignCustomCode(uuid, code, System.currentTimeMillis());
            if (result == ReferralRepository.AssignResult.TAKEN) {
                sendText(player, "referral.custom.taken",
                        "&cEsse código já pertence a outro jogador.", UiSoundMode.ERROR);
                return;
            }
            if (result == ReferralRepository.AssignResult.UNCHANGED) {
                sendText(player, "referral.custom.same", "&eEsse já é o seu código.", UiSoundMode.NONE);
                return;
            }
            if (result != ReferralRepository.AssignResult.APPLIED) {
                sendError(player, "referral.error.internal");
                return;
            }
            audit.logAsync(uuid, null, "CODE_CUSTOMIZED", null, "code=" + code);
            sendText(player, "referral.custom.success", "&#7BED9FSeu código agora é &f&l{code}",
                    UiSoundMode.SUCCESS, "code", code);
        }
    }

    public void markWelcomeDialogSeen(UUID playerUuid) {
        repository.markWelcomeSeenAsync(playerUuid).exceptionally(error -> {
            plugin.getLogger().log(Level.SEVERE, "[Referral] Não foi possível gravar o diálogo de convite", error);
            return null;
        });
    }

    public void sendWelcomeSkipped(Player player) {
        deliver(player, () -> FeedbackAPI.display(
                player,
                messages.componentOr(
                        "referral.dialog.skipped",
                        "&7Você pode usar um código depois com &f/convite usar <código>&7.")));
    }

    public void sendWelcomeEmpty(Player player) {
        deliver(player, () -> {
            UiSoundsAPI.error(player);
            FeedbackAPI.display(
                    player,
                    messages.componentOr(
                            "referral.dialog.empty",
                            "&cDigite um código ou use &f/convite usar <código>&7."),
                    FeedbackPriority.HIGH);
        });
    }

    public void saveDiscoverySourceAsync(UUID playerUuid, String sourceId) {
        identity.saveDiscoverySourceAsync(playerUuid, sourceId).exceptionally(error -> {
            plugin.getLogger().log(Level.SEVERE, "[Referral] Falha ao gravar origem de descoberta", error);
            return null;
        });
    }

    public void openWelcomeOriginStep(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        try {
            welcomeDebug(player, "abrindo ReferralWelcomeOriginDialog");
            ReferralWelcomeOriginDialog.open(player, settings, this, messages);
        } catch (Throwable error) {
            plugin.getLogger().log(
                    Level.SEVERE,
                    "[Referral] Falha ao exibir o diálogo de boas-vindas para " + player.getName(),
                    error);
        }
    }

    public void openWelcomeInviteStep(Player player, ReferralWelcomeInviteContext context) {
        if (player == null || !player.isOnline()) {
            return;
        }
        ReferralWelcomeDialog.open(player, settings, this, context);
    }

    private void scheduleWelcomeDialog(Player player) {
        if (!settings.welcomeDialogEnabled()) {
            welcomeDebug(player, "não agendado: first-join-dialog desativado");
            return;
        }
        if (!isEnabled()) {
            welcomeDebug(player, "não agendado: referral desativado ou banco indisponível");
            return;
        }
        if (!player.hasPermission(PERMISSION)) {
            welcomeDebug(player, "não agendado: sem permissão " + PERMISSION);
            return;
        }
        if (player.hasPlayedBefore()) {
            welcomeDebug(player, "não agendado: hasPlayedBefore=true");
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!welcomePending.add(uuid)) {
            welcomeDebug(player, "não agendado: fluxo de boas-vindas já em andamento");
            return;
        }
        syncWelcomeGateDebug();
        welcomeDebug(player, "agendando consulta de elegibilidade (guard="
                + guardStateLabel(uuid)
                + ", blocking="
                + guardBlocksWelcome(uuid)
                + ", released="
                + guardWelcomeReleased(uuid)
                + ")");
        repository.loadWelcomeGateAsync(uuid).thenAccept(gate -> player.getScheduler().run(plugin, task -> {
            if (!plugin.isEnabled() || !player.isOnline() || !welcomePending.contains(uuid)) {
                welcomePending.remove(uuid);
                return;
            }
            String skipReason = welcomeSkipReason(player, gate);
            if (skipReason != null) {
                welcomePending.remove(uuid);
                welcomeDebug(player, "não agendado: " + skipReason);
                return;
            }
            long delay = Math.max(1L, settings.welcomeDialogDelayTicks());
            Runnable openAfterDelay = () -> {
                welcomeDebug(player, "welcome gate released (state="
                        + guardStateLabel(uuid)
                        + ") — agendando diálogo em "
                        + delay
                        + " tick(s)");
                player.getScheduler().runDelayed(
                        plugin,
                        later -> openWelcomeIfReady(player, uuid),
                        null,
                        delay);
            };
            waitForGuardThen(player, openAfterDelay);
        }, null)).exceptionally(error -> {
            welcomePending.remove(uuid);
            plugin.getLogger().log(Level.SEVERE, "[Referral] Falha ao consultar o diálogo de primeiro login", error);
            return null;
        });
    }

    private void openWelcomeIfReady(Player player, UUID uuid) {
        if (!welcomePending.contains(uuid)) {
            return;
        }
        if (!plugin.isEnabled() || !player.isOnline()) {
            welcomePending.remove(uuid);
            welcomeDebug(player, "abertura cancelada: plugin desligado ou jogador offline");
            return;
        }
        if (player.hasPlayedBefore()) {
            welcomePending.remove(uuid);
            welcomeDebug(player, "abertura cancelada: hasPlayedBefore=true");
            return;
        }
        if (guardBlocksWelcome(uuid)) {
            welcomeDebug(player, "aguardando GuardJoinVerificationGate (state=" + guardStateLabel(uuid) + ")");
            waitForGuardThen(player, () -> openWelcomeIfReady(player, uuid));
            return;
        }
        repository.loadWelcomeGateAsync(uuid).thenAccept(gate -> player.getScheduler().run(plugin, task -> {
            if (!plugin.isEnabled() || !player.isOnline()) {
                welcomePending.remove(uuid);
                return;
            }
            String skipReason = welcomeSkipReason(player, gate);
            if (skipReason != null) {
                welcomePending.remove(uuid);
                welcomeDebug(player, "abertura cancelada: " + skipReason);
                return;
            }
            if (guardBlocksWelcome(uuid)) {
                welcomeDebug(player, "revalidação: guard ainda bloqueando (state=" + guardStateLabel(uuid) + ")");
                waitForGuardThen(player, () -> openWelcomeIfReady(player, uuid));
                return;
            }
            welcomePending.remove(uuid);
            openWelcomeOriginStep(player);
        }, null)).exceptionally(error -> {
            welcomePending.remove(uuid);
            plugin.getLogger().log(Level.SEVERE, "[Referral] Falha ao revalidar o diálogo de primeiro login", error);
            return null;
        });
    }

    private void waitForGuardThen(Player player, Runnable action) {
        if (guardManager == null) {
            player.getScheduler().run(plugin, task -> action.run(), null);
            return;
        }
        guardManager.runWhenWelcomeAllowed(player, action);
    }

    private String welcomeSkipReason(Player player, ReferralWelcomeGate gate) {
        if (gate == null) {
            return "welcome gate indisponível (banco inativo)";
        }
        if (!isEnabled()) {
            return "referral desativado ou banco indisponível";
        }
        if (!settings.welcomeDialogEnabled()) {
            return "first-join-dialog desativado";
        }
        if (player.hasPlayedBefore()) {
            return "hasPlayedBefore=true";
        }
        if (!player.hasPermission(PERMISSION)) {
            return "sem permissão " + PERMISSION;
        }
        if (gate.seen()) {
            return "diálogo já visto em ac_player_identity";
        }
        if (gate.redeemed()) {
            return "jogador já resgatou um convite";
        }
        if (gate.blocked()) {
            return "jogador bloqueado no sistema de convites";
        }
        if (!isWelcomeEligible(player, gate)) {
            return "ReferralWelcomePolicy negou abertura";
        }
        return null;
    }

    private void welcomeDebug(Player player, String message) {
        if (!settings.welcomeDialogDebug() || player == null) {
            return;
        }
        plugin.getLogger().info("[Referral] Welcome " + player.getName() + ": " + message);
    }

    private String guardStateLabel(UUID uuid) {
        if (guardManager == null) {
            return "guard-unbound";
        }
        return guardManager.welcomeGateStateLabel(uuid);
    }

    private boolean guardWelcomeReleased(UUID uuid) {
        if (guardManager == null) {
            return true;
        }
        return guardManager.isWelcomeReleased(uuid);
    }

    private boolean isWelcomeEligible(Player player, ReferralWelcomeGate gate) {
        return gate != null && ReferralWelcomePolicy.shouldOpen(
                isEnabled(),
                settings.welcomeDialogEnabled(),
                !player.hasPlayedBefore(),
                player.hasPermission(PERMISSION),
                gate.seen(),
                gate.redeemed(),
                gate.blocked());
    }

    private boolean guardBlocksWelcome(UUID uuid) {
        return guardManager != null && guardManager.blocksWelcomeDialog(uuid);
    }

    public void redeemCode(Player invitee, String rawCode) {
        try {
            redeemCodeUnsafe(invitee, rawCode);
        } catch (Throwable error) {
            fail(invitee, "redeemCode", error);
        }
    }

    private void redeemCodeUnsafe(Player invitee, String rawCode) {
        if (!isEnabled()) {
            sendError(invitee, "referral.error.disabled");
            return;
        }
        UUID inviteeUuid = invitee.getUniqueId();
        long now = System.currentTimeMillis();
        Long last = lastRedeemAttempt.get(inviteeUuid);
        if (last != null && now - last < settings.redeemCooldownMs()) {
            reject(invitee, null, ReferralRejectReason.RATE_LIMITED, rawCode);
            return;
        }
        lastRedeemAttempt.put(inviteeUuid, now);

        Object lock = redeemLocks.computeIfAbsent(inviteeUuid, u -> new Object());
        synchronized (lock) {
            if (invitee.getAddress() != null) {
                ipHistory.recordIp(inviteeUuid, invitee.getAddress().getAddress());
            }
            if (repository.hasInviteeEverRedeemed(inviteeUuid)) {
                reject(invitee, null, ReferralRejectReason.ALREADY_REDEEMED, rawCode);
                return;
            }
            if (repository.isPlayerBlocked(inviteeUuid)) {
                reject(invitee, null, ReferralRejectReason.INVITEE_BLOCKED, rawCode);
                return;
            }
            String code = normalizeRedeemCode(rawCode);
            if (code == null) {
                reject(invitee, null, ReferralRejectReason.INVALID_CODE, rawCode);
                return;
            }
            if (repository.isCodeBlocked(code)) {
                reject(invitee, null, ReferralRejectReason.CODE_BLOCKED, code);
                return;
            }
            UUID referrerUuid = repository.getReferrerByCode(code);
            if (referrerUuid == null) {
                reject(invitee, null, ReferralRejectReason.CODE_NOT_FOUND, code);
                return;
            }
            if (repository.isPlayerBlocked(referrerUuid)) {
                reject(invitee, null, ReferralRejectReason.REFERRER_BLOCKED, code);
                return;
            }
            Object referrerLock = referrerLocks.computeIfAbsent(referrerUuid, u -> new Object());
            String subnetKey = currentSubnet(invitee);
            Object subnetLock = subnetLocks.computeIfAbsent(subnetKey, key -> new Object());
            synchronized (referrerLock) {
                synchronized (subnetLock) {
                    ReferralRejectReason antiAltReason = antiAlt.validateRedeem(invitee, referrerUuid);
                    if (antiAltReason != null) {
                        reject(invitee, null, antiAltReason, code);
                        return;
                    }
                    long expiresAt = now + settings.qualificationDeadlineMs();
                    Long referralId = repository.createRedemption(inviteeUuid, referrerUuid, code, now, expiresAt);
                    if (referralId == null) {
                        reject(invitee, null, ReferralRejectReason.ALREADY_REDEEMED, code);
                        return;
                    }
                    audit.logAsync(inviteeUuid, referralId, "REDEEM_SUCCESS", null, "code=" + code);
                    ReferralRecord record = repository.getById(referralId);
                    qualification.bindPending(invitee, record);
                    deliver(invitee, () -> feedback.send(
                            invitee,
                            messages.component("referral.redeem.success", "code", code),
                            FeedbackPriority.HIGH,
                            true,
                            UiSoundMode.SUCCESS));
                }
            }
        }
    }

    private String currentSubnet(Player player) {
        if (player.getAddress() == null) {
            return "";
        }
        return NetworkAddressUtils.subnetKey(
                player.getAddress().getAddress(), settings.ipv4Slash24(), settings.ipv6Slash64());
    }

    private void tryQualify(Player invitee) {
        ReferralRecord row = repository.getByInvitee(invitee.getUniqueId());
        if (row == null || row.status() != ReferralStatus.PENDING) {
            return;
        }
        if (System.currentTimeMillis() > row.expiresAt()) {
            repository.transitionStatus(row.id(), ReferralStatus.PENDING, ReferralStatus.EXPIRED);
            audit.logAsync(invitee.getUniqueId(), row.id(), "EXPIRED", ReferralRejectReason.EXPIRED, null);
            qualification.unbind(invitee.getUniqueId());
            return;
        }
        qualification.flush(invitee.getUniqueId());
        if (!qualification.isQualified(invitee.getUniqueId())) {
            return;
        }
        ReferralRejectReason finalCheck = antiAlt.validateQualification(invitee, row.referrerUuid());
        if (finalCheck != null) {
            repository.markBlockedSuspicious(row.id());
            audit.logAsync(invitee.getUniqueId(), row.id(), "BLOCKED_SUSPICIOUS", finalCheck, null);
            qualification.unbind(invitee.getUniqueId());
            String message = finalCheck == ReferralRejectReason.PUNISHED
                    ? "referral.error.punished"
                    : "referral.error.suspicious";
            sendError(invitee, message);
            return;
        }
        if (repository.markQualified(row.id(), System.currentTimeMillis())) {
            audit.logAsync(invitee.getUniqueId(), row.id(), "QUALIFIED", null, null);
            qualification.unbind(invitee.getUniqueId());
            ReferralRecord qualified = repository.getById(row.id());
            payout.processPayout(qualified, () -> notifyReferrerReward(invitee, qualified));
            deliver(invitee, () -> feedback.send(
                    invitee,
                    messages.component("referral.qualify.success"),
                    FeedbackPriority.HIGH,
                    true,
                    UiSoundMode.SUCCESS));
        }
    }

    private void notifyReferrerReward(Player context, ReferralRecord record) {
        if (record == null || alreadyNotified(record)) {
            return;
        }
        Player referrer = Bukkit.getPlayer(record.referrerUuid());
        if (referrer == null || !referrer.isOnline()) {
            return;
        }
        String inviteeName = context != null ? context.getName() : offlineName(record.inviteeUuid());
        referrer.getScheduler().run(plugin, task -> {
            feedback.send(
                    referrer,
                    messages.component(
                            "referral.reward.referrer",
                            "player",
                            inviteeName,
                            "amount",
                            String.valueOf((int) settings.referrerRewardShards())),
                    FeedbackPriority.HIGH,
                    true,
                    UiSoundMode.SUCCESS);
            audit.logAsync(record.referrerUuid(), record.id(), "PAYOUT_NOTIFIED", null, null);
        }, null);
    }

    private void notifyPendingRewardOnJoin(Player player) {
        int sent = 0;
        for (ReferralRecord row : repository.listByReferrer(player.getUniqueId())) {
            if (row.status() != ReferralStatus.REWARDED || alreadyNotified(row)) {
                continue;
            }
            feedback.send(
                    player,
                    messages.component("referral.reward.pending-login", "amount",
                            String.valueOf((int) settings.referrerRewardShards())),
                    FeedbackPriority.NORMAL,
                    true,
                    UiSoundMode.SUCCESS);
            audit.logAsync(player.getUniqueId(), row.id(), "PAYOUT_NOTIFIED", null, null);
            if (++sent >= 5) {
                break;
            }
        }
    }

    private boolean alreadyNotified(ReferralRecord row) {
        for (ReferralAuditRepository.AuditEntry entry : audit.historyForPlayer(row.referrerUuid(), 100)) {
            if ("PAYOUT_NOTIFIED".equals(entry.eventType())
                    && entry.referralId() != null
                    && entry.referralId() == row.id()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPayoutQueue(ReferralStatus status) {
        return status == ReferralStatus.QUALIFIED_PENDING_PAYOUT
                || status == ReferralStatus.PAYOUT_FAILED
                || status == ReferralStatus.PROCESSING_PAYOUT;
    }

    public void adminReprocess(Player admin, String targetName) {
        if (!admin.hasPermission(ADMIN_PERMISSION)) {
            sendError(admin, "commands.no-permission");
            return;
        }
        UUID uuid = resolvePlayer(targetName);
        if (uuid == null) {
            sendError(admin, "referral.error.player-not-found");
            return;
        }
        ReferralRecord record = repository.getByInvitee(uuid);
        if (record == null) {
            record = repository.listByReferrer(uuid).stream()
                    .filter(r -> r.status() == ReferralStatus.QUALIFIED_PENDING_PAYOUT
                            || r.status() == ReferralStatus.PAYOUT_FAILED)
                    .findFirst()
                    .orElse(null);
        }
        if (record == null) {
            sendError(admin, "referral.error.no-pending-payout");
            return;
        }
        payout.reprocessPayout(record.id());
        feedback.send(admin, messages.component("referral.admin.reprocess"), FeedbackPriority.NORMAL, true,
                UiSoundMode.SUCCESS);
    }

    public void adminInspect(Player admin, String targetName) {
        if (!admin.hasPermission(ADMIN_PERMISSION)) {
            sendError(admin, "commands.no-permission");
            return;
        }
        UUID uuid = resolvePlayer(targetName);
        if (uuid == null) {
            sendError(admin, "referral.error.player-not-found");
            return;
        }
        String code = repository.getCodeByPlayer(uuid);
        ReferralRecord asInvitee = repository.getByInvitee(uuid);
        var list = repository.listByReferrer(uuid);
        var auditList = audit.historyForPlayer(uuid, 10);
        boolean blocked = repository.isPlayerBlocked(uuid);
        admin.sendMessage(messages.component("referral.admin.inspect.header", "player", targetName));
        admin.sendMessage(messages.component("referral.admin.inspect.code", "code", code != null ? code : "-"));
        admin.sendMessage(messages.component("referral.admin.inspect.flags", "blocked", blocked ? "sim" : "não"));
        if (asInvitee != null) {
            admin.sendMessage(messages.component(
                    "referral.admin.inspect.as-invitee",
                    "status",
                    asInvitee.status().name(),
                    "code",
                    asInvitee.code()));
            admin.sendMessage(messages.component(
                    "referral.admin.inspect.progress",
                    "minutes", String.valueOf(asInvitee.activePlaytimeMs() / 60_000L),
                    "distance", String.valueOf((int) asInvitee.distanceTraveled()),
                    "mined", String.valueOf(asInvitee.blocksMined()),
                    "placed", String.valueOf(asInvitee.blocksPlaced())));
        }
        admin.sendMessage(messages.component("referral.admin.inspect.referrals-count", "count", String.valueOf(list.size())));
        for (ReferralAuditRepository.AuditEntry entry : auditList) {
            admin.sendMessage(messages.component(
                    "referral.admin.inspect.audit-line",
                    "event",
                    entry.eventType(),
                    "reason",
                    entry.reason() != null ? entry.reason() : "-"));
        }
    }

    public void adminBlock(Player admin, String targetName, String reason) {
        if (!admin.hasPermission(ADMIN_PERMISSION)) {
            sendError(admin, "commands.no-permission");
            return;
        }
        UUID uuid = resolvePlayer(targetName);
        if (uuid == null) {
            sendError(admin, "referral.error.player-not-found");
            return;
        }
        repository.blockPlayer(uuid, reason != null ? reason : "admin");
        audit.logAsync(uuid, null, "ADMIN_BLOCK", null, reason);
        feedback.send(admin, messages.component("referral.admin.blocked", "player", targetName),
                FeedbackPriority.NORMAL, true, UiSoundMode.SUCCESS);
    }

    public void adminReload(Player admin) {
        if (!admin.hasPermission(ADMIN_PERMISSION)) {
            sendError(admin, "commands.no-permission");
            return;
        }
        reload();
        feedback.send(admin, messages.component("referral.admin.reloaded"), FeedbackPriority.NORMAL, true,
                UiSoundMode.SUCCESS);
    }

    public void reload() {
        settings.reload();
        codeGenerator = new ReferralCodeGenerator(settings.codeCharset(), settings.codeLength());
        syncWelcomeGateDebug();
    }

    private UUID resolvePlayer(String targetName) {
        if (targetName == null || targetName.isBlank()) {
            return null;
        }
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null) {
            return online.getUniqueId();
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(targetName);
        if (cached != null) {
            return cached.getUniqueId();
        }
        return null;
    }

    public void shutdown() {
        welcomePending.clear();
        qualification.flushAll();
    }

    public ReferralRepository repository() {
        return repository;
    }

    public ReferralAuditRepository audit() {
        return audit;
    }

    private void reject(Player player, Long referralId, ReferralRejectReason reason, String code) {
        audit.logAsync(player.getUniqueId(), referralId, "REDEEM_REJECTED", reason, "code=" + code);
        String key = "referral.error." + reason.name().toLowerCase(Locale.ROOT);
        sendError(player, key);
    }

    private void sendError(Player player, String messageKey) {
        deliver(player, () -> feedback.send(
                player, messages.component(messageKey), FeedbackPriority.HIGH, true, UiSoundMode.ERROR));
    }

    private void sendText(Player player, String key, String fallback, UiSoundMode sound, String... placeholders) {
        deliver(player, () -> feedback.send(
                player,
                messages.componentOr(key, fallback, placeholders),
                sound == UiSoundMode.ERROR ? FeedbackPriority.HIGH : FeedbackPriority.NORMAL,
                true,
                sound));
    }

    private void fail(Player player, String action, Throwable error) {
        plugin.getLogger().log(Level.SEVERE, "[Referral] " + action + " falhou", error);
        deliver(player, () -> feedback.send(
                player,
                messages.component("referral.error.internal"),
                FeedbackPriority.HIGH,
                true,
                UiSoundMode.ERROR));
    }

    private void deliver(Player player, Runnable action) {
        if (player == null || !player.isOnline()) {
            return;
        }
        Runnable safe = () -> {
            try {
                action.run();
            } catch (Throwable error) {
                plugin.getLogger().log(Level.SEVERE, "[Referral] Falha ao enviar mensagem", error);
            }
        };
        if (Bukkit.isOwnedByCurrentRegion(player)) {
            safe.run();
            return;
        }
        player.getScheduler().run(plugin, task -> safe.run(), null);
    }

    private String normalizeRedeemCode(String raw) {
        if (raw == null) {
            return null;
        }
        String code = raw.trim().toUpperCase(Locale.ROOT);
        if (code.isEmpty()) {
            return null;
        }
        int customMin = settings.customCodeRules() != null ? settings.customCodeRules().minLength() : 3;
        int min = Math.min(6, Math.max(1, customMin));
        if (code.length() < min || code.length() > 16) {
            return null;
        }
        for (int i = 0; i < code.length(); i++) {
            char symbol = code.charAt(i);
            if (Character.isWhitespace(symbol) || symbol == '<' || symbol == '>' || symbol == '&') {
                return null;
            }
        }
        return code;
    }

    private static String offlineName(UUID uuid) {
        var offline = Bukkit.getOfflinePlayer(uuid);
        return offline.getName() != null ? offline.getName() : uuid.toString().substring(0, 8);
    }
}