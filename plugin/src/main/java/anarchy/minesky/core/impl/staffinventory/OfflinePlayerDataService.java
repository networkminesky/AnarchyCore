package anarchy.minesky.core.impl.staffinventory;

import com.mojang.serialization.DynamicOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.UUID;

/**
 * Leitura/escrita assíncrona de {@code playerdata/<uuid>.dat} (Folia/Paper 26.3).
 * Inventário principal, equipamento (armadura/offhand) e enderchest.
 */
public final class OfflinePlayerDataService {

    private static final int PLAYER_INVENTORY_SLOTS = 41;
    private static final int ENDER_CHEST_SLOTS = 27;

    public record PlayerDataFile(
            org.bukkit.inventory.ItemStack[] inventory,
            org.bukkit.inventory.ItemStack[] enderChest) {
    }

    private final Plugin plugin;
    private final PlayerDataFileLocator locator;

    public OfflinePlayerDataService(Plugin plugin, PlayerDataFileLocator locator) {
        this.plugin = plugin;
        this.locator = locator;
    }

    public boolean hasPlayerDataFile(UUID uuid) {
        return locator.exists(uuid);
    }

    public PlayerDataFile load(UUID uuid) throws IOException {
        File file = locator.locate(uuid);
        if (file == null) {
            throw new IOException("Arquivo playerdata inexistente para " + uuid);
        }

        HolderLookup.Provider registries = registryAccess();
        CompoundTag root = NbtIo.readCompressed(file.toPath(), NbtAccounter.unlimitedHeap());

        org.bukkit.inventory.ItemStack[] inventory = new org.bukkit.inventory.ItemStack[PLAYER_INVENTORY_SLOTS];
        readInventoryList(root, registries, inventory);
        readEquipment(root, registries, inventory);

        org.bukkit.inventory.ItemStack[] ender = new org.bukkit.inventory.ItemStack[ENDER_CHEST_SLOTS];
        ListTag enderTag = root.getList("EnderItems").orElse(new ListTag());
        readItemList(enderTag, registries, ender, ENDER_CHEST_SLOTS);

        return new PlayerDataFile(inventory, ender);
    }

    public void save(UUID uuid, PlayerDataFile data) throws IOException {
        File file = locator.locate(uuid);
        if (file == null || !file.isFile()) {
            throw new IOException("Arquivo playerdata inexistente para " + uuid);
        }

        HolderLookup.Provider registries = registryAccess();
        CompoundTag root = NbtIo.readCompressed(file.toPath(), NbtAccounter.unlimitedHeap());

        writeInventoryList(root, registries, data.inventory());
        writeEquipment(root, registries, data.inventory());
        writeEnderItems(root, registries, data.enderChest());

        Path temp = file.toPath().resolveSibling(file.getName() + ".ac-tmp");
        NbtIo.writeCompressed(root, temp);
        Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static HolderLookup.Provider registryAccess() {
        CraftServer craft = (CraftServer) Bukkit.getServer();
        return craft.getServer().registryAccess();
    }

    private static DynamicOps<Tag> nbtOps(HolderLookup.Provider registries) {
        return registries.createSerializationContext(NbtOps.INSTANCE);
    }

    private static void readInventoryList(
            CompoundTag root,
            HolderLookup.Provider registries,
            org.bukkit.inventory.ItemStack[] target) {
        ListTag list = root.getList("Inventory").orElse(new ListTag());
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag entry)) {
                continue;
            }
            int slot = entry.getByte("Slot").orElse((byte) -1);
            if (slot < 0 || slot >= target.length) {
                continue;
            }
            if (slot >= 36 && slot <= 40) {
                continue;
            }
            ItemStack nms = decodeItem(registries, entry);
            if (!nms.isEmpty()) {
                target[slot] = CraftItemStack.asBukkitCopy(nms);
            }
        }
    }

    private static void readEquipment(
            CompoundTag root,
            HolderLookup.Provider registries,
            org.bukkit.inventory.ItemStack[] target) {
        Optional<CompoundTag> equipment = root.getCompound("equipment");
        if (equipment.isEmpty()) {
            return;
        }
        CompoundTag eq = equipment.get();
        putEquipmentPiece(eq, "head", 39, registries, target);
        putEquipmentPiece(eq, "chest", 38, registries, target);
        putEquipmentPiece(eq, "legs", 37, registries, target);
        putEquipmentPiece(eq, "feet", 36, registries, target);
        putEquipmentPiece(eq, "offhand", 40, registries, target);
    }

    private static void putEquipmentPiece(
            CompoundTag eq,
            String key,
            int slot,
            HolderLookup.Provider registries,
            org.bukkit.inventory.ItemStack[] target) {
        Optional<CompoundTag> piece = eq.getCompound(key);
        if (piece.isEmpty()) {
            return;
        }
        ItemStack nms = decodeItem(registries, piece.get());
        if (!nms.isEmpty()) {
            target[slot] = CraftItemStack.asBukkitCopy(nms);
        }
    }

    private static void readItemList(
            ListTag list,
            HolderLookup.Provider registries,
            org.bukkit.inventory.ItemStack[] target,
            int maxSlots) {
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag entry)) {
                continue;
            }
            int slot = entry.getByte("Slot").orElse((byte) -1);
            if (slot < 0 || slot >= maxSlots) {
                continue;
            }
            ItemStack nms = decodeItem(registries, entry);
            if (!nms.isEmpty()) {
                target[slot] = CraftItemStack.asBukkitCopy(nms);
            }
        }
    }

    private static ItemStack decodeItem(HolderLookup.Provider registries, CompoundTag tag) {
        return ItemStack.CODEC.parse(nbtOps(registries), tag)
                .resultOrPartial(message -> Bukkit.getLogger().warning("[OfflinePlayerData] " + message))
                .orElse(ItemStack.EMPTY);
    }

    private static void writeInventoryList(
            CompoundTag root,
            HolderLookup.Provider registries,
            org.bukkit.inventory.ItemStack[] source) {
        ListTag list = new ListTag();
        for (int slot = 0; slot < source.length; slot++) {
            if (slot >= 36) {
                continue;
            }
            org.bukkit.inventory.ItemStack bukkit = source[slot];
            if (bukkit == null || bukkit.isEmpty()) {
                continue;
            }
            CompoundTag entry = encodeItem(registries, bukkit);
            entry.putByte("Slot", (byte) slot);
            list.add(entry);
        }
        root.put("Inventory", list);
    }

    private static void writeEquipment(
            CompoundTag root,
            HolderLookup.Provider registries,
            org.bukkit.inventory.ItemStack[] source) {
        CompoundTag eq = new CompoundTag();
        writeEquipmentPiece(eq, "head", source[39], registries);
        writeEquipmentPiece(eq, "chest", source[38], registries);
        writeEquipmentPiece(eq, "legs", source[37], registries);
        writeEquipmentPiece(eq, "feet", source[36], registries);
        writeEquipmentPiece(eq, "offhand", source[40], registries);
        root.put("equipment", eq);
    }

    private static void writeEquipmentPiece(
            CompoundTag eq,
            String key,
            org.bukkit.inventory.ItemStack stack,
            HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) {
            eq.remove(key);
            return;
        }
        eq.put(key, encodeItem(registries, stack));
    }

    private static void writeEnderItems(
            CompoundTag root,
            HolderLookup.Provider registries,
            org.bukkit.inventory.ItemStack[] ender) {
        ListTag list = new ListTag();
        for (int slot = 0; slot < ender.length; slot++) {
            org.bukkit.inventory.ItemStack bukkit = ender[slot];
            if (bukkit == null || bukkit.isEmpty()) {
                continue;
            }
            CompoundTag entry = encodeItem(registries, bukkit);
            entry.putByte("Slot", (byte) slot);
            list.add(entry);
        }
        root.put("EnderItems", list);
    }

    private static CompoundTag encodeItem(HolderLookup.Provider registries, org.bukkit.inventory.ItemStack bukkit) {
        ItemStack nms = CraftItemStack.asNMSCopy(bukkit);
        Tag encoded = ItemStack.CODEC.encodeStart(nbtOps(registries), nms)
                .getOrThrow(error -> new IllegalStateException("Falha ao serializar item: " + error));
        if (!(encoded instanceof CompoundTag compound)) {
            throw new IllegalStateException("Item serializado não é CompoundTag");
        }
        return compound;
    }
}