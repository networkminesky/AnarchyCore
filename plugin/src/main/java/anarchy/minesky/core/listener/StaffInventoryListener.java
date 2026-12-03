package anarchy.minesky.core.listener;

import anarchy.minesky.core.impl.staffinventory.InvSeeSlots;
import anarchy.minesky.core.impl.staffinventory.StaffInventoryHolder;
import anarchy.minesky.core.impl.staffinventory.StaffInventoryService;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;

public final class StaffInventoryListener implements Listener {

    private final Plugin plugin;
    private final StaffInventoryService staffInventory;

    public StaffInventoryListener(Plugin plugin, StaffInventoryService staffInventory) {
        this.plugin = plugin;
        this.staffInventory = staffInventory;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player viewer)) {
            return;
        }
        if (!(topHolder(event) instanceof StaffInventoryHolder staffHolder)) {
            return;
        }

        if (!staffHolder.editable()) {
            event.setCancelled(true);
            return;
        }

        int rawSlot = event.getRawSlot();
        int topSize = event.getView().getTopInventory().getSize();
        boolean top = rawSlot >= 0 && rawSlot < topSize;

        if (staffHolder.kind() == StaffInventoryHolder.Kind.INV_SEE && top && InvSeeSlots.isDecorative(rawSlot)) {
            event.setCancelled(true);
            return;
        }

        if (isBlockedInteraction(event)) {
            event.setCancelled(true);
            return;
        }

        viewer.getScheduler().run(
                plugin,
                task -> staffInventory.applyGuiChange(viewer, staffHolder, event.getView().getTopInventory()),
                null);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player viewer)) {
            return;
        }
        if (!(topHolder(event) instanceof StaffInventoryHolder staffHolder)) {
            return;
        }
        if (!staffHolder.editable()) {
            event.setCancelled(true);
            return;
        }
        for (int slot : event.getRawSlots()) {
            if (slot < event.getView().getTopInventory().getSize()) {
                if (staffHolder.kind() == StaffInventoryHolder.Kind.INV_SEE && InvSeeSlots.isDecorative(slot)) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
        viewer.getScheduler().run(
                plugin,
                task -> staffInventory.applyGuiChange(viewer, staffHolder, event.getView().getTopInventory()),
                null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player viewer)) {
            return;
        }
        if (!(event.getInventory().getHolder() instanceof StaffInventoryHolder)) {
            return;
        }
        staffInventory.handleInventoryClose(viewer);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        staffInventory.handleTargetLogin(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        staffInventory.handleViewerQuit(event.getPlayer().getUniqueId());
    }

    private static InventoryHolder topHolder(InventoryClickEvent event) {
        return event.getView().getTopInventory().getHolder();
    }

    private static InventoryHolder topHolder(InventoryDragEvent event) {
        return event.getView().getTopInventory().getHolder();
    }

    private static boolean isBlockedInteraction(InventoryClickEvent event) {
        ClickType click = event.getClick();
        if (click == ClickType.NUMBER_KEY || click == ClickType.SWAP_OFFHAND) {
            return true;
        }
        InventoryAction action = event.getAction();
        return action == InventoryAction.HOTBAR_MOVE_AND_READD
                || action == InventoryAction.HOTBAR_SWAP
                || action == InventoryAction.CLONE_STACK;
    }
}