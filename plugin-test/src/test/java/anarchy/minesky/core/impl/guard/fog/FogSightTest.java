package anarchy.minesky.core.impl.guard.fog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FogSightTest {

    private static final double MIN_SQ = 16.0;   // 4 blocos
    private static final double MAX_SQ = 2304.0; // 48 blocos
    private static final double THRESHOLD = 0.25;

    @Test
    void fovDisabledSeesPlayerBehindInOpenField() {
        // Observador em yaw 0 olha para +Z; alvo atrás em -Z.
        double dx = 0.0;
        double dy = 0.0;
        double dz = -10.0;
        double distSq = 100.0;
        double distance = 10.0;

        assertFalse(FogSight.inFov(true, 0.0, 0.0, dx, dy, dz, distance, THRESHOLD),
                "com FOV ligado o alvo atrás deve ficar fora do cone");
        assertTrue(FogSight.inFov(false, 0.0, 0.0, dx, dy, dz, distance, THRESHOLD),
                "com FOV desligado não há restrição de ângulo");

        assertTrue(FogSight.visible(false, true, distSq, MIN_SQ, MAX_SQ,
                        0.0, 0.0, dx, dy, dz, distance, THRESHOLD),
                "campo aberto + FOV off = visível mesmo atrás do observador");
    }

    @Test
    void fovDisabledStillHidesPlayerBehindWall() {
        assertFalse(FogSight.visible(false, false, 100.0, MIN_SQ, MAX_SQ,
                        0.0, 0.0, 0.0, 0.0, -10.0, 10.0, THRESHOLD),
                "oclusão por bloco continua valendo com FOV off");
    }

    @Test
    void fovEnabledHidesBehindAndShowsInFront() {
        assertFalse(FogSight.visible(true, true, 100.0, MIN_SQ, MAX_SQ,
                        0.0, 0.0, 0.0, 0.0, -10.0, 10.0, THRESHOLD),
                "alvo atrás do observador fica oculto com FOV ligado");
        assertTrue(FogSight.visible(true, true, 100.0, MIN_SQ, MAX_SQ,
                        0.0, 0.0, 0.0, 0.0, 10.0, 10.0, THRESHOLD),
                "alvo à frente e em campo aberto fica visível");
    }

    @Test
    void nearTargetsAreAlwaysVisibleAndFarOnesAlwaysHidden() {
        assertTrue(FogSight.visible(false, false, MIN_SQ, MIN_SQ, MAX_SQ,
                        0.0, 0.0, 0.0, 0.0, -10.0, 10.0, THRESHOLD),
                "dentro da distância mínima não importa parede/FOV");
        assertFalse(FogSight.visible(false, true, MAX_SQ + 1.0, MIN_SQ, MAX_SQ,
                        0.0, 0.0, 0.0, 0.0, 10.0, 10.0, THRESHOLD),
                "fora da distância máxima nunca é visível");
    }

    @Test
    void distanceWindowIsExclusiveAtMinAndInclusiveAtMax() {
        assertFalse(FogSight.inRange(MIN_SQ, MIN_SQ, MAX_SQ));
        assertTrue(FogSight.inRange(MAX_SQ, MIN_SQ, MAX_SQ));
        assertFalse(FogSight.inRange(MAX_SQ + 1.0, MIN_SQ, MAX_SQ));
    }
}
