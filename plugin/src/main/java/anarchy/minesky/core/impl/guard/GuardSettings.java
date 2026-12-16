package anarchy.minesky.core.impl.guard;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class GuardSettings {

    public enum TimeoutAction {
        FLAG_ONLY,
        PUNISH,
        IGNORE
    }

    /** Configuração do webhook do Discord (alerts.webhook). */
    public record WebhookSettings(
            boolean enabled,
            String url,
            String username,
            String avatarUrl,
            String embedColor,
            String serverName,
            boolean includeTimeout,
            boolean includeBrand) {

        public static WebhookSettings disabled() {
            return new WebhookSettings(false, "", "AnarchyGuard", "", "#E74C3C", "Semi-Anarquia", false, false);
        }
    }

    /**
     * Snapshot imutável publicado de uma vez no reload. Threads de região leem
     * um objeto consistente em vez de campos mutáveis individuais.
     */
    public record Snapshot(
            boolean enabled,
            boolean debugConsole,
            boolean instantPacketBurst,
            boolean acceptTranslationKeyEcho,
            int joinDelayTicks,
            int linesPerSign,
            int openDelayTicks,
            int closeDelayTicks,
            int responseTimeoutTicks,
            int virtualSignYOffset,
            String bypassPermission,
            String punishmentReason,
            String kickMessage,
            boolean proxyKick,
            List<GuardPunishmentStep> punishmentSteps,
            Map<String, GuardProbe> probes,
            int maxHistoryEntries,
            TimeoutAction timeoutAction,
            int timeoutPunishAfter,
            Set<String> suspiciousBrands,
            Set<String> suspiciousChannels,
            boolean alertsEnabled,
            String alertsPermission,
            long alertsCooldownMillis,
            boolean alertsNotifyOnTimeout,
            boolean alertsNotifyOnBrand,
            WebhookSettings webhook) {}

    private final Plugin plugin;
    private volatile Snapshot snapshot;

    public GuardSettings(Plugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "guard.yml");
        if (!file.exists()) {
            plugin.saveResource("guard.yml", false);
        }
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);

        boolean enabled = config.getBoolean("enabled", true);
        boolean debugConsole = config.getBoolean("debug", false);
        boolean instantPacketBurst = config.getBoolean("instant-packet-burst", true);
        boolean acceptTranslationKeyEcho = config.getBoolean("accept-translation-key-echo", false);
        int joinDelayTicks = Math.max(0, config.getInt("join-delay-ticks", 40));
        int linesPerSign = Math.clamp(config.getInt("lines-per-sign", 4), 1, 4);
        int openDelayTicks = Math.max(0, config.getInt("open-delay-ticks", 2));
        int closeDelayTicks = Math.max(0, config.getInt("close-delay-ticks", 4));
        int responseTimeoutTicks = Math.max(20, config.getInt("response-timeout-ticks", 60));
        int virtualSignYOffset = config.getInt("virtual-sign-y-offset", -5);
        String bypassPermission = config.getString("permission-bypass", "anarchycore.guard.bypass");
        int maxHistoryEntries = config.getInt("history.max-entries-per-player", 100);
        TimeoutAction timeoutAction = parseTimeoutAction(config.getString("timeout-action", "flag-only"));
        int timeoutPunishAfter = Math.max(1, config.getInt("timeout-punish-after", 3));

        String punishmentReason = "Cliente/mod proibido detectado ({probe})";
        String kickMessage = "&c{reason}";
        boolean proxyKick = true;
        List<GuardPunishmentStep> punishmentSteps = List.of(GuardPunishmentStep.kick());

        ConfigurationSection punishSection = config.getConfigurationSection("punishments");
        if (punishSection != null) {
            punishmentReason = punishSection.getString("reason", punishmentReason);
            kickMessage = punishSection.getString("kick-message", kickMessage);
            proxyKick = punishSection.getBoolean("proxy-kick", true);
            punishmentSteps = loadSteps(punishSection.getConfigurationSection("steps"));
        }

        Map<String, GuardProbe> probes = loadProbes(config.getConfigurationSection("probes"));
        Set<String> suspiciousBrands = normalizeSet(
                config.getStringList("signals.suspicious-brands"),
                Set.of("fabric", "forge", "fml", "quilt", "liteloader"));
        Set<String> suspiciousChannels = normalizeSet(
                config.getStringList("signals.suspicious-channels"),
                Set.of("meteor-client", "wurst", "freecam", "liquidbounce", "seedcracker", "xray", "baritone"));

        boolean alertsEnabled = config.getBoolean("alerts.enabled", true);
        String alertsPermission = config.getString("alerts.permission", "anarchycore.guard.alerts");
        long alertsCooldownMillis = Math.max(0L,
                Math.round(config.getDouble("alerts.cooldown-seconds", 15.0) * 1000.0));
        boolean alertsNotifyOnTimeout = config.getBoolean("alerts.notify-on-timeout", false);
        boolean alertsNotifyOnBrand = config.getBoolean("alerts.notify-on-brand", false);
        WebhookSettings webhook = loadWebhook(config.getConfigurationSection("alerts.webhook"));

        this.snapshot = new Snapshot(
                enabled,
                debugConsole,
                instantPacketBurst,
                acceptTranslationKeyEcho,
                joinDelayTicks,
                linesPerSign,
                openDelayTicks,
                closeDelayTicks,
                responseTimeoutTicks,
                virtualSignYOffset,
                bypassPermission,
                punishmentReason,
                kickMessage,
                proxyKick,
                List.copyOf(punishmentSteps),
                Collections.unmodifiableMap(new LinkedHashMap<>(probes)),
                maxHistoryEntries,
                timeoutAction,
                timeoutPunishAfter,
                Set.copyOf(suspiciousBrands),
                Set.copyOf(suspiciousChannels),
                alertsEnabled,
                alertsPermission,
                alertsCooldownMillis,
                alertsNotifyOnTimeout,
                alertsNotifyOnBrand,
                webhook);
    }

    private static WebhookSettings loadWebhook(ConfigurationSection section) {
        if (section == null) {
            return WebhookSettings.disabled();
        }
        return new WebhookSettings(
                section.getBoolean("enabled", false),
                trimToEmpty(section.getString("url", "")),
                defaultIfBlank(section.getString("username", "AnarchyGuard"), "AnarchyGuard"),
                trimToEmpty(section.getString("avatar-url", "")),
                defaultIfBlank(section.getString("embed-color", "#E74C3C"), "#E74C3C"),
                defaultIfBlank(section.getString("server-name", "Semi-Anarquia"), "Semi-Anarquia"),
                section.getBoolean("include-timeout", false),
                section.getBoolean("include-brand", false));
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static TimeoutAction parseTimeoutAction(String raw) {
        if (raw == null || raw.isBlank()) {
            return TimeoutAction.FLAG_ONLY;
        }
        try {
            return TimeoutAction.valueOf(raw.trim().replace('-', '_').toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return TimeoutAction.FLAG_ONLY;
        }
    }

    private static Set<String> normalizeSet(List<String> values, Set<String> defaults) {
        if (values == null || values.isEmpty()) {
            return defaults;
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                normalized.add(value.trim().toLowerCase(Locale.ROOT));
            }
        }
        return normalized.isEmpty() ? defaults : normalized;
    }

    private static Map<String, GuardProbe> loadProbes(ConfigurationSection section) {
        if (section == null) {
            return Map.of();
        }
        Map<String, GuardProbe> map = new LinkedHashMap<>();
        for (String id : section.getKeys(false)) {
            ConfigurationSection probeSection = section.getConfigurationSection(id);
            if (probeSection == null) {
                continue;
            }
            if (!probeSection.getBoolean("enabled", true)) {
                continue;
            }
            String name = probeSection.getString("name", id);
            String key = probeSection.getString("translation-key");
            if (key == null || key.isBlank()) {
                continue;
            }
            String fallback = probeSection.getString("fallback");
            if (fallback == null || fallback.isBlank()) {
                fallback = "acguard:" + id;
            }
            map.put(id, new GuardProbe(id, name, key.trim(), fallback));
        }
        return Collections.unmodifiableMap(map);
    }

    private static List<GuardPunishmentStep> loadSteps(ConfigurationSection section) {
        if (section == null) {
            return List.of(GuardPunishmentStep.kick());
        }
        List<GuardPunishmentStep> steps = new ArrayList<>();
        for (String key : section.getKeys(false)) {
            ConfigurationSection stepSection = section.getConfigurationSection(key);
            if (stepSection == null) {
                continue;
            }
            String type = stepSection.getString("type", "kick");
            if ("console".equalsIgnoreCase(type)) {
                List<String> commands = stepSection.getStringList("commands");
                steps.add(GuardPunishmentStep.console(commands));
            } else {
                steps.add(GuardPunishmentStep.kick());
            }
        }
        if (steps.isEmpty()) {
            steps.add(GuardPunishmentStep.kick());
        }
        return List.copyOf(steps);
    }

    private Snapshot snapshot() {
        Snapshot current = snapshot;
        if (current == null) {
            throw new IllegalStateException("GuardSettings ainda não foi carregado");
        }
        return current;
    }

    public boolean enabled() {
        return snapshot().enabled();
    }

    public boolean debugConsole() {
        return snapshot().debugConsole();
    }

    public boolean instantPacketBurst() {
        return snapshot().instantPacketBurst();
    }

    public boolean acceptTranslationKeyEcho() {
        return snapshot().acceptTranslationKeyEcho();
    }

    public int joinDelayTicks() {
        return snapshot().joinDelayTicks();
    }

    public int linesPerSign() {
        return snapshot().linesPerSign();
    }

    public int openDelayTicks() {
        return snapshot().openDelayTicks();
    }

    public int closeDelayTicks() {
        return snapshot().closeDelayTicks();
    }

    public int responseTimeoutTicks() {
        return snapshot().responseTimeoutTicks();
    }

    public int virtualSignYOffset() {
        return snapshot().virtualSignYOffset();
    }

    public String bypassPermission() {
        return snapshot().bypassPermission();
    }

    public String punishmentReason() {
        return snapshot().punishmentReason();
    }

    public String kickMessage() {
        return snapshot().kickMessage();
    }

    public boolean proxyKick() {
        return snapshot().proxyKick();
    }

    public List<GuardPunishmentStep> punishmentSteps() {
        return snapshot().punishmentSteps();
    }

    public Map<String, GuardProbe> probes() {
        return snapshot().probes();
    }

    public int maxHistoryEntries() {
        return snapshot().maxHistoryEntries();
    }

    public TimeoutAction timeoutAction() {
        return snapshot().timeoutAction();
    }

    public int timeoutPunishAfter() {
        return snapshot().timeoutPunishAfter();
    }

    public boolean isSuspiciousBrand(String brand) {
        if (brand == null || brand.isBlank()) {
            return false;
        }
        String normalized = brand.toLowerCase(Locale.ROOT);
        for (String token : snapshot().suspiciousBrands()) {
            if (normalized.contains(token)) {
                return true;
            }
        }
        return false;
    }

    public boolean isSuspiciousChannel(String channel) {
        if (channel == null || channel.isBlank()) {
            return false;
        }
        String normalized = channel.toLowerCase(Locale.ROOT);
        for (String token : snapshot().suspiciousChannels()) {
            if (normalized.contains(token)) {
                return true;
            }
        }
        return false;
    }

    public boolean alertsEnabled() {
        return snapshot().alertsEnabled();
    }

    public String alertsPermission() {
        return snapshot().alertsPermission();
    }

    public long alertsCooldownMillis() {
        return snapshot().alertsCooldownMillis();
    }

    public boolean alertsNotifyOnTimeout() {
        return snapshot().alertsNotifyOnTimeout();
    }

    public boolean alertsNotifyOnBrand() {
        return snapshot().alertsNotifyOnBrand();
    }

    public WebhookSettings webhook() {
        return snapshot().webhook();
    }
}
