package anarchy.minesky.core.impl.guard;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuardAlertPolicyTest {

    private static GuardAlertPolicy.Settings settings(
            boolean enabled, long cooldownMillis, boolean notifyOnTimeout, boolean notifyOnBrand) {
        return new GuardAlertPolicy.Settings(enabled, cooldownMillis, notifyOnTimeout, notifyOnBrand);
    }

    private static final GuardAlertPolicy.Settings ALERTS_ON =
            settings(true, 15_000L, false, false);

    @Test
    void cooldownIsPerUuidAndReason() {
        GuardAlertPolicy policy = new GuardAlertPolicy();
        UUID player = UUID.randomUUID();

        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.CHANNEL, "meteor-client", 1_000L, ALERTS_ON));
        assertFalse(policy.allow(player, GuardAlertPolicy.Kind.CHANNEL, "meteor-client", 1_500L, ALERTS_ON),
                "mesmo UUID + motivo dentro do cooldown não alerta de novo");
        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.CHANNEL, "meteor-client", 16_000L, ALERTS_ON),
                "após o cooldown volta a alertar");
        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.CHANNEL, "wurst", 1_500L, ALERTS_ON),
                "motivo diferente tem cooldown independente");
        assertTrue(policy.allow(UUID.randomUUID(), GuardAlertPolicy.Kind.CHANNEL, "meteor-client", 1_500L, ALERTS_ON),
                "UUID diferente tem cooldown independente");
    }

    @Test
    void brandAlertsAreDisabledByDefault() {
        GuardAlertPolicy policy = new GuardAlertPolicy();
        UUID player = UUID.randomUUID();

        assertFalse(policy.allow(player, GuardAlertPolicy.Kind.BRAND, "fabric", 0L, ALERTS_ON),
                "brand genérica não deve gerar alerta por padrão");
        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.BRAND, "fabric", 0L,
                        settings(true, 15_000L, false, true)),
                "notify-on-brand: true habilita o alerta de brand");
    }

    @Test
    void timeoutAlertsFollowConfiguration() {
        GuardAlertPolicy policy = new GuardAlertPolicy();
        UUID player = UUID.randomUUID();

        assertFalse(policy.allow(player, GuardAlertPolicy.Kind.TIMEOUT, "timeout", 0L, ALERTS_ON),
                "timeout não alerta com notify-on-timeout: false");
        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.TIMEOUT, "timeout", 0L,
                        settings(true, 15_000L, true, false)),
                "notify-on-timeout: true habilita o alerta de timeout");
    }

    @Test
    void disabledPolicyNeverAllows() {
        GuardAlertPolicy policy = new GuardAlertPolicy();
        UUID player = UUID.randomUUID();

        assertFalse(policy.allow(player, GuardAlertPolicy.Kind.DETECTION, "probes:Meteor", 0L,
                settings(false, 15_000L, true, true)));
    }

    @Test
    void detectionAndChannelHaveIndependentCooldowns() {
        GuardAlertPolicy policy = new GuardAlertPolicy();
        UUID player = UUID.randomUUID();

        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.DETECTION, "probes:Meteor", 0L, ALERTS_ON));
        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.CHANNEL, "meteor-client", 0L, ALERTS_ON),
                "detecção e canal são motivos diferentes");
    }

    @Test
    void clearResetsCooldownForUuid() {
        GuardAlertPolicy policy = new GuardAlertPolicy();
        UUID player = UUID.randomUUID();

        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.CHANNEL, "meteor-client", 0L, ALERTS_ON));
        assertFalse(policy.allow(player, GuardAlertPolicy.Kind.CHANNEL, "meteor-client", 1_000L, ALERTS_ON));

        policy.clear(player);

        assertTrue(policy.allow(player, GuardAlertPolicy.Kind.CHANNEL, "meteor-client", 1_000L, ALERTS_ON),
                "quit limpa o cooldown do UUID");
        assertTrue(policy.size() >= 1);
    }
}
