package anarchy.minesky.core.impl.staffinventory;

import anarchy.minesky.core.api.feedback.FeedbackPriority;
import anarchy.minesky.core.api.feedback.UiSoundMode;
import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.feedback.FeedbackManager;
import anarchy.minesky.core.impl.playerlookup.PlayerLookupResult;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class StaffInventoryService {

    private final Plugin plugin;
    private final MessagesManager messages;
    private final FeedbackManager feedback;
    private final OfflinePlayerDataService offlineData;

    private final Map<UUID, StaffInventorySession> sessionsByViewer = new ConcurrentHashMap<>();
    private final Map<UUID, StaffInventorySession> sessionsByTarget = new ConcurrentHashMap<>();
    private final Map<UUID, StaffLastTarget> lastInvByViewer = new ConcurrentHashMap<>();
    private final Map<UUID, StaffLastTarget> lastEcByViewer = new ConcurrentHashMap<>();

    public StaffInventoryService(
            Plugin plugin,
            MessagesManager messages,
            FeedbackManager feedback,
            OfflinePlayerDataService offlineData) {
        this.plugin = plugin;
        this.messages = messages;
        this.feedback = feedback;
        this.offlineData = offlineData;
    }

    public StaffInventorySession sessionForViewer(UUID viewerId) {
        return sessionsByViewer.get(viewerId);
    }

    public void handleTargetLogin(UUID targetId) {
        StaffInventorySession session = sessionsByTarget.remove(targetId);
        if (session == null) {
            return;
        }
        session.invalidate();
        sessionsByViewer.remove(session.viewerId());
        Player viewer = Bukkit.getPlayer(session.viewerId());
        if (viewer != null && viewer.isOnline()) {
            viewer.getScheduler().run(plugin, task -> {
                viewer.closeInventory();
                feedback.send(
                        viewer,
                        messages.component("staffinventory.session-closed-login", "player", nameOf(targetId)),
                        FeedbackPriority.HIGH,
                        true,
                        UiSoundMode.ERROR);
            }, null);
        }
    }

    public void handleViewerQuit(UUID viewerId) {
        clearLastTargets(viewerId);
        StaffInventorySession session = sessionsByViewer.remove(viewerId);
        if (session == null) {
            return;
        }
        sessionsByTarget.remove(session.targetId(), session);
        closeAndMaybeSave(session, false);
    }

    public void clearLastTargets(UUID viewerId) {
        lastInvByViewer.remove(viewerId);
        lastEcByViewer.remove(viewerId);
    }

  public boolean reopenLastInv(Player viewer, boolean editable) {
        StaffLastTarget last = lastInvByViewer.get(viewer.getUniqueId());
        if (last == null) {
            return false;
        }
        PlayerLookupResult resolved = resolveTargetNow(last);
        if (!(resolved instanceof PlayerLookupResult.Online || resolved instanceof PlayerLookupResult.Offline)) {
            return false;
        }
        openInvSee(viewer, resolved, editable, false);
        return true;
    }

    public boolean reopenLastEc(Player viewer) {
        StaffLastTarget last = lastEcByViewer.get(viewer.getUniqueId());
        if (last == null) {
            return false;
        }
        PlayerLookupResult resolved = resolveTargetNow(last);
        if (!(resolved instanceof PlayerLookupResult.Online || resolved instanceof PlayerLookupResult.Offline)) {
            return false;
        }
        openEnderChest(viewer, resolved, true, false);
        return true;
    }

    public void openOwnInvSee(Player viewer) {
        openInvSee(viewer, new PlayerLookupResult.Online(viewer), false, false);
    }

    private PlayerLookupResult resolveTargetNow(StaffLastTarget stored) {
        Player online = Bukkit.getPlayer(stored.uuid());
        if (online != null && online.isOnline()) {
            return new PlayerLookupResult.Online(online);
        }
        if (offlineData.hasPlayerDataFile(stored.uuid())) {
            return new PlayerLookupResult.Offline(stored.uuid(), stored.displayName());
        }
        OfflinePlayer offline = Bukkit.getOfflinePlayer(stored.uuid());
        if (offline.hasPlayedBefore()) {
            String name = offline.getName() != null ? offline.getName() : stored.displayName();
            return new PlayerLookupResult.Offline(stored.uuid(), name);
        }
        return new PlayerLookupResult.NotFound(stored.displayName());
    }

    private void rememberInvTarget(Player viewer, PlayerLookupResult target) {
        UUID targetId = target.uuidOrNull();
        if (targetId == null || targetId.equals(viewer.getUniqueId())) {
            return;
        }
        String name = target.displayNameOrNull();
        if (name == null || name.isBlank()) {
            return;
        }
        lastInvByViewer.put(viewer.getUniqueId(), new StaffLastTarget(targetId, name));
    }

    private void rememberEcTarget(Player viewer, PlayerLookupResult target) {
        UUID targetId = target.uuidOrNull();
        if (targetId == null || targetId.equals(viewer.getUniqueId())) {
            return;
        }
        String name = target.displayNameOrNull();
        if (name == null || name.isBlank()) {
            return;
        }
        lastEcByViewer.put(viewer.getUniqueId(), new StaffLastTarget(targetId, name));
    }

    public void handleInventoryClose(Player viewer) {
        StaffInventorySession session = sessionsByViewer.remove(viewer.getUniqueId());
        if (session == null) {
            return;
        }
        sessionsByTarget.remove(session.targetId(), session);
        closeAndMaybeSave(session, true);
    }

    public void openInvSee(Player viewer, PlayerLookupResult target, boolean hasEditPermission) {
        openInvSee(viewer, target, hasEditPermission, true);
    }

    private void openInvSee(Player viewer, PlayerLookupResult target, boolean hasEditPermission, boolean remember) {
        if (remember) {
            rememberInvTarget(viewer, target);
        }
        boolean editable = hasEditPermission && !isSelf(viewer, target);
        if (target instanceof PlayerLookupResult.Online online) {
            openOnlineInvSee(viewer, online.player(), editable);
            return;
        }
        if (target instanceof PlayerLookupResult.Offline offline) {
            openOfflineInvSee(viewer, offline.uuid(), offline.displayName(), editable);
        }
    }

    public void openEnderChest(Player viewer, PlayerLookupResult target, boolean editable) {
        openEnderChest(viewer, target, editable, true);
    }

    private void openEnderChest(
            Player viewer,
            PlayerLookupResult target,
            boolean editable,
            boolean remember) {
        if (remember) {
            rememberEcTarget(viewer, target);
        }
        if (target instanceof PlayerLookupResult.Online online) {
            openOnlineEnder(viewer, online.player(), editable);
            return;
        }
        if (target instanceof PlayerLookupResult.Offline offline) {
            openOfflineEnder(viewer, offline.uuid(), offline.displayName(), editable);
        }
    }

    private static boolean isSelf(Player viewer, PlayerLookupResult target) {
        UUID id = target.uuidOrNull();
        return id != null && id.equals(viewer.getUniqueId());
    }

    public void openSelfEnder(Player viewer) {
        viewer.getScheduler().run(plugin, task -> viewer.openInventory(viewer.getEnderChest()), null);
    }

    private void openOnlineInvSee(Player viewer, Player target, boolean editable) {
        if (!target.isOnline()) {
            return;
        }
        boolean readOnly = !editable;
        target.getScheduler().run(plugin, readTask -> {
            if (!target.isOnline() || !viewer.isOnline()) {
                return;
            }
            StaffInventorySession session = new StaffInventorySession(
                    viewer.getUniqueId(),
                    target.getUniqueId(),
                    StaffInventoryHolder.Kind.INV_SEE,
                    false,
                    !readOnly);
            session.pullOnlineInventory(target);

            viewer.getScheduler().run(plugin, openTask -> {
                if (!viewer.isOnline()) {
                    return;
                }
                registerSession(session);
                openInvSeeGui(viewer, target.getName(), session, readOnly, viewer.getUniqueId().equals(target.getUniqueId()));
            }, null);
        }, null);
    }

    private void openOfflineInvSee(Player viewer, UUID targetId, String targetName, boolean editable) {
        if (!offlineData.hasPlayerDataFile(targetId)) {
            feedback.send(
                    viewer,
                    messages.component("staffinventory.never-joined", "player", targetName),
                    FeedbackPriority.HIGH,
                    true,
                    UiSoundMode.ERROR);
            return;
        }

        plugin.getServer().getAsyncScheduler().runNow(plugin, task -> {
            OfflinePlayerDataService.PlayerDataFile data;
            try {
                data = offlineData.load(targetId);
            } catch (Exception ex) {
                plugin.getLogger().warning("[InvSee] Falha ao carregar " + targetId + ": " + ex.getMessage());
                viewer.getScheduler().run(plugin, err -> feedback.send(
                        viewer,
                        messages.component("staffinventory.load-error", "player", targetName),
                        FeedbackPriority.HIGH,
                        true,
                        UiSoundMode.ERROR), null);
                return;
            }

            StaffInventorySession session = new StaffInventorySession(
                    viewer.getUniqueId(),
                    targetId,
                    StaffInventoryHolder.Kind.INV_SEE,
                    true,
                    editable);
            session.setPlayerInventory(data.inventory());

            viewer.getScheduler().run(plugin, open -> {
                if (!viewer.isOnline()) {
                    return;
                }
                if (Bukkit.getPlayer(targetId) != null) {
                    feedback.send(
                            viewer,
                            messages.component("staffinventory.target-online", "player", targetName),
                            FeedbackPriority.HIGH,
                            true,
                            UiSoundMode.ERROR);
                    return;
                }
                registerSession(session);
                openInvSeeGui(viewer, targetName, session, !editable, viewer.getUniqueId().equals(targetId));
            }, null);
        });
    }

    private void openOnlineEnder(Player viewer, Player target, boolean editable) {
        target.getScheduler().run(plugin, read -> {
            if (!target.isOnline() || !viewer.isOnline()) {
                return;
            }
            ItemStack[] items = new ItemStack[27];
            var chest = target.getEnderChest();
            for (int i = 0; i < 27; i++) {
                items[i] = chest.getItem(i);
            }

            StaffInventorySession session = new StaffInventorySession(
                    viewer.getUniqueId(),
                    target.getUniqueId(),
                    StaffInventoryHolder.Kind.ENDER_CHEST,
                    false,
                    editable);
            session.setEnderChest(items);

            viewer.getScheduler().run(plugin, open -> {
                if (!viewer.isOnline()) {
                    return;
                }
                registerSession(session);
                openEnderGui(viewer, target.getName(), session, !editable);
            }, null);
        }, null);
    }

    private void openOfflineEnder(Player viewer, UUID targetId, String targetName, boolean editable) {
        if (!offlineData.hasPlayerDataFile(targetId)) {
            feedback.send(
                    viewer,
                    messages.component("staffinventory.never-joined", "player", targetName),
                    FeedbackPriority.HIGH,
                    true,
                    UiSoundMode.ERROR);
            return;
        }

        plugin.getServer().getAsyncScheduler().runNow(plugin, task -> {
            OfflinePlayerDataService.PlayerDataFile data;
            try {
                data = offlineData.load(targetId);
            } catch (Exception ex) {
                plugin.getLogger().warning("[EnderChest] Falha ao carregar " + targetId + ": " + ex.getMessage());
                viewer.getScheduler().run(plugin, err -> feedback.send(
                        viewer,
                        messages.component("staffinventory.load-error", "player", targetName),
                        FeedbackPriority.HIGH,
                        true,
                        UiSoundMode.ERROR), null);
                return;
            }

            StaffInventorySession session = new StaffInventorySession(
                    viewer.getUniqueId(),
                    targetId,
                    StaffInventoryHolder.Kind.ENDER_CHEST,
                    true,
                    editable);
            session.setEnderChest(data.enderChest());

            viewer.getScheduler().run(plugin, open -> {
                if (!viewer.isOnline()) {
                    return;
                }
                if (Bukkit.getPlayer(targetId) != null) {
                    feedback.send(
                            viewer,
                            messages.component("staffinventory.target-online", "player", targetName),
                            FeedbackPriority.HIGH,
                            true,
                            UiSoundMode.ERROR);
                    return;
                }
                registerSession(session);
                openEnderGui(viewer, targetName, session, !editable);
            }, null);
        });
    }

    private void openInvSeeGui(
            Player viewer,
            String targetName,
            StaffInventorySession session,
            boolean readOnly,
            boolean selfView) {
        boolean guiEditable = session.editable() && !readOnly && !selfView;
        StaffInventoryHolder holder = new StaffInventoryHolder(
                StaffInventoryHolder.Kind.INV_SEE,
                session.targetId(),
                targetName,
                session.offline(),
                guiEditable);

        Component title = messages.component(
                "staffinventory.invsee.title",
                "player", targetName,
                "mode", readOnly || selfView
                        ? messages.raw("staffinventory.mode.read-short")
                        : messages.raw("staffinventory.mode.edit-short"));

        Inventory inventory = Bukkit.createInventory(holder, InvSeeSlots.INVENTORY_SIZE, title);
        holder.bind(inventory);

        ItemStack[] contents = new ItemStack[InvSeeSlots.INVENTORY_SIZE];
        StaffInventorySession.fillInvSeeGui(contents, session.playerInventory());
        contents[InvSeeSlots.INFO_SLOT] = infoHead(targetName, session.offline(), guiEditable);
        inventory.setContents(contents);

        viewer.openInventory(inventory);
    }

    private void openEnderGui(Player viewer, String targetName, StaffInventorySession session, boolean readOnly) {
        StaffInventoryHolder holder = new StaffInventoryHolder(
                StaffInventoryHolder.Kind.ENDER_CHEST,
                session.targetId(),
                targetName,
                session.offline(),
                session.editable() && !readOnly);

        Component title = messages.component(
                "staffinventory.enderchest.title",
                "player", targetName);

        Inventory inventory = Bukkit.createInventory(holder, 27, title);
        holder.bind(inventory);
        session.applyToGui(inventory.getContents());
        viewer.openInventory(inventory);
    }

    private ItemStack infoHead(String targetName, boolean offline, boolean editable) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        head.editMeta(SkullMeta.class, meta -> {
            OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayerIfCached(targetName);
            if (offlinePlayer != null) {
                meta.setOwningPlayer(offlinePlayer);
            }
            meta.displayName(messages.component("staffinventory.info.name", "player", targetName));
            String modeKey = editable ? "staffinventory.info.mode-edit" : "staffinventory.info.mode-read";
            meta.lore(java.util.List.of(
                    messages.component(
                            "staffinventory.info.status",
                            "status", offline
                                    ? messages.raw("staffinventory.status.offline")
                                    : messages.raw("staffinventory.status.online")),
                    messages.component(modeKey)));
        });
        return head;
    }

    private void registerSession(StaffInventorySession session) {
        sessionsByViewer.put(session.viewerId(), session);
        sessionsByTarget.put(session.targetId(), session);
    }

    private void closeAndMaybeSave(StaffInventorySession session, boolean saveAllowed) {
        if (session.invalidated()) {
            return;
        }
        if (!saveAllowed || !session.editable() || !session.dirty()) {
            return;
        }
        if (session.offline()) {
            if (Bukkit.getPlayer(session.targetId()) != null) {
                return;
            }
            plugin.getServer().getAsyncScheduler().runNow(plugin, task -> {
                if (Bukkit.getPlayer(session.targetId()) != null || session.invalidated()) {
                    return;
                }
                try {
                    OfflinePlayerDataService.PlayerDataFile existing = offlineData.load(session.targetId());
                    if (session.kind() == StaffInventoryHolder.Kind.INV_SEE) {
                        offlineData.save(
                                session.targetId(),
                                new OfflinePlayerDataService.PlayerDataFile(
                                        session.playerInventory(),
                                        existing.enderChest()));
                    } else {
                        offlineData.save(
                                session.targetId(),
                                new OfflinePlayerDataService.PlayerDataFile(
                                        existing.inventory(),
                                        session.enderChest()));
                    }
                } catch (Exception ex) {
                    plugin.getLogger().warning("[StaffInventory] Falha ao salvar offline " + session.targetId()
                            + ": " + ex.getMessage());
                }
            });
            return;
        }

        Player target = Bukkit.getPlayer(session.targetId());
        if (target == null || !target.isOnline()) {
            return;
        }
        target.getScheduler().run(plugin, task -> {
            if (!target.isOnline()) {
                return;
            }
            if (session.kind() == StaffInventoryHolder.Kind.INV_SEE) {
                session.pushOnlineInventory(target);
            } else {
                session.pushOnlineEnder(target);
            }
        }, null);
    }

    public void applyGuiChange(Player viewer, StaffInventoryHolder holder, Inventory top) {
        StaffInventorySession session = sessionsByViewer.get(viewer.getUniqueId());
        if (session == null || session.invalidated() || !session.editable()) {
            return;
        }
        session.syncFromGui(top.getContents(), holder.kind());
        session.markDirty();

        if (!session.offline()) {
            Player target = Bukkit.getPlayer(session.targetId());
            if (target == null || !target.isOnline()) {
                return;
            }
            target.getScheduler().run(plugin, task -> {
                if (!target.isOnline()) {
                    return;
                }
                if (holder.kind() == StaffInventoryHolder.Kind.INV_SEE) {
                    session.pushOnlineInventory(target);
                } else {
                    session.pushOnlineEnder(target);
                }
            }, null);
        }
    }

    private static String nameOf(UUID uuid) {
        OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
        return offline.getName() != null ? offline.getName() : uuid.toString();
    }
}