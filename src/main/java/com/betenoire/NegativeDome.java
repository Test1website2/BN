package com.betenoire;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.joml.Quaternionf;

import com.betenoire.net.DomeS2C;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The Negative Dome (Rhabdophobia). A stationary dome that expands from Bete's feet and stands for a few seconds.
 * Every ranged attack inside it - arrows, tridents, fireballs, wind charges, and this mod's own spears - is
 * instantly turned around and sent at whoever fired it, and does double damage. It does not matter who it was
 * aimed at. Bete's own shots pass through untouched, and a reflected shot can never hurt the person who reflected it.
 *
 * Visuals are a two-tone white/black particle shell (the "negative"), a pink rim on the ground and drifting
 * inverted motes. The true colour inversion on the screens of people inside is handled client side.
 */
public final class NegativeDome implements Tickable {
	/** Projectile uuid -> uuid of the Bete whose dome turned it around. */
	private static final Map<UUID, UUID> REFLECTED = new HashMap<>();
	private static boolean doubling;
	private static boolean reflectingDamage;
	/** Caster uuid -> the dome she currently has up. */
	private static final Map<UUID, NegativeDome> DOMES = new HashMap<>();

	private final ServerLevel level;
	private final ServerPlayer caster;
	private final Vec3 center;
	private int age;

	// 3D frame: a rune circle on the ground, three great rings and a crown ring
	private Vfx.Part ground;
	private final Vfx.Part[] rings = new Vfx.Part[3];
	private Vfx.Part crown;
	private double spin;

	public NegativeDome(ServerLevel level, ServerPlayer caster, Vec3 center) {
		this.level = level;
		this.caster = caster;
		this.center = center;
		DOMES.put(caster.getUUID(), this);
		announce();
		spawnFx();
		spawnFrame();
	}

	// ------------------------------------------------------------------ damage doubling

	/** Registered after Akumu's block, so a block cancels the hit before any doubling happens. */
	public static void init() {
		ServerLivingEntityEvents.ALLOW_DAMAGE.register(NegativeDome::allowDamage);
	}

	private static boolean allowDamage(LivingEntity entity, DamageSource source, float amount) {
		if (doubling || REFLECTED.isEmpty()) {
			return true;
		}
		Entity direct = source.getDirectEntity();
		UUID reflector = direct == null ? null : REFLECTED.get(direct.getUUID());
		if (reflector == null) {
			return true;
		}
		if (entity.getUUID().equals(reflector)) {
			return false; // a reflected shot never hurts the Bete who reflected it
		}
		// Twice the damage: land one identical extra hit first, then let the original through with fresh i-frames.
		ServerLevel lvl = (ServerLevel) entity.level();
		doubling = true;
		try {
			entity.invulnerableTime = 0;
			entity.hurtServer(lvl, source, amount * (BeteBalance.RHAB_REFLECT_MULTIPLIER - 1f));
			entity.invulnerableTime = 0;
		} finally {
			doubling = false;
		}
		return true;
	}

	public static void clear() {
		REFLECTED.clear();
		DOMES.clear();
	}

	/**
	 * Called first for every hit on a Bete (see AkumuBlock). While she stands inside her own dome, anything that
	 * hurts her through a living attacker - a melee hit, a mob's beam or sonic boom, evoker fangs, an explosion, a
	 * missed arrow - does no damage to her and is thrown back at whoever caused it for double damage.
	 *
	 * @return true if the hit was turned around (cancel it)
	 */
	public static boolean tryReflectDamage(ServerPlayer victim, DamageSource source, float amount) {
		NegativeDome dome = DOMES.get(victim.getUUID());
		if (dome == null || reflectingDamage || amount <= 0f || victim.level() != dome.level) {
			return false;
		}
		if (!dome.inside(victim.position(), dome.radius()) || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
			return false;
		}
		Entity direct = source.getDirectEntity();
		if (direct != null && REFLECTED.containsKey(direct.getUUID())) {
			return false; // an already-reflected shot is handled by allowDamage
		}
		if (!(source.getEntity() instanceof LivingEntity attacker) || attacker == victim || !attacker.isAlive()
				|| attacker.level() != victim.level()) {
			return false;
		}
		reflectingDamage = true;
		try {
			BeteCombat.damage(victim, attacker, amount * BeteBalance.RHAB_REFLECT_MULTIPLIER, true);
		} finally {
			reflectingDamage = false;
		}
		dome.reflectFx(victim, attacker);
		return true;
	}

	private void reflectFx(ServerPlayer victim, LivingEntity attacker) {
		Vec3 from = victim.position().add(0, 1.1, 0);
		Vec3 to = BeteLock.center(attacker);
		VfxKit.streak(level, Vfx.Model.BEAM, from, to, 0.5, 6);
		VfxKit.impact(level, from, 1.8);
		VfxKit.impact(level, to, 2.4);
		BeteFx.puff(level, to, BeteFx.WHITE, 1.8f, 14, 0.3, 0.1);
		BeteFx.puff(level, to, BeteFx.BLACK, 1.8f, 14, 0.3, 0.1);
		BeteFx.sound(level, from, SoundEvents.AMETHYST_BLOCK_BREAK, 1.2f, 0.5f);
		BeteFx.sound(level, to, SoundEvents.PLAYER_ATTACK_SWEEP, 1.0f, 1.6f);
	}

	// ------------------------------------------------------------------ shape

	/** Eased expansion from 0 to full radius. */
	public double radius() {
		double t = Math.min(1.0, age / (double) BeteBalance.RHAB_EXPAND_TICKS);
		return BeteBalance.RHAB_RADIUS * (1 - (1 - t) * (1 - t));
	}

	private boolean inside(Vec3 p, double r) {
		return p.distanceToSqr(center) <= r * r && p.y >= center.y - 2.0;
	}

	// ------------------------------------------------------------------ lifecycle

	@Override
	public boolean tick() {
		age++;
		double r = radius();
		drawDome(r);
		spinFrame();
		reflectProjectiles(r);
		reflectSpears(r);
		if (age % 20 == 0) {
			REFLECTED.keySet().removeIf(id -> level.getEntity(id) == null);
		}
		if (age >= BeteBalance.RHAB_DURATION_TICKS || caster.isRemoved() || caster.level() != level) {
			collapseFx();
			return false;
		}
		return true;
	}

	private void announce() {
		for (ServerPlayer p : level.players()) {
			if (p.distanceToSqr(center.x, center.y, center.z) < 160.0 * 160.0
					&& ServerPlayNetworking.canSend(p, DomeS2C.TYPE)) {
				ServerPlayNetworking.send(p, new DomeS2C(center.x, center.y, center.z,
						(float) BeteBalance.RHAB_RADIUS, BeteBalance.RHAB_DURATION_TICKS, BeteBalance.RHAB_EXPAND_TICKS));
			}
		}
	}

	// ------------------------------------------------------------------ reflection

	private void reflectProjectiles(double r) {
		AABB box = new AABB(center.x - r, center.y - 2.0, center.z - r, center.x + r, center.y + r, center.z + r);
		for (Projectile proj : level.getEntitiesOfClass(Projectile.class, box)) {
			if (proj.isRemoved() || !inside(proj.position(), r) || !canReflect(proj)) {
				continue;
			}
			reflect(proj);
		}
	}

	private boolean canReflect(Projectile proj) {
		EntityType<?> type = proj.getType();
		if (type == EntityType.ENDER_PEARL || type == EntityType.FISHING_BOBBER
				|| type == EntityType.FIREWORK_ROCKET || type == EntityType.EXPERIENCE_BOTTLE) {
			return false; // utility items, not attacks
		}
		if (proj.getDeltaMovement().lengthSqr() < 0.01) {
			return false; // arrow stuck in a wall, or a lazy drifter
		}
		Entity owner = proj.getOwner();
		if (owner == caster || REFLECTED.containsKey(proj.getUUID())) {
			return false; // Bete's own shots, or one already turned around
		}
		return true;
	}

	private void reflect(Projectile proj) {
		Entity owner = proj.getOwner();
		Vec3 vel = proj.getDeltaMovement();
		double speed = Math.max(vel.length(), 0.9) * 1.15;

		Vec3 dir;
		if (owner instanceof LivingEntity shooter && shooter.isAlive() && shooter.level() == level) {
			dir = BeteLock.center(shooter).subtract(proj.position()).normalize();
		} else {
			dir = vel.scale(-1).normalize(); // no shooter (dispenser etc.): simply bounce it back
		}
		Vec3 newVel = dir.scale(speed);
		proj.setDeltaMovement(Vec3.ZERO);
		proj.push(newVel.x, newVel.y, newVel.z); // push() also flags the motion for syncing
		proj.setOwner(caster); // it is Bete's attack now, so the original shooter is a legal target
		REFLECTED.put(proj.getUUID(), caster.getUUID());

		Vec3 at = proj.position();
		BeteFx.puff(level, at, BeteFx.WHITE, 1.8f, 12, 0.25, 0.08);
		BeteFx.puff(level, at, BeteFx.BLACK, 1.8f, 12, 0.25, 0.08);
		BeteFx.point(level, ParticleTypes.END_ROD, at, 6, 0.2, 0.05);
		BeteFx.sound(level, at, SoundEvents.AMETHYST_BLOCK_BREAK, 1.2f, 0.5f);
		BeteFx.sound(level, at, SoundEvents.PLAYER_ATTACK_SWEEP, 1.0f, 1.6f);
		VfxKit.impact(level, at, 1.8);
		VfxKit.streak(level, Vfx.Model.BEAM, at, at.add(dir.scale(5.0)), 0.4, 6);
	}

	private void reflectSpears(double r) {
		for (Tickable t : BeteProjectiles.snapshot()) {
			if (t instanceof SpearProjectile spear && spear.owner() != caster && !spear.isReflected()
					&& inside(spear.position(), r)) {
				spear.reflect(caster);
			}
		}
	}

	// ------------------------------------------------------------------ 3D frame

	private void spawnFrame() {
		double R = BeteBalance.RHAB_RADIUS;
		int grow = BeteBalance.RHAB_EXPAND_TICKS;
		ground = Vfx.make(level, Vfx.Model.RUNES_NEG).at(center.add(0, 0.06, 0)).rot(Vfx.flat(0)).scale(R * 2.03 * 0.15).spawn();
		double gs = R * 2.03;
		Vfx.later(2, () -> ground.set(Vfx.flat(1.4), gs, gs, gs, grow + 4));
		double ringSize = R * 2.3;
		for (int k = 0; k < 3; k++) {
			Quaternionf q = new Quaternionf().rotateY((float) Math.toRadians(k * 60.0));
			rings[k] = Vfx.make(level, Vfx.Model.RING).at(center).rot(q).scale(ringSize * 0.1).tp(1).spawn();
			Vfx.Part ring = rings[k];
			Vfx.later(2, () -> ring.set(q, ringSize, ringSize, ringSize, grow + 2));
		}
		double crownR = R * 0.8;
		double crownSize = crownR * 2.4;
		crown = Vfx.make(level, Vfx.Model.RING).at(center.add(0, R * 0.6, 0)).rot(Vfx.flat(0)).scale(crownSize * 0.1).spawn();
		Vfx.later(2, () -> crown.set(Vfx.flat(0.5), crownSize, crownSize, crownSize, grow + 2));
		VfxKit.flare(level, center.add(0, 1.2, 0), 4.0);
		VfxKit.shock(level, center.add(0, 0.2, 0), R * 0.6, 6);
		Vfx.later(3, () -> VfxKit.shock(level, center.add(0, 0.2, 0), R, 8));
	}

	/** The great rings turn slowly, the crown the other way, the ground circle keeps spinning. */
	private void spinFrame() {
		if (age < 4 || age % 8 != 0) {
			return;
		}
		spin += Math.toRadians(70);
		double R = BeteBalance.RHAB_RADIUS;
		double ringSize = R * 2.3;
		for (int k = 0; k < 3; k++) {
			if (rings[k] != null) {
				rings[k].set(new Quaternionf().rotateY((float) Math.toRadians(k * 60.0)).rotateZ((float) (spin * (k % 2 == 0 ? 1 : -1))),
						ringSize, ringSize, ringSize, 8);
			}
		}
		if (crown != null) {
			double cs = R * 0.8 * 2.4;
			crown.set(Vfx.flat(0.5 - spin * 1.3), cs, cs, cs, 8);
		}
		if (ground != null) {
			double gs = R * 2.03;
			ground.set(Vfx.flat(1.4 + spin * 0.6), gs, gs, gs, 8);
		}
	}

	// ------------------------------------------------------------------ visuals

	/** Two-tone checker shell (white / black = a photographic negative), a pink rim and drifting motes. */
	private void drawDome(double r) {
		RandomSource rng = level.getRandom();
		boolean shellTick = age <= BeteBalance.RHAB_EXPAND_TICKS || age % 4 == 0;

		if (shellTick) {
			int n = 110;
			double golden = Math.PI * (3 - Math.sqrt(5));
			for (int i = 0; i < n; i++) {
				double y = (i + 0.5) / n;            // equal-area points over the upper hemisphere
				double ring = Math.sqrt(1 - y * y);
				double theta = golden * i + age * 0.05;
				Vec3 dir = new Vec3(Math.cos(theta) * ring, y, Math.sin(theta) * ring);
				int az = (int) Math.floor((Math.atan2(dir.z, dir.x) + Math.PI) / (2 * Math.PI) * 16);
				int el = (int) Math.floor(y * 6);
				boolean white = ((az + el) & 1) == 0;
				BeteFx.puff(level, center.add(dir.scale(r)), white ? BeteFx.WHITE : BeteFx.BLACK, 1.4f, 1, 0.05, 0);
			}
		}
		if (age % 2 == 0) { // glowing pink rim where the dome meets the ground
			BeteFx.ring(level, center.add(0, 0.15, 0), new Vec3(1, 0, 0), new Vec3(0, 0, 1), r,
					BeteFx.PINK, 1.2f, 36, age * 0.1);
		}
		for (int i = 0; i < 4; i++) { // sparkles on the shell
			double y = rng.nextDouble();
			double theta = rng.nextDouble() * Math.PI * 2;
			double ring = Math.sqrt(1 - y * y);
			Vec3 at = center.add(new Vec3(Math.cos(theta) * ring, y, Math.sin(theta) * ring).scale(r));
			BeteFx.point(level, ParticleTypes.END_ROD, at, 1, 0.05, 0.0);
		}
		for (int i = 0; i < 5; i++) { // inverted motes drifting inside
			Vec3 at = center.add((rng.nextDouble() * 2 - 1) * r * 0.9, rng.nextDouble() * r * 0.8, (rng.nextDouble() * 2 - 1) * r * 0.9);
			if (at.distanceToSqr(center) < r * r) {
				BeteFx.puff(level, at, rng.nextBoolean() ? BeteFx.WHITE : BeteFx.BLACK, 0.6f, 1, 0, 0);
			}
		}
	}

	private void spawnFx() {
		Vec3 mid = center.add(0, 1.0, 0);
		BeteFx.point(level, ParticleTypes.SONIC_BOOM, mid, 1, 0, 0);
		BeteFx.sound(level, center, SoundEvents.WARDEN_SONIC_BOOM, 1.6f, 0.7f);
		for (int i = 1; i <= 4; i++) { // shockwave rings racing outward
			BeteFx.ring(level, center.add(0, 0.2, 0), new Vec3(1, 0, 0), new Vec3(0, 0, 1), i * 2.5,
					i % 2 == 0 ? BeteFx.WHITE : BeteFx.BLACK, 1.6f, 14 + i * 6, i);
		}
	}

	private void collapseFx() {
		DOMES.remove(caster.getUUID(), this);
		for (Vfx.Part p : rings) {
			if (p != null) {
				p.vanish(8);
			}
		}
		if (crown != null) {
			crown.vanish(8);
		}
		if (ground != null) {
			ground.vanish(10);
		}
		VfxKit.flare(level, center.add(0, 2.0, 0), 5.0);
		VfxKit.shock(level, center.add(0, 0.2, 0), BeteBalance.RHAB_RADIUS * 1.1, 8);
		BeteFx.puff(level, center.add(0, 2.0, 0), BeteFx.WHITE, 2.4f, 50, 3.0, 0.1);
		BeteFx.puff(level, center.add(0, 2.0, 0), BeteFx.BLACK, 2.4f, 50, 3.0, 0.1);
		BeteFx.ring(level, center.add(0, 0.2, 0), new Vec3(1, 0, 0), new Vec3(0, 0, 1), BeteBalance.RHAB_RADIUS,
				BeteFx.PINK, 1.6f, 48, 0);
		BeteFx.sound(level, center, SoundEvents.BEACON_DEACTIVATE, 1.4f, 0.8f);
	}
}
