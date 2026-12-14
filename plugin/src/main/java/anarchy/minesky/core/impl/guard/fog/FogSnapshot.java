package anarchy.minesky.core.impl.guard.fog;

import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import net.kyori.adventure.text.Component;

import java.util.List;
import java.util.UUID;

/**
 * Fotografia imutável do jogador, publicada por inteiro via ConcurrentHashMap.
 * Outras regiões leem apenas este record; nenhum campo é mutado depois do put.
 */
record FogSnapshot(
        UUID playerId,
        UUID worldId,
        String worldName,
        int entityId,
        double x,
        double y,
        double z,
        double eyeY,
        double height,
        double vx,
        double vy,
        double vz,
        float yaw,
        float pitch,
        float bodyYaw,
        boolean sneaking,
        boolean invisible,
        boolean helmetStealth,
        boolean onGround,
        boolean vanished,
        boolean sprinting,
        boolean swimming,
        boolean glowing,
        boolean flying,
        boolean onFire,
        EntityPose pose,
        float health,
        float absorption,
        byte skinParts,
        Component displayName,
        List<ItemStack> equipment,
        List<Integer> passengers,
        int vehicleId,
        List<Integer> vehiclePassengers) {

    FogSnapshot {
        equipment = equipment == null ? List.of() : List.copyOf(equipment);
        displayName = displayName == null ? Component.empty() : displayName;
        worldName = worldName == null ? "" : worldName;
        pose = pose == null ? EntityPose.STANDING : pose;
        passengers = passengers == null ? List.of() : List.copyOf(passengers);
        vehiclePassengers = vehiclePassengers == null ? List.of() : List.copyOf(vehiclePassengers);
    }

    boolean stealthed() {
        return sneaking || invisible || helmetStealth;
    }

    double distanceSq(double otherX, double otherY, double otherZ) {
        double dx = x - otherX;
        double dy = y - otherY;
        double dz = z - otherZ;
        return dx * dx + dy * dy + dz * dz;
    }

    byte playerFlags() {
        int flags = 0;
        if (onFire) {
            flags |= 0x01;
        }
        if (sneaking) {
            flags |= 0x02;
        }
        if (sprinting) {
            flags |= 0x08;
        }
        if (swimming) {
            flags |= 0x10;
        }
        if (invisible) {
            flags |= 0x20;
        }
        if (glowing) {
            flags |= 0x40;
        }
        if (flying) {
            flags |= 0x80;
        }
        return (byte) flags;
    }
}
