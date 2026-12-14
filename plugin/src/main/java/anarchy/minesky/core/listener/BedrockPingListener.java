package anarchy.minesky.core.listener;

import anarchy.minesky.core.api.player.PlayerPingResolver;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.UUID;

/**
 * Recebe pings reais de jogadores Bedrock enviados pelo MineSkyProxy
 * pelo canal {@code minesky:bedrockping}.
 */
public final class BedrockPingListener implements PluginMessageListener {

    public static final String CHANNEL = "minesky:bedrockping";
    private static final int MAX_ENTRIES = 2000;

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!CHANNEL.equals(channel) || message == null || message.length == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            int count = in.readInt();
            if (count <= 0 || count > MAX_ENTRIES) {
                return;
            }
            for (int i = 0; i < count; i++) {
                long msb = in.readLong();
                long lsb = in.readLong();
                int ping = in.readInt();
                if (ping > 0) {
                    PlayerPingResolver.updateBedrockPing(new UUID(msb, lsb), ping);
                }
            }
        } catch (IOException ignored) {
            // Pacote malformado/incompleto: descarta silenciosamente.
        }
    }
}
