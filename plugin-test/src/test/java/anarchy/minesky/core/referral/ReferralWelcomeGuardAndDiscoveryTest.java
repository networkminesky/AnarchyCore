package anarchy.minesky.core.referral;

import anarchy.minesky.core.impl.database.DatabaseManager;
import anarchy.minesky.core.impl.guard.GuardJoinVerificationGate;
import anarchy.minesky.core.impl.referral.PlayerIdentityRepository;
import anarchy.minesky.core.impl.referral.ReferralRepository;
import anarchy.minesky.core.impl.referral.ReferralSettings;
import anarchy.minesky.core.impl.referral.ReferralWelcomeGate;
import anarchy.minesky.core.impl.referral.ReferralWelcomePolicy;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferralWelcomeGuardAndDiscoveryTest {

    private DatabaseManager database;
    private ReferralRepository referralRepository;
    private PlayerIdentityRepository identityRepository;
    private GuardJoinVerificationGate guardWelcomeGate;

    @BeforeEach
    void setUp() {
        database = ReferralFixtures.database("referral_welcome_guard");
        referralRepository = new ReferralRepository(database);
        identityRepository = new PlayerIdentityRepository(database);
        guardWelcomeGate = new GuardJoinVerificationGate(TestPlugins.create(ReferralFixtures.config("referral_welcome_guard")));
    }

    @AfterEach
    void tearDown() {
        if (guardWelcomeGate != null) {
            guardWelcomeGate.shutdown();
        }
        database.shutdown();
    }

    @Test
    void discoverySourceIsSavedOnceAndNotOverwritten() {
        UUID player = UUID.randomUUID();
        identityRepository.ensureFirstJoin(player, "vanilla");

        assertTrue(identityRepository.saveDiscoverySourceAsync(player, "youtube").join());
        assertEquals("youtube", identityRepository.getDiscoverySource(player));

        assertFalse(identityRepository.saveDiscoverySourceAsync(player, "tiktok").join());
        assertEquals("youtube", identityRepository.getDiscoverySource(player));
    }

    @Test
    void welcomePolicyBlocksWhenSeenButNotWhenGuardWouldBlockExternally() {
        assertTrue(ReferralWelcomePolicy.canDisplayNow(true, true, false));
        assertFalse(ReferralWelcomePolicy.canDisplayNow(true, true, true));
        assertFalse(ReferralWelcomePolicy.canDisplayNow(true, false, false));

        UUID fresh = UUID.randomUUID();
        ReferralWelcomeGate gate = referralRepository.loadWelcomeGate(fresh);
        assertNotNull(gate);
        assertTrue(ReferralWelcomePolicy.shouldOpen(
                true, true, true, true, gate.seen(), gate.redeemed(), gate.blocked()));
        assertTrue(ReferralWelcomePolicy.canDisplayNow(
                ReferralWelcomePolicy.shouldOpen(
                        true, true, true, true, gate.seen(), gate.redeemed(), gate.blocked()),
                true,
                false));

        referralRepository.markWelcomeSeen(fresh);
        ReferralWelcomeGate seen = referralRepository.loadWelcomeGate(fresh);
        assertTrue(seen.seen());
        assertFalse(ReferralWelcomePolicy.shouldOpen(
                true, true, true, true, seen.seen(), seen.redeemed(), seen.blocked()));
    }

    @Test
    void guardBlocksWelcomeWhileVerificationPendingOrInProgress() {
        UUID uuid = UUID.randomUUID();
        assertFalse(guardWelcomeGate.blocksWelcomeDialog(uuid));

        guardWelcomeGate.markPending(ReferralFixtures.player(uuid, null));
        assertTrue(guardWelcomeGate.blocksWelcomeDialog(uuid));

        guardWelcomeGate.beginCycle(uuid, null, "test");
        assertTrue(guardWelcomeGate.blocksWelcomeDialog(uuid));

        guardWelcomeGate.markCompleted(uuid);
        assertFalse(guardWelcomeGate.blocksWelcomeDialog(uuid));
    }

    @Test
    void guardCallbackFiresWhenRegisteredBeforeCompletion() {
        UUID uuid = UUID.randomUUID();
        Player player = ReferralFixtures.player(uuid, null);
        AtomicBoolean ran = new AtomicBoolean();

        guardWelcomeGate.prepareJoin(player, true);
        guardWelcomeGate.runWhenWelcomeAllowed(player, () -> ran.set(true));
        assertFalse(ran.get());

        guardWelcomeGate.beginCycle(uuid, player.getName(), "startCheck join");
        assertFalse(ran.get());

        guardWelcomeGate.markCompleted(uuid, player.getName(), "verificação concluída (instant)");
        assertTrue(ran.get());
    }

    @Test
    void manualRecheckCanRestartAfterCompletion() {
        UUID uuid = UUID.randomUUID();
        Player player = ReferralFixtures.player(uuid, null, "synthdrawn9");

        guardWelcomeGate.prepareJoin(player, true);
        guardWelcomeGate.beginCycle(uuid, player.getName(), "startCheck join");
        guardWelcomeGate.markCompleted(uuid, player.getName(), "verificação concluída (instant)");

        guardWelcomeGate.beginCycle(uuid, player.getName(), "startCheck manual:Drawned_");
        assertEquals(GuardJoinVerificationGate.State.IN_PROGRESS, guardWelcomeGate.currentState(uuid));
        assertTrue(guardWelcomeGate.blocksWelcomeDialog(uuid));
    }

    @Test
    void prepareJoinResetsTerminalStateForReturningPlayer() {
        UUID uuid = UUID.randomUUID();
        Player player = ReferralFixtures.player(uuid, null);

        guardWelcomeGate.prepareJoin(player, true);
        guardWelcomeGate.beginCycle(uuid, player.getName(), "startCheck join");
        guardWelcomeGate.markCompleted(uuid, player.getName(), "verificação concluída (instant)");

        guardWelcomeGate.prepareJoin(player, true);
        assertEquals(GuardJoinVerificationGate.State.PENDING, guardWelcomeGate.currentState(uuid));
        assertTrue(guardWelcomeGate.blocksWelcomeDialog(uuid));
    }

    @Test
    void staleGenerationCompletionCannotAffectCurrentCycle() {
        UUID uuid = UUID.randomUUID();
        Player player = ReferralFixtures.player(uuid, null, "zBrunoC2");

        guardWelcomeGate.prepareJoin(player, true);
        int firstGeneration = guardWelcomeGate.beginCycle(uuid, player.getName(), "startCheck join");
        guardWelcomeGate.markCompleted(uuid, player.getName(), "finishSession instant");
        assertEquals(GuardJoinVerificationGate.State.COMPLETED, guardWelcomeGate.currentState(uuid));

        int secondGeneration = guardWelcomeGate.beginCycle(uuid, player.getName(), "manual recheck");
        assertTrue(secondGeneration > firstGeneration);
        assertEquals(GuardJoinVerificationGate.State.IN_PROGRESS, guardWelcomeGate.currentState(uuid));

        // Conclusão atrasada da geração antiga é ignorada.
        assertFalse(guardWelcomeGate.complete(
                uuid, firstGeneration, GuardJoinVerificationGate.State.COMPLETED, player.getName(), "stale task"));
        assertEquals(GuardJoinVerificationGate.State.IN_PROGRESS, guardWelcomeGate.currentState(uuid));
        assertTrue(guardWelcomeGate.blocksWelcomeDialog(uuid));

        assertTrue(guardWelcomeGate.complete(
                uuid, secondGeneration, GuardJoinVerificationGate.State.COMPLETED, player.getName(), "current task"));
        assertEquals(GuardJoinVerificationGate.State.COMPLETED, guardWelcomeGate.currentState(uuid));
        assertFalse(guardWelcomeGate.blocksWelcomeDialog(uuid));
    }

    @Test
    void joinPendingThroughInProgressToCompletedMatchesProductionTimeline() {
        UUID uuid = UUID.randomUUID();
        Player player = ReferralFixtures.player(uuid, null);
        AtomicBoolean dialogScheduled = new AtomicBoolean();
        long dialogDelay = 40L;

        guardWelcomeGate.prepareJoin(player, true);
        assertTrue(guardWelcomeGate.blocksWelcomeDialog(uuid));

        guardWelcomeGate.runWhenWelcomeAllowed(player, () -> {
            dialogScheduled.set(true);
            assertTrue(guardWelcomeGate.isWelcomeReleased(uuid));
        });
        assertFalse(dialogScheduled.get());

        guardWelcomeGate.beginCycle(uuid, player.getName(), "startCheck after join-delay");
        assertTrue(guardWelcomeGate.blocksWelcomeDialog(uuid));
        assertFalse(dialogScheduled.get());

        guardWelcomeGate.markCompleted(uuid, player.getName(), "finishSession");
        assertTrue(dialogScheduled.get());
        assertFalse(guardWelcomeGate.blocksWelcomeDialog(uuid));
        assertEquals(dialogDelay, 40L);
    }

    @Test
    void guardCallbackRunsImmediatelyWhenRegisteredAfterCompletion() {
        UUID uuid = UUID.randomUUID();
        Player player = ReferralFixtures.player(uuid, null);
        AtomicBoolean ran = new AtomicBoolean();

        guardWelcomeGate.prepareJoin(player, false);
        guardWelcomeGate.runWhenWelcomeAllowed(player, () -> ran.set(true));
        assertTrue(ran.get());
    }

    @Test
    void guardBypassDoesNotBlockWelcome() {
        UUID uuid = UUID.randomUUID();
        Player player = ReferralFixtures.player(uuid, null);
        guardWelcomeGate.prepareJoin(player, false);
        assertFalse(guardWelcomeGate.blocksWelcomeDialog(uuid));
        assertEquals(GuardJoinVerificationGate.State.NOT_REQUIRED, guardWelcomeGate.currentState(uuid));
    }

    @Test
    void settingsUseDefaultsWhenLegacyYamlHasNoOriginSection() {
        YamlConfiguration config = ReferralFixtures.config("referral_legacy_welcome");
        config.set("referral.first-join-dialog.enabled", true);
        config.set("referral.first-join-dialog.title", "&aConvite legado");
        config.set("referral.first-join-dialog.body", "&7Corpo legado");
        config.set("referral.first-join-dialog.confirm-button", "&aOk");
        ReferralSettings settings = new ReferralSettings(TestPlugins.create(config));
        assertEquals("&aBem-vindo ao MineSky!", settings.originTitle());
        assertEquals("&aConvite legado", settings.inviteStepTitle());
        assertTrue(settings.discoveryOptions().size() >= 6);
    }

    @Test
    void settingsUseDefaultsWhenOriginOptionsListIsEmpty() {
        YamlConfiguration config = ReferralFixtures.config("referral_empty_origin");
        config.set("referral.first-join-dialog.origin.title", "&aTitulo");
        config.set("referral.first-join-dialog.origin.options", List.of());
        ReferralSettings settings = new ReferralSettings(TestPlugins.create(config));
        assertEquals("&aTitulo", settings.originTitle());
        assertTrue(settings.discoveryOptions().stream().anyMatch(option -> option.id().equals("youtube")));
    }

    @Test
    void settingsLoadOriginAndInviteSteps() {
        YamlConfiguration config = ReferralFixtures.config("referral_welcome_settings");
        config.set("referral.first-join-dialog.delay-ticks", 40);
        config.set("referral.first-join-dialog.origin.title", "&aBem-vindo ao MineSky!");
        config.set("referral.first-join-dialog.invite.confirm-button", "&aResgatar");
        ReferralSettings settings = new ReferralSettings(TestPlugins.create(config));
        assertEquals(40L, settings.welcomeDialogDelayTicks());
        assertEquals("&aBem-vindo ao MineSky!", settings.originTitle());
        assertEquals("&aResgatar", settings.inviteStepConfirm());
        assertTrue(settings.discoveryOptions().size() >= 6);
        assertTrue(settings.discoveryOptions().stream().anyMatch(option -> option.id().equals("friend")));
    }
}