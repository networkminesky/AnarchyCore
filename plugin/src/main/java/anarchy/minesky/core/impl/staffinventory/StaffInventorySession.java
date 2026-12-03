package anarchy.minesky.core.impl.staffinventory;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

public final class StaffInventorySession {

    private final UUID viewerId;
    private final UUID targetId;
    private final StaffInventoryHolder.Kind kind;
    private final boolean offline;
    private final boolean editable;
    private volatile boolean invalidated;
    private volatile boolean dirty;

    private ItemStack[] playerInventory;
    private ItemStack[] enderChest;

    public StaffInventorySession(
            UUID viewerId,
            UUID targetId,
            StaffInventoryHolder.Kind kind,
            boolean offline,
            boolean editable) {
        this.viewerId = viewerId;
        this.targetId = targetId;
        this.kind = kind;
        this.offline = offline;
        this.editable = editable;
    }

    public UUID viewerId() {
        return viewerId;
    }

    public UUID targetId() {
        return targetId;
    }

    public StaffInventoryHolder.Kind kind() {
        return kind;
    }

    public boolean offline() {
        return offline;
    }

    public boolean editable() {
        return editable;
    }

    public boolean invalidated() {
        return invalidated;
    }

    public void invalidate() {
        this.invalidated = true;
    }

    public boolean dirty() {
        return dirty;
    }

    public void markDirty() {
        this.dirty = true;
    }

    public ItemStack[] playerInventory() {
        return playerInventory;
    }

    public void setPlayerInventory(ItemStack[] playerInventory) {
        this.playerInventory = cloneArray(playerInventory);
    }

    public ItemStack[] enderChest() {
        return enderChest;
    }

    public void setEnderChest(ItemStack[] enderChest) {
        this.enderChest = cloneArray(enderChest);
    }

    public void syncFromGui(ItemStack[] guiContents, StaffInventoryHolder.Kind kind) {
        if (kind == StaffInventoryHolder.Kind.INV_SEE) {
            ItemStack[] inv = playerInventory == null
                    ? new ItemStack[41]
                    : playerInventory.clone();
            for (int guiSlot = 0; guiSlot < InvSeeSlots.INVENTORY_SIZE; guiSlot++) {
                if (InvSeeSlots.isDecorative(guiSlot)) {
                    continue;
                }
                int playerSlot = InvSeeSlots.toPlayerSlot(guiSlot);
                if (playerSlot < 0) {
                    continue;
                }
                ItemStack stack = guiContents[guiSlot];
                inv[playerSlot] = stack == null || stack.isEmpty() ? null : stack.clone();
            }
            playerInventory = inv;
        } else {
            ItemStack[] ender = new ItemStack[27];
            for (int i = 0; i < 27; i++) {
                ItemStack stack = guiContents[i];
                ender[i] = stack == null || stack.isEmpty() ? null : stack.clone();
            }
            enderChest = ender;
        }
        dirty = true;
    }

    public void applyToGui(ItemStack[] guiContents) {
        if (kind == StaffInventoryHolder.Kind.INV_SEE && playerInventory != null) {
            fillInvSeeGui(guiContents, playerInventory);
        } else if (kind == StaffInventoryHolder.Kind.ENDER_CHEST && enderChest != null) {
            for (int i = 0; i < 27; i++) {
                guiContents[i] = clone(enderChest[i]);
            }
        }
    }

    public static void fillInvSeeGui(ItemStack[] gui, ItemStack[] playerInv) {
        for (int guiSlot = 0; guiSlot < InvSeeSlots.INVENTORY_SIZE; guiSlot++) {
            if (InvSeeSlots.isDecorative(guiSlot)) {
                gui[guiSlot] = InvSeeSlots.decorativeGlass();
                continue;
            }
            int playerSlot = InvSeeSlots.toPlayerSlot(guiSlot);
            gui[guiSlot] = playerSlot >= 0 && playerSlot < playerInv.length
                    ? clone(playerInv[playerSlot])
                    : null;
        }
    }

    public void pullOnlineInventory(Player target) {
        ItemStack[] inv = new ItemStack[41];
        for (int slot = 0; slot < 41; slot++) {
            inv[slot] = clone(target.getInventory().getItem(slot));
        }
        playerInventory = inv;
    }

    public void pushOnlineInventory(Player target) {
        if (playerInventory == null) {
            return;
        }
        for (int slot = 0; slot < 41; slot++) {
            target.getInventory().setItem(slot, clone(playerInventory[slot]));
        }
    }

    public void pullOnlineEnder(Player target) {
        ItemStack[] ender = new ItemStack[27];
        var chest = target.getEnderChest();
        for (int i = 0; i < 27; i++) {
            ender[i] = clone(chest.getItem(i));
        }
        enderChest = ender;
    }

    public void pushOnlineEnder(Player target) {
        if (enderChest == null) {
            return;
        }
        var chest = target.getEnderChest();
        for (int i = 0; i < 27; i++) {
            chest.setItem(i, clone(enderChest[i]));
        }
    }

    private static ItemStack @org.jetbrains.annotations.Nullable [] cloneArray(ItemStack @org.jetbrains.annotations.Nullable [] source) {
        if (source == null) {
            return null;
        }
        ItemStack[] copy = new ItemStack[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = clone(source[i]);
        }
        return copy;
    }

    private static ItemStack clone(ItemStack stack) {
        return stack == null || stack.isEmpty() ? null : stack.clone();
    }
}