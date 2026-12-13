package anarchy.minesky.core.impl.referral;

public record PlayerAnalytics(
        String discoverySource,
        Long discoveryRecordedAt,
        boolean dialogSeen,
        Long firstJoinAt,
        String redemptionStatus,
        String redemptionCode,
        int referredCount) {}
