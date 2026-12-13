package anarchy.minesky.core.impl.kits;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;

import java.util.Locale;

public final class StarterKitSettings {

    private final Plugin plugin;

    private boolean enabled = true;
    private String kitId = "iniciante";
    private long delayTicks = 60L;
    private boolean sendMessage = true;

    public StarterKitSettings(Plugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        FileConfiguration config = plugin.getConfig();
        enabled = config.getBoolean("starter-kit.enabled", true);
        kitId = normalizeKitId(config.getString("starter-kit.kit-id", "iniciante"));
        delayTicks = Math.max(0L, config.getLong("starter-kit.delay-ticks", 60L));
        sendMessage = config.getBoolean("starter-kit.notify", true);
    }

    public boolean enabled() {
        return enabled;
    }

    public String kitId() {
        return kitId;
    }

    public long delayTicks() {
        return delayTicks;
    }

    public boolean sendMessage() {
        return sendMessage;
    }

    private static String normalizeKitId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "iniciante";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}