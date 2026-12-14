package anarchy.minesky.core.impl.guard;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

public final class GuardJoinListener implements Listener {

    private final GuardManager guardManager;

    public GuardJoinListener(GuardManager guardManager) {
        this.guardManager = guardManager;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        guardManager.scheduleJoinCheck(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        guardManager.onPlayerQuit(player);
        guardManager.snapshots().removeTransient(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        guardManager.runOnPlayer(player, () -> guardManager.onPlayerChangedWorld(player));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        guardManager.runOnPlayer(player, () -> guardManager.onPlayerRespawn(player));
    }
}
