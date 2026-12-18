package anarchy.minesky.core.impl.guard;

import com.github.retrooper.packetevents.util.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuardCoordinateOffsetTest {

    @Test
    void acceptsShiftedSignUpdateWithSameYAndFrontText() {
        Vector3i expected = new Vector3i(-6, 60, -7);
        Vector3i shifted = new Vector3i(-93046, 60, -65367);

        assertTrue(GuardSession.matchesSignPosition(expected, shifted, true));
        assertTrue(GuardSession.matchesSignPosition(expected, expected, true));
        assertFalse(GuardSession.matchesSignPosition(expected, shifted, false));
        assertFalse(GuardSession.matchesSignPosition(expected, new Vector3i(shifted.getX(), 61, shifted.getZ()), true));
    }

    @Test
    void detectsMeteorOpenGuiResponseAfterCoordinateOffsetMatch() {
        GuardProbe meteor = new GuardProbe(
                "meteorclient",
                "Meteor Client",
                "key.meteor-client.open-gui",
                "acg7f2meteor9k");
        String nonce = GuardSignTokens.batchNonce(GuardSignTokens.newSessionNonce(0xDEADBEEFL), 1);
        Vector3i expected = new Vector3i(-6, 60, -7);
        Vector3i shifted = new Vector3i(-93046, 60, -65367);

        assertTrue(GuardSession.matchesSignPosition(expected, shifted, true));

        GuardManager.EchoInterpretation echo = GuardManager.interpretEcho("Open GUI", meteor, nonce, false);
        assertTrue(GuardManager.isModDetected(meteor, echo, nonce, false));
    }
}
