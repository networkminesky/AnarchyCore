package anarchy.minesky.core.api.player;

import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ping unificado: Bedrock via MineSkyProxy (canal {@code minesky:bedrockping}) ou Geyser,
 * Java via {@link Player#getPing()}.
 */
public final class PlayerPingResolver {

    private static final long BEDROCK_PING_MAX_AGE_MS = 30_000L;
    private static final ConcurrentHashMap<UUID, BedrockPing> BEDROCK_PINGS = new ConcurrentHashMap<>();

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
        UUID uuid = player.getUniqueId();
        Integer bedrockPing = resolveBedrockPing(uuid);
        if (bedrockPing != null) {
            return bedrockPing;
        }
        Integer geyserPing = resolveGeyserPing(uuid);
        if (geyserPing != null) {
            return geyserPing;
        }
        return Math.max(0, player.getPing());
    }

    /**
     * Atualiza o ping reportado pelo MineSkyProxy para um jogador Bedrock.
     */
    public static void updateBedrockPing(UUID uuid, int ping) {
        if (uuid == null || ping <= 0) {
            return;
        }
        BEDROCK_PINGS.put(uuid, new BedrockPing(ping, System.currentTimeMillis()));
    }

    public static void removeBedrockPing(UUID uuid) {
        if (uuid != null) {
            BEDROCK_PINGS.remove(uuid);
        }
    }

    public static void clearBedrockPings() {
        BEDROCK_PINGS.clear();
    }

    private static Integer resolveBedrockPing(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        BedrockPing entry = BEDROCK_PINGS.get(uuid);
        if (entry == null) {
            return null;
        }
        if (System.currentTimeMillis() - entry.updatedAt > BEDROCK_PING_MAX_AGE_MS) {
            BEDROCK_PINGS.remove(uuid, entry);
            return null;
        }
        return entry.ping > 0 ? entry.ping : null;
    }

    private record BedrockPing(int ping, long updatedAt) {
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