package anarchy.minesky.core.impl.guard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.plugin.Plugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Envio de alertas do AnarchyGuard para um Webhook do Discord.
 *
 * <p>100% assíncrono via {@link HttpClient#sendAsync}: nunca bloqueia região
 * nem a thread global do Folia. Não cria executor próprio (usa o do HttpClient),
 * mas o cliente é encerrado no shutdown do plugin.</p>
 */
public final class GuardWebhookNotifier {

    public record Alert(
            String playerName,
            UUID playerId,
            String title,
            String detectionName,
            String method,
            String keyOrChannel,
            String brand,
            String signals,
            String action,
            long timestampMillis) {}

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final int DEFAULT_COLOR = 0xE74C3C;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final Plugin plugin;
    private final HttpClient client;

    public GuardWebhookNotifier(Plugin plugin) {
        this.plugin = plugin;
        this.client = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    /**
     * Dispara o webhook se habilitado e com URL https válida. Retorna imediatamente.
     */
    public void send(GuardSettings.WebhookSettings settings, Alert alert) {
        if (settings == null || !settings.enabled() || alert == null) {
            return;
        }
        String url = settings.url() == null ? "" : settings.url().trim();
        if (url.isEmpty() || !url.startsWith("https://")) {
            return;
        }

        final String json;
        try {
            json = buildPayloadJson(settings, alert);
        } catch (RuntimeException error) {
            plugin.getLogger().warning("[AnarchyGuard] Webhook: falha ao montar payload: " + summary(error));
            return;
        }

        final HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("User-Agent", "AnarchyCore-AnarchyGuard")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException error) {
            plugin.getLogger().warning("[AnarchyGuard] Webhook: URL inválida em alerts.webhook.url.");
            return;
        }

        try {
            client.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                    .whenComplete((response, error) -> {
                        if (error != null) {
                            plugin.getLogger().warning("[AnarchyGuard] Webhook falhou: " + summary(error));
                            return;
                        }
                        int status = response.statusCode();
                        if (status < 200 || status >= 300) {
                            plugin.getLogger().warning("[AnarchyGuard] Webhook respondeu HTTP " + status
                                    + (status == 429 ? " (rate limit do Discord)" : ""));
                        }
                    });
        } catch (RuntimeException error) {
            plugin.getLogger().warning("[AnarchyGuard] Webhook não pôde ser enfileirado: " + summary(error));
        }
    }

    /** Encerra o cliente HTTP sem bloquear o shutdown do servidor. */
    public void close() {
        try {
            client.shutdownNow();
        } catch (RuntimeException ignored) {
            // Já encerrado ou sem operações pendentes.
        }
    }

    static String buildPayloadJson(GuardSettings.WebhookSettings settings, Alert alert) {
        JsonObject root = new JsonObject();
        if (settings.username() != null && !settings.username().isBlank()) {
            root.addProperty("username", settings.username());
        }
        if (settings.avatarUrl() != null && !settings.avatarUrl().isBlank()) {
            root.addProperty("avatar_url", settings.avatarUrl());
        }
        // Impede que nicks/ecos/canais disparem menções @everyone/@here no Discord.
        JsonObject allowedMentions = new JsonObject();
        allowedMentions.add("parse", new JsonArray());
        root.add("allowed_mentions", allowedMentions);

        JsonObject embed = new JsonObject();
        embed.addProperty("title", truncate(alert.title(), 256));
        embed.addProperty("color", parseColor(settings.embedColor()));

        JsonArray fields = new JsonArray();
        addField(fields, "Jogador",
                safe(alert.playerName()) + "\nUUID: " + alert.playerId(), false);
        addField(fields, "Detecção",
                safe(alert.detectionName())
                        + "\nMétodo: " + safe(alert.method())
                        + "\nChave/Canal: " + safe(alert.keyOrChannel()), false);
        addField(fields, "Brand / Sinais",
                "Brand: " + safe(alert.brand())
                        + "\nSinais: " + safe(alert.signals()), false);
        addField(fields, "Ação / Punição", safe(alert.action()), false);
        embed.add("fields", fields);

        JsonObject footer = new JsonObject();
        footer.addProperty("text", truncate(settings.serverName() == null ? "" : settings.serverName(), 2048));
        embed.add("footer", footer);
        embed.addProperty("timestamp", Instant.ofEpochMilli(alert.timestampMillis()).toString());

        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        root.add("embeds", embeds);
        return GSON.toJson(root);
    }

    private static void addField(JsonArray fields, String name, String value, boolean inline) {
        JsonObject field = new JsonObject();
        field.addProperty("name", name);
        field.addProperty("value", truncate(safe(value), 1024));
        field.addProperty("inline", inline);
        fields.add(field);
    }

    static int parseColor(String raw) {
        if (raw == null) {
            return DEFAULT_COLOR;
        }
        String value = raw.trim();
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        if (value.length() != 6) {
            return DEFAULT_COLOR;
        }
        try {
            return Integer.parseInt(value, 16) & 0xFFFFFF;
        } catch (NumberFormatException ignored) {
            return DEFAULT_COLOR;
        }
    }

    private static String safe(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        if (value.length() <= max) {
            return value;
        }
        if (max <= 3) {
            return value.substring(0, max);
        }
        return value.substring(0, max - 3) + "...";
    }

    private static String summary(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        String text = cause.getClass().getSimpleName()
                + (message == null || message.isBlank() ? "" : ": " + message);
        return truncate(text, 180);
    }
}
