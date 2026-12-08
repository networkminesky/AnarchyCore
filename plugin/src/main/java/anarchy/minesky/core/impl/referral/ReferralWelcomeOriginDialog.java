package anarchy.minesky.core.impl.referral;

import anarchy.minesky.core.api.dialogapi.DialogAPI;
import anarchy.minesky.core.api.dialogapi.DialogButton;
import anarchy.minesky.core.api.dialogapi.MineSkyDialog;
import anarchy.minesky.core.api.feedback.FeedbackAPI;
import anarchy.minesky.core.api.sounds.UiSoundsAPI;
import anarchy.minesky.core.impl.config.MessagesManager;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class ReferralWelcomeOriginDialog {

    private static final String FRIEND_SOURCE_ID = "friend";

    private ReferralWelcomeOriginDialog() {}

    public static void open(
            Player player,
            ReferralSettings settings,
            ReferralManager referral,
            MessagesManager messages) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (DialogAPI.get() == null) {
            referral.plugin().getLogger().severe(
                    "[Referral] DialogAPI indisponível — não foi possível abrir o diálogo de boas-vindas para "
                            + player.getName());
            return;
        }
        List<ReferralDiscoveryOption> options = settings.discoveryOptions();
        if (options == null || options.isEmpty()) {
            referral.plugin().getLogger().severe(
                    "[Referral] Lista de origens vazia — usando fallback de convite direto para " + player.getName());
            referral.openWelcomeInviteStep(player, ReferralWelcomeInviteContext.DEFAULT);
            return;
        }
        try {
            AtomicBoolean handled = new AtomicBoolean();
            MineSkyDialog.Builder builder = MineSkyDialog.builder(settings.originTitle())
                    .body(settings.originBodyLine1())
                    .body(settings.originBodyLine2())
                    .multiActionColumns(1)
                    .canCloseWithEscape(true);

            for (ReferralDiscoveryOption option : options) {
                builder.button(DialogButton.builder()
                        .label(option.label())
                        .width(220)
                        .closeOnClick(true)
                        .onClick(clicked -> chooseOrigin(
                                handled,
                                clicked,
                                option.id(),
                                referral,
                                messages,
                                FRIEND_SOURCE_ID.equals(option.id())))
                        .build());
            }

            builder.button(DialogButton.builder()
                    .label(settings.originInviteCodeButton())
                    .width(220)
                    .closeOnClick(true)
                    .onClick(clicked -> openInviteShortcut(handled, clicked, referral))
                    .build());

            builder.button(DialogButton.builder()
                    .label(settings.originSkipButton())
                    .width(220)
                    .closeOnClick(true)
                    .onClick(clicked -> skipOrigin(handled, clicked, referral, messages))
                    .build());

            builder.show(player);
        } catch (Throwable error) {
            referral.plugin().getLogger().log(
                    Level.SEVERE,
                    "[Referral] Falha ao construir/exibir ReferralWelcomeOriginDialog para " + player.getName(),
                    error);
        }
    }

    private static void chooseOrigin(
            AtomicBoolean handled,
            Player player,
            String sourceId,
            ReferralManager referral,
            MessagesManager messages,
            boolean friendReferral) {
        if (!handled.compareAndSet(false, true)) {
            return;
        }
        UiSoundsAPI.success(player);
        referral.saveDiscoverySourceAsync(player.getUniqueId(), sourceId);
        ReferralWelcomeInviteContext context = friendReferral
                ? ReferralWelcomeInviteContext.FRIEND_REFERRAL
                : ReferralWelcomeInviteContext.DEFAULT;
        player.getScheduler().run(referral.plugin(), task -> referral.openWelcomeInviteStep(player, context), null);
    }

    private static void openInviteShortcut(AtomicBoolean handled, Player player, ReferralManager referral) {
        if (!handled.compareAndSet(false, true)) {
            return;
        }
        UiSoundsAPI.success(player);
        player.getScheduler().run(
                referral.plugin(),
                task -> referral.openWelcomeInviteStep(player, ReferralWelcomeInviteContext.DEFAULT),
                null);
    }

    private static void skipOrigin(
            AtomicBoolean handled,
            Player player,
            ReferralManager referral,
            MessagesManager messages) {
        if (!handled.compareAndSet(false, true)) {
            return;
        }
        referral.markWelcomeDialogSeen(player.getUniqueId());
        FeedbackAPI.display(
                player,
                messages.componentOr(
                        "referral.dialog.origin-skipped",
                        "&7Você pode resgatar um código depois com &f/convite usar <código>&7."));
    }
}