package anarchy.minesky.core.impl.guard.fog;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Collection;
import java.util.function.IntConsumer;

/**
 * Ponte opcional com o AnarchyTags. O AnarchyTags depende do AnarchyCore e
 * habilita depois; a ligação acontece no PluginEnableEvent, pela classloader dele.
 */
interface FogNametagIntegration {

    FogNametagIntegration NONE = new FogNametagIntegration() {};

    default void start() {}

    default void stop() {}

    default void onVisibilityChanged(Player target) {}

    default void refreshAll(Collection<? extends Player> players) {}

    default void floatTag(Player viewer, Player target, IntConsumer onSpawned) {}

    default void hideTagFrom(Player viewer, Player target) {}

    static FogNametagIntegration open(Plugin plugin, FogOfWarManager fog) {
        Plugin tags = Bukkit.getPluginManager().getPlugin("AnarchyTags");
        if (tags == null || !tags.isEnabled()) {
            return NONE;
        }
        try {
            return AnarchyTagsFogHook.attach(plugin, fog, tags);
        } catch (Throwable error) {
            plugin.getLogger().warning("[AnarchyGuard] Falha ao ligar o fog of war no AnarchyTags: " + error.getMessage());
            return NONE;
        }
    }
}
