package anarchy.minesky.core.impl.guard;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.UUID;

public final class GuardJoinListener implements Listener {

    private final GuardManager guardManager;

    public GuardJoinListener(GuardManager guardManager) {
        this.guardManager = guardManager;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        guardManager.snapshots().refreshFromPlayer(player);
        guardManager.scheduleJoinCheck(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        guardManager.snapshots().remove(uuid);
        guardManager.onPlayerQuit(uuid);
    }
}
