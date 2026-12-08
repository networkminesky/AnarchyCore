package anarchy.minesky.core.impl.referral;

public final class ReferralWelcomePolicy {

    private ReferralWelcomePolicy() {}

    /**
     * Primeira sessão ({@code !hasPlayedBefore}), com permissão base, sem resgate,
     * sem bloqueio e sem o diálogo já visto ou pulado.
     * O GUARD é validado fora desta política ({@code blocksWelcomeDialog} / {@code runWhenWelcomeAllowed}).
     */
    public static boolean shouldOpen(
            boolean systemEnabled,
            boolean dialogEnabled,
            boolean firstJoin,
            boolean hasBasePermission,
            boolean seenDialog,
            boolean alreadyRedeemed,
            boolean blocked) {
        return systemEnabled
                && dialogEnabled
                && firstJoin
                && hasBasePermission
                && !seenDialog
                && !alreadyRedeemed
                && !blocked;
    }

    /** Mesma elegibilidade, revalidada no momento da abertura (inclui GUARD). */
    public static boolean canDisplayNow(
            boolean eligible,
            boolean playerOnline,
            boolean guardBlocking) {
        return eligible && playerOnline && !guardBlocking;
    }
}
