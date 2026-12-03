package anarchy.minesky.core.impl.staffinventory;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

public final class StaffInventoryHolder implements InventoryHolder {

    public enum Kind {
        INV_SEE,
        ENDER_CHEST
    }

    private final Kind kind;
    private final UUID targetUuid;
    private final String targetName;
    private final boolean offline;
    private final boolean editable;
    private Inventory inventory;

    public StaffInventoryHolder(
            Kind kind,
            UUID targetUuid,
            String targetName,
            boolean offline,
            boolean editable) {
        this.kind = kind;
        this.targetUuid = targetUuid;
        this.targetName = targetName;
        this.offline = offline;
        this.editable = editable;
    }

    public Kind kind() {
        return kind;
    }

    public UUID targetUuid() {
        return targetUuid;
    }

    public String targetName() {
        return targetName;
    }

    public boolean offline() {
        return offline;
    }

    public boolean editable() {
        return editable;
    }

    void bind(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}