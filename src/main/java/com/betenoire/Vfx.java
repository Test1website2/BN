package com.betenoire;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.joml.Quaternionf;

import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * The 3D effect engine. Every glowing model in the mod (needles, scythe, rune circles, hearts, shield panels...)
 * is a vanilla item_display entity whose item_model points at one of our own models, spawned and animated by the
 * server. Every client that has the mod sees them (no client rendering code needed), they are full-bright,
 * interpolate smoothly, and never touch the player's inventory.
 *
 * Spawning and re-posing go through ONE small command helper ({@link #run}) so there is a single place to fix if a
 * Minecraft version changes the display-entity NBT. Failed commands are logged (first few only) with the full text.
 *
 * Model conventions (see tools/generate_vfx.py): sprites are 1x1 block planes (XY plane); needle tips point to -Z;
 * beams run along Z; the scythe's entity origin is its grip.
 */
public final class Vfx {
	private Vfx() {}

	public static final String TAG = "bn_vfx";

	/** The shipped models (assets/betenoire/items/vfx/&lt;id&gt;.json). */
	public enum Model {
		GLOW("glow"), FLARE("flare"), RING("ring"), RUNES("runes"), RUNES_NEG("runes_neg"), HEART("heart"),
		CRACK("crack"), SLASH("slash"), AURA("aura"), NEEDLE("needle"), NEEDLE_NEG("needle_neg"), BEAM("beam"),
		SLIME_BEAM("slime_beam"), SCYTHE("scythe"), SHIELD("shield"), GEM("gem");

		final String id;

		Model(String id) {
			this.id = id;
		}
	}

	private static final Set<UUID> LIVE = new HashSet<>();
	private static final List<Part> PARTS = new ArrayList<>();
	private static final List<Timer> TIMERS = new ArrayList<>();
	private static int warned;

	private static final class Timer {
		int delay;
		final Runnable run;

		Timer(int delay, Runnable run) {
			this.delay = delay;
			this.run = run;
		}
	}

	// ------------------------------------------------------------------ lifecycle

	public static void init() {
		// effects are never meant to be saved; if one ever slips into a chunk it is removed on load
		ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
			if (entity.getTags().contains(TAG) && !LIVE.contains(entity.getUUID())) {
				world.getServer().execute(entity::discard);
			}
		});
		// remove everything before the world is saved, so nothing is written to disk
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> clear());
	}

	/** Steps the timers and lifetimes. Call once per server tick. */
	public static void tick() {
		if (!TIMERS.isEmpty()) {
			for (Timer t : new ArrayList<>(TIMERS)) {
				if (--t.delay <= 0) {
					TIMERS.remove(t);
					t.run.run();
				}
			}
		}
		if (!PARTS.isEmpty()) {
			Iterator<Part> it = PARTS.iterator();
			List<Part> expired = null;
			while (it.hasNext()) {
				Part p = it.next();
				if (p.dead) {
					it.remove();
				} else if (p.life > 0 && --p.life == 0) {
					if (expired == null) {
						expired = new ArrayList<>();
					}
					expired.add(p);
				}
			}
			if (expired != null) {
				for (Part p : expired) {
					p.kill();
				}
			}
		}
	}

	public static void clear() {
		for (Part p : new ArrayList<>(PARTS)) {
			p.kill();
		}
		PARTS.clear();
		TIMERS.clear();
		LIVE.clear();
	}

	/** Run something after N server ticks. */
	public static void later(int ticks, Runnable task) {
		if (ticks <= 0) {
			task.run();
			return;
		}
		TIMERS.add(new Timer(ticks, task));
	}

	// ------------------------------------------------------------------ math helpers

	/** Rotation that turns a needle (tip toward -Z) so its tip points along dir. */
	public static Quaternionf needleAlong(Vec3 dir) {
		return rotationTo(0, 0, -1, dir);
	}

	/** Rotation that turns a beam (running along +Z) so it runs along dir. */
	public static Quaternionf beamAlong(Vec3 dir) {
		return rotationTo(0, 0, 1, dir);
	}

	private static Quaternionf rotationTo(float fx, float fy, float fz, Vec3 dir) {
		double len = dir.length();
		if (len < 1.0e-6) {
			return new Quaternionf();
		}
		return new Quaternionf().rotationTo(fx, fy, fz, (float) (dir.x / len), (float) (dir.y / len), (float) (dir.z / len));
	}

	/** A sprite laid flat on the ground (normal pointing up), spun by yaw radians. */
	public static Quaternionf flat(double yaw) {
		return new Quaternionf().rotateY((float) yaw).rotateX((float) (-Math.PI / 2));
	}

	/** Facing a horizontal direction (a standing panel whose front looks along dir). */
	public static Quaternionf facing(Vec3 dir) {
		return new Quaternionf().rotateY((float) Math.atan2(dir.x, dir.z));
	}

	// ------------------------------------------------------------------ command plumbing

	private static void run(ServerLevel level, String command) {
		MinecraftServer server = level.getServer();
		try {
			CommandSourceStack src = server.createCommandSourceStack().withLevel(level).withSuppressedOutput();
			server.getCommands().getDispatcher().execute(command, src);
		} catch (CommandSyntaxException | RuntimeException e) {
			if (warned++ < 6) {
				BeteNoireMod.LOGGER.warn("VFX command failed ({}): {}", e.getMessage(), command);
			}
		}
	}

	private static String f(double v) {
		return String.format(Locale.ROOT, "%.4f", v);
	}

	private static String transform(Vec3 tr, Quaternionf rot, double sx, double sy, double sz) {
		Quaternionf q = rot.normalize(new Quaternionf());
		return "{left_rotation:[" + f(q.x) + "f," + f(q.y) + "f," + f(q.z) + "f," + f(q.w) + "f],"
				+ "right_rotation:[0f,0f,0f,1f],"
				+ "scale:[" + f(Math.max(0.001, sx)) + "f," + f(Math.max(0.001, sy)) + "f," + f(Math.max(0.001, sz)) + "f],"
				+ "translation:[" + f(tr.x) + "f," + f(tr.y) + "f," + f(tr.z) + "f]}";
	}

	// ------------------------------------------------------------------ a live effect

	public static final class Part {
		private final ServerLevel level;
		private final UUID id = UUID.randomUUID();
		private Vec3 pos;
		private Vec3 tr = Vec3.ZERO;
		private Quaternionf rot = new Quaternionf();
		private int life = -1;
		private boolean dead;

		private Part(ServerLevel level, Vec3 pos) {
			this.level = level;
			this.pos = pos;
		}

		public boolean alive() {
			return !dead;
		}

		public Vec3 pos() {
			return pos;
		}

		/** Move the part (smoothly, see the builder's tp()). */
		public Part at(Vec3 p) {
			if (dead) {
				return this;
			}
			pos = p;
			Entity e = level.getEntity(id);
			if (e != null) {
				e.setPos(p.x, p.y, p.z);
			}
			return this;
		}

		/** Re-pose over `ticks` ticks: rotation + scale (no offset). */
		public Part set(Quaternionf rotation, double sx, double sy, double sz, int ticks) {
			return set(Vec3.ZERO, rotation, sx, sy, sz, ticks);
		}

		/** Re-pose over `ticks` ticks: offset from the entity position, rotation and scale. */
		public Part set(Vec3 translation, Quaternionf rotation, double sx, double sy, double sz, int ticks) {
			if (dead) {
				return this;
			}
			tr = translation;
			rot = new Quaternionf(rotation);
			run(level, "data merge entity " + id + " {transformation:" + transform(translation, rotation, sx, sy, sz)
					+ ",start_interpolation:0,interpolation_duration:" + Math.max(0, ticks) + "}");
			return this;
		}

		public Part life(int ticks) {
			life = ticks;
			return this;
		}

		/** Shrink to nothing over `ticks`, then remove. */
		public void vanish(int ticks) {
			if (dead) {
				return;
			}
			set(tr, rot, 0.001, 0.001, 0.001, ticks);
			life = Math.max(1, ticks + 1);
		}

		public void kill() {
			if (dead) {
				return;
			}
			dead = true;
			Entity e = level.getEntity(id);
			if (e != null) {
				e.discard();
			}
			LIVE.remove(id);
		}
	}

	// ------------------------------------------------------------------ builder

	public static Builder make(ServerLevel level, Model model) {
		return new Builder(level, model);
	}

	public static final class Builder {
		private final ServerLevel level;
		private final Model model;
		private Vec3 pos = Vec3.ZERO;
		private Quaternionf rot = new Quaternionf();
		private double sx = 1, sy = 1, sz = 1;
		private int tint = -1;
		private boolean billboard;
		private int tp = 2;
		private int life = -1;
		private int fade;
		private int pop;

		private Builder(ServerLevel level, Model model) {
			this.level = level;
			this.model = model;
		}

		public Builder at(Vec3 p) {
			pos = p;
			return this;
		}

		public Builder rot(Quaternionf q) {
			rot = new Quaternionf(q);
			return this;
		}

		public Builder scale(double s) {
			sx = sy = sz = s;
			return this;
		}

		public Builder scale(double x, double y, double z) {
			sx = x;
			sy = y;
			sz = z;
			return this;
		}

		/** Colour multiplier (0xRRGGBB). Only the heart model is tintable. */
		public Builder tint(int rgb) {
			tint = rgb & 0xFFFFFF;
			return this;
		}

		/** Always faces the camera. */
		public Builder billboard() {
			billboard = true;
			return this;
		}

		/** How many ticks position changes are smoothed over (0..59). */
		public Builder tp(int ticks) {
			tp = Math.max(0, Math.min(59, ticks));
			return this;
		}

		/** Removed after `ticks`, shrinking away during the last `fade` ticks. */
		public Builder life(int ticks, int fade) {
			life = ticks;
			this.fade = fade;
			return this;
		}

		/** Starts tiny and grows to full size over `ticks` ticks. */
		public Builder pop(int ticks) {
			pop = ticks;
			return this;
		}

		public Part spawn() {
			Part part = new Part(level, pos);
			part.rot = new Quaternionf(rot);
			double fx = sx, fy = sy, fz = sz;
			double startScale = pop > 0 ? 0.001 : 1.0;
			LIVE.add(part.id);
			PARTS.add(part);

			long msb = part.id.getMostSignificantBits();
			long lsb = part.id.getLeastSignificantBits();
			StringBuilder item = new StringBuilder("{id:\"minecraft:paper\",count:1,components:{\"minecraft:item_model\":\"betenoire:vfx/")
					.append(model.id).append("\"");
			if (tint >= 0) {
				item.append(",\"minecraft:dyed_color\":").append(tint);
			}
			item.append("}}");
			String nbt = "{UUID:[I;" + (int) (msb >> 32) + "," + (int) msb + "," + (int) (lsb >> 32) + "," + (int) lsb + "],"
					+ "Tags:[\"" + TAG + "\"],item:" + item + ",item_display:\"none\","
					+ "billboard:\"" + (billboard ? "center" : "fixed") + "\","
					+ "brightness:{sky:15,block:15},view_range:2.0f,shadow_radius:0.0f,shadow_strength:0.0f,"
					+ "teleport_duration:" + tp + ","
					+ "transformation:" + transform(Vec3.ZERO, rot, pop > 0 ? fx * startScale : fx,
							pop > 0 ? fy * startScale : fy, pop > 0 ? fz * startScale : fz) + "}";
			run(level, "summon minecraft:item_display " + f(pos.x) + " " + f(pos.y) + " " + f(pos.z) + " " + nbt);

			if (pop > 0) {
				int ticks = pop;
				Quaternionf r = new Quaternionf(rot);
				later(2, () -> part.set(r, fx, fy, fz, ticks));
			}
			if (life > 0) {
				part.life = life + 4;
				if (fade > 0) {
					int f = fade;
					later(Math.max(1, life - fade), () -> part.vanish(f));
				}
			}
			return part;
		}
	}
}
