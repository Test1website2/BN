package com.betenoire;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.betenoire.net.CamS2C;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Cutscene camera. The server only says where the camera should be each tick; the client (CameraMixin) moves the
 * view there and leaves the real player body, controls and position completely alone. Players can switch it off
 * with /bete cinematic. If anything goes wrong the client hands the camera back by itself after a few ticks.
 */
public final class Cinematic {
	private Cinematic() {}

	private static final Set<UUID> RUNNING = new HashSet<>();

	public static boolean enabled(ServerPlayer p) {
		BeteData d = BeteManager.peek(p);
		return d != null && d.cinematic && ServerPlayNetworking.canSend(p, CamS2C.TYPE);
	}

	/** Put the camera at `from`, looking at `lookAt`. Call every tick of the shot. */
	public static void shot(ServerPlayer p, Vec3 from, Vec3 lookAt) {
		if (!enabled(p)) {
			return;
		}
		Vec3 d = lookAt.subtract(from);
		double flat = Math.sqrt(d.x * d.x + d.z * d.z);
		float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
		float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.max(1.0e-4, flat)));
		RUNNING.add(p.getUUID());
		ServerPlayNetworking.send(p, new CamS2C(true, from.x, from.y, from.z, yaw, pitch));
	}

	/** Give the camera back. Safe to call any time. */
	public static void end(ServerPlayer p) {
		if (RUNNING.remove(p.getUUID()) && ServerPlayNetworking.canSend(p, CamS2C.TYPE)) {
			ServerPlayNetworking.send(p, new CamS2C(false, 0, 0, 0, 0f, 0f));
		}
	}
}
