package anarchy.minesky.core.impl.guard.fog;

/**
 * Índices de Entity Metadata usados pelo Fog, resolvidos no boot.
 *
 * <p>Na 26.1+ a hierarquia ganhou {@code Avatar} e o {@code LivingEntity} trocou
 * {@code DATA_EFFECT_COLOR_ID} (int) por {@code DATA_EFFECT_PARTICLES}
 * (List&lt;ParticleOptions&gt;) no índice 10. Enviar FLOAT em 10 derruba o cliente
 * com "Invalid entity data item type for field 10" (Network Protocol Error).
 * A absorção do jogador é o índice 17.</p>
 *
 * <p>Os valores são lidos via reflexão dos {@code EntityDataAccessor} do
 * servidor no boot. Se a leitura falhar (ex.: fora do servidor, em testes),
 * usamos os IDs verificados com {@code javap} no Paper/Folia 26.3:</p>
 *
 * <pre>
 * Entity:      0 flags, 1 air, 2 custom name, 3 custom name visible,
 *              4 silent, 5 no gravity, 6 pose, 7 ticks frozen
 * LivingEntity: 8 flags, 9 health, 10 particles, 11 ambience,
 *              12 arrows, 13 stingers, 14 sleeping pos
 * Avatar:      15 main hand, 16 customisation (skin parts)
 * Player:      17 absorption, 18 score, 19/20 shoulder parrots
 * ArmorStand:  15 client flags, 16..21 poses
 * </pre>
 */
final class FogEntityDataIndices {

    static final int ENTITY_FLAGS = resolve(0,
            "net.minecraft.world.entity.Entity#DATA_SHARED_FLAGS_ID");
    static final int ENTITY_POSE = resolve(6,
            "net.minecraft.world.entity.Entity#DATA_POSE");
    static final int LIVING_HEALTH = resolve(9,
            "net.minecraft.world.entity.LivingEntity#DATA_HEALTH_ID");
    static final int PLAYER_ABSORPTION = resolve(17,
            "net.minecraft.world.entity.player.Player#DATA_PLAYER_ABSORPTION_ID");
    static final int PLAYER_SKIN_PARTS = resolve(16,
            "net.minecraft.world.entity.Avatar#DATA_PLAYER_MODE_CUSTOMISATION",
            "net.minecraft.world.entity.player.Player#DATA_PLAYER_MODE_CUSTOMISATION");
    static final int ARMOR_STAND_CLIENT_FLAGS = resolve(15,
            "net.minecraft.world.entity.decoration.ArmorStand#DATA_CLIENT_FLAGS");

    private FogEntityDataIndices() {}

    private static int resolve(int fallback, String... lookups) {
        for (String lookup : lookups) {
            int index = readIndex(lookup);
            if (index >= 0) {
                return index;
            }
        }
        return fallback;
    }

    private static int readIndex(String lookup) {
        int separator = lookup.indexOf('#');
        if (separator <= 0 || separator == lookup.length() - 1) {
            return -1;
        }
        String className = lookup.substring(0, separator);
        String fieldName = lookup.substring(separator + 1);
        try {
            Class<?> type = Class.forName(className);
            java.lang.reflect.Field field = type.getDeclaredField(fieldName);
            field.setAccessible(true);
            Object accessor = field.get(null);
            if (accessor == null) {
                return -1;
            }
            Object id = accessor.getClass().getMethod("id").invoke(accessor);
            return id instanceof Integer value ? value : -1;
        } catch (Throwable ignored) {
            // Servidor sem as classes NMS (testes) ou mudança de nome: usa fallback.
            return -1;
        }
    }
}
