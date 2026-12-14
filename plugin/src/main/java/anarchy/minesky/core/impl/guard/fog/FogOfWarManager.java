package anarchy.minesky.core.impl.guard.fog;

import anarchy.minesky.core.impl.locator.LocatorManager;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import com.destroystokyo.paper.ClientOption;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

public final class FogOfWarManager {

    private record EquipmentCache(long fingerprint, List<ItemStack> items) {}

    private final Plugin plugin;
    private final FogSettings settings;
    private final LocatorManager locator;
    private final FogOcclusionCache occlusion;
    private final Map<UUID, FogSnapshot> snapshots = new ConcurrentHashMap<>();
    private final Map<UUID, EquipmentCache> equipmentCache = new ConcurrentHashMap<>();
    private final Map<PairKey, FogPairState> pairs = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Integer>> hidden = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> tasks = new ConcurrentHashMap<>();
    private final Set<PairKey> tagHold = ConcurrentHashMap.newKeySet();
    private final Map<PairKey, Integer> tagEpoch = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Integer>> floatingTagIds = new ConcurrentHashMap<>();
    private final AtomicInteger hiddenCount = new AtomicInteger();
    private final FogNametagIntegration tagsNone = FogNametagIntegration.NONE;
    private volatile FogNametagIntegration tags = tagsNone;
    private volatile boolean tagsAttached;
    private volatile boolean running;
    private volatile boolean stopping;
    private FogPacketListener packetListener;
    /**
     * Watchdog global (Folia): re-despacha a checagem de tracking para a região
     * dona de cada jogador. É o que reata o Fog quando a task do
     * {@code EntityScheduler} morre na troca de mundo/respawn (região aposentada).
     */
    private volatile ScheduledTask watchdog;

    public FogOfWarManager(Plugin plugin, FogSettings settings, LocatorManager locator) {
        this.plugin = plugin;
        this.settings = settings;
        this.locator = locator;
        this.occlusion = new FogOcclusionCache(plugin);
    }

    public FogSettings settings() {
        return settings;
    }

    public void start() {
        if (running) {
            return;
        }
        if (!settings.enabled()) {
            plugin.getLogger().info("[AnarchyGuard] Fog of War desativado: fog-of-war.enabled=false no guard.yml.");
            return;
        }
        if (PacketEvents.getAPI() == null) {
            plugin.getLogger().warning("[AnarchyGuard] Fog of War indisponível: PacketEvents não está presente.");
            return;
        }
        // Estado de sessão sempre limpo antes de registrar o listener.
        hidden.clear();
        hiddenCount.set(0);
        pairs.clear();
        snapshots.clear();
        equipmentCache.clear();
        tagHold.clear();
        tagEpoch.clear();
        floatingTagIds.clear();
        stopping = false;
        running = true;
        packetListener = new FogPacketListener(this);
        PacketEvents.getAPI().getEventManager().registerListener(packetListener);
        startWatchdog();
        attachTags();
        for (Player player : Bukkit.getOnlinePlayers()) {
            track(player);
        }
        plugin.getLogger().info("[AnarchyGuard] Fog of War ativo (" + settings.strategy()
                + ", mundos desativados=" + settings.disabledWorlds() + ").");
    }

    public void reload() {
        stopInternal(true, true);
        settings.reload();
        start();
    }

    /**
     * Shutdown: nunca agenda nada em scheduler do Folia; apenas limpa estado e
     * desregistra o listener. Chamado no {@code onDisable}.
     */
    public void stop() {
        stopInternal(false, false);
    }

    private void stopInternal(boolean reveal, boolean refreshTags) {
        stopping = true;
        stopWatchdog();
        if (!running && !reveal) {
            // Ainda faz a limpeza defensiva de um estado parcial.
            hidden.clear();
            hiddenCount.set(0);
            pairs.clear();
            snapshots.clear();
            equipmentCache.clear();
            tagHold.clear();
            tagEpoch.clear();
            floatingTagIds.clear();
            tasks.clear();
            occlusion.clear();
            stopping = false;
            return;
        }
        if (packetListener != null && PacketEvents.getAPI() != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            packetListener = null;
        }
        for (ScheduledTask task : tasks.values()) {
            task.cancel();
        }
        tasks.clear();
        if (reveal) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                revealAll(player);
            }
        }
        running = false;
        for (Player player : Bukkit.getOnlinePlayers()) {
            clearObserver(player);
        }
        snapshots.clear();
        equipmentCache.clear();
        pairs.clear();
        hidden.clear();
        hiddenCount.set(0);
        tagHold.clear();
        tagEpoch.clear();
        floatingTagIds.clear();
        detachTags(refreshTags);
        occlusion.clear();
        stopping = false;
    }

    // ------------------------------------------------------------------
    // Watchdog de tracking (Folia)
    // ------------------------------------------------------------------

    private void startWatchdog() {
        stopWatchdog();
        try {
            watchdog = Bukkit.getGlobalRegionScheduler().runAtFixedRate(
                    plugin, task -> watchdogTick(), 20L, 20L);
        } catch (RuntimeException error) {
            plugin.getLogger().log(Level.WARNING, "[AnarchyGuard] Não foi possível iniciar o watchdog do Fog", error);
        }
    }

    private void stopWatchdog() {
        ScheduledTask current = watchdog;
        watchdog = null;
        if (current != null) {
            current.cancel();
        }
    }

    /**
     * Roda no GlobalRegionScheduler. Só lê estruturas concorrentes e despacha a
     * checagem para a região dona de cada jogador (nunca acessa Player/mundo aqui).
     */
    private void watchdogTick() {
        if (!running || stopping || !settings.enabled()) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                player.getScheduler().run(plugin, task -> checkTracking(player), null);
            } catch (RuntimeException error) {
                // Entidade aposentada durante troca de mundo: a próxima passada resolve.
            }
        }
    }

    /** Executa na thread da região do jogador. */
    private void checkTracking(Player player) {
        if (!running || stopping || !player.isOnline()) {
            return;
        }
        UUID id = player.getUniqueId();
        String worldName = player.getWorld().getName();
        if (settings.worldDisabled(worldName)) {
            // Mundo sem Fog: não deve existir task nem snapshot velho.
            ScheduledTask stale = tasks.remove(id);
            if (stale != null) {
                stale.cancel();
            }
            snapshots.remove(id);
            equipmentCache.remove(id);
            revealAll(player);
            return;
        }
        ScheduledTask task = tasks.get(id);
        FogSnapshot snapshot = snapshots.get(id);
        boolean staleWorld = snapshot == null || snapshot.worldId() == null
                || !snapshot.worldId().equals(player.getWorld().getUID());
        if (staleWorld) {
            // Snapshot/task presos no mundo antigo: limpa pares e reata no mundo ativo.
            forget(player);
            trackOwned(player);
            return;
        }
        if (task == null || task.isCancelled()) {
            trackOwned(player);
        }
    }

    /**
     * Troca de mundo/respawn no Folia aposenta a entidade: a task antiga morre e
     * o {@code EntityScheduler} pode recusar novas tasks por alguns ticks. Aqui a
     * gente limpa o estado e tenta reatar com backoff curto; o watchdog é a rede
     * de segurança final.
     */
    public void onWorldChange(Player player) {
        if (player == null) {
            return;
        }
        runOnPlayer(player, () -> {
            forget(player);
            scheduleRetrack(player, 0);
        });
    }

    public void onRespawn(Player player) {
        if (player == null) {
            return;
        }
        runOnPlayer(player, () -> {
            forget(player);
            scheduleRetrack(player, 0);
        });
    }

    /** Executa na região dona; se a entidade já foi aposentada, o watchdog reata. */
    private void runOnPlayer(Player player, Runnable action) {
        try {
            player.getScheduler().run(plugin, task -> {
                if (running && !stopping && player.isOnline()) {
                    action.run();
                }
            }, null);
        } catch (RuntimeException ignored) {
            // Entidade aposentada durante a transição: watchdog cobre.
        }
    }

    private void scheduleRetrack(Player player, int attempt) {
        if (!running || stopping || attempt > 20 || !player.isOnline()) {
            return;
        }
        try {
            player.getScheduler().runDelayed(plugin, task -> {
                if (!running || stopping || !player.isOnline()) {
                    return;
                }
                if (settings.worldDisabled(player.getWorld().getName())) {
                    forget(player);
                    return;
                }
                trackOwned(player);
                ScheduledTask current = tasks.get(player.getUniqueId());
                if (current == null || current.isCancelled()) {
                    scheduleRetrack(player, attempt + 1);
                }
            }, null, 2L + Math.min(attempt, 10));
        } catch (RuntimeException error) {
            // Entidade aposentada: o watchdog reata na próxima passada.
        }
    }

    public void attachTags() {
        if (tagsAttached || !running || !settings.enabled()) {
            return;
        }
        FogNametagIntegration opened = FogNametagIntegration.open(plugin, this);
        if (opened == tagsNone) {
            return;
        }
        tags = opened;
        tags.start();
        tagsAttached = true;
    }

    public void detachTags() {
        detachTags(false);
    }

    private void detachTags(boolean refresh) {
        FogNametagIntegration current = tags;
        if (current != tagsNone) {
            if (refresh && plugin.isEnabled()) {
                current.refreshAll(Bukkit.getOnlinePlayers());
            }
            current.stop();
        }
        tags = tagsNone;
        tagsAttached = false;
        tagHold.clear();
        tagEpoch.clear();
    }

    public void handleChunkLoad(org.bukkit.Chunk chunk) {
        if (running && !stopping && settings.enabled() && !settings.worldDisabled(chunk.getWorld().getName())) {
            occlusion.registerChunk(chunk);
        }
    }

    public void handleChunkUnload(org.bukkit.Chunk chunk) {
        occlusion.unregisterChunk(chunk);
    }

    public void handleBlockChange(Block block) {
        if (running && !stopping && settings.enabled() && !settings.worldDisabled(block.getWorld().getName())) {
            occlusion.updateBlock(block);
        }
    }

    /**
     * A tag 3D fica atrás da parede apenas dentro da janela curta configurada.
     * {@code tagHold} cobre a remontagem quando o corpo volta a aparecer.
     */
    public boolean allowsExternalNametag(Player viewer, Player target) {
        if (viewer == null || target == null) {
            return false;
        }
        PairKey key = new PairKey(viewer.getUniqueId(), target.getUniqueId());
        if (tagHold.contains(key)) {
            return false;
        }
        FogSnapshot viewerSnapshot = snapshots.get(viewer.getUniqueId());
        FogSnapshot targetSnapshot = snapshots.get(target.getUniqueId());
        int entityId = targetSnapshot != null ? targetSnapshot.entityId() : target.getEntityId();
        boolean hidden = isHidden(viewer.getUniqueId(), entityId);
        if (!hidden) {
            // Tag normal do AnarchyTags em campo aberto: nunca aplicar a janela curta.
            return true;
        }
        if (viewerSnapshot != null && targetSnapshot != null
                && viewerSnapshot.distanceSq(targetSnapshot.x(), targetSnapshot.y(), targetSnapshot.z())
                > settings.nametagMaxDistanceSq()) {
            return false;
        }
        boolean sneaking = targetSnapshot != null && targetSnapshot.sneaking();
        return !sneaking;
    }

    /**
     * Sempre agenda na thread dona do jogador: nunca escreve snapshot na thread
     * chamadora (join/global/comando).
     */
    public void track(Player player) {
        if (!running || !settings.enabled() || player == null) {
            return;
        }
        runOnPlayer(player, () -> trackOwned(player));
    }

    private void trackOwned(Player player) {
        if (!running || stopping || !player.isOnline()) {
            return;
        }
        UUID id = player.getUniqueId();
        FogSnapshot snapshot = writeSnapshot(player);
        snapshots.put(id, snapshot);

        ScheduledTask existing = tasks.remove(id);
        if (existing != null) {
            existing.cancel();
        }

        if (settings.worldDisabled(snapshot.worldName())) {
            snapshots.remove(id);
            equipmentCache.remove(id);
            revealAll(player);
            return;
        }
        occlusion.warm(player.getWorld(),
                (int) Math.floor(snapshot.x()),
                (int) Math.floor(snapshot.y()),
                (int) Math.floor(snapshot.z()));

        ScheduledTask task = player.getScheduler().runAtFixedRate(
                plugin,
                scheduled -> {
                    if (!player.isOnline()) {
                        scheduled.cancel();
                        tasks.remove(id);
                        return;
                    }
                    try {
                        tick(player);
                    } catch (Throwable error) {
                        // Nunca deixar uma exceção matar a task em silêncio: o watchdog
                        // reata e o log aponta a causa exata.
                        plugin.getLogger().log(Level.WARNING,
                                "[AnarchyGuard] Fog tick falhou para " + player.getName()
                                        + "; re-agendando pelo watchdog", error);
                        scheduled.cancel();
                        tasks.remove(id);
                    }
                },
                null,
                1L,
                settings.checkIntervalTicks());
        if (task != null) {
            tasks.put(id, task);
        } else {
            // EntityScheduler recusou (retired/transição de mundo): tenta de novo.
            scheduleRetrack(player, 0);
        }
    }

    public void forget(Player player) {
        if (player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        ScheduledTask task = tasks.remove(id);
        if (task != null) {
            task.cancel();
        }
        int entityId = player.getEntityId();
        int nametagId = nametagId(entityId);
        snapshots.remove(id);
        equipmentCache.remove(id);

        // Remove IDs ocultos associados ao par (incluindo entityIds antigos de respawn).
        for (Map.Entry<PairKey, FogPairState> entry : pairs.entrySet()) {
            PairKey key = entry.getKey();
            FogPairState state = entry.getValue();
            if (key.target().equals(id)) {
                int hiddenId = state.hiddenEntityId;
                if (hiddenId != -1) {
                    Set<Integer> observerHidden = hidden.get(key.observer());
                    if (observerHidden != null && observerHidden.remove(hiddenId)) {
                        hiddenCount.decrementAndGet();
                    }
                    Player observer = Bukkit.getPlayer(key.observer());
                    if (observer != null && observer.isOnline()) {
                        destroyNametag(observer, nametagId(hiddenId));
                        destroyFloatingTag(observer, state);
                    }
                }
                state.hiddenEntityId = -1;
            } else if (key.observer().equals(id)) {
                state.hiddenEntityId = -1;
            }
        }

        Set<Integer> own = hidden.remove(id);
        if (own != null) {
            hiddenCount.addAndGet(-own.size());
        }
        pairs.keySet().removeIf(key -> key.observer().equals(id) || key.target().equals(id));
        tagHold.removeIf(key -> key.observer().equals(id) || key.target().equals(id));
        tagEpoch.keySet().removeIf(key -> key.observer().equals(id) || key.target().equals(id));
        floatingTagIds.remove(id);
        for (Map.Entry<UUID, Set<Integer>> entry : hidden.entrySet()) {
            if (!entry.getValue().remove(entityId)) {
                continue;
            }
            hiddenCount.decrementAndGet();
            Player observer = Bukkit.getPlayer(entry.getKey());
            if (observer != null && observer.isOnline()) {
                observer.getScheduler().run(plugin, ignored -> destroyNametag(observer, nametagId), null);
            }
        }
    }

    public boolean isHidden(UUID observerId, int targetEntityId) {
        Set<Integer> set = hidden.get(observerId);
        return set != null && set.contains(targetEntityId);
    }

    public boolean isFloatingTag(UUID observerId, int entityId) {
        Set<Integer> set = floatingTagIds.get(observerId);
        return set != null && set.contains(entityId);
    }

    private void registerFloatingTag(UUID observerId, int entityId) {
        if (observerId != null && entityId != 0) {
            floatingTagIds.computeIfAbsent(observerId, ignored -> ConcurrentHashMap.newKeySet()).add(entityId);
        }
    }

    private void unregisterFloatingTag(UUID observerId, int entityId) {
        if (observerId == null || entityId == 0) {
            return;
        }
        Set<Integer> set = floatingTagIds.get(observerId);
        if (set == null) {
            return;
        }
        set.remove(entityId);
        if (set.isEmpty()) {
            floatingTagIds.remove(observerId, set);
        }
    }

    public boolean hasHiddenPairs() {
        return hiddenCount.get() > 0;
    }

    public int hiddenPairs() {
        return Math.max(0, hiddenCount.get());
    }

    public int trackedPlayers() {
        return snapshots.size();
    }

    public String diagnostics() {
        return "running=" + running
                + " stopping=" + stopping
                + " enabled=" + settings.enabled()
                + " strategy=" + settings.strategy()
                + " fovEnabled=" + settings.fovEnabled()
                + " interval=" + settings.checkIntervalTicks()
                + " snapshots=" + snapshots.size()
                + " hidden=" + hiddenPairs()
                + " pairs=" + pairs.size()
                + " tasks=" + tasks.size()
                + " watchdog=" + (watchdog != null && !watchdog.isCancelled())
                + " tags=" + tagsAttached
                + " disabledWorlds=" + settings.disabledWorlds()
                + " failOpen=" + settings.failOpen()
                + " cache={" + occlusion.stats() + "}";
    }

    public String playerDiagnostics(Player player) {
        if (player == null) {
            return "sem jogador";
        }
        UUID id = player.getUniqueId();
        FogSnapshot snapshot = snapshots.get(id);
        Set<Integer> hiddenIds = hidden.get(id);
        long observerPairs = pairs.keySet().stream().filter(key -> key.observer().equals(id)).count();
        long targetPairs = pairs.keySet().stream().filter(key -> key.target().equals(id)).count();
        String snapshotText = snapshot == null
                ? "none"
                : "world=" + snapshot.worldName()
                + " entity=" + snapshot.entityId()
                + " pos=" + String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f",
                snapshot.x(), snapshot.y(), snapshot.z())
                + " sneaking=" + snapshot.sneaking()
                + " invisible=" + snapshot.invisible()
                + " vanished=" + snapshot.vanished()
                + " equipment=" + snapshot.equipment().size();
        ScheduledTask task = tasks.get(id);
        boolean tracking = task != null && !task.isCancelled();
        boolean worldDisabled = snapshot != null && settings.worldDisabled(snapshot.worldName());
        return "uuid=" + id
                + " snapshot=" + snapshotText
                + " hiddenIds=" + (hiddenIds == null ? 0 : hiddenIds.size())
                + " observerPairs=" + observerPairs
                + " targetPairs=" + targetPairs
                + " tracking=" + tracking
                + " taskCancelled=" + (task != null && task.isCancelled())
                + " worldDisabled=" + worldDisabled
                + " fovEnabled=" + settings.fovEnabled()
                + " watchdog=" + (watchdog != null && !watchdog.isCancelled());
    }

    private void tick(Player observer) {
        if (!running || stopping) {
            return;
        }
        UUID observerId = observer.getUniqueId();
        FogSnapshot self = snapshots.get(observerId);
        if (self == null) {
            return;
        }
        self = writeSnapshot(observer);
        snapshots.put(observerId, self);

        if (settings.worldDisabled(self.worldName())
                || observer.hasPermission(settings.bypassPermission())
                || self.vanished()) {
            revealAll(observer);
            return;
        }

        double maxSq = settings.maxDistanceSq();
        for (FogSnapshot target : snapshots.values()) {
            if (target.playerId().equals(observerId)) {
                continue;
            }
            if (target.worldId() == null || !target.worldId().equals(self.worldId())) {
                continue;
            }
            double dx = target.x() - self.x();
            double dy = target.y() - self.y();
            double dz = target.z() - self.z();
            if (dx * dx + dy * dy + dz * dz > maxSq) {
                ensureHidden(observer, self, target);
                continue;
            }
            if (fogPairExcluded(target)) {
                restoreNaturalVisibility(observer, target);
                continue;
            }
            processPairVisibility(observer, self, target);
        }
    }

    @SuppressWarnings("deprecation") // Player#isOnGround continua sendo o único indicador confiável de chão no snapshot.
    private FogSnapshot writeSnapshot(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        UUID uuid = player.getUniqueId();
        EntityEquipment equipment = player.getEquipment();
        long fingerprint = equipmentFingerprint(equipment);
        EquipmentCache cached = equipmentCache.get(uuid);
        List<ItemStack> items;
        if (cached == null || cached.fingerprint() != fingerprint) {
            items = convertEquipment(equipment);
            equipmentCache.put(uuid, new EquipmentCache(fingerprint, items));
        } else {
            items = cached.items();
        }

        var skinParts = player.getClientOption(ClientOption.SKIN_PARTS);
        Component name = player.displayName();
        var velocity = player.getVelocity();
        Entity vehicle = player.getVehicle();
        return new FogSnapshot(
                uuid,
                world != null ? world.getUID() : null,
                world != null ? world.getName() : "",
                player.getEntityId(),
                loc.getX(),
                loc.getY(),
                loc.getZ(),
                player.getEyeLocation().getY(),
                player.getHeight(),
                velocity.getX(),
                velocity.getY(),
                velocity.getZ(),
                loc.getYaw(),
                loc.getPitch(),
                player.getBodyYaw(),
                player.isSneaking(),
                player.isInvisible() || player.hasPotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY),
                helmetStealth(equipment),
                player.isOnGround(),
                settings.isVanished(player),
                player.isSprinting(),
                player.isSwimming(),
                player.isGlowing(),
                player.isFlying() || player.isGliding(),
                player.getFireTicks() > 0,
                pose(player),
                (float) player.getHealth(),
                (float) player.getAbsorptionAmount(),
                skinParts != null ? (byte) skinParts.getRaw() : (byte) 0x7F,
                name != null ? name : Component.text(player.getName()),
                items,
                entityIds(player.getPassengers()),
                vehicle != null ? vehicle.getEntityId() : -1,
                vehicle != null ? entityIds(vehicle.getPassengers()) : List.of());
    }

    private static EntityPose pose(Player player) {
        try {
            return EntityPose.valueOf(player.getPose().name());
        } catch (IllegalArgumentException ignored) {
            return EntityPose.STANDING;
        }
    }

    private static List<Integer> entityIds(List<Entity> entities) {
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }
        List<Integer> ids = new ArrayList<>(entities.size());
        for (Entity entity : entities) {
            ids.add(entity.getEntityId());
        }
        return List.copyOf(ids);
    }

    private static long equipmentFingerprint(EntityEquipment equipment) {
        if (equipment == null) {
            return 0L;
        }
        long hash = 1125899906842597L;
        hash = 31 * hash + itemFingerprint(equipment.getItemInMainHand());
        hash = 31 * hash + itemFingerprint(equipment.getItemInOffHand());
        hash = 31 * hash + itemFingerprint(equipment.getHelmet());
        hash = 31 * hash + itemFingerprint(equipment.getChestplate());
        hash = 31 * hash + itemFingerprint(equipment.getLeggings());
        hash = 31 * hash + itemFingerprint(equipment.getBoots());
        return hash;
    }

    private static long itemFingerprint(org.bukkit.inventory.ItemStack item) {
        return item == null || item.getType().isAir() ? 0 : item.hashCode();
    }

    private static boolean helmetStealth(EntityEquipment equipment) {
        if (equipment == null || equipment.getHelmet() == null) {
            return false;
        }
        Material type = equipment.getHelmet().getType();
        String name = type.name();
        return type == Material.CARVED_PUMPKIN || name.endsWith("_HEAD") || name.endsWith("_SKULL");
    }

    private static List<ItemStack> convertEquipment(EntityEquipment equipment) {
        if (equipment == null) {
            return List.of();
        }
        List<ItemStack> slots = new ArrayList<>(6);
        slots.add(convert(equipment.getItemInMainHand()));
        slots.add(convert(equipment.getItemInOffHand()));
        slots.add(convert(equipment.getHelmet()));
        slots.add(convert(equipment.getChestplate()));
        slots.add(convert(equipment.getLeggings()));
        slots.add(convert(equipment.getBoots()));
        return List.copyOf(slots);
    }

    private static ItemStack convert(org.bukkit.inventory.ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return ItemStack.EMPTY;
        }
        return SpigotConversionUtil.fromBukkitItemStack(item);
    }

    private boolean fogPairExcluded(FogSnapshot target) {
        return settings.worldDisabled(target.worldName()) || target.vanished();
    }

    private void restoreNaturalVisibility(Player observer, FogSnapshot target) {
        PairKey key = new PairKey(observer.getUniqueId(), target.playerId());
        FogPairState state = pairs.computeIfAbsent(key, ignored -> new FogPairState());
        reconcileHiddenId(observer, target, state);
        boolean hiddenByFog = state.hiddenEntityId != -1
                || isHidden(observer.getUniqueId(), target.entityId());

        if (target.vanished()) {
            // Vanish é controlado pelo plugin de vanish: remove o estado do Fog,
            // mas NUNCA envia SpawnEntity.
            removeHidden(observer, target, state);
            destroyPresentation(observer, target, state);
            state.visible = true;
            state.ticksOutOfSight = 0;
            return;
        }
        if (!hiddenByFog) {
            if (state.nametagSpawned) {
                destroyNametag(observer, nametagId(target.entityId()));
                state.nametagSpawned = false;
                clearLocator(observer, target, state);
            }
            return;
        }
        state.visible = true;
        state.ticksOutOfSight = 0;
        show(observer, target, state);
    }

    private void processPairVisibility(Player observer, FogSnapshot self, FogSnapshot target) {
        PairKey key = new PairKey(self.playerId(), target.playerId());
        FogPairState state = pairs.computeIfAbsent(key, ignored -> new FogPairState());
        reconcileHiddenId(observer, target, state);
        boolean sight = hasLineOfSight(observer, self, target, state);

        if (sight) {
            state.ticksOutOfSight = 0;
            if (!state.visible) {
                state.visible = true;
                show(observer, target, state);
            }
            return;
        }

        if (state.visible) {
            state.ticksOutOfSight++;
            if (state.ticksOutOfSight >= settings.outOfSightThreshold()) {
                state.visible = false;
                hide(observer, self, target, state);
            }
            return;
        }

        if (!isHidden(observer.getUniqueId(), target.entityId())) {
            // entityId mudou (respawn/recriação): reaplica hide no novo ID.
            hide(observer, self, target, state);
            return;
        }
        syncHiddenExtras(observer, self, target, state);
    }

    private void ensureHidden(Player observer, FogSnapshot self, FogSnapshot target) {
        FogPairState state = pairs.computeIfAbsent(
                new PairKey(self.playerId(), target.playerId()),
                ignored -> new FogPairState());
        reconcileHiddenId(observer, target, state);
        if (state.visible || !isHidden(observer.getUniqueId(), target.entityId())) {
            state.visible = false;
            state.ticksOutOfSight = settings.outOfSightThreshold();
            hide(observer, self, target, state);
            return;
        }
        if (self.distanceSq(target.x(), target.y(), target.z()) <= settings.nametagMaxDistanceSq()) {
            syncFloatingTag(observer, self, target, state);
        } else {
            hideFloatingTag(observer, target, state);
        }
    }

    private void revealAll(Player observer) {
        Set<Integer> hiddenIds = hidden.get(observer.getUniqueId());
        if (hiddenIds == null || hiddenIds.isEmpty()) {
            return;
        }
        for (FogSnapshot target : snapshots.values()) {
            if (!hiddenIds.contains(target.entityId())) {
                continue;
            }
            FogPairState state = pairs.computeIfAbsent(
                    new PairKey(observer.getUniqueId(), target.playerId()),
                    ignored -> new FogPairState());
            state.visible = true;
            state.ticksOutOfSight = 0;
            show(observer, target, state);
        }
    }

    private boolean hasLineOfSight(Player observer, FogSnapshot self, FogSnapshot target, FogPairState state) {
        double dx = target.x() - self.x();
        double dy = (target.y() + target.height() * 0.5) - self.eyeY();
        double dz = target.z() - self.z();
        double distSq = dx * dx + dy * dy + dz * dz;
        if (distSq <= settings.minDistanceSq()) {
            return true;
        }
        if (distSq > settings.maxDistanceSq()) {
            return false;
        }
        if (settings.fovEnabled()) {
            double distance = Math.sqrt(distSq);
            double threshold = settings.fovCosine();
            if (state.visible) {
                threshold -= settings.fovHysteresis();
            }
            if (!FogSight.inFov(true, self.yaw(), self.pitch(), dx, dy, dz, distance, threshold)) {
                return false;
            }
        }

        World world = observer.getWorld();
        if (hasClearPath(world, self.x(), self.eyeY(), self.z(), target.x(), target.y() + 0.1, target.z())
                || hasClearPath(world, self.x(), self.eyeY(), self.z(),
                target.x(), target.y() + target.height() * 0.5, target.z())
                || hasClearPath(world, self.x(), self.eyeY(), self.z(), target.x(), target.eyeY(), target.z())) {
            return true;
        }

        double radius = settings.anticipation();
        double midY = target.y() + target.height() * 0.5;
        if (hasClearPath(world, self.x(), self.eyeY(), self.z(), target.x() + radius, midY, target.z())
                || hasClearPath(world, self.x(), self.eyeY(), self.z(), target.x() - radius, midY, target.z())
                || hasClearPath(world, self.x(), self.eyeY(), self.z(), target.x(), midY, target.z() + radius)
                || hasClearPath(world, self.x(), self.eyeY(), self.z(), target.x(), midY, target.z() - radius)) {
            return true;
        }

        double speedSq = target.vx() * target.vx() + target.vy() * target.vy() + target.vz() * target.vz();
        if (speedSq > 0.01) {
            double scale = settings.velocityExtrapolate();
            return hasClearPath(world, self.x(), self.eyeY(), self.z(),
                    target.x() + target.vx() * scale,
                    midY + target.vy() * scale,
                    target.z() + target.vz() * scale);
        }
        return false;
    }

    /**
     * DDA (Amanatides & Woo) sobre o cache de opacidade. Zero acesso a blocos
     * do mundo real e zero raycast cross-region.
     */
    private boolean hasClearPath(World world, double sx, double sy, double sz, double tx, double ty, double tz) {
        if (world == null) {
            return settings.failOpen();
        }
        int x = floor(sx);
        int y = floor(sy);
        int z = floor(sz);
        int endX = floor(tx);
        int endY = floor(ty);
        int endZ = floor(tz);

        double dx = tx - sx;
        double dy = ty - sy;
        double dz = tz - sz;
        int stepX = dx > 0 ? 1 : dx < 0 ? -1 : 0;
        int stepY = dy > 0 ? 1 : dy < 0 ? -1 : 0;
        int stepZ = dz > 0 ? 1 : dz < 0 ? -1 : 0;

        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);
        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY
                : (stepX > 0 ? (x + 1 - sx) / dx : (sx - x) / -dx);
        double tMaxY = stepY == 0 ? Double.POSITIVE_INFINITY
                : (stepY > 0 ? (y + 1 - sy) / dy : (sy - y) / -dy);
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY
                : (stepZ > 0 ? (z + 1 - sz) / dz : (sz - z) / -dz);

        int maxSteps = Math.abs(endX - x) + Math.abs(endY - y) + Math.abs(endZ - z) + 4;
        boolean unknown = false;
        for (int i = 0; i < maxSteps; i++) {
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                x += stepX;
                tMaxX += tDeltaX;
            } else if (tMaxY <= tMaxZ) {
                y += stepY;
                tMaxY += tDeltaY;
            } else {
                z += stepZ;
                tMaxZ += tDeltaZ;
            }
            if (y < world.getMinHeight() || y > world.getMaxHeight() - 1) {
                continue;
            }
            Boolean opaque = occlusion.isOpaque(world, x, y, z);
            if (opaque == null) {
                // Agenda o preenchimento desta seção e continua a varredura para
                // agendar as demais seções do raio na mesma passada.
                unknown = true;
                continue;
            }
            if (opaque) {
                return false;
            }
            if (x == endX && y == endY && z == endZ) {
                return !unknown || settings.failOpen();
            }
        }
        return !unknown || settings.failOpen();
    }

    private static int floor(double value) {
        int truncated = (int) value;
        return value < truncated ? truncated - 1 : truncated;
    }

    private void hide(Player observer, FogSnapshot self, FogSnapshot target, FogPairState state) {
        if (!running || stopping) {
            return;
        }
        Set<Integer> set = hidden.computeIfAbsent(observer.getUniqueId(), ignored -> ConcurrentHashMap.newKeySet());
        if (state.hiddenEntityId != -1 && state.hiddenEntityId != target.entityId()
                && set.remove(state.hiddenEntityId)) {
            hiddenCount.decrementAndGet();
        }
        if (set.add(target.entityId())) {
            hiddenCount.incrementAndGet();
        }
        state.hiddenEntityId = target.entityId();
        cancelTagRelease(observer, target);
        if (settings.strategy() == FogSettings.Strategy.TELEPORT) {
            teleport(observer, target.entityId(), target.x(), -64.0, target.z(), target.yaw(), target.pitch(), false);
        } else {
            send(observer, new WrapperPlayServerDestroyEntities(target.entityId()));
        }
        syncHiddenExtras(observer, self, target, state);
    }

    private void show(Player observer, FogSnapshot target, FogPairState state) {
        if (!running) {
            return;
        }
        if (!canRender(observer, target)) {
            removeHidden(observer, target, state);
            destroyPresentation(observer, target, state);
            state.visible = false;
            state.ticksOutOfSight = 0;
            return;
        }
        removeHidden(observer, target, state);
        destroyNametag(observer, nametagId(target.entityId()));
        hideFloatingTag(observer, target, state);
        state.nametagSpawned = false;
        state.floatingTagId = 0;
        state.floatPending = false;
        state.floatGeneration++;
        clearLocator(observer, target, state);

        if (settings.strategy() == FogSettings.Strategy.TELEPORT) {
            teleport(observer, target.entityId(), target.x(), target.y(), target.z(),
                    target.yaw(), target.pitch(), target.onGround());
        } else {
            send(observer, new WrapperPlayServerSpawnEntity(
                    target.entityId(),
                    Optional.of(target.playerId()),
                    EntityTypes.PLAYER,
                    new Vector3d(target.x(), target.y(), target.z()),
                    target.pitch(),
                    target.bodyYaw(),
                    target.yaw(),
                    0,
                    Optional.of(new Vector3d(0, 0, 0))));
            // Índices resolvidos no boot e verificados via javap na 26.3.
            // O índice 10 do LivingEntity é DATA_EFFECT_PARTICLES (List), NÃO
            // absorção; absorção é 17 (Player). Enviar FLOAT em 10 derruba o
            // cliente com "Invalid entity data item type for field 10".
            List<EntityData<?>> metadata = new ArrayList<>(5);
            metadata.add(new EntityData<>(FogEntityDataIndices.ENTITY_FLAGS, EntityDataTypes.BYTE, target.playerFlags()));
            metadata.add(new EntityData<>(FogEntityDataIndices.ENTITY_POSE, EntityDataTypes.ENTITY_POSE, target.pose()));
            metadata.add(new EntityData<>(FogEntityDataIndices.LIVING_HEALTH, EntityDataTypes.FLOAT, target.health()));
            metadata.add(new EntityData<>(FogEntityDataIndices.PLAYER_ABSORPTION, EntityDataTypes.FLOAT, target.absorption()));
            metadata.add(new EntityData<>(FogEntityDataIndices.PLAYER_SKIN_PARTS, EntityDataTypes.BYTE, target.skinParts()));
            send(observer, new WrapperPlayServerEntityMetadata(target.entityId(), metadata));
            send(observer, new WrapperPlayServerEntityHeadLook(target.entityId(), target.yaw()));
            sendEquipment(observer, target.entityId(), target.equipment());
            if (!target.passengers().isEmpty()) {
                send(observer, new WrapperPlayServerSetPassengers(
                        target.entityId(),
                        target.passengers().stream().mapToInt(Integer::intValue).toArray()));
            }
            if (target.vehicleId() != -1 && !target.vehiclePassengers().isEmpty()) {
                send(observer, new WrapperPlayServerSetPassengers(
                        target.vehicleId(),
                        target.vehiclePassengers().stream().mapToInt(Integer::intValue).toArray()));
            }
        }
        scheduleExternalTagRelease(observer, target);
    }

    private boolean canRender(Player observer, FogSnapshot target) {
        if (observer == null || target == null || target.vanished()) {
            return false;
        }
        if (target.worldId() == null || !observer.getWorld().getUID().equals(target.worldId())) {
            return false;
        }
        Player live = Bukkit.getPlayer(target.playerId());
        return live != null && live.isOnline() && observer.canSee(live);
    }

    private void reconcileHiddenId(Player observer, FogSnapshot target, FogPairState state) {
        if (state.hiddenEntityId == -1 || state.hiddenEntityId == target.entityId()) {
            return;
        }
        Set<Integer> set = hidden.get(observer.getUniqueId());
        if (set != null && set.remove(state.hiddenEntityId)) {
            hiddenCount.decrementAndGet();
        }
        state.hiddenEntityId = -1;
    }

    private void removeHidden(Player observer, FogSnapshot target, FogPairState state) {
        Set<Integer> set = hidden.get(observer.getUniqueId());
        int removed = 0;
        if (set != null) {
            if (state.hiddenEntityId != -1 && set.remove(state.hiddenEntityId)) {
                removed++;
            }
            if (target != null && target.entityId() != state.hiddenEntityId && set.remove(target.entityId())) {
                removed++;
            }
        }
        if (removed > 0) {
            hiddenCount.addAndGet(-removed);
        }
        state.hiddenEntityId = -1;
    }

    private void destroyPresentation(Player observer, FogSnapshot target, FogPairState state) {
        destroyNametag(observer, nametagId(target.entityId()));
        state.nametagSpawned = false;
        destroyFloatingTag(observer, state);
        clearLocator(observer, target, state);
    }

    private void cancelTagRelease(Player observer, FogSnapshot target) {
        if (!tagsAttached) {
            return;
        }
        PairKey key = new PairKey(observer.getUniqueId(), target.playerId());
        tagEpoch.merge(key, 1, Integer::sum);
        tagHold.remove(key);
    }

    /**
     * O destroy do jogador também apaga o text display no cliente, mas o AnarchyTags
     * ainda acha que ele existe. Segura o filtro, pede o despawn e só então mostra de novo.
     */
    private void scheduleExternalTagRelease(Player observer, FogSnapshot target) {
        if (!tagsAttached) {
            return;
        }
        PairKey key = new PairKey(observer.getUniqueId(), target.playerId());
        tagHold.add(key);
        int epoch = tagEpoch.getOrDefault(key, 0);
        Player live = Bukkit.getPlayer(target.playerId());
        if (live == null || !live.isOnline()) {
            return;
        }
        live.getScheduler().run(plugin, task -> {
            if (!live.isOnline() || tagEpoch.getOrDefault(key, -1) != epoch) {
                return;
            }
            tags.onVisibilityChanged(live);
            live.getScheduler().runDelayed(plugin, later -> {
                if (!live.isOnline() || tagEpoch.getOrDefault(key, -1) != epoch) {
                    return;
                }
                tagHold.remove(key);
                tags.onVisibilityChanged(live);
            }, null, 2L);
        }, null);
    }

    private void syncFloatingTag(Player observer, FogSnapshot self, FogSnapshot target, FogPairState state) {
        if (!tagsAttached) {
            return;
        }
        if (self.distanceSq(target.x(), target.y(), target.z()) > settings.nametagMaxDistanceSq()) {
            hideFloatingTag(observer, target, state);
            return;
        }
        Player live = Bukkit.getPlayer(target.playerId());
        if (live == null || !live.isOnline()) {
            return;
        }
        if (target.sneaking()) {
            hideFloatingTag(observer, target, state);
            return;
        }
        if (state.floatingTagId != 0) {
            moveFloatingTag(observer, target, state);
            return;
        }
        if (state.floatPending) {
            return;
        }
        state.floatPending = true;
        int generation = ++state.floatGeneration;
        tags.floatTag(observer, live, id -> {
            // O callback roda no scheduler do target: apenas reagenda para o observer,
            // onde FogPairState é mutado com segurança.
            try {
                observer.getScheduler().run(plugin, task -> {
                    if (!running || stopping || !observer.isOnline()) {
                        if (id != 0) {
                            send(observer, new WrapperPlayServerDestroyEntities(id));
                        }
                        return;
                    }
                    if (generation != state.floatGeneration || target.sneaking()
                            || !isHidden(observer.getUniqueId(), target.entityId())) {
                        if (id != 0) {
                            send(observer, new WrapperPlayServerDestroyEntities(id));
                            tags.hideTagFrom(observer, live);
                        }
                        return;
                    }
                    state.floatPending = false;
                    state.floatingTagId = id;
                    registerFloatingTag(observer.getUniqueId(), id);
                    moveFloatingTag(observer, target, state);
                }, null);
            } catch (Throwable error) {
                if (id != 0) {
                    send(observer, new WrapperPlayServerDestroyEntities(id));
                }
            }
        });
    }

    private void hideFloatingTag(Player observer, FogSnapshot target, FogPairState state) {
        if (state.floatingTagId == 0 && !state.floatPending) {
            return;
        }
        destroyFloatingTag(observer, state);
        if (!tagsAttached) {
            return;
        }
        Player live = Bukkit.getPlayer(target.playerId());
        if (live != null && live.isOnline()) {
            tags.hideTagFrom(observer, live);
        }
    }

    private void destroyFloatingTag(Player observer, FogPairState state) {
        int id = state.floatingTagId;
        state.floatingTagId = 0;
        state.floatPending = false;
        state.floatGeneration++;
        if (id != 0) {
            unregisterFloatingTag(observer.getUniqueId(), id);
            send(observer, new WrapperPlayServerDestroyEntities(id));
        }
    }

    private void moveFloatingTag(Player observer, FogSnapshot target, FogPairState state) {
        double nx = target.x();
        double ny = target.y() + target.height();
        double nz = target.z();
        double dx = nx - state.nametagX;
        double dy = ny - state.nametagY;
        double dz = nz - state.nametagZ;
        boolean unplaced = state.nametagX == 0.0 && state.nametagY == 0.0 && state.nametagZ == 0.0;
        if (unplaced || dx * dx + dy * dy + dz * dz >= settings.nametagMoveEpsilonSq()) {
            send(observer, new WrapperPlayServerEntityMetadata(state.floatingTagId, List.of(
                    new EntityData<>(8, EntityDataTypes.INT, 0),
                    new EntityData<>(9, EntityDataTypes.INT, 1),
                    new EntityData<>(10, EntityDataTypes.INT, 1))));
            teleport(observer, state.floatingTagId, nx, ny, nz, 0f, 0f, false);
            state.nametagX = nx;
            state.nametagY = ny;
            state.nametagZ = nz;
        }
    }

    private void syncHiddenExtras(Player observer, FogSnapshot self, FogSnapshot target, FogPairState state) {
        syncFloatingTag(observer, self, target, state);
        boolean stealthed = target.stealthed();
        boolean nametagInRange = self.distanceSq(target.x(), target.y(), target.z())
                <= settings.nametagMaxDistanceSq();
        if (settings.nametagEnabled() && !tagsAttached && nametagInRange && !target.sneaking()) {
            int nametag = nametagId(target.entityId());
            if (!state.nametagSpawned) {
                spawnNametag(observer, target, nametag);
                state.nametagSpawned = true;
                state.nametagCooldown = settings.nametagMoveIntervalTicks();
            } else if (--state.nametagCooldown <= 0) {
                state.nametagCooldown = settings.nametagMoveIntervalTicks();
                double nx = target.x();
                double ny = target.y() + target.height();
                double nz = target.z();
                double dx = nx - state.nametagX;
                double dy = ny - state.nametagY;
                double dz = nz - state.nametagZ;
                if (dx * dx + dy * dy + dz * dz >= settings.nametagMoveEpsilonSq()) {
                    teleport(observer, nametag, nx, ny, nz, 0f, 0f, false);
                    state.nametagX = nx;
                    state.nametagY = ny;
                    state.nametagZ = nz;
                }
            }
        } else if (state.nametagSpawned) {
            destroyNametag(observer, nametagId(target.entityId()));
            state.nametagSpawned = false;
        }

        if (locator != null && settings.locatorWhenStealthed()) {
            Player targetPlayer = Bukkit.getPlayer(target.playerId());
            if (targetPlayer == null) {
                return;
            }
            if (stealthed && !state.locatorHidden) {
                locator.hidePlayer(observer, targetPlayer);
                state.locatorHidden = true;
            } else if (!stealthed && state.locatorHidden) {
                clearLocator(observer, target, state);
            }
        }
    }

    private void clearLocator(Player observer, FogSnapshot target, FogPairState state) {
        if (!state.locatorHidden || locator == null) {
            state.locatorHidden = false;
            return;
        }
        Player targetPlayer = Bukkit.getPlayer(target.playerId());
        if (targetPlayer != null) {
            locator.resetPlayerVisibility(observer, targetPlayer);
        }
        state.locatorHidden = false;
    }

    private void spawnNametag(Player observer, FogSnapshot target, int nametagId) {
        double y = target.y() + target.height();
        send(observer, new WrapperPlayServerSpawnEntity(
                nametagId,
                Optional.of(UUID.randomUUID()),
                EntityTypes.ARMOR_STAND,
                new Vector3d(target.x(), y, target.z()),
                0f,
                0f,
                0f,
                0,
                Optional.of(new Vector3d(0, 0, 0))));
        List<EntityData<?>> metadata = new ArrayList<>(4);
        metadata.add(new EntityData<>(FogEntityDataIndices.ENTITY_FLAGS, EntityDataTypes.BYTE, (byte) 0x20));
        // 2/3 são Entity.DATA_CUSTOM_NAME / DATA_CUSTOM_NAME_VISIBLE (estáveis).
        metadata.add(new EntityData<>(2, EntityDataTypes.OPTIONAL_ADV_COMPONENT, Optional.of(target.displayName())));
        metadata.add(new EntityData<>(3, EntityDataTypes.BOOLEAN, true));
        metadata.add(new EntityData<>(FogEntityDataIndices.ARMOR_STAND_CLIENT_FLAGS, EntityDataTypes.BYTE, (byte) 25));
        send(observer, new WrapperPlayServerEntityMetadata(nametagId, metadata));
        stateRememberNametag(observer, target, y);
    }

    private void stateRememberNametag(Player observer, FogSnapshot target, double y) {
        FogPairState state = pairs.get(new PairKey(observer.getUniqueId(), target.playerId()));
        if (state != null) {
            state.nametagX = target.x();
            state.nametagY = y;
            state.nametagZ = target.z();
        }
    }

    private void destroyNametag(Player observer, int nametagId) {
        send(observer, new WrapperPlayServerDestroyEntities(nametagId));
    }

    private void teleport(
            Player observer,
            int entityId,
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            boolean onGround) {
        send(observer, new WrapperPlayServerEntityTeleport(entityId, new Vector3d(x, y, z), yaw, pitch, onGround));
    }

    private static void sendEquipment(Player observer, int entityId, List<ItemStack> slots) {
        if (slots == null || slots.isEmpty()) {
            return;
        }
        EquipmentSlot[] order = {
                EquipmentSlot.MAIN_HAND,
                EquipmentSlot.OFF_HAND,
                EquipmentSlot.HELMET,
                EquipmentSlot.CHEST_PLATE,
                EquipmentSlot.LEGGINGS,
                EquipmentSlot.BOOTS
        };
        List<Equipment> list = new ArrayList<>(6);
        for (int i = 0; i < order.length && i < slots.size(); i++) {
            ItemStack item = slots.get(i);
            if (item != null && !item.isEmpty()) {
                list.add(new Equipment(order[i], item));
            }
        }
        if (!list.isEmpty()) {
            send(observer, new WrapperPlayServerEntityEquipment(entityId, list));
        }
    }

    private void clearObserver(Player observer) {
        UUID observerId = observer.getUniqueId();
        for (Map.Entry<PairKey, FogPairState> entry : pairs.entrySet()) {
            if (entry.getKey().observer().equals(observerId)) {
                destroyFloatingTag(observer, entry.getValue());
                entry.getValue().hiddenEntityId = -1;
            }
        }
        Set<Integer> ids = hidden.remove(observerId);
        floatingTagIds.remove(observerId);
        if (ids == null) {
            return;
        }
        hiddenCount.addAndGet(-ids.size());
        for (int entityId : ids) {
            destroyNametag(observer, nametagId(entityId));
        }
    }

    private static int nametagId(int targetEntityId) {
        return 1_000_000_000 + targetEntityId;
    }

    private static void send(Player player, com.github.retrooper.packetevents.wrapper.PacketWrapper<?> packet) {
        if (player == null || packet == null || PacketEvents.getAPI() == null) {
            return;
        }
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
    }

    private record PairKey(UUID observer, UUID target) {}
}
