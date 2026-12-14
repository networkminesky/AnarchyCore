package anarchy.minesky.core.impl.guard;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rate-limit por UUID + motivo e filtragem de alertas para a staff.
 *
 * <p>Puro e thread-safe: pode ser chamado da thread de região do alvo, do
 * Netty ou do executor do banco. O envio em si (permissão/mensagem) é sempre
 * despachado para a região de cada membro da staff pelo {@link GuardManager}.</p>
 */
public final class GuardAlertPolicy {

    public enum Kind {
        /** Sonda do Guard confirmou mod proibido. */
        DETECTION,
        /** Canal de plugin explicitamente proibido em minecraft:register. */
        CHANNEL,
        /** Jogador não respondeu à verificação (configurável). */
        TIMEOUT,
        /** Brand genérica (fabric/forge/quilt) — desligado por padrão. */
        BRAND
    }

    public record Settings(
            boolean enabled,
            long cooldownMillis,
            boolean notifyOnTimeout,
            boolean notifyOnBrand) {

        public static Settings disabled() {
            return new Settings(false, 0L, false, false);
        }
    }

    private final ConcurrentHashMap<String, Long> lastAlert = new ConcurrentHashMap<>();

    /**
     * @return {@code true} se o alerta deve ser emitido agora (e registra o timestamp).
     */
    public boolean allow(UUID uuid, Kind kind, String reason, long nowMillis, Settings settings) {
        if (uuid == null || kind == null || settings == null || !settings.enabled()) {
            return false;
        }
        if (kind == Kind.TIMEOUT && !settings.notifyOnTimeout()) {
            return false;
        }
        if (kind == Kind.BRAND && !settings.notifyOnBrand()) {
            return false;
        }
        String key = uuid + "|" + kind + "|" + (reason == null ? "" : reason);
        long cooldown = Math.max(0L, settings.cooldownMillis());
        boolean[] allowed = {false};
        // compute é atômico: evita duas threads emitirem o mesmo alerta no limite.
        lastAlert.compute(key, (ignored, last) -> {
            if (last == null || nowMillis - last >= cooldown) {
                allowed[0] = true;
                return nowMillis;
            }
            return last;
        });
        return allowed[0];
    }

    /** Limpa o cooldown de um jogador (chamado no quit para não vazar memória). */
    public void clear(UUID uuid) {
        if (uuid == null) {
            return;
        }
        String prefix = uuid + "|";
        lastAlert.keySet().removeIf(key -> key.startsWith(prefix));
    }

    public int size() {
        return lastAlert.size();
    }
}
