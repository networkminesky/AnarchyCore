package anarchy.minesky.core.listener;

import anarchy.minesky.core.impl.kits.KitManager;
import anarchy.minesky.core.impl.kits.StarterKitSettings;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;

public final class StarterKitListener implements Listener {

    private final Plugin plugin;
    private final StarterKitSettings settings;
    private final KitManager kitManager;

    public StarterKitListener(Plugin plugin, StarterKitSettings settings, KitManager kitManager) {
        this.plugin = plugin;
        this.settings = settings;
        this.kitManager = kitManager;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!settings.enabled() || player.hasPlayedBefore()) {
            return;
        }
        long delay = settings.delayTicks();
        if (delay <= 0L) {
            kitManager.grantStarterKit(player, settings.kitId(), settings.sendMessage());
            return;
        }
        player.getScheduler().runDelayed(
                plugin,
                task -> {
                    if (player.isOnline()) {
                        kitManager.grantStarterKit(player, settings.kitId(), settings.sendMessage());
                    }
                },
                null,
                delay);
    }
}