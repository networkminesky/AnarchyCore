package anarchy.minesky.core.impl.playerlookup;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * Resultado de resolução de nick (online ou offline).
 */
public sealed interface PlayerLookupResult {

    record Online(Player player) implements PlayerLookupResult {}

    record Offline(UUID uuid, String displayName) implements PlayerLookupResult {}

    record NotFound(String query) implements PlayerLookupResult {}

    record Ambiguous(String query, List<String> suggestions) implements PlayerLookupResult {}

    default boolean isFound() {
        return this instanceof Online || this instanceof Offline;
    }

    default @Nullable UUID uuidOrNull() {
        return switch (this) {
            case Online online -> online.player().getUniqueId();
            case Offline offline -> offline.uuid();
            default -> null;
        };
    }

    default @Nullable String displayNameOrNull() {
        return switch (this) {
            case Online online -> online.player().getName();
            case Offline offline -> offline.displayName();
            default -> null;
        };
    }

    default @Nullable OfflinePlayer asOfflinePlayer() {
        return switch (this) {
            case Online online -> online.player();
            case Offline offline -> org.bukkit.Bukkit.getOfflinePlayer(offline.uuid());
            default -> null;
        };
    }
}