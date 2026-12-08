package anarchy.minesky.core.impl.referral;

public record ReferralDiscoveryOption(String id, String label) {

    public ReferralDiscoveryOption {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("discovery option id is required");
        }
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("discovery option label is required");
        }
        id = id.trim().toLowerCase();
    }
}