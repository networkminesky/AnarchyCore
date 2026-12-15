package anarchy.minesky.core.command;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeleportAdminCommandTest {

    @Test
    void playerNameStartingWithDigitIsNotCoordinate() {
        assertFalse(TeleportAdminCommand.isCoordinate("16uro"));
        assertFalse(TeleportAdminCommand.isCoordinate("16uro_"));
        assertFalse(TeleportAdminCommand.isCoordinate("123abc"));
    }

    @Test
    void numericNamesStillUsableWhenNotEnoughArgsForCoordinates() {
        // Nomes puramente numéricos continuam resolvidos como jogador fora do formato x y z.
        assertTrue(TeleportAdminCommand.isCoordinate("123"));
        assertEquals(123.0, TeleportAdminCommand.parseCoord("123", 0));
    }

    @Test
    void recognizesAbsoluteAndRelativeCoordinates() {
        assertTrue(TeleportAdminCommand.isCoordinate("100"));
        assertTrue(TeleportAdminCommand.isCoordinate("-12.5"));
        assertTrue(TeleportAdminCommand.isCoordinate("+3"));
        assertTrue(TeleportAdminCommand.isCoordinate(".5"));
        assertTrue(TeleportAdminCommand.isCoordinate("1,5"));
        assertTrue(TeleportAdminCommand.isCoordinate("~"));
        assertTrue(TeleportAdminCommand.isCoordinate("~+2"));
        assertTrue(TeleportAdminCommand.isCoordinate("~-1.5"));
        assertTrue(TeleportAdminCommand.isCoordinate("~1,5"));
    }

    @Test
    void rejectsInvalidCoordinateTokens() {
        assertFalse(TeleportAdminCommand.isCoordinate(""));
        assertFalse(TeleportAdminCommand.isCoordinate(" "));
        assertFalse(TeleportAdminCommand.isCoordinate("1.2.3"));
        assertFalse(TeleportAdminCommand.isCoordinate("~abc"));
        assertFalse(TeleportAdminCommand.isCoordinate("NaN"));
        assertFalse(TeleportAdminCommand.isCoordinate("Infinity"));
    }

    @Test
    void parsesCoordinatesConsistently() {
        assertEquals(10.0, TeleportAdminCommand.parseCoord("10", 5));
        assertEquals(7.5, TeleportAdminCommand.parseCoord("~+2.5", 5));
        assertEquals(5.0, TeleportAdminCommand.parseCoord("~", 5));
        assertEquals(3.0, TeleportAdminCommand.parseCoord("~-2", 5));
        assertEquals(null, TeleportAdminCommand.parseCoord("16uro", 5));
    }
}
