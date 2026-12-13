package anarchy.minesky.core.api.player;

import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Ping unificado: Bedrock via Geyser {@code GeyserConnection#ping()}, Java via {@link Player#getPing()}.
 */
public final class PlayerPingResolver {

    private static Boolean geyserAvailable;
    private static Method geyserApiMethod;
    private static Method connectionByUuidMethod;
    private static Method connectionPingMethod;

    private PlayerPingResolver() {
    }

    public static int resolve(Player player) {
        if (player == null) {
            return 0;
        }
        Integer geyserPing = resolveGeyserPing(player.getUniqueId());
        if (geyserPing != null) {
            return geyserPing;
        }
        return Math.max(0, player.getPing());
    }

    public static boolean isBedrockUuid(UUID uuid) {
        return uuid != null && uuid.toString().startsWith("00000000-0000-0000-");
    }

    public static boolean isBedrockPlayer(Player player) {
        if (player == null) {
            return false;
        }
        if (isBedrockUuid(player.getUniqueId())) {
            return true;
        }
        return resolveGeyserPing(player.getUniqueId()) != null;
    }

    private static Integer resolveGeyserPing(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        initGeyser();
        if (!Boolean.TRUE.equals(geyserAvailable)) {
            return null;
        }
        try {
            Object api = geyserApiMethod.invoke(null);
            if (api == null) {
                return null;
            }
            Object connection = connectionByUuidMethod.invoke(api, uuid);
            if (connection == null) {
                return null;
            }
            Object ping = connectionPingMethod.invoke(connection);
            if (ping instanceof Number number) {
                return Math.max(0, number.intValue());
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static synchronized void initGeyser() {
        if (geyserAvailable != null) {
            return;
        }
        try {
            Class<?> apiClass = Class.forName("org.geysermc.geyser.api.GeyserApi");
            geyserApiMethod = apiClass.getMethod("api");
            connectionByUuidMethod = apiClass.getMethod("connectionByUuid", UUID.class);
            Class<?> connectionClass = Class.forName("org.geysermc.geyser.api.connection.GeyserConnection");
            connectionPingMethod = connectionClass.getMethod("ping");
            geyserAvailable = true;
        } catch (Throwable ignored) {
            geyserAvailable = false;
        }
    }
}