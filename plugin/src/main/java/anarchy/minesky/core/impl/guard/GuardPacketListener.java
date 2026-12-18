package anarchy.minesky.core.impl.guard;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.common.client.WrapperCommonClientPluginMessage;
import com.github.retrooper.packetevents.wrapper.configuration.client.WrapperConfigClientPluginMessage;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPluginMessage;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientUpdateSign;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.nio.charset.StandardCharsets;

public final class GuardPacketListener extends PacketListenerAbstract {

    private final Plugin plugin;
    private final GuardManager guardManager;

    public GuardPacketListener(Plugin plugin, GuardManager guardManager) {
        super(PacketListenerPriority.NORMAL);
        this.plugin = plugin;
        this.guardManager = guardManager;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        PacketTypeCommon type = event.getPacketType();
        if (type == PacketType.Play.Client.UPDATE_SIGN) {
            handleSignUpdate(event);
            return;
        }
        if (type == PacketType.Configuration.Client.PLUGIN_MESSAGE) {
            handlePluginMessage(event, new WrapperConfigClientPluginMessage(event));
            return;
        }
        if (type == PacketType.Play.Client.PLUGIN_MESSAGE) {
            handlePluginMessage(event, new WrapperPlayClientPluginMessage(event));
        }
    }

    private void handleSignUpdate(PacketReceiveEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            if (guardManager.settings().debugConsole()) {
                plugin.getLogger().warning("[AnarchyGuard] UPDATE_SIGN recebido sem Player (uuid="
                        + (event.getUser() != null ? event.getUser().getUUID() : "null") + ")");
            }
            return;
        }
        Vector3i position;
        String[] lines;
        boolean frontText;
        try {
            WrapperPlayClientUpdateSign packet = new WrapperPlayClientUpdateSign(event);
            position = packet.getBlockPosition();
            lines = packet.getTextLines();
            frontText = packet.isFrontText();
        } catch (Throwable error) {
            plugin.getLogger().warning("[AnarchyGuard] falha ao decodificar UPDATE_SIGN de "
                    + player.getName() + ": " + error.getMessage());
            return;
        }

        boolean accepted = guardManager.isSignUpdateAcceptedFor(player.getUniqueId(), position, frontText);
        if (accepted) {
            event.setCancelled(true);
        }

        if (guardManager.settings().debugConsole()) {
            plugin.getLogger().info("[AnarchyGuard] " + player.getName()
                    + ": UPDATE_SIGN recebido pos=" + position
                    + " front=" + frontText
                    + (accepted ? " status=aceito/cancelado" : " status=nao-cancelado")
                    + " lines=" + formatLines(lines));
        }

        try {
            player.getScheduler().run(plugin, task -> {
                if (player.isOnline()) {
                    guardManager.handleSignUpdate(player, position, lines, frontText);
                }
            }, null);
        } catch (Throwable error) {
            plugin.getLogger().warning("[AnarchyGuard] falha ao agendar tratamento de UPDATE_SIGN de "
                    + player.getName() + ": " + error.getMessage());
        }
    }

    private static String formatLines(String[] lines) {
        if (lines == null || lines.length == 0) {
            return "[]";
        }
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append('\'').append(GuardManager.sanitizeDebug(lines[i])).append('\'');
        }
        return builder.append(']').toString();
    }

    private void handlePluginMessage(PacketReceiveEvent event, WrapperCommonClientPluginMessage<?> message) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        String channel = message.getChannelName();
        if (channel == null) {
            return;
        }
        byte[] data = message.getData();
        if ("minecraft:brand".equals(channel)) {
            String brand = decodeVarIntString(data);
            if (brand != null && !brand.isBlank()) {
                guardManager.snapshots().setClientBrand(player.getUniqueId(), brand);
                if (guardManager.settings().isSuspiciousBrand(brand)) {
                    guardManager.recordBrandSignal(player, brand);
                }
            }
            return;
        }
        if ("minecraft:register".equals(channel) || "minecraft:unregister".equals(channel)) {
            String channels = decodeChannelList(data);
            if (channels.isEmpty()) {
                return;
            }
            if (guardManager.settings().isSuspiciousChannel(channels)) {
                guardManager.recordForbiddenChannel(player, channels);
            }
        }
    }

    /**
     * Payload de {@code minecraft:brand} é uma string prefixada por VarInt.
     */
    private static String decodeVarIntString(byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }
        int index = 0;
        int length = 0;
        int shift = 0;
        while (index < data.length && shift < 35) {
            int value = data[index++] & 0xFF;
            length |= (value & 0x7F) << shift;
            if ((value & 0x80) == 0) {
                break;
            }
            shift += 7;
        }
        if (length <= 0 || index + length > data.length) {
            return null;
        }
        return new String(data, index, length, StandardCharsets.UTF_8);
    }

    /**
     * {@code minecraft:register} contém uma sequência de strings (VarInt + UTF-8).
     * O parsing é tolerante: remove bytes de controle e usado apenas como sinal.
     */
    private static String decodeChannelList(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        StringBuilder builder = new StringBuilder(data.length);
        for (byte value : data) {
            int unsigned = value & 0xFF;
            if (unsigned >= 0x20 && unsigned <= 0x7E) {
                builder.append((char) unsigned);
            } else {
                builder.append(' ');
            }
        }
        String cleaned = builder.toString().replaceAll("\\s+", " ").trim();
        if (cleaned.length() > 256) {
            return cleaned.substring(0, 256);
        }
        return cleaned;
    }
}
