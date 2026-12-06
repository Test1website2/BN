package com.betenoire;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.joml.Matrix3f;
import org.joml.Quaternionf;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * What Bete is holding, drawn with display-entity models that follow her hands every tick:
 *  FISTS  - both hands wrapped in a pulsing pink glow
 *  SPEAR  - a long glowing pink needle held at her side (it vanishes when thrown and re-forms after the cooldown)
 *  SCYTHE - a glowing pink scythe with a floating gem (it sweeps through the air on every swing)
 * Hidden while an ability is running (the abilities have their own hand effects).
 */
public final class HeldVfx {
	private HeldVfx() {}

	private static final Map<UUID, Held> HELD = new HashMap<>();

	private static final double NEEDLE_LENGTH = 2.3;
	private static final double SCYTHE_SCALE = 0.85;

	private static final class Held {
		Weapon weapon;
		Vfx.Part main;
		Vfx.Part second;
		Vfx.Part glow;
		Quaternionf lastRot = new Quaternionf();
		int swing;            // ticks left in a scythe swing (0 = idle)
		int swingTotal = 6;
		boolean swingLeftToRight;
		long respawnAt;       // spear: when the needle re-forms after a throw
		int pulse;
		boolean left;         // fists: which hand punched last

		void killAll(int fade) {
			for (Vfx.Part p : new Vfx.Part[] {main, second, glow}) {
				if (p != null) {
					if (fade > 0) {
						p.vanish(fade);
					} else {
						p.kill();
					}
				}
			}
			main = second = glow = null;
		}
	}

	public static void remove(UUID id) {
		Held h = HELD.remove(id);
		if (h != null) {
			h.killAll(0);
		}
	}

	public static void clear() {
		for (Held h : HELD.values()) {
			h.killAll(0);
		}
		HELD.clear();
	}

	// ------------------------------------------------------------------ per tick

	public static void tick(ServerPlayer p, BeteData d) {
		ServerLevel level = (ServerLevel) p.level();
		long now = level.getGameTime();
		Held h = HELD.computeIfAbsent(p.getUUID(), id -> new Held());

		boolean show = d.active && p.isAlive() && !p.isSpectator() && !d.busy && !Stun.isStunned(p);
		if (!show || (h.weapon != null && h.weapon != d.weapon)) {
			boolean switched = show && h.weapon != null && h.weapon != d.weapon;
			if (h.main != null || h.second != null || h.glow != null) {
				h.killAll(3);
			}
			h.weapon = null;
			if (!show) {
				return;
			}
			if (switched) {
				Vec3 hand = hand(p, 1);
				VfxKit.flare(level, hand, 1.4);
				VfxKit.ringFacing(level, hand, 0.8, 4);
			}
		}
		if (h.weapon == null) {
			h.weapon = d.weapon;
			h.swing = 0;
		}

		Vec3 look = p.getLookAngle();
		Vec3 right = look.cross(new Vec3(0, 1, 0));
		right = right.lengthSqr() < 1.0e-4 ? new Vec3(1, 0, 0) : right.normalize();
		Vec3 up = right.cross(look).normalize();
		Vec3 hand = hand(p, 1);

		switch (h.weapon) {
			case FISTS -> tickFists(level, p, h, hand, hand(p, -1), now);
			case SPEAR -> tickSpear(level, h, hand, look, up, now);
			case SCYTHE -> tickScythe(level, h, hand, look, right, up);
		}
	}

	/** Grip position of the right (+1) or left (-1) hand, relative to where she is looking. */
	private static Vec3 hand(ServerPlayer p, int side) {
		Vec3 look = p.getLookAngle();
		Vec3 right = look.cross(new Vec3(0, 1, 0));
		right = right.lengthSqr() < 1.0e-4 ? new Vec3(1, 0, 0) : right.normalize();
		Vec3 up = right.cross(look).normalize();
		return p.getEyePosition().add(look.scale(0.55)).add(right.scale(0.42 * side)).subtract(up.scale(0.4));
	}

	// ------------------------------------------------------------------ fists

	private static void tickFists(ServerLevel level, ServerPlayer p, Held h, Vec3 rightHand, Vec3 leftHand, long now) {
		if (h.main == null) {
			h.main = Vfx.make(level, Vfx.Model.AURA).at(rightHand).billboard().scale(0.65).pop(5).spawn();
			h.second = Vfx.make(level, Vfx.Model.AURA).at(leftHand).billboard().scale(0.65).pop(5).spawn();
			h.glow = null;
		}
		h.main.at(rightHand);
		h.second.at(leftHand);
		if (++h.pulse % 4 == 0) {
			double s = 0.6 + 0.12 * Math.sin(now * 0.45);
			h.main.set(new Quaternionf().rotateZ((float) (now * 0.2)), s, s, s, 4);
			h.second.set(new Quaternionf().rotateZ((float) (-now * 0.2)), s, s, s, 4);
		}
	}

	/** Called for every punch (landed or not): the hand flares forward. */
	public static void onPunch(ServerPlayer p, int step, boolean finisher) {
		ServerLevel level = (ServerLevel) p.level();
		Held h = HELD.get(p.getUUID());
		boolean left = h != null && (h.left = !h.left);
		Vec3 start = hand(p, left ? -1 : 1);
		Vec3 end = start.add(p.getLookAngle().scale(finisher ? 1.4 : 1.0));
		VfxKit.flare(level, end, finisher ? 1.8 : 1.0);
		if (finisher) {
			VfxKit.ringFacing(level, end, 0.9, 4);
			VfxKit.streak(level, Vfx.Model.BEAM, start, end.add(p.getLookAngle().scale(0.8)), 0.55, 6);
		}
		if (h != null && h.main != null) {
			Vfx.Part hand = left ? h.second : h.main;
			double s = finisher ? 1.5 : 1.05;
			hand.set(new Quaternionf(), s, s, s, 1);
		}
	}

	// ------------------------------------------------------------------ spear

	private static void tickSpear(ServerLevel level, Held h, Vec3 hand, Vec3 look, Vec3 up, long now) {
		if (now < h.respawnAt) {
			return; // thrown: waiting for the needle to re-form
		}
		Vec3 dir = look.add(up.scale(0.2)).normalize();
		Vec3 center = hand.add(dir.scale(NEEDLE_LENGTH * 0.28));
		Quaternionf rot = Vfx.needleAlong(dir);
		if (h.main == null) {
			h.main = Vfx.make(level, Vfx.Model.NEEDLE).at(center).rot(rot)
					.scale(NEEDLE_LENGTH / 4, NEEDLE_LENGTH / 4, NEEDLE_LENGTH).pop(6).spawn();
			h.glow = Vfx.make(level, Vfx.Model.GLOW).at(hand).billboard().scale(0.7).pop(6).spawn();
			h.lastRot = new Quaternionf(rot);
			VfxKit.flare(level, hand.add(dir.scale(NEEDLE_LENGTH * 0.8)), 0.8);
			return;
		}
		h.main.at(center);
		h.glow.at(hand);
		if (Math.abs(h.lastRot.dot(rot)) < 0.9996) {
			h.main.set(rot, NEEDLE_LENGTH / 4, NEEDLE_LENGTH / 4, NEEDLE_LENGTH, 2);
			h.lastRot = new Quaternionf(rot);
		}
	}

	/** The needle leaves her hand; it re-forms when the throw cooldown is over. */
	public static void onThrow(ServerPlayer p, int cooldownTicks) {
		Held h = HELD.get(p.getUUID());
		if (h == null) {
			return;
		}
		ServerLevel level = (ServerLevel) p.level();
		h.killAll(2);
		h.respawnAt = level.getGameTime() + Math.max(8, cooldownTicks - 4);
		Vec3 hand = hand(p, 1);
		VfxKit.flare(level, hand.add(p.getLookAngle().scale(0.8)), 1.2);
	}

	// ------------------------------------------------------------------ scythe

	private static void tickScythe(ServerLevel level, Held h, Vec3 hand, Vec3 look, Vec3 right, Vec3 up) {
		Vec3 staff = up.scale(0.85).add(look.scale(0.5)).normalize();
		Vec3 blade = look.subtract(staff.scale(look.dot(staff)));
		blade = blade.lengthSqr() < 1.0e-4 ? right : blade.normalize();

		Quaternionf rot = basis(blade, staff);
		if (h.swing > 0) {
			double t = 1.0 - h.swing / (double) h.swingTotal;            // 0..1
			double e = t * t * (3 - 2 * t);
			double angle = Math.toRadians(h.swingLeftToRight ? -80 + 160 * e : 80 - 160 * e);
			rot = new Quaternionf().rotationY((float) angle).mul(rot);
			h.swing--;
		}
		Vec3 pos = hand;
		if (h.main == null) {
			h.main = Vfx.make(level, Vfx.Model.SCYTHE).at(pos).rot(rot).scale(SCYTHE_SCALE).pop(7).spawn();
			h.lastRot = new Quaternionf(rot);
			VfxKit.flare(level, pos.add(staff.scale(0.9)), 1.4);
			return;
		}
		h.main.at(pos);
		if (h.swing > 0 || Math.abs(h.lastRot.dot(rot)) < 0.9996) {
			h.main.set(rot, SCYTHE_SCALE, SCYTHE_SCALE, SCYTHE_SCALE, h.swing > 0 ? 1 : 2);
			h.lastRot = new Quaternionf(rot);
		}
	}

	/** Called when the scythe swings: the model sweeps across and a pink crescent follows. */
	public static void onSlash(ServerPlayer p, Vec3 forward, double range) {
		ServerLevel level = (ServerLevel) p.level();
		Held h = HELD.get(p.getUUID());
		if (h != null) {
			h.swing = h.swingTotal;
			h.swingLeftToRight = !h.swingLeftToRight;
		}
		Vec3 center = p.position().add(0, 1.0, 0).add(forward.scale(0.5));
		double yaw = Math.atan2(forward.x, forward.z);
		double size = range * 1.9;
		// the crescent lies in the swing plane; its bulge points forward
		Quaternionf rot = new Quaternionf().rotateY((float) (yaw + Math.PI)).rotateX((float) (-Math.PI / 2));
		Vfx.Part slash = Vfx.make(level, Vfx.Model.SLASH).at(center).rot(rot).scale(size * 0.3).spawn();
		Vfx.later(2, () -> slash.set(rot, size, size, size, 2));
		Vfx.later(4, () -> slash.vanish(6));
		slash.life(14);
		VfxKit.flare(level, center.add(forward.scale(range * 0.8)), 1.3);
	}

	// ------------------------------------------------------------------ helpers

	/** Rotation that sends model +X to x and model +Y to y (both must be unit and perpendicular). */
	private static Quaternionf basis(Vec3 x, Vec3 y) {
		Vec3 z = x.cross(y);
		Matrix3f m = new Matrix3f(
				(float) x.x, (float) x.y, (float) x.z,
				(float) y.x, (float) y.y, (float) y.z,
				(float) z.x, (float) z.y, (float) z.z);
		return new Quaternionf().setFromNormalized(m);
	}
}
