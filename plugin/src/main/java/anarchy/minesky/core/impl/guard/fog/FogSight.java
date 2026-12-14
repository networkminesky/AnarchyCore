package anarchy.minesky.core.impl.guard.fog;

/**
 * Cálculo puro de visibilidade do Fog (sem acesso a mundo/Player), para ser
 * chamado na thread da região e testado isoladamente.
 *
 * <p>O FOV é opcional: com {@code fovEnabled=false} o observador enxerga 360°
 * dentro da distância máxima, respeitando apenas a oclusão por blocos (DDA em
 * memória no {@link FogOcclusionCache}).</p>
 */
final class FogSight {

    private FogSight() {}

    /** {@code true} se a distância está na janela onde FOV/oclusão se aplicam. */
    static boolean inRange(double distSq, double minSq, double maxSq) {
        return distSq > minSq && distSq <= maxSq;
    }

    /**
     * Checa se o alvo está no cone de visão. Com {@code fovEnabled=false}
     * retorna imediatamente {@code true} (sem trigonometria).
     */
    static boolean inFov(
            boolean fovEnabled,
            double yawDegrees,
            double pitchDegrees,
            double dx,
            double dy,
            double dz,
            double distance,
            double threshold) {
        if (!fovEnabled) {
            return true;
        }
        if (distance < 0.001) {
            return true;
        }
        double yaw = Math.toRadians(yawDegrees);
        double pitch = Math.toRadians(pitchDegrees);
        double facingX = -Math.sin(yaw) * Math.cos(pitch);
        double facingY = -Math.sin(pitch);
        double facingZ = Math.cos(yaw) * Math.cos(pitch);
        double inv = 1.0 / distance;
        double dot = facingX * dx * inv + facingY * dy * inv + facingZ * dz * inv;
        return dot >= threshold;
    }

    /**
     * Resultado final de visibilidade: distância + FOV opcional + oclusão.
     * Alvos muito próximos são sempre visíveis, como no comportamento original.
     */
    static boolean visible(
            boolean fovEnabled,
            boolean clearPath,
            double distSq,
            double minSq,
            double maxSq,
            double yawDegrees,
            double pitchDegrees,
            double dx,
            double dy,
            double dz,
            double distance,
            double threshold) {
        if (distSq <= minSq) {
            return true;
        }
        if (distSq > maxSq) {
            return false;
        }
        return inFov(fovEnabled, yawDegrees, pitchDegrees, dx, dy, dz, distance, threshold)
                && clearPath;
    }
}
