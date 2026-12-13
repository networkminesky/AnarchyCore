package anarchy.minesky.core.referral;

import anarchy.minesky.core.impl.database.DatabaseManager;
import anarchy.minesky.core.impl.referral.PlayerAnalytics;
import anarchy.minesky.core.impl.referral.PlayerIdentityRepository;
import anarchy.minesky.core.impl.referral.ReferralAnalyticsReport;
import anarchy.minesky.core.impl.referral.ReferralAnalyticsRepository;
import anarchy.minesky.core.impl.referral.ReferralCodeGenerator;
import anarchy.minesky.core.impl.referral.ReferralRepository;
import anarchy.minesky.core.impl.referral.ReferralStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferralAnalyticsRepositoryTest {

    private DatabaseManager database;
    private PlayerIdentityRepository identity;
    private ReferralRepository referrals;
    private ReferralAnalyticsRepository analytics;

    @BeforeEach
    void setUp() {
        database = ReferralFixtures.database("referral_analytics_" + System.nanoTime());
        identity = new PlayerIdentityRepository(database);
        referrals = new ReferralRepository(database);
        analytics = new ReferralAnalyticsRepository(database);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void summaryCountsOriginsDialogAndReferrals() {
        UUID referrer = UUID.randomUUID();
        UUID invitee = UUID.randomUUID();
        UUID silent = UUID.randomUUID();

        identity.ensureFirstJoin(referrer, "vanilla");
        identity.ensureFirstJoin(invitee, "vanilla");
        identity.ensureFirstJoin(silent, "vanilla");
        assertTrue(identity.saveDiscoverySourceAsync(referrer, "youtube").join());
        referrals.markWelcomeSeen(referrer);
        referrals.markWelcomeSeen(invitee);

        String code = referrals.getOrCreateCode(referrer, new ReferralCodeGenerator(null, 6), 4);
        assertNotNull(code);
        long now = System.currentTimeMillis();
        assertNotNull(referrals.createRedemption(invitee, referrer, code, now, now + 86_400_000L));
        referrals.blockPlayer(silent, "teste");

        ReferralAnalyticsReport report = analytics.loadAsync(0L).join();
        assertNotNull(report);
        assertEquals(3, report.joined());
        assertEquals(2, report.dialogSeen());
        assertEquals(1, report.answered());
        assertEquals(2, report.withoutOrigin());
        assertEquals(1, report.sources().get("youtube"));
        assertEquals(1, report.codes());
        assertEquals(1, report.blocked());
        assertEquals(1, report.redemptions());
        assertEquals(1, report.referralStatuses().get(ReferralStatus.PENDING.dbValue()));
        assertEquals(0, report.referralStatuses().get(ReferralStatus.REWARDED.dbValue()));

        ReferralAnalyticsReport future = analytics.loadAsync(now + 60_000L).join();
        assertNotNull(future);
        assertEquals(0, future.joined());
        assertEquals(0, future.redemptions());
        assertEquals(0, future.codes());
    }

    @Test
    void playerReportShowsOriginAndWhoTheyReferred() {
        UUID referrer = UUID.randomUUID();
        UUID invitee = UUID.randomUUID();
        identity.ensureFirstJoin(referrer, "vanilla");
        identity.ensureFirstJoin(invitee, "vanilla");
        assertTrue(identity.saveDiscoverySourceAsync(invitee, "tiktok").join());
        referrals.markWelcomeSeen(invitee);

        String code = referrals.getOrCreateCode(referrer, new ReferralCodeGenerator(null, 6), 4);
        long now = System.currentTimeMillis();
        referrals.createRedemption(invitee, referrer, code, now, now + 86_400_000L);

        PlayerAnalytics inviteeReport = analytics.loadPlayerAsync(invitee).join();
        assertNotNull(inviteeReport);
        assertEquals("tiktok", inviteeReport.discoverySource());
        assertTrue(inviteeReport.dialogSeen());
        assertEquals(ReferralStatus.PENDING.dbValue(), inviteeReport.redemptionStatus());
        assertEquals(code, inviteeReport.redemptionCode());
        assertEquals(0, inviteeReport.referredCount());
        assertNotNull(inviteeReport.discoveryRecordedAt());

        PlayerAnalytics referrerReport = analytics.loadPlayerAsync(referrer).join();
        assertNotNull(referrerReport);
        assertNull(referrerReport.discoverySource());
        assertNull(referrerReport.redemptionStatus());
        assertEquals(1, referrerReport.referredCount());
    }
}
