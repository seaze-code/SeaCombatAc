package kireiko.dev.anticheat.listeners;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.events.*;
import kireiko.dev.anticheat.MX;
import kireiko.dev.anticheat.api.data.PlayerContainer;
import kireiko.dev.anticheat.api.data.RotationsContainer;
import kireiko.dev.anticheat.api.events.MoveEvent;
import kireiko.dev.anticheat.api.events.NoRotationEvent;
import kireiko.dev.anticheat.api.events.RotationEvent;
import kireiko.dev.anticheat.api.player.PlayerProfile;
import kireiko.dev.anticheat.api.player.SensitivityProcessor;
import kireiko.dev.anticheat.utils.ConfigCache;
import kireiko.dev.anticheat.utils.protocol.ProtocolLib;
import kireiko.dev.anticheat.utils.protocol.ProtocolTools;
import kireiko.dev.anticheat.utils.version.VersionUtil;
import kireiko.dev.millennium.vectors.Vec2f;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Arrays;

public final class RawMovementListener extends PacketAdapter {
    public RawMovementListener() {
        super(
                MX.getInstance(),
                ListenerPriority.LOWEST,
                Arrays.asList(
                        PacketType.Play.Server.POSITION,
                        PacketType.Play.Client.POSITION,
                        PacketType.Play.Client.POSITION_LOOK,
                        PacketType.Play.Client.LOOK,
                        VersionUtil.is1_17orAbove()
                                ? PacketType.Play.Client.GROUND
                                : PacketType.Play.Client.FLYING
                ),
                ListenerOptions.ASYNC
        );
    }

    @Override
    public void onPacketSending(PacketEvent event) {
        final Player player = event.getPlayer();
        final PlayerProfile profile = PlayerContainer.getProfile(player);
        if (profile == null) return;
        profile.setLastTeleport(System.currentTimeMillis());
        profile.setIgnoreFirstTick(true);
    }

    @Override
    public void onPacketReceiving(PacketEvent event) {
        final Player player = event.getPlayer();
        final PlayerProfile profile = PlayerContainer.getProfile(player);
        if (profile == null) return;

        final PacketContainer packet = event.getPacket();
        final PacketType type = packet.getType();

        // Advance client tick counter on every flying/position/look/ground packet
        profile.tickCount++;

        if (packet.getBooleans().size() > 0) {
            boolean onGround = packet.getBooleans().read(0);
            profile.setGround(onGround);
            profile.setAirTicks(onGround ? 0 : profile.getAirTicks() + 1);
        }

        Location prevTo = profile.getTo();
        Location fromLoc = prevTo.clone();
        profile.setFrom(fromLoc);

        Location nextTo = prevTo.clone();
        boolean hasPosition = ProtocolTools.hasPosition(type);
        boolean hasRotation = ProtocolTools.hasRotation(type);

        if (hasPosition) {
            if (packet.getDoubles().size() < 3) return;
            double x = packet.getDoubles().read(0);
            double y = packet.getDoubles().read(1);
            double z = packet.getDoubles().read(2);
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || Math.abs(x) > 3E8 || Math.abs(y) > 3E8 || Math.abs(z) > 3E8) {
                return;
            }
            nextTo.setX(x);
            nextTo.setY(y);
            nextTo.setZ(z);
        }

        nextTo.setWorld(ProtocolLib.getWorld(player));

        if (hasRotation) {
            if (packet.getFloat().size() < 2) return;
            float yaw = packet.getFloat().read(0);
            float pitch = packet.getFloat().read(1);
            if (!Float.isFinite(yaw) || !Float.isFinite(pitch)
                    || Math.abs(yaw) > 3E8f || Math.abs(pitch) > 3E8f) {
                return;
            }
            nextTo.setYaw(yaw);
            nextTo.setPitch(pitch);
        }

        profile.setTo(nextTo);
        long now = System.currentTimeMillis();

        if (hasRotation) {
            SensitivityProcessor controller = profile.getSensitivityProcessor();
            controller.setLastDeltaPitch(controller.getLastDeltaPitch());
            Vec2f fromRot = new Vec2f(fromLoc.getYaw(), fromLoc.getPitch());
            Vec2f toRot = new Vec2f(nextTo.getYaw(), nextTo.getPitch());
            RotationEvent rotationEvent = new RotationEvent(profile, toRot, fromRot);
            controller.setDeltaPitch(rotationEvent.getDelta().getY());
            controller.processSensitivity();

            boolean isTeleporting = (now - profile.getLastTeleport() < 500L) || profile.isIgnoreFirstTick();
            if (ConfigCache.ROTATIONS_CONTAINER && !isTeleporting) {
                RotationsContainer.register(ProtocolLib.getUUID(player), rotationEvent.getDelta());
            }

            profile.getCinematicComponent().process(rotationEvent);
            if (!isTeleporting) {
                profile.run(rotationEvent);
            }
            profile.setIgnoreFirstTick(false);
        } else if (!profile.isIgnoreFirstTick() && now - profile.getLastTeleport() > 1000L) {
            double dx = nextTo.getX() - fromLoc.getX();
            double dy = nextTo.getY() - fromLoc.getY();
            double dz = nextTo.getZ() - fromLoc.getZ();
            if (dx * dx + dy * dy + dz * dz > 1e-8) {
                profile.run(new NoRotationEvent(profile));
            }
        }

        profile.getPastLoc().add(nextTo);
        profile.run(new MoveEvent(profile, nextTo, fromLoc));

        if (profile.transactionBoot) LatencyHandler.startChecking(profile);
    }
}
