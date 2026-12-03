package anarchy.minesky.core.impl.staffinventory;

import java.util.UUID;

/** Último alvo de `/inv` ou `/ec` aberto por um staff (não inclui o próprio jogador). */
public record StaffLastTarget(UUID uuid, String displayName) {}