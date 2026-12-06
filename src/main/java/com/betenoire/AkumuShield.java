package com.betenoire;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.joml.Quaternionf;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Akumu's block animation: the blob rushes in front of Bete and flows out into a curved wall of glowing pink
 * panels, takes the hit (ripple + flare), then pours back into a blob. If the block bar runs dry the wall shatters
 * outward instead.
 */
public final class AkumuShield {
	private AkumuShield() {}

	private static final int PANELS = 7;
	private static final double ARC_DEGREES = 150.0;
	private static final double RADIUS = 1.45;
	private static final int HOLD_TICKS = 14;

	/** Player -> game tick until which their wall is standing (hits during that time only ripple it). */
	private static final Map<UUID, Long> STANDING = new HashMap<>();

	public static void show(ServerLevel level, ServerPlayer p, Vec3 toSource, boolean broken) {
		Vec3 flat = new Vec3(toSource.x, 0, toSource.z);
		flat = flat.lengthSqr() < 1.0e-4 ? new Vec3(0, 0, 1) : flat.normalize();
		Vec3 base = p.position();
		Vec3 hit = base.add(0, 1.05, 0).add(flat.scale(RADIUS));
		long now = level.getGameTime();

		// every hit: ripple on the wall
		VfxKit.flare(level, hit, broken ? 3.0 : 1.8);
		VfxKit.ringFacing(level, hit, broken ? 1.4 : 0.8, 4);

		Long until = STANDING.get(p.getUUID());
		boolean standing = until != null && now < until && !broken;
		if (standing) {
			STANDING.put(p.getUUID(), now + HOLD_TICKS);
			return;
		}
		STANDING.put(p.getUUID(), now + HOLD_TICKS);

		Vec3 akumu = base.add(0, 1.0, 0).add(flat.scale(0.5)); // where the blob is (roughly) when it unfolds
		double half = Math.toRadians(ARC_DEGREES / 2.0);
		double panelWidth = 2 * RADIUS * Math.sin(half / (PANELS - 1) * 1.0) * 1.15 + 0.15;
		for (int i = 0; i < PANELS; i++) {
			double t = PANELS == 1 ? 0.0 : (i / (double) (PANELS - 1)) * 2 - 1;     // -1..1 across the arc
			double a = t * half;
			Vec3 out = new Vec3(flat.x * Math.cos(a) - flat.z * Math.sin(a), 0, flat.x * Math.sin(a) + flat.z * Math.cos(a));
			Vec3 at = base.add(0, 1.05, 0).add(out.scale(RADIUS));
			Quaternionf rot = Vfx.facing(out);
			Vec3 toAkumu = akumu.subtract(at);
			Vfx.Part panel = Vfx.make(level, Vfx.Model.SHIELD).at(at).rot(rot).scale(0.06, 0.06, 0.06).tp(1).spawn();
			double height = 2.2 - 0.25 * Math.abs(t);
			panel.set(toAkumu, rot, 0.06, 0.06, 0.06, 0); // starts folded into Akumu
			Vfx.later(2, () -> panel.set(Vec3.ZERO, rot, panelWidth, height, 0.12, 4));
			if (broken) {
				Vec3 fling = out.scale(1.8).add(0, 0.6 + 0.4 * (1 - Math.abs(t)), 0);
				Vfx.later(7, () -> panel.set(fling, new Quaternionf(rot).rotateX((float) (t * 1.4)), 0.05, 0.05, 0.05, 8));
				panel.life(22);
			} else {
				Vfx.later(HOLD_TICKS, () -> panel.set(toAkumu, rot, 0.06, 0.06, 0.06, 5)); // pours back into Akumu
				panel.life(HOLD_TICKS + 12);
			}
		}
		if (broken) {
			VfxKit.impact(level, hit, 3.4);
			VfxKit.shock(level, base.add(0, 0.1, 0), 3.0, 5);
		}
	}

	public static void clear() {
		STANDING.clear();
	}
}
