package com.betenoire;

import org.joml.Quaternionf;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Ready-made effects built from {@link Vfx} parts. All of them clean up after themselves. */
public final class VfxKit {
	private VfxKit() {}

	/** A sprite that pops up quickly and then melts away. Uniform size. */
	private static Vfx.Part burst(ServerLevel level, Vfx.Model model, Vec3 at, Quaternionf rot, double size,
			int grow, int fade, boolean billboard) {
		Vfx.Builder b = Vfx.make(level, model).at(at).rot(rot).scale(size * 0.12);
		if (billboard) {
			b.billboard();
		}
		Vfx.Part p = b.spawn();
		Quaternionf r = new Quaternionf(rot);
		Vfx.later(2, () -> p.set(r, size, size, size, grow));
		Vfx.later(2 + grow, () -> p.vanish(fade));
		p.life(2 + grow + fade + 6);
		return p;
	}

	/** Round soft light flash that always faces the camera. */
	public static void flash(ServerLevel level, Vec3 at, double size) {
		burst(level, Vfx.Model.GLOW, at, new Quaternionf(), size, 3, 8, true);
	}

	/** Four-point star burst facing the camera. */
	public static void flare(ServerLevel level, Vec3 at, double size) {
		burst(level, Vfx.Model.FLARE, at, new Quaternionf(), size, 2, 9, true);
	}

	/** A glowing ring that expands flat on the ground (radius in blocks). */
	public static void shock(ServerLevel level, Vec3 at, double radius, int grow) {
		burst(level, Vfx.Model.RING, at, Vfx.flat(0), radius * 2.4, grow, 6, false);
	}

	/** A ring that faces the camera, for hits in mid air. */
	public static void ringFacing(ServerLevel level, Vec3 at, double radius, int grow) {
		burst(level, Vfx.Model.RING, at, new Quaternionf(), radius * 2.4, grow, 6, true);
	}

	/** Star + flash + ring: the standard "something hit here". */
	public static void impact(ServerLevel level, Vec3 at, double size) {
		flare(level, at, size * 1.6);
		flash(level, at, size * 1.2);
		ringFacing(level, at, size * 0.7, 4);
	}

	/** A magic circle laid on the ground: grows, spins, then shrinks away. */
	public static Vfx.Part rune(ServerLevel level, Vfx.Model model, Vec3 at, double radius, int lifeTicks) {
		double size = radius * 2.03;
		Vfx.Part p = Vfx.make(level, model).at(at).rot(Vfx.flat(0)).scale(size * 0.15).spawn();
		Vfx.later(2, () -> p.set(Vfx.flat(1.1), size, size, size, 8));
		Vfx.later(Math.max(4, lifeTicks - 10), () -> p.set(Vfx.flat(2.6), size * 0.2, size * 0.2, size * 0.2, 10));
		p.life(lifeTicks + 4);
		return p;
	}

	/** Cracked, glowing ground. */
	public static void crack(ServerLevel level, Vec3 at, double radius, int lifeTicks) {
		double size = radius * 2.0;
		Vfx.Part p = Vfx.make(level, Vfx.Model.CRACK).at(at).rot(Vfx.flat(Math.random() * 6.28)).scale(size * 0.3).spawn();
		Vfx.later(2, () -> p.set(Vfx.flat(0.4), size, size, size, 3));
		Vfx.later(Math.max(4, lifeTicks - 12), () -> p.vanish(12));
		p.life(lifeTicks + 4);
	}

	/** A soft blob that shrinks away: used for afterimages and motion trails. */
	public static void afterimage(ServerLevel level, Vec3 at, double size, int fade) {
		Vfx.Part p = Vfx.make(level, Vfx.Model.GLOW).at(at).billboard().scale(size).spawn();
		Vfx.later(2, () -> p.vanish(fade));
		p.life(fade + 6);
	}

	// ------------------------------------------------------------------ beams

	/** A glowing line between two points that can be re-aimed every tick (threads, arms, streaks). */
	public static final class Beam {
		private final Vfx.Part part;
		private final double width;

		private Beam(Vfx.Part part, double width) {
			this.part = part;
			this.width = width;
		}

		public static Beam spawn(ServerLevel level, Vfx.Model model, Vec3 a, Vec3 b, double width) {
			Vec3 d = b.subtract(a);
			double len = Math.max(0.02, d.length());
			Vfx.Part p = Vfx.make(level, model).at(a.add(b).scale(0.5)).rot(Vfx.beamAlong(d))
					.scale(width, width, len).tp(1).spawn();
			return new Beam(p, width);
		}

		/** Re-aim over `ticks` ticks (1 or 2 is smooth for a thing that moves every tick). */
		public void update(Vec3 a, Vec3 b, int ticks) {
			Vec3 d = b.subtract(a);
			double len = Math.max(0.02, d.length());
			part.at(a.add(b).scale(0.5));
			part.set(Vfx.beamAlong(d), width, width, len, ticks);
		}

		public void vanish(int ticks) {
			part.vanish(ticks);
		}

		public void kill() {
			part.kill();
		}

		public Vfx.Part part() {
			return part;
		}
	}

	/** A one-shot streak between two points that fades quickly (dash lines, pillars, impact lines). */
	public static void streak(ServerLevel level, Vfx.Model model, Vec3 a, Vec3 b, double width, int fade) {
		Beam beam = Beam.spawn(level, model, a, b, width);
		Vfx.later(2, () -> beam.vanish(fade));
		beam.part().life(fade + 6);
	}
}
