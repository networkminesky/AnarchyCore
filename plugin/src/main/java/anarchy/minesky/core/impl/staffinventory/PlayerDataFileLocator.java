package anarchy.minesky.core.impl.staffinventory;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Localiza {@code <uuid>.dat} (26.3: {@code players/data/}; legado: {@code playerdata/}).
 */
public final class PlayerDataFileLocator {

    private final Plugin plugin;
    private volatile List<File> cachedPlayerDataDirs;

    public PlayerDataFileLocator(Plugin plugin) {
        this.plugin = plugin;
    }

    public @Nullable File locate(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        String fileName = uuid + ".dat";
        for (File dir : playerDataDirectories()) {
            File candidate = new File(dir, fileName);
            if (candidate.isFile()) {
                return candidate;
            }
        }
        logMissing(uuid);
        return null;
    }

    public boolean exists(UUID uuid) {
        return locate(uuid) != null;
    }

    public long lastModified(UUID uuid) {
        File file = locate(uuid);
        return file == null ? 0L : file.lastModified();
    }

    public List<File> playerDataDirectories() {
        List<File> dirs = cachedPlayerDataDirs;
        if (dirs != null) {
            return dirs;
        }
        dirs = discoverDirectories();
        cachedPlayerDataDirs = dirs;
        return dirs;
    }

    public void invalidateCache() {
        cachedPlayerDataDirs = null;
    }

    private List<File> discoverDirectories() {
        Set<File> unique = new LinkedHashSet<>();
        tryNmsDirectory(unique);

        File container = Bukkit.getWorldContainer();
        for (World world : Bukkit.getWorlds()) {
            appendStandardPaths(unique, world.getWorldFolder());
            appendStandardPaths(unique, new File(container, world.getName()));
        }

        File[] siblings = container.listFiles(File::isDirectory);
        if (siblings != null) {
            for (File folder : siblings) {
                appendStandardPaths(unique, folder);
            }
        }

        return List.copyOf(unique);
    }

    private static void tryNmsDirectory(Set<File> sink) {
        if (!(Bukkit.getServer() instanceof CraftServer craft)) {
            return;
        }
        MinecraftServer server = craft.getServer();
        try {
            Path path = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
            File dir = path.toFile();
            if (dir.isDirectory()) {
                sink.add(dir.getAbsoluteFile());
            }
        } catch (Exception ignored) {
        }
    }

    private static void appendStandardPaths(Set<File> sink, File worldFolder) {
        if (worldFolder == null || !worldFolder.isDirectory()) {
            return;
        }
        File modern = new File(worldFolder, "players/data");
        if (modern.isDirectory()) {
            sink.add(modern.getAbsoluteFile());
        }
        File legacy = new File(worldFolder, "playerdata");
        if (legacy.isDirectory()) {
            sink.add(legacy.getAbsoluteFile());
        }
    }

    private void logMissing(UUID uuid) {
        Logger logger = plugin.getLogger();
        StringBuilder paths = new StringBuilder();
        for (File dir : playerDataDirectories()) {
            if (!paths.isEmpty()) {
                paths.append("; ");
            }
            paths.append(new File(dir, uuid + ".dat").getAbsolutePath());
        }
        logger.info("[OfflinePlayerData] .dat ausente para " + uuid + " — testado: " + paths);
    }
}