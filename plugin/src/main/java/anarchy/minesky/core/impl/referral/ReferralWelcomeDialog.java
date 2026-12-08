package anarchy.minesky.core.impl.referral;

import anarchy.minesky.core.api.dialogapi.DialogButton;
import anarchy.minesky.core.api.dialogapi.DialogResponse;
import anarchy.minesky.core.api.dialogapi.MineSkyDialog;
import org.bukkit.entity.Player;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Etapa 2 do welcome flow — código de convite.
 * O renderer Java e o formulário Bedrock disparam {@code onSubmit} e o clique do botão
 * no mesmo envio quando há input. O resgate fica só no botão Confirmar, com trava única.
 */
public final class ReferralWelcomeDialog {

    private ReferralWelcomeDialog() {}

    public static void open(
            Player player,
            ReferralSettings settings,
            ReferralManager referral,
            ReferralWelcomeInviteContext context) {
        String body = context == ReferralWelcomeInviteContext.FRIEND_REFERRAL
                ? settings.inviteStepBodyFriend()
                : settings.inviteStepBody();
        AtomicBoolean handled = new AtomicBoolean();
        MineSkyDialog.builder(settings.inviteStepTitle())
                .body(body)
                .canCloseWithEscape(true)
                .textInput(
                        "codigo_convite",
                        settings.inviteStepInputLabel(),
                        settings.inviteStepInputPlaceholder(),
                        "")
                .button(DialogButton.builder()
                        .label(settings.inviteStepConfirm())
                        .closeOnClick(true)
                        .onClick((clicked, response) -> confirm(handled, clicked, response, referral, settings, context))
                        .build())
                .button(DialogButton.builder()
                        .label(settings.inviteStepSkip())
                        .closeOnClick(true)
                        .onClick(clicked -> skip(handled, clicked, referral))
                        .build())
                .show(player);
    }

    private static void confirm(
            AtomicBoolean handled,
            Player player,
            DialogResponse response,
            ReferralManager referral,
            ReferralSettings settings,
            ReferralWelcomeInviteContext context) {
        if (!handled.compareAndSet(false, true)) {
            return;
        }
        String typed = response == null ? "" : response.getText("codigo_convite", "");
        if (typed == null) {
            typed = "";
        }
        typed = typed.trim();
        if (typed.isEmpty()) {
            handled.set(false);
            referral.sendWelcomeEmpty(player);
            player.getScheduler().run(referral.plugin(), task -> open(player, settings, referral, context), null);
            return;
        }
        referral.markWelcomeDialogSeen(player.getUniqueId());
        referral.redeemCode(player, typed);
    }

    private static void skip(AtomicBoolean handled, Player player, ReferralManager referral) {
        if (!handled.compareAndSet(false, true)) {
            return;
        }
        referral.markWelcomeDialogSeen(player.getUniqueId());
        referral.sendWelcomeSkipped(player);
    }
}