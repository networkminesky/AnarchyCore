package anarchy.minesky.core.impl.staffinventory;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * Mapeamento do GUI de 54 slots para o inventário vanilla do jogador (0–40).
 */
public final class InvSeeSlots {

    public static final int INVENTORY_SIZE = 54;

  public static final int DECO_START = 36;
    public static final int DECO_END = 44;

    public static final int HELMET = 45;
    public static final int CHESTPLATE = 46;
    public static final int LEGGINGS = 47;
    public static final int BOOTS = 48;
    public static final int OFFHAND = 49;

    public static final int DECO_TAIL_START = 50;
    public static final int INFO_SLOT = 53;

    private static final int PLAYER_HELMET = 39;
    private static final int PLAYER_CHEST = 38;
    private static final int PLAYER_LEGS = 37;
    private static final int PLAYER_BOOTS = 36;
    private static final int PLAYER_OFFHAND = 40;

    private InvSeeSlots() {}

    public static boolean isDecorative(int guiSlot) {
        return (guiSlot >= DECO_START && guiSlot <= DECO_END)
                || (guiSlot >= DECO_TAIL_START && guiSlot <= 52)
                || guiSlot == INFO_SLOT;
    }

    public static int toPlayerSlot(int guiSlot) {
        if (guiSlot >= 0 && guiSlot <= 26) {
            return guiSlot + 9;
        }
        if (guiSlot >= 27 && guiSlot <= 35) {
            return guiSlot - 27;
        }
        return switch (guiSlot) {
            case HELMET -> PLAYER_HELMET;
            case CHESTPLATE -> PLAYER_CHEST;
            case LEGGINGS -> PLAYER_LEGS;
            case BOOTS -> PLAYER_BOOTS;
            case OFFHAND -> PLAYER_OFFHAND;
            default -> -1;
        };
    }

    public static int fromPlayerSlot(int playerSlot) {
        if (playerSlot >= 9 && playerSlot <= 35) {
            return playerSlot - 9;
        }
        if (playerSlot >= 0 && playerSlot <= 8) {
            return playerSlot + 27;
        }
        return switch (playerSlot) {
            case PLAYER_HELMET -> HELMET;
            case PLAYER_CHEST -> CHESTPLATE;
            case PLAYER_LEGS -> LEGGINGS;
            case PLAYER_BOOTS -> BOOTS;
            case PLAYER_OFFHAND -> OFFHAND;
            default -> -1;
        };
    }

    public static ItemStack decorativeGlass() {
        return new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
    }
}