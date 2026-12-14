package anarchy.minesky.core.impl.guard.fog;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAttachEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import org.bukkit.entity.Player;

import java.util.UUID;

public final class FogPacketListener extends PacketListenerAbstract {

    private final FogOfWarManager fog;

    public FogPacketListener(FogOfWarManager fog) {
        super(PacketListenerPriority.NORMAL);
        this.fog = fog;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (!fog.hasHiddenPairs()) {
            return;
        }
        if (!(event.getPlayer() instanceof Player observer)) {
            return;
        }
        if (!(event.getPacketType() instanceof PacketType.Play.Server type)) {
            return;
        }
        UUID observerId = observer.getUniqueId();
        if (type == PacketType.Play.Server.SET_PASSENGERS) {
            if (shouldCancelPassengers(observerId, new WrapperPlayServerSetPassengers(event))) {
                event.setCancelled(true);
            }
            return;
        }
        if (type == PacketType.Play.Server.ATTACH_ENTITY) {
            WrapperPlayServerAttachEntity packet = new WrapperPlayServerAttachEntity(event);
            if (hiddenAndNotFloating(observerId, packet.getAttachedId())
                    || hiddenAndNotFloating(observerId, packet.getHoldingId())) {
                event.setCancelled(true);
            }
            return;
        }
        int entityId = entityId(event, type);
        if (entityId != -1 && fog.isHidden(observerId, entityId)) {
            event.setCancelled(true);
        }
    }

    private boolean shouldCancelPassengers(UUID observerId, WrapperPlayServerSetPassengers packet) {
        int[] passengers = packet.getPassengers();
        if (passengers == null) {
            return false;
        }
        for (int passenger : passengers) {
            if (fog.isHidden(observerId, passenger) && !fog.isFloatingTag(observerId, passenger)) {
                // Jogador oculto como passageiro de um veículo visível: não mostrar.
                return true;
            }
        }
        // Veículo oculto com passageiro virtual (tag do Fog/AnarchyTags) deve ser
        // permitido; o display é gerenciado fora do corpo do jogador.
        return false;
    }

    private boolean hiddenAndNotFloating(UUID observerId, int entityId) {
        return entityId != -1
                && fog.isHidden(observerId, entityId)
                && !fog.isFloatingTag(observerId, entityId);
    }

    private static int entityId(PacketSendEvent event, PacketType.Play.Server type) {
        if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE) {
            return new WrapperPlayServerEntityRelativeMove(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
            return new WrapperPlayServerEntityRelativeMoveAndRotation(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_ROTATION) {
            return new WrapperPlayServerEntityRotation(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_TELEPORT) {
            return new WrapperPlayServerEntityTeleport(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_VELOCITY) {
            return new WrapperPlayServerEntityVelocity(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_METADATA) {
            return new WrapperPlayServerEntityMetadata(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_EQUIPMENT) {
            return new WrapperPlayServerEntityEquipment(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_HEAD_LOOK) {
            return new WrapperPlayServerEntityHeadLook(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_STATUS) {
            return new WrapperPlayServerEntityStatus(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_ANIMATION) {
            return new WrapperPlayServerEntityAnimation(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_EFFECT) {
            return new WrapperPlayServerEntityEffect(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_SOUND_EFFECT) {
            return new WrapperPlayServerEntitySoundEffect(event).getEntityId();
        }
        if (type == PacketType.Play.Server.SPAWN_ENTITY) {
            return new WrapperPlayServerSpawnEntity(event).getEntityId();
        }
        return -1;
    }
}
