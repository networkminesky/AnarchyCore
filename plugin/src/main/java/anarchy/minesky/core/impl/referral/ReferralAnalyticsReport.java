package anarchy.minesky.core.impl.referral;

import java.util.Map;

public record ReferralAnalyticsReport(
        long sinceMillis,
        int joined,
        int dialogSeen,
        int answered,
        Map<String, Integer> sources,
        Map<String, Integer> referralStatuses,
        int codes,
        int blocked,
        int redemptions) {

    public int withoutOrigin() {
        return Math.max(0, joined - answered);
    }
}
