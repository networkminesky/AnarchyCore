package anarchy.minesky.core.impl.guard.fog;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cache thread-safe de opacidade por seção de chunk.
 *
 * <p>As seções são preenchidas e atualizadas exclusivamente na região dona
 * (eventos de chunk/bloco ou {@code RegionScheduler}). O raycast DDA do Fog
 * apenas lê arrays imutáveis publicados via {@link ConcurrentHashMap}; nunca
 * toca no mundo real.</p>
 */
final class FogOcclusionCache {

    private record ChunkKey(UUID worldId, int chunkX, int chunkZ) {}

    private record SectionKey(UUID worldId, int chunkX, int chunkZ, int sectionY) {}

    private record BlockKey(int x, int y, int z) {}

    private static final class ChunkOcclusion {
        private final ConcurrentHashMap<Integer, long[]> sections = new ConcurrentHashMap<>();
    }

    private final Plugin plugin;
    private final Map<ChunkKey, ChunkOcclusion> chunks = new ConcurrentHashMap<>();
    private final Set<SectionKey> pendingSections = ConcurrentHashMap.newKeySet();
    private final Map<ChunkKey, Set<BlockKey>> pendingBlockUpdates = new ConcurrentHashMap<>();
    private final Set<ChunkKey> scheduledFlushes = ConcurrentHashMap.newKeySet();
    private final AtomicLong generation = new AtomicLong();

    FogOcclusionCache(Plugin plugin) {
        this.plugin = plugin;
    }

    void registerChunk(org.bukkit.Chunk chunk) {
        if (chunk == null) {
            return;
        }
        chunks.put(key(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()), new ChunkOcclusion());
    }

    void unregisterChunk(org.bukkit.Chunk chunk) {
        if (chunk == null) {
            return;
        }
        ChunkKey key = key(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        chunks.remove(key);
        pendingBlockUpdates.remove(key);
        pendingSections.removeIf(section ->
                section.worldId().equals(key.worldId())
                        && section.chunkX() == key.chunkX()
                        && section.chunkZ() == key.chunkZ());
    }

    void updateBlock(Block block) {
        if (block == null) {
            return;
        }
        World world = block.getWorld();
        ChunkKey key = key(world.getUID(), block.getX() >> 4, block.getZ() >> 4);
        pendingBlockUpdates
                .computeIfAbsent(key, ignored -> ConcurrentHashMap.newKeySet())
                .add(new BlockKey(block.getX(), block.getY(), block.getZ()));
        if (!scheduledFlushes.add(key)) {
            return;
        }
        try {
            // BlockBreak/Place podem disparar antes da mutação; lê o estado final 1 tick depois.
            long expectedGeneration = generation.get();
            Bukkit.getRegionScheduler().runDelayed(plugin, world, key.chunkX(), key.chunkZ(), task -> {
                flushBlockUpdates(world, key, expectedGeneration);
            }, 1L);
        } catch (Throwable error) {
            scheduledFlushes.remove(key);
        }
    }

    private void flushBlockUpdates(World world, ChunkKey key, long expectedGeneration) {
        if (generation.get() != expectedGeneration) {
            scheduledFlushes.remove(key);
            return;
        }
        try {
            while (true) {
                Set<BlockKey> pending = pendingBlockUpdates.remove(key);
                if (pending == null || pending.isEmpty()) {
                    return;
                }
                for (BlockKey position : pending) {
                    updateImmediate(world, key, position, expectedGeneration);
                }
            }
        } finally {
            scheduledFlushes.remove(key);
            if (pendingBlockUpdates.containsKey(key) && scheduledFlushes.add(key)) {
                try {
                    Bukkit.getRegionScheduler().runDelayed(plugin, world, key.chunkX(), key.chunkZ(),
                            task -> flushBlockUpdates(world, key, expectedGeneration), 1L);
                } catch (Throwable error) {
                    scheduledFlushes.remove(key);
                }
            }
        }
    }

    private void updateImmediate(World world, ChunkKey key, BlockKey position, long expectedGeneration) {
        if (generation.get() != expectedGeneration) {
            return;
        }
        if (!world.isChunkLoaded(key.chunkX(), key.chunkZ())) {
            return;
        }
        ChunkOcclusion chunk = chunks.computeIfAbsent(key, ignored -> new ChunkOcclusion());
        int sectionY = position.y() >> 4;
        long[] current = chunk.sections.get(sectionY);
        if (current == null) {
            requestSection(world, key, sectionY);
            return;
        }
        Block block = world.getBlockAt(position.x(), position.y(), position.z());
        boolean opaque = isOpaque(block.getType());
        int localX = position.x() & 15;
        int localY = position.y() & 15;
        int localZ = position.z() & 15;
        int bit = (localY << 8) | (localZ << 4) | localX;
        int word = bit >> 6;
        long mask = 1L << (bit & 63);
        chunk.sections.compute(sectionY, (ignored, old) -> {
            long[] copy = old != null ? old.clone() : new long[64];
            if (opaque) {
                copy[word] |= mask;
            } else {
                copy[word] &= ~mask;
            }
            return copy;
        });
    }

    /**
     * @return {@code TRUE} opaco, {@code FALSE} livre, {@code null} seção ainda não preenchida
     */
    Boolean isOpaque(World world, int x, int y, int z) {
        if (world == null) {
            return null;
        }
        if (y < world.getMinHeight() || y > world.getMaxHeight() - 1) {
            return Boolean.FALSE;
        }
        ChunkKey key = key(world.getUID(), x >> 4, z >> 4);
        ChunkOcclusion chunk = chunks.computeIfAbsent(key, ignored -> new ChunkOcclusion());
        int sectionY = y >> 4;
        long[] bits = chunk.sections.get(sectionY);
        if (bits == null) {
            requestSection(world, key, sectionY);
            return null;
        }
        int bit = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
        return (bits[bit >> 6] & (1L << (bit & 63))) != 0L;
    }

    void clear() {
        generation.incrementAndGet();
        chunks.clear();
        pendingSections.clear();
        pendingBlockUpdates.clear();
        scheduledFlushes.clear();
    }

    String stats() {
        int sections = 0;
        for (ChunkOcclusion chunk : chunks.values()) {
            sections += chunk.sections.size();
        }
        int pendingBlocks = 0;
        for (Set<BlockKey> pending : pendingBlockUpdates.values()) {
            pendingBlocks += pending.size();
        }
        return "chunks=" + chunks.size()
                + " sections=" + sections
                + " pendingSections=" + pendingSections.size()
                + " pendingBlocks=" + pendingBlocks
                + " flushes=" + scheduledFlushes.size();
    }

    void warm(World world, int x, int y, int z) {
        if (world == null) {
            return;
        }
        ChunkKey key = key(world.getUID(), x >> 4, z >> 4);
        chunks.computeIfAbsent(key, ignored -> new ChunkOcclusion());
        requestSection(world, key, y >> 4);
    }

    private void requestSection(World world, ChunkKey key, int sectionY) {
        SectionKey section = new SectionKey(key.worldId(), key.chunkX(), key.chunkZ(), sectionY);
        if (!pendingSections.add(section)) {
            return;
        }
        ChunkOcclusion expectedChunk = chunks.get(key);
        try {
            long expectedGeneration = generation.get();
            Bukkit.getRegionScheduler().execute(plugin, world, key.chunkX(), key.chunkZ(), () -> {
                try {
                    buildSection(world, key, sectionY, expectedGeneration, expectedChunk);
                } finally {
                    pendingSections.remove(section);
                }
            });
        } catch (Throwable error) {
            pendingSections.remove(section);
        }
    }

    private void buildSection(
            World world,
            ChunkKey key,
            int sectionY,
            long expectedGeneration,
            ChunkOcclusion expectedChunk) {
        if (generation.get() != expectedGeneration) {
            return;
        }
        if (!plugin.isEnabled() || !world.isChunkLoaded(key.chunkX(), key.chunkZ())) {
            return;
        }
        int baseY = sectionY << 4;
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight() - 1;
        long[] bits = new long[64];
        org.bukkit.Chunk chunk = world.getChunkAt(key.chunkX(), key.chunkZ());
        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                for (int localY = 0; localY < 16; localY++) {
                    int y = baseY + localY;
                    if (y < minY || y > maxY) {
                        continue;
                    }
                    Material type = chunk.getBlock(localX, y, localZ).getType();
                    if (!isOpaque(type)) {
                        continue;
                    }
                    int bit = (localY << 8) | (localZ << 4) | localX;
                    bits[bit >> 6] |= 1L << (bit & 63);
                }
            }
        }
        ChunkOcclusion chunkCache = chunks.get(key);
        if (chunkCache != null && chunkCache == expectedChunk) {
            chunkCache.sections.put(sectionY, bits);
        }
    }

    /**
     * Critério de oclusão para Fog of War: blocos parcialmente transparentes
     * (vidro, folhas, grades, cercas, água, lajes/escadas etc.) não escondem
     * o jogador como uma parede sólida.
     */
    static boolean isOpaque(Material type) {
        if (type == null || type.isAir() || !type.isSolid() || !type.isOccluding()) {
            return false;
        }
        String name = type.name();
        if (name.contains("WATER") || name.contains("LAVA") || name.contains("LEAVES")
                || name.contains("GLASS") || name.endsWith("_PANE")
                || name.contains("FENCE") || name.equals("IRON_BARS") || name.contains("GRATE")
                || name.endsWith("_SLAB") || name.endsWith("_STAIRS")
                || name.contains("CARPET") || name.equals("SNOW")
                || name.equals("SCAFFOLDING") || name.equals("LADDER")
                || name.equals("BARRIER") || name.equals("LIGHT") || name.equals("STRUCTURE_VOID")
                || name.contains("PORTAL") || name.equals("SPAWNER")
                || name.equals("SLIME_BLOCK") || name.equals("HONEY_BLOCK")
                || name.equals("POWDER_SNOW") || name.equals("TRIPWIRE") || name.equals("TRIPWIRE_HOOK")
                || name.contains("VINE") || name.equals("COBWEB") || name.contains("TORCH")
                || name.endsWith("_DOOR") || name.endsWith("_TRAPDOOR")
                || name.endsWith("_RAIL") || name.endsWith("_SIGN") || name.endsWith("_BANNER")
                || name.endsWith("_BUTTON") || name.equals("LEVER")
                || name.endsWith("_PRESSURE_PLATE") || name.contains("FLOWER")
                || name.endsWith("_SAPLING") || name.contains("MUSHROOM")
                || name.equals("SHORT_GRASS") || name.equals("TALL_GRASS")
                || name.equals("FERN") || name.equals("LARGE_FERN")
                || name.contains("CACTUS") || name.equals("ICE") || name.equals("FROSTED_ICE")) {
            return false;
        }
        return true;
    }

    private static ChunkKey key(UUID worldId, int chunkX, int chunkZ) {
        return new ChunkKey(worldId, chunkX, chunkZ);
    }
}
