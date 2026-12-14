package anarchy.minesky.core.impl.guard;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuardWebhookNotifierTest {

    private static final GuardSettings.WebhookSettings SETTINGS = new GuardSettings.WebhookSettings(
            true,
            "https://discord.com/api/webhooks/1/abc",
            "AnarchyGuard",
            "https://example.com/avatar.png",
            "#E74C3C",
            "Semi-Anarquia",
            false,
            false);

    @Test
    void payloadContainsFieldsAndEscapesSpecialCharacters() {
        UUID id = UUID.fromString("12345678-1234-1234-1234-123456789abc");
        GuardWebhookNotifier.Alert alert = new GuardWebhookNotifier.Alert(
                "Nick\"\\\nEvil",
                id,
                "Cliente/Mod Proibido Detectado",
                "Meteor Client",
                "Probe MC-265322",
                "key.meteor-client.open-gui",
                "fabric",
                "channels=meteor-client",
                "Kick",
                0L);

        String json = GuardWebhookNotifier.buildPayloadJson(SETTINGS, alert);
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();

        assertEquals("AnarchyGuard", root.get("username").getAsString());
        assertEquals("https://example.com/avatar.png", root.get("avatar_url").getAsString());
        assertEquals(0, root.getAsJsonObject("allowed_mentions").getAsJsonArray("parse").size());

        JsonObject embed = root.getAsJsonArray("embeds").get(0).getAsJsonObject();
        assertEquals("Cliente/Mod Proibido Detectado", embed.get("title").getAsString());
        assertEquals(0xE74C3C, embed.get("color").getAsInt());
        assertEquals("Semi-Anarquia", embed.getAsJsonObject("footer").get("text").getAsString());
        assertEquals("1970-01-01T00:00:00Z", embed.get("timestamp").getAsString());

        var fields = embed.getAsJsonArray("fields");
        assertEquals(4, fields.size());
        String playerField = fields.get(0).getAsJsonObject().get("value").getAsString();
        assertTrue(playerField.contains("Nick\"\\\nEvil"));
        assertTrue(playerField.contains(id.toString()));

        String detectionField = fields.get(1).getAsJsonObject().get("value").getAsString();
        assertTrue(detectionField.contains("Meteor Client"));
        assertTrue(detectionField.contains("Probe MC-265322"));
        assertTrue(detectionField.contains("key.meteor-client.open-gui"));

        String brandField = fields.get(2).getAsJsonObject().get("value").getAsString();
        assertTrue(brandField.contains("fabric"));
        assertTrue(brandField.contains("channels=meteor-client"));

        assertEquals("Kick", fields.get(3).getAsJsonObject().get("value").getAsString());
    }

    @Test
    void parseColorFallsBackForInvalidValues() {
        assertEquals(0xE74C3C, GuardWebhookNotifier.parseColor("#E74C3C"));
        assertEquals(0xE74C3C, GuardWebhookNotifier.parseColor("E74C3C"));
        assertEquals(0xE74C3C, GuardWebhookNotifier.parseColor("invalida"));
        assertEquals(0xE74C3C, GuardWebhookNotifier.parseColor(null));
        assertEquals(0x123456, GuardWebhookNotifier.parseColor("#123456"));
    }
}
