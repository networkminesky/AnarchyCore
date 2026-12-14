package anarchy.minesky.core.impl.guard.fog;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class FogSettings {

    public enum Strategy {
        DESTROY,
        TELEPORT
    }

    /**
     * Snapshot imutável publicado de uma vez no reload. Threads de região leem
     * um objeto consistente em vez de campos mutáveis individuais.
     */
    public record Snapshot(
            boolean enabled,
            Strategy strategy,
            int checkIntervalTicks,
            double maxDistance,
            double minDistance,
            double anticipation,
            int outOfSightThreshold,
            boolean fovEnabled,
            double fovCosine,
            double fovHysteresis,
            double velocityExtrapolate,
            boolean nametagEnabled,
            boolean locatorWhenStealthed,
            int nametagMoveIntervalTicks,
            double nametagMoveEpsilonSq,
            double nametagMaxDistance,
            boolean failOpen,
            String bypassPermission,
            Set<String> disabledWorlds,
            List<String> vanishMetadataKeys) {}

    private static final Set<String> EMPTY_WORLDS = Set.of();

    private final Plugin plugin;
    private volatile Snapshot snapshot;

    public FogSettings(Plugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "guard.yml");
        if (!file.exists()) {
            plugin.saveResource("guard.yml", false);
        }
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = config.getConfigurationSection("fog-of-war");

        boolean enabled = true;
        Strategy strategy = Strategy.DESTROY;
        int checkIntervalTicks = 2;
        double maxDistance = 48.0;
        double minDistance = 4.0;
        double anticipation = 1.1;
        int outOfSightThreshold = 3;
        boolean fovEnabled = true;
        double fovCosine = 0.25;
        double fovHysteresis = 0.08;
        double velocityExtrapolate = 5.0;
        boolean nametagEnabled = true;
        boolean locatorWhenStealthed = true;
        int nametagMoveIntervalTicks = 4;
        double nametagMoveEpsilonSq = 0.04;
        double nametagMaxDistance = 24.0;
        boolean failOpen = false;
        String bypassPermission = "anarchycore.guard.fog.bypass";
        Set<String> disabledWorlds = EMPTY_WORLDS;
        List<String> vanishMetadataKeys = List.of("vanished", "vanish");

        if (section != null) {
            enabled = section.getBoolean("enabled", true);
            try {
                strategy = Strategy.valueOf(section.getString("strategy", "DESTROY").trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                strategy = Strategy.DESTROY;
            }
            checkIntervalTicks = Math.max(1, section.getInt("check-interval-ticks", 2));
            maxDistance = Math.max(1.0, section.getDouble("visibility.max-distance", 48.0));
            minDistance = Math.max(0.0, section.getDouble("visibility.min-distance", 4.0));
            anticipation = Math.max(0.0, section.getDouble("visibility.anticipation", 1.1));
            outOfSightThreshold = Math.max(1, section.getInt("out-of-sight.threshold", 3));
            fovEnabled = section.getBoolean("fov.enabled", true);
            fovCosine = section.getDouble("out-of-sight.fov-cosine", 0.25);
            fovHysteresis = Math.max(0.0, section.getDouble("out-of-sight.fov-hysteresis", 0.08));
            velocityExtrapolate = Math.max(0.0, section.getDouble("visibility.velocity-ticks", 5.0));
            nametagEnabled = section.getBoolean("nametag.enabled", true);
            locatorWhenStealthed = section.getBoolean("locator-bar.hide-when-stealthed", true);
            nametagMoveIntervalTicks = Math.max(1, section.getInt("nametag.move-interval-ticks", 4));
            double epsilon = section.getDouble("nametag.move-epsilon", 0.2);
            nametagMoveEpsilonSq = epsilon * epsilon;
            nametagMaxDistance = Math.max(1.0, section.getDouble("nametag.max-distance", 24.0));
            failOpen = section.getBoolean("occlusion.fail-open", false);
            bypassPermission = section.getString("permission-bypass", "anarchycore.guard.fog.bypass");
            disabledWorlds = new HashSet<>(section.getStringList("disabled-worlds"));
            List<String> keys = section.getStringList("vanish.metadata-keys");
            vanishMetadataKeys = keys.isEmpty() ? List.of("vanished", "vanish") : List.copyOf(keys);
        }

        this.snapshot = new Snapshot(
                enabled,
                strategy,
                checkIntervalTicks,
                maxDistance,
                minDistance,
                anticipation,
                outOfSightThreshold,
                fovEnabled,
                fovCosine,
                fovHysteresis,
                velocityExtrapolate,
                nametagEnabled,
                locatorWhenStealthed,
                nametagMoveIntervalTicks,
                nametagMoveEpsilonSq,
                nametagMaxDistance,
                failOpen,
                bypassPermission,
                Set.copyOf(disabledWorlds),
                List.copyOf(vanishMetadataKeys));
    }

    private Snapshot snapshot() {
        Snapshot current = snapshot;
        if (current == null) {
            throw new IllegalStateException("FogSettings ainda não foi carregado");
        }
        return current;
    }

    public boolean enabled() {
        return snapshot().enabled();
    }

    public Strategy strategy() {
        return snapshot().strategy();
    }

    public int checkIntervalTicks() {
        return snapshot().checkIntervalTicks();
    }

    public double maxDistance() {
        return snapshot().maxDistance();
    }

    public double maxDistanceSq() {
        double max = snapshot().maxDistance();
        return max * max;
    }

    public double minDistance() {
        return snapshot().minDistance();
    }

    public double minDistanceSq() {
        double min = snapshot().minDistance();
        return min * min;
    }

    public double anticipation() {
        return snapshot().anticipation();
    }

    public int outOfSightThreshold() {
        return snapshot().outOfSightThreshold();
    }

    public boolean fovEnabled() {
        return snapshot().fovEnabled();
    }

    public double fovCosine() {
        return snapshot().fovCosine();
    }

    public double fovHysteresis() {
        return snapshot().fovHysteresis();
    }

    public double velocityExtrapolate() {
        return snapshot().velocityExtrapolate();
    }

    public boolean nametagEnabled() {
        return snapshot().nametagEnabled();
    }

    public boolean locatorWhenStealthed() {
        return snapshot().locatorWhenStealthed();
    }

    public int nametagMoveIntervalTicks() {
        return snapshot().nametagMoveIntervalTicks();
    }

    public double nametagMoveEpsilonSq() {
        return snapshot().nametagMoveEpsilonSq();
    }

    public double nametagMaxDistance() {
        return snapshot().nametagMaxDistance();
    }

    public double nametagMaxDistanceSq() {
        double max = snapshot().nametagMaxDistance();
        return max * max;
    }

    public boolean failOpen() {
        return snapshot().failOpen();
    }

    public String bypassPermission() {
        return snapshot().bypassPermission();
    }

    public boolean worldDisabled(String worldName) {
        return worldName != null && snapshot().disabledWorlds().contains(worldName);
    }

    public Set<String> disabledWorlds() {
        return snapshot().disabledWorlds();
    }

    public boolean isVanished(Player player) {
        if (player == null) {
            return false;
        }
        for (String key : snapshot().vanishMetadataKeys()) {
            if (player.hasMetadata(key)) {
                return true;
            }
        }
        return false;
    }
}
