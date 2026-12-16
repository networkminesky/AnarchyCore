package anarchy.minesky.core;

import anarchy.minesky.core.command.BroadcastCommand;
import anarchy.minesky.core.command.LegacyBukkitBasicCommand;
import anarchy.minesky.core.command.ConfigCommand;
import anarchy.minesky.core.command.AnalyticsCommandHandler;
import anarchy.minesky.core.command.AnarchyCoreCommand;
import anarchy.minesky.core.command.GamemodeCommand;
import anarchy.minesky.core.command.GiveItemCommand;
import anarchy.minesky.core.command.HealCommand;
import anarchy.minesky.core.command.ItemNameCommand;
import anarchy.minesky.core.command.LoreCommand;
import anarchy.minesky.core.command.NvCommand;
import anarchy.minesky.core.command.CustomTextCommand;
import anarchy.minesky.core.command.MercadoCommand;
import anarchy.minesky.core.command.PingCommand;
import anarchy.minesky.core.command.ReplyCommand;
import anarchy.minesky.core.command.TellCommand;
import anarchy.minesky.core.command.TeleportAdminCommand;
import anarchy.minesky.core.command.TempoJogoCommand;
import anarchy.minesky.core.command.TpAutoCommand;
import anarchy.minesky.core.command.TpaAcceptCommand;
import anarchy.minesky.core.command.TpaCommand;
import anarchy.minesky.core.command.TpaDenyCommand;
import anarchy.minesky.core.command.TpaHereCommand;
import anarchy.minesky.core.command.EditWarpCommand;
import anarchy.minesky.core.command.DelHomeCommand;
import anarchy.minesky.core.command.HomeCommand;
import anarchy.minesky.core.command.SetHomeCommand;
import anarchy.minesky.core.command.SetWarpCommand;
import anarchy.minesky.core.command.SpawnCommand;
import anarchy.minesky.core.command.AmigoCommand;
import anarchy.minesky.core.command.ConviteCommand;
import anarchy.minesky.core.command.EscMenuCommand;
import anarchy.minesky.core.command.ReferralAdminHandler;
import anarchy.minesky.core.command.BlocksAdminHandler;
import anarchy.minesky.core.impl.blocks.BlockManager;
import anarchy.minesky.core.impl.blocks.BlockSettings;
import anarchy.minesky.core.impl.blocks.BlockStorage;
import anarchy.minesky.core.impl.scheduling.PlayerTickHub;
import anarchy.minesky.core.command.WarpCommand;
import anarchy.minesky.core.impl.config.MessagesManager;
import anarchy.minesky.core.impl.dialogapi.DialogManager;
import anarchy.minesky.core.impl.feedback.FeedbackListener;
import anarchy.minesky.core.impl.feedback.FeedbackManager;
import anarchy.minesky.core.impl.sounds.GlobalSoundSettings;
import anarchy.minesky.core.impl.text.MaterialTranslationsImpl;
import anarchy.minesky.core.impl.sounds.UiSoundsAPIImpl;
import anarchy.minesky.core.impl.locator.LocatorManager;
import anarchy.minesky.core.impl.messaging.PrivateMessageService;
import anarchy.minesky.core.impl.tpa.TpaManager;
import anarchy.minesky.core.impl.tpa.TpaSettings;
import anarchy.minesky.core.impl.warps.WarpManager;
import anarchy.minesky.core.impl.warps.WarpSettings;
import anarchy.minesky.core.impl.warps.WarpStorage;
import anarchy.minesky.core.listener.*;
import anarchy.minesky.core.api.player.PlayerPingResolver;
import anarchy.minesky.core.impl.homes.HomeManager;
import anarchy.minesky.core.impl.homes.HomeRepository;
import anarchy.minesky.core.impl.homes.HomeSettings;
import anarchy.minesky.core.impl.database.DatabaseManager;
import anarchy.minesky.core.impl.database.DatabaseSettings;
import anarchy.minesky.core.impl.playerprefs.ConfigManager;
import anarchy.minesky.core.impl.escmenu.EscMenuConfigLoader;
import anarchy.minesky.core.impl.escmenu.EscMenuDefinition;
import anarchy.minesky.core.impl.escmenu.EscMenuRuntime;
import anarchy.minesky.core.impl.economy.AnarchyEconomyQueryProvider;
import anarchy.minesky.core.impl.escmenu.economy.AnarchyEconomyMoneyProvider;
import anarchy.minesky.core.impl.leaderboards.LeaderboardDialog;
import anarchy.minesky.core.impl.leaderboards.LeaderboardService;
import anarchy.minesky.core.impl.stats.LeaderboardSettings;
import anarchy.minesky.core.impl.stats.PlayerStatsRepository;
import anarchy.minesky.core.impl.stats.PlayerStatsService;
import anarchy.minesky.core.impl.stats.PlayerStatsWeeklyRepository;
import anarchy.minesky.core.impl.stats.WeeklyStatsSyncService;
import anarchy.minesky.core.impl.presence.PlayerPresenceRepository;
import anarchy.minesky.core.impl.presence.PlayerPresenceTracker;
import anarchy.minesky.core.listener.PlayerPresenceListener;
import anarchy.minesky.core.listener.PlayerStatsListener;
import anarchy.minesky.core.command.LeaderboardsCommand;
import anarchy.minesky.core.command.OtpCommand;
import anarchy.minesky.core.command.SeenCommand;
import anarchy.minesky.core.command.StatsCommand;
import anarchy.minesky.core.command.InvSeeCommand;
import anarchy.minesky.core.command.EnderChestCommand;
import anarchy.minesky.core.command.CommandPlayers;
import anarchy.minesky.core.impl.playerlookup.PlayerLookup;
import anarchy.minesky.core.impl.staffinventory.OfflinePlayerDataService;
import anarchy.minesky.core.impl.staffinventory.PlayerDataFileLocator;
import anarchy.minesky.core.impl.staffinventory.StaffInventoryService;
import anarchy.minesky.core.impl.profile.PlayerProfileFlow;
import anarchy.minesky.core.impl.profile.PlayerProfileGui;
import anarchy.minesky.core.impl.clans.AnarchyClansQueryProvider;
import anarchy.minesky.core.impl.combat.CombatStatsRepository;
import anarchy.minesky.core.impl.profile.PlayerProfileLoader;
import anarchy.minesky.core.listener.PlayerProfileListener;
import anarchy.minesky.core.impl.playerprefs.EscPauseMenuSupport;
import anarchy.minesky.core.impl.playerprefs.PlayerConfigAPIImpl;
import anarchy.minesky.core.impl.playerprefs.PlayerPreferencesRepository;
import anarchy.minesky.core.impl.friends.FriendsManager;
import anarchy.minesky.core.impl.friends.FriendsRepository;
import anarchy.minesky.core.impl.playerdata.PlayerDataAPIImpl;
import anarchy.minesky.core.impl.playerprefs.PlayerPreferencesService;
import anarchy.minesky.core.command.GuardCommandHandler;
import anarchy.minesky.core.command.KitsCommand;
import anarchy.minesky.core.command.KitsCommandHandler;
import anarchy.minesky.core.impl.customtext.CustomTextStorage;
import anarchy.minesky.core.impl.kits.KitCooldownStorage;
import anarchy.minesky.core.impl.kits.KitManager;
import anarchy.minesky.core.impl.kits.KitStorage;
import anarchy.minesky.core.impl.kits.StarterKitSettings;
import anarchy.minesky.core.listener.KitListener;
import anarchy.minesky.core.listener.StarterKitListener;
import anarchy.minesky.core.impl.guard.GuardJoinListener;
import anarchy.minesky.core.impl.guard.GuardManager;
import anarchy.minesky.core.impl.guard.GuardPacketListener;
import anarchy.minesky.core.impl.guard.GuardPlayerSnapshot;
import anarchy.minesky.core.impl.guard.GuardRepository;
import anarchy.minesky.core.impl.guard.GuardSettings;
import anarchy.minesky.core.impl.guard.fog.FogListener;
import anarchy.minesky.core.impl.guard.fog.FogOfWarManager;
import anarchy.minesky.core.impl.guard.fog.FogSettings;
import anarchy.minesky.core.impl.tab.TabSettings;
import anarchy.minesky.core.impl.referral.IpHistoryRepository;
import anarchy.minesky.core.impl.referral.NoOpReferralNetworkVerifier;
import anarchy.minesky.core.impl.referral.PlayerIdentityRepository;
import anarchy.minesky.core.impl.referral.ReferralAntiAltChecker;
import anarchy.minesky.core.impl.referral.ReferralAuditRepository;
import anarchy.minesky.core.impl.referral.ReferralAnalyticsRepository;
import anarchy.minesky.core.impl.referral.ReferralManager;
import anarchy.minesky.core.impl.referral.ReferralPayoutService;
import anarchy.minesky.core.impl.referral.ReferralQualificationTracker;
import anarchy.minesky.core.impl.referral.ReferralRepository;
import anarchy.minesky.core.impl.referral.ReferralSettings;
import anarchy.minesky.core.impl.referral.economy.AnarchyEconomyFragmentProvider;
import anarchy.minesky.core.listener.ReferralListener;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.java.JavaPlugin;
import com.github.retrooper.packetevents.PacketEvents;

import java.util.List;

public final class AnarchyCore extends JavaPlugin {

    private MessagesManager messagesManager;
    private DialogManager dialogManager;
    private LocatorManager locatorManager;
    private FeedbackManager feedbackManager;
    private GlobalSoundSettings globalSoundSettings;
    private UiSoundsAPIImpl uiSoundsApi;
    private PrivateMessageService privateMessageService;
    private ChatAntifloodListener chatAntifloodListener;
    private TpaSettings tpaSettings;
    private TpaManager tpaManager;
    private WarpSettings warpSettings;
    private WarpStorage warpStorage;
    private WarpManager warpManager;
    private HomeSettings homeSettings;
    private HomeRepository homeRepository;
    private HomeManager homeManager;
    private DatabaseManager databaseManager;
    private PlayerPreferencesService playerPreferencesService;
    private PlayerConfigAPIImpl playerConfigApi;
    private PlayerDataAPIImpl playerDataApi;
    private FriendsRepository friendsRepository;
    private FriendsManager friendsManager;
    private ConfigManager configManager;
    private GuardSettings guardSettings;
    private GuardManager guardManager;
    private GuardCommandHandler guardCommandHandler;
    private GuardPacketListener guardPacketListener;
    private FogSettings fogSettings;
    private FogOfWarManager fogOfWar;
    private KitStorage kitStorage;
    private KitCooldownStorage kitCooldownStorage;
    private KitManager kitManager;
    private KitsCommandHandler kitsCommandHandler;
    private StarterKitSettings starterKitSettings;
    private CustomTextStorage customTextStorage;
    private MaterialTranslationsImpl materialTranslations;
    private TabSettings tabSettings;
    private ReferralSettings referralSettings;
    private ReferralManager referralManager;
    private ReferralAdminHandler referralAdminHandler;
    private ReferralQualificationTracker referralQualificationTracker;
    private ScheduledTask referralTickTask;
    private PlayerTickHub playerTickHub;
    private BlockSettings blockSettings;
    private BlockStorage blockStorage;
    private BlockManager blockManager;
    private BlocksAdminHandler blocksAdminHandler;
    private EscMenuRuntime escMenuRuntime;
    private AnarchyEconomyMoneyProvider economyMoneyProvider;
    private AnarchyEconomyQueryProvider economyQueryProvider;
    private PlayerStatsService playerStatsService;
    private LeaderboardDialog leaderboardDialog;
    private PlayerProfileFlow playerProfileFlow;
    private CombatStatsRepository combatStatsRepository;
    private AnarchyClansQueryProvider clansQueryProvider;
    private PlayerPresenceRepository playerPresenceRepository;
    private PlayerPresenceTracker playerPresenceTracker;
    private PlayerLookup playerLookup;
    private StaffInventoryService staffInventoryService;
    private BedrockPingListener bedrockPingListener;

    @Override
    public void onEnable() {
        EscPauseMenuSupport.logRegistryStatus(this);
        saveDefaultConfig();

        this.messagesManager = new MessagesManager(this);
        this.tpaSettings = new TpaSettings(this);
        this.warpSettings = new WarpSettings(this);
        this.warpStorage = new WarpStorage(this);
        this.warpStorage.load();

        this.kitStorage = new KitStorage(this);
        this.kitStorage.load();

        this.playerTickHub = new PlayerTickHub(this);
        getServer().getPluginManager().registerEvents(new PlayerTickHubListener(playerTickHub), this);

        this.locatorManager = new LocatorManager(this);
        this.locatorManager.start();

        this.materialTranslations = new MaterialTranslationsImpl(this);
        this.materialTranslations.register();

        this.dialogManager = new DialogManager(this, materialTranslations);
        this.dialogManager.start();

        this.globalSoundSettings = new GlobalSoundSettings(this);
        this.uiSoundsApi = new UiSoundsAPIImpl(this, globalSoundSettings);
        this.uiSoundsApi.register();

        this.feedbackManager = new FeedbackManager(this, uiSoundsApi);
        this.feedbackManager.start();
        getServer().getPluginManager().registerEvents(new FeedbackListener(feedbackManager), this);

        this.blockSettings = new BlockSettings(this);
        this.blockStorage = new BlockStorage(this, blockSettings);
        this.blockStorage.load();
        this.blockManager = new BlockManager(this, blockSettings, blockStorage);
        this.blocksAdminHandler = new BlocksAdminHandler(blockManager, messagesManager, feedbackManager);
        getServer().getPluginManager().registerEvents(new BlocksListener(blockManager), this);

        this.databaseManager = new DatabaseManager(this);
        DatabaseSettings databaseSettings = new DatabaseSettings(this);
        try {
            databaseManager.start(databaseSettings);
        } catch (Exception e) {
            getLogger().severe("Falha ao iniciar database: " + e.getMessage());
        }

        PlayerStatsRepository playerStatsRepository = new PlayerStatsRepository(databaseManager);
        this.combatStatsRepository = new CombatStatsRepository(databaseManager);
        this.clansQueryProvider = new AnarchyClansQueryProvider(this, combatStatsRepository);
        this.clansQueryProvider.start();

        this.economyQueryProvider = new AnarchyEconomyQueryProvider(this);
        this.economyQueryProvider.start();

        PlayerStatsWeeklyRepository playerStatsWeeklyRepository = new PlayerStatsWeeklyRepository(databaseManager);
        LeaderboardSettings leaderboardSettings = new LeaderboardSettings(this);
        WeeklyStatsSyncService weeklyStatsSync =
                new WeeklyStatsSyncService(playerStatsWeeklyRepository, leaderboardSettings);
        this.playerStatsService = new PlayerStatsService(
                this, playerStatsRepository, clansQueryProvider, weeklyStatsSync);
        this.playerStatsService.start();
        getServer().getPluginManager().registerEvents(new PlayerStatsListener(playerStatsService), this);

        this.playerPresenceRepository = new PlayerPresenceRepository(databaseManager);
        this.playerPresenceTracker = new PlayerPresenceTracker(this, playerPresenceRepository);
        getServer().getPluginManager().registerEvents(new PlayerPresenceListener(playerPresenceTracker), this);
        getServer().getOnlinePlayers().forEach(playerPresenceTracker::trackExistingOnline);

        PlayerPreferencesRepository preferencesRepository = new PlayerPreferencesRepository(this, databaseManager);
        this.playerPreferencesService = new PlayerPreferencesService(preferencesRepository);
        this.playerConfigApi = new PlayerConfigAPIImpl(this, playerPreferencesService);
        this.playerConfigApi.registerCoreDefaults(messagesManager);
        this.playerConfigApi.register();
        this.playerDataApi = new PlayerDataAPIImpl(this, databaseManager);
        this.playerDataApi.register();

        PlayerDataFileLocator playerDataFileLocator = new PlayerDataFileLocator(this);
        this.playerLookup = new PlayerLookup(databaseManager, playerDataFileLocator);
        CommandPlayers.bind(playerLookup);

        OfflinePlayerDataService offlinePlayerDataService =
                new OfflinePlayerDataService(this, playerDataFileLocator);
        this.staffInventoryService = new StaffInventoryService(
                this, messagesManager, feedbackManager, offlinePlayerDataService);
        getServer().getPluginManager().registerEvents(
                new StaffInventoryListener(this, staffInventoryService), this);
        this.kitCooldownStorage = new KitCooldownStorage(this, playerDataApi);
        this.kitCooldownStorage.migrateLegacyFile();
        this.friendsRepository = new FriendsRepository(databaseManager);
        playerPreferencesService.attachFriendsRepository(friendsRepository);
        this.configManager = new ConfigManager(
                messagesManager, feedbackManager, playerPreferencesService, playerConfigApi.registry(), uiSoundsApi);

        this.privateMessageService = new PrivateMessageService(
                messagesManager, feedbackManager, playerPreferencesService, configManager);
        this.chatAntifloodListener = new ChatAntifloodListener(
                this, messagesManager, feedbackManager, privateMessageService, playerConfigApi);
        getServer().getPluginManager().registerEvents(chatAntifloodListener, this);

        this.tpaManager = new TpaManager(this, messagesManager, feedbackManager, tpaSettings, playerPreferencesService);
        getServer().getPluginManager().registerEvents(new TpaListener(tpaManager), this);

        this.friendsManager = new FriendsManager(
                this,
                messagesManager,
                feedbackManager,
                friendsRepository,
                playerDataApi,
                privateMessageService,
                tpaManager,
                playerConfigApi,
                configManager);

        this.warpManager = new WarpManager(this, messagesManager, feedbackManager, warpSettings, warpStorage);
        getServer().getPluginManager().registerEvents(new WarpListener(warpManager, warpManager.spawnHandler()), this);

        this.homeSettings = new HomeSettings(this);
        this.homeRepository = new HomeRepository(this, databaseManager, homeSettings);
        this.homeManager = new HomeManager(this, messagesManager, feedbackManager, homeSettings, homeRepository);
        getServer().getPluginManager().registerEvents(new HomeListener(homeManager), this);

        this.tabSettings = new TabSettings(this);

        this.referralSettings = new ReferralSettings(this);
        ReferralRepository referralRepository = new ReferralRepository(databaseManager);
        ReferralAuditRepository referralAuditRepository = new ReferralAuditRepository(databaseManager);
        IpHistoryRepository ipHistoryRepository = new IpHistoryRepository(databaseManager, referralSettings);
        PlayerIdentityRepository playerIdentityRepository = new PlayerIdentityRepository(databaseManager);
        ReferralAntiAltChecker referralAntiAltChecker = new ReferralAntiAltChecker(
                referralSettings,
                referralRepository,
                ipHistoryRepository,
                playerIdentityRepository,
                new NoOpReferralNetworkVerifier());
        this.referralQualificationTracker = new ReferralQualificationTracker(this, referralSettings, referralRepository);
        AnarchyEconomyFragmentProvider fragmentEconomy = new AnarchyEconomyFragmentProvider(this);
        ReferralPayoutService referralPayoutService = new ReferralPayoutService(
                this, referralSettings, referralRepository, referralAuditRepository, fragmentEconomy);
        this.referralManager = new ReferralManager(
                this,
                referralSettings,
                referralRepository,
                referralAuditRepository,
                referralAntiAltChecker,
                referralQualificationTracker,
                referralPayoutService,
                playerIdentityRepository,
                ipHistoryRepository,
                messagesManager,
                feedbackManager);
        this.referralAdminHandler = new ReferralAdminHandler(referralManager);
        fragmentEconomy.start(referralManager::processQualifiedPayouts);
        getServer().getPluginManager().registerEvents(
                new ReferralListener(referralManager, referralQualificationTracker), this);
        this.referralTickTask = getServer().getGlobalRegionScheduler().runAtFixedRate(
                this, task -> referralManager.tickGlobal(), 40L, 20L);

        this.guardSettings = new GuardSettings(this);
        GuardRepository guardRepository = new GuardRepository(this, databaseManager, guardSettings);
        GuardPlayerSnapshot guardSnapshots = new GuardPlayerSnapshot();
        this.guardManager = new GuardManager(this, guardSettings, guardRepository, guardSnapshots);
        this.guardPacketListener = new GuardPacketListener(this, guardManager);
        if (PacketEvents.getAPI() == null) {
            getLogger().severe("PacketEvents API indisponível — AnarchyGuard desativado. Instale o plugin packetevents.");
        } else {
            PacketEvents.getAPI().getEventManager().registerListener(guardPacketListener);
        }
        getServer().getPluginManager().registerEvents(new GuardJoinListener(guardManager), this);
        referralManager.bindGuardManager(guardManager);
        this.fogSettings = new FogSettings(this);
        this.fogOfWar = new FogOfWarManager(this, fogSettings, locatorManager);
        this.fogOfWar.start();
        getServer().getPluginManager().registerEvents(new FogListener(fogOfWar), this);
        this.guardCommandHandler = new GuardCommandHandler(guardManager, fogOfWar, messagesManager, feedbackManager);

        this.kitManager = new KitManager(messagesManager, feedbackManager, kitStorage, kitCooldownStorage);
        this.kitsCommandHandler = new KitsCommandHandler(kitManager, messagesManager, feedbackManager);
        this.starterKitSettings = new StarterKitSettings(this);
        getServer().getPluginManager().registerEvents(new KitListener(kitManager), this);
        getServer().getPluginManager().registerEvents(new StarterKitListener(this, starterKitSettings, kitManager), this);

        this.customTextStorage = new CustomTextStorage(this);
        this.customTextStorage.load();

        if(getServer().getPluginManager().isPluginEnabled("SkinsRestorer")) {
            getLogger().info("Registrado evento de join para o SkinsRestorer");
            getServer().getPluginManager().registerEvents(new SkinJoinApplier(this), this);
        }

        this.economyMoneyProvider = new AnarchyEconomyMoneyProvider(this);
        this.economyMoneyProvider.start();

        LeaderboardService leaderboardService = new LeaderboardService(
                this,
                playerStatsService,
                clansQueryProvider,
                economyQueryProvider,
                playerStatsWeeklyRepository,
                leaderboardSettings);

        PlayerProfileLoader profileLoader = new PlayerProfileLoader(
                this, playerStatsService.repository(), clansQueryProvider, economyQueryProvider);
        PlayerProfileGui profileGui = new PlayerProfileGui(this);
        this.playerProfileFlow =
                new PlayerProfileFlow(this, profileLoader, profileGui, messagesManager, feedbackManager);
        getServer().getPluginManager().registerEvents(new PlayerProfileListener(playerProfileFlow), this);

        this.leaderboardDialog = new LeaderboardDialog(this, dialogManager, leaderboardService, playerProfileFlow);

        EscMenuDefinition escMenuDefinition = loadEscMenuDefinition();
        this.escMenuRuntime = new EscMenuRuntime(
                this,
                escMenuDefinition,
                dialogManager,
                configManager,
                referralManager,
                friendsManager,
                feedbackManager,
                economyMoneyProvider,
                leaderboardDialog,
                playerProfileFlow);

        registerCommands();

        getServer().getPluginManager().registerEvents(new PlayerEvents(), this);
        this.bedrockPingListener = new BedrockPingListener();
        getServer().getMessenger().registerIncomingPluginChannel(this, BedrockPingListener.CHANNEL, bedrockPingListener);
        getServer().getMessenger().registerOutgoingPluginChannel(this, anarchy.minesky.core.impl.guard.GuardManager.PROXY_KICK_CHANNEL);
        getServer().getPluginManager().registerEvents(new FriendsJoinListener(friendsManager), this);
        getServer().getPluginManager().registerEvents(
                new PlayerPreferencesListener(this, playerPreferencesService, escMenuRuntime, playerDataApi, tpaManager),
                this);
        getServer().getOnlinePlayers().forEach(p -> {
            playerPreferencesService.loadPlayer(p.getUniqueId());
            if (kitManager != null) {
                kitManager.preloadPlayer(p.getUniqueId());
            }
            if (playerStatsService != null) {
                playerStatsService.onJoin(p);
            }
        });
        getServer().getPluginManager().registerEvents(new PluginCommandBlockListener(tabSettings), this);
    }

    private void registerCommands() {
        PingCommand pingCommand = new PingCommand(messagesManager, feedbackManager);
        bind("ping", "Mostra seu ping ou o de outro jogador", List.of(), pingCommand, pingCommand);

        TempoJogoCommand tempoJogoCommand = new TempoJogoCommand(messagesManager, feedbackManager);
        bind(
                "tempojogo",
                "Mostra tempo de jogo (estatísticas vanilla)",
                List.of("playtime", "pt"),
                tempoJogoCommand,
                tempoJogoCommand);

        HealCommand healCommand = new HealCommand(messagesManager, feedbackManager);
        bind("heal", "Restaura sua vida ou a de outro jogador", List.of(), healCommand, healCommand);

        TeleportAdminCommand tpCommand = new TeleportAdminCommand(this, messagesManager, feedbackManager, tpaManager, false);
        bind("tp", "Teleporta até um jogador, outro jogador ou coordenadas", List.of("teleport"), tpCommand, tpCommand);

        TeleportAdminCommand tpHereCommand = new TeleportAdminCommand(this, messagesManager, feedbackManager, tpaManager, true);
        bind("tphere", "Puxa um jogador até você", List.of("tph"), tpHereCommand, tpHereCommand);

        GiveItemCommand giveItemCommand = new GiveItemCommand(messagesManager, feedbackManager);
        bind("i", "Dá um item para você", List.of("item"), giveItemCommand, giveItemCommand);

        GamemodeCommand gamemodeCommand = new GamemodeCommand(this, messagesManager, feedbackManager);
        bind("gm", "Altera o modo de jogo", List.of(), gamemodeCommand, gamemodeCommand);
        bind("gmc", "Atalho de gamemode criativo", List.of(), gamemodeCommand, gamemodeCommand);
        bind("gms", "Atalho de gamemode sobrevivência", List.of(), gamemodeCommand, gamemodeCommand);
        bind("gma", "Atalho de gamemode aventura", List.of(), gamemodeCommand, gamemodeCommand);
        bind("gmsp", "Atalho de gamemode espectador", List.of(), gamemodeCommand, gamemodeCommand);

        NvCommand nvCommand = new NvCommand(messagesManager, feedbackManager);
        bind("nv", "Ativa ou desativa visão noturna", List.of(), nvCommand, nvCommand);

        BroadcastCommand broadcastCommand = new BroadcastCommand(messagesManager, feedbackManager, globalSoundSettings);
        bind("broadcast", "Envia um anúncio global", List.of("bc", "anuncio"), broadcastCommand, broadcastCommand);

        ItemNameCommand itemNameCommand = new ItemNameCommand(messagesManager, feedbackManager);
        bind("itemname", "Altera o nome do item na mão", List.of("iname", "rename"), itemNameCommand, itemNameCommand);

        LoreCommand loreCommand = new LoreCommand(messagesManager, feedbackManager);
        bind("lore", "Edita a lore do item na mão", List.of(), loreCommand, loreCommand);

        TellCommand tellCommand = new TellCommand(messagesManager, feedbackManager, privateMessageService);
        bind("tell", "Envia mensagem privada", List.of("msg", "w", "whisper"), tellCommand, tellCommand);

        bind("r", "Responde a última mensagem privada", List.of("responder"), new ReplyCommand(messagesManager, privateMessageService), null);

        AnalyticsCommandHandler analyticsCommandHandler = new AnalyticsCommandHandler(
                this, messagesManager, new ReferralAnalyticsRepository(databaseManager));
        AnarchyCoreCommand coreCommand = new AnarchyCoreCommand(
                this, messagesManager, feedbackManager, guardCommandHandler, kitsCommandHandler,
                referralAdminHandler, blocksAdminHandler, analyticsCommandHandler);
        bind("anarchycore", "Comandos administrativos do AnarchyCore", List.of("acore", "minesky"), coreCommand, coreCommand);

        KitsCommand kitsCommand = new KitsCommand(messagesManager, kitManager);
        bind("kits", "Abre o menu de kits", List.of("kit"), kitsCommand, null);

        TpaCommand tpaCommand = new TpaCommand(messagesManager, feedbackManager, tpaManager);
        bind("tpa", "Pede teleporte até um jogador", List.of(), tpaCommand, tpaCommand);

        TpaHereCommand tpaHereCommand = new TpaHereCommand(messagesManager, feedbackManager, tpaManager);
        bind("tpaqui", "Pede para puxar um jogador até você", List.of("tpahere"), tpaHereCommand, tpaHereCommand);

        TpaAcceptCommand tpaAcceptCommand = new TpaAcceptCommand(messagesManager, tpaManager);
        bind("tpaceitar", "Aceita um pedido de TPA", List.of("tpaccept"), tpaAcceptCommand, tpaAcceptCommand);

        TpaDenyCommand tpaDenyCommand = new TpaDenyCommand(messagesManager, tpaManager);
        bind("tpanegar", "Nega um pedido de TPA", List.of("tpdeny"), tpaDenyCommand, tpaDenyCommand);

        TpAutoCommand tpAutoCommand = new TpAutoCommand(messagesManager, tpaManager);
        bind("tpauto", "Aceita pedidos de TPA automaticamente", List.of(), tpAutoCommand, tpAutoCommand);

        WarpCommand warpCommand = new WarpCommand(messagesManager, warpManager);
        bind("warp", "Lista ou teleporta para uma warp", List.of("warps"), warpCommand, warpCommand);

        bind("spawn", "Teleporta para a warp spawn", List.of(), new SpawnCommand(messagesManager, warpManager), null);

        SetWarpCommand setWarpCommand = new SetWarpCommand(messagesManager, warpManager);
        bind("setwarp", "Cria uma warp na sua posição", List.of(), setWarpCommand, setWarpCommand);

        EditWarpCommand editWarpCommand = new EditWarpCommand(messagesManager, warpManager);
        bind("editwarp", "Edita nome e ícone de uma warp", List.of(), editWarpCommand, editWarpCommand);

        HomeCommand homeCommand = new HomeCommand(messagesManager, homeManager);
        bind("home", "Lista ou teleporta para uma home", List.of("homes"), homeCommand, homeCommand);

        SetHomeCommand setHomeCommand = new SetHomeCommand(messagesManager, homeManager);
        bind("sethome", "Cria ou atualiza uma home", List.of(), setHomeCommand, setHomeCommand);

        DelHomeCommand delHomeCommand = new DelHomeCommand(messagesManager, homeManager);
        bind("delhome", "Remove uma home", List.of(), delHomeCommand, delHomeCommand);

        bind(
                "config",
                "Abre suas preferências MineSky",
                List.of("configurar", "personalizar", "preferencias", "settings"),
                new ConfigCommand(messagesManager, configManager),
                null);

        AmigoCommand amigoCommand = new AmigoCommand(messagesManager, feedbackManager, friendsManager);
        bind("amigo", "Lista de amigos (menu) ou adicionar/remover/listar", List.of("amigos", "friends"), amigoCommand, amigoCommand);

        ConviteCommand conviteCommand = new ConviteCommand(messagesManager, feedbackManager, referralManager);
        bind("convite", "Código de convite e indicações", List.of("indicar", "referral"), conviteCommand, conviteCommand);

        bind("mercado", "Mostra o link da loja online", List.of("lojaonline"), new MercadoCommand(messagesManager), null);

        CustomTextCommand customTextCommand = new CustomTextCommand(messagesManager, customTextStorage);
        bind("customtext", "Exibe mensagens do custom.txt", List.of("ctext", "ct"), customTextCommand, customTextCommand);

        LeaderboardsCommand leaderboardsCommand = new LeaderboardsCommand(this, messagesManager, leaderboardDialog);
        bind("leaderboards", "Rankings do servidor", List.of("top", "ranking", "ranks"), leaderboardsCommand, null);
        bind("top", "Rankings do servidor", List.of(), leaderboardsCommand, null);

        StatsCommand statsCommand = new StatsCommand(this, messagesManager, feedbackManager, playerProfileFlow);
        bind("stats", "Perfil e estatísticas", List.of("perfil", "profile"), statsCommand, statsCommand);

        SeenCommand seenCommand = new SeenCommand(
                this, messagesManager, feedbackManager, playerPresenceTracker, playerPresenceRepository);
        bind("seen", "Última vez visto de um jogador", List.of(), seenCommand, seenCommand);

        OtpCommand otpCommand = new OtpCommand(this, messagesManager, feedbackManager, playerPresenceRepository);
        bind("otp", "Teleporta até o último logout de um jogador", List.of(), otpCommand, otpCommand);

        InvSeeCommand invSeeCommand = new InvSeeCommand(
                this, messagesManager, feedbackManager, playerLookup, staffInventoryService);
        bind("inv", "Visualiza ou edita inventário de jogadores", List.of("invsee"), invSeeCommand, invSeeCommand);

        EnderChestCommand enderChestCommand = new EnderChestCommand(
                this, messagesManager, feedbackManager, playerLookup, staffInventoryService);
        bind("enderchest", "Abre enderchest próprio ou de outros", List.of("ec"), enderChestCommand, enderChestCommand);

        if (escMenuRuntime.definition().commandEnabled()) {
            EscMenuDefinition esc = escMenuRuntime.definition();
            EscMenuCommand escMenuCommand = new EscMenuCommand(messagesManager, feedbackManager, escMenuRuntime);
            bind(esc.commandName(), "Abre o hub do servidor (menu ESC)", esc.commandAliases(), escMenuCommand, null);
        }
    }

    private EscMenuDefinition loadEscMenuDefinition() {
        try {
            return EscMenuConfigLoader.loadFromDataDirectory(getDataFolder().toPath());
        } catch (Exception error) {
            getLogger().warning("[AnarchyCore] Falha ao carregar esc-menu.yml em runtime: " + error.getMessage());
            try {
                return EscMenuConfigLoader.loadFromResourceOnly();
            } catch (Exception fallback) {
                throw new IllegalStateException("esc-menu.yml embutido ausente", fallback);
            }
        }
    }

    private void bind(
            String name,
            String description,
            List<String> aliases,
            CommandExecutor executor,
            TabCompleter tabCompleter) {
        registerCommand(name, description, aliases, new LegacyBukkitBasicCommand(name, executor, tabCompleter));
    }

    public void reloadPlugin() {
        reloadConfig();
        messagesManager.reload();
        if (tpaSettings != null) {
            tpaSettings.reload();
        }
        if (warpSettings != null) {
            warpSettings.reload();
        }
        if (warpManager != null) {
            warpManager.reloadStorage();
        }
        if (kitManager != null) {
            kitManager.reloadStorage();
        }
        if (starterKitSettings != null) {
            starterKitSettings.reload();
        }
        if (customTextStorage != null) {
            customTextStorage.load();
        }
        if (homeSettings != null) {
            homeSettings.reload();
        }
        if (globalSoundSettings != null) {
            globalSoundSettings.reload(this);
        }
        if (feedbackManager != null) {
            feedbackManager.reloadConfig();
        }
        if (chatAntifloodListener != null) {
            chatAntifloodListener.reloadConfig();
        }
        if (locatorManager != null) {
            locatorManager.reloadConfig();
        }
        if (guardSettings != null) {
            guardSettings.reload();
        }
        if (tabSettings != null) {
            tabSettings.reload();
        }
        if (fogOfWar != null) {
            fogOfWar.reload();
        }
        if (materialTranslations != null) {
            materialTranslations.reload();
            if (dialogManager != null) {
                dialogManager.reloadMaterialSearch();
            }
        }
        if (referralSettings != null) {
            referralSettings.reload();
        }
        if (referralManager != null) {
            referralManager.reload();
        }
        if (blockManager != null) {
            blockManager.reload();
        }
    }

    public GuardManager guardManager() {
        return guardManager;
    }

    public PlayerPreferencesService playerPreferences() {
        return playerPreferencesService;
    }

    public PlayerDataAPIImpl playerData() {
        return playerDataApi;
    }

    public PlayerTickHub playerTickHub() {
        return playerTickHub;
    }

    public BlockManager blockManager() {
        return blockManager;
    }

    @Override
    public void onDisable() {
        if (bedrockPingListener != null) {
            getServer().getMessenger().unregisterIncomingPluginChannel(this, BedrockPingListener.CHANNEL, bedrockPingListener);
            bedrockPingListener = null;
        }
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, anarchy.minesky.core.impl.guard.GuardManager.PROXY_KICK_CHANNEL);
        PlayerPingResolver.clearBedrockPings();
        if (blockManager != null) {
            blockManager.shutdown();
            blockManager = null;
        }
        blockStorage = null;
        blockSettings = null;
        blocksAdminHandler = null;
        if (playerTickHub != null) {
            playerTickHub.shutdown();
            playerTickHub = null;
        }
        if (referralTickTask != null) {
            referralTickTask.cancel();
            referralTickTask = null;
        }
        if (referralManager != null) {
            referralManager.shutdown();
            referralManager = null;
        }
        referralQualificationTracker = null;
        referralAdminHandler = null;
        referralSettings = null;
        if (fogOfWar != null) {
            fogOfWar.stop();
            fogOfWar = null;
        }
        if (guardManager != null) {
            guardManager.shutdown();
            guardManager = null;
        }
        if (guardPacketListener != null && PacketEvents.getAPI() != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(guardPacketListener);
            guardPacketListener = null;
        }
        if (uiSoundsApi != null) {
            uiSoundsApi.unregister();
            uiSoundsApi = null;
        }
        globalSoundSettings = null;
        if (feedbackManager != null) {
            feedbackManager.stop();
            feedbackManager = null;
        }
        if (dialogManager != null) {
            dialogManager.stop();
            dialogManager = null;
        }
        if (materialTranslations != null) {
            materialTranslations.unregister();
            materialTranslations = null;
        }
        if (locatorManager != null) {
            locatorManager.stop();
            locatorManager = null;
        }
        if (tpaManager != null) {
            tpaManager.shutdown();
        }
        tpaManager = null;
        tpaSettings = null;
        warpManager = null;
        warpStorage = null;
        warpSettings = null;
        homeManager = null;
        homeRepository = null;
        homeSettings = null;
        friendsManager = null;
        friendsRepository = null;
        if (playerStatsService != null) {
            playerStatsService.shutdown();
            playerStatsService = null;
        }
        if (playerPresenceTracker != null) {
            playerPresenceTracker.flushOnlineSync();
            playerPresenceTracker = null;
        }
        playerPresenceRepository = null;
        if (databaseManager != null) {
            if (playerPreferencesService != null) {
                getServer().getOnlinePlayers().forEach(p -> playerPreferencesService.unloadPlayer(p.getUniqueId()));
                playerPreferencesService.flushAllCachedSync();
            }
            databaseManager.shutdown();
            databaseManager = null;
        }
        if (playerConfigApi != null) {
            playerConfigApi.unregister();
            playerConfigApi = null;
        }
        if (playerDataApi != null) {
            playerDataApi.unregister();
            playerDataApi = null;
        }
        playerPreferencesService = null;
        configManager = null;
        escMenuRuntime = null;
        leaderboardDialog = null;
        if (clansQueryProvider != null) {
            clansQueryProvider.shutdown();
            clansQueryProvider = null;
        }
        if (economyQueryProvider != null) {
            economyQueryProvider.shutdown();
            economyQueryProvider = null;
        }
        if (economyMoneyProvider != null) {
            economyMoneyProvider.shutdown();
            economyMoneyProvider = null;
        }
    }
}
