package anarchy.minesky.core.impl.guard;

import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class GuardPlayerSnapshot {

    private static final int MAX_TIMEOUT_ENTRIES = 50_000;

    private final ConcurrentMap<UUID, String> clientBrands = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Long> lastCheckAt = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, String> lastCheckResult = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Integer> timeoutCounts = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Set<String>> signals = new ConcurrentHashMap<>();

    public void setClientBrand(UUID uuid, String brand) {
        String normalized = normalizeBrand(brand);
        if (uuid != null && normalized != null) {
            clientBrands.put(uuid, normalized);
        }
    }

    public String clientBrand(UUID uuid) {
        return clientBrands.getOrDefault(uuid, "desconhecido");
    }

    public void refreshFromPlayer(Player player) {
        if (player == null) {
            return;
        }
        try {
            String brand = player.getClientBrandName();
            String normalized = normalizeBrand(brand);
            if (normalized != null) {
                clientBrands.put(player.getUniqueId(), normalized);
            }
        } catch (NoSuchMethodError ignored) {
            // Paper API unavailable
        } catch (RuntimeException ignored) {
            // leitura fora de contexto (Folia); o próximo tick tenta novamente
        }
    }

    private static String normalizeBrand(String brand) {
        if (brand == null || brand.isBlank()) {
            return null;
        }
        String trimmed = brand.trim();
        return trimmed.length() <= 128 ? trimmed : trimmed.substring(0, 128);
    }

    public void recordCheck(UUID uuid, String summary) {
        if (uuid == null) {
            return;
        }
        lastCheckAt.put(uuid, System.currentTimeMillis());
        lastCheckResult.put(uuid, summary != null ? summary : "—");
    }

    public long lastCheckAt(UUID uuid) {
        return lastCheckAt.getOrDefault(uuid, 0L);
    }

    public String lastCheckResult(UUID uuid) {
        return lastCheckResult.getOrDefault(uuid, "—");
    }

    public int recordTimeout(UUID uuid) {
        if (uuid == null) {
            return 0;
        }
        if (timeoutCounts.size() > MAX_TIMEOUT_ENTRIES && !timeoutCounts.containsKey(uuid)) {
            // Evita crescimento ilimitado em servidores de longa duração; a política
            // é in-memory e reinicia com o processo de qualquer forma.
            var iterator = timeoutCounts.keySet().iterator();
            if (iterator.hasNext()) {
                iterator.next();
                iterator.remove();
            }
        }
        return timeoutCounts.merge(uuid, 1, Integer::sum);
    }

    public int timeoutCount(UUID uuid) {
        return timeoutCounts.getOrDefault(uuid, 0);
    }

    public void clearTimeout(UUID uuid) {
        if (uuid != null) {
            timeoutCounts.remove(uuid);
        }
    }

    public void addSignal(UUID uuid, String signal) {
        if (uuid == null || signal == null || signal.isBlank()) {
            return;
        }
        String trimmed = signal.trim();
        String normalized = trimmed.length() <= 256 ? trimmed : trimmed.substring(0, 256);
        Set<String> values = signals.computeIfAbsent(uuid, ignored -> ConcurrentHashMap.newKeySet());
        if (values.size() >= 16) {
            return;
        }
        values.add(normalized);
    }

    public List<String> signals(UUID uuid) {
        Set<String> values = signals.get(uuid);
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>(values);
        result.sort(String.CASE_INSENSITIVE_ORDER);
        return List.copyOf(result);
    }

    public void clearSignals(UUID uuid) {
        if (uuid != null) {
            signals.remove(uuid);
        }
    }

    public void remove(UUID uuid) {
        clientBrands.remove(uuid);
        lastCheckAt.remove(uuid);
        lastCheckResult.remove(uuid);
        timeoutCounts.remove(uuid);
        signals.remove(uuid);
    }

    /**
     * Limpa dados por sessão, mas preserva o contador de timeouts para a política
     * {@code timeout-action: punish} funcionar entre reconexões.
     */
    public void removeTransient(UUID uuid) {
        if (uuid == null) {
            return;
        }
        clientBrands.remove(uuid);
        lastCheckAt.remove(uuid);
        lastCheckResult.remove(uuid);
        signals.remove(uuid);
    }

    public String debugSignals(UUID uuid) {
        List<String> values = signals(uuid);
        return values.isEmpty() ? "—" : String.join(", ", values.stream()
                .map(value -> value.toLowerCase(Locale.ROOT))
                .toList());
    }
}
