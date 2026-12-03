package anarchy.minesky.core.command;

import anarchy.minesky.core.api.feedback.FeedbackPriority;
import anarchy.minesky.core.api.feedback.UiSoundMode;
import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.feedback.FeedbackManager;
import anarchy.minesky.core.impl.playerlookup.PlayerLookupResult;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class PlayerLookupMessages {

    private PlayerLookupMessages() {}

    /**
     * @return {@code true} se um erro foi enviado (not found ou ambiguous)
     */
    public static boolean sendResolutionError(
            CommandSender sender,
            PlayerLookupResult result,
            MessagesManager messages,
            FeedbackManager feedback) {
        if (result instanceof PlayerLookupResult.Ambiguous ambiguous) {
            String suggestions = String.join(", ", ambiguous.suggestions());
            send(sender, messages, feedback,
                    messages.component("commands.player-ambiguous",
                            "player", ambiguous.query(),
                            "suggestions", suggestions));
            return true;
        }
        if (result instanceof PlayerLookupResult.NotFound notFound) {
            send(sender, messages, feedback,
                    messages.component("commands.player-not-found", "player", notFound.query()));
            return true;
        }
        return false;
    }

    private static void send(
            CommandSender sender,
            MessagesManager messages,
            FeedbackManager feedback,
            net.kyori.adventure.text.Component message) {
        if (sender instanceof Player player) {
            feedback.send(player, message, FeedbackPriority.HIGH, true, UiSoundMode.ERROR);
        } else {
            sender.sendMessage(message);
        }
    }
}