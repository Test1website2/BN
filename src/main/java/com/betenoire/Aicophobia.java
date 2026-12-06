package com.betenoire;

import org.joml.Quaternionf;

import com.betenoire.net.BeteNet;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 5 - Aicophobia ("absolutely played, bozo").
 * Needs a locked target; the range is effectively infinite. Bete conjures a spear and waits a second (the target
 * sees a pink ring closing in on their feet), teleports behind them and stabs. A hit deals 12 HP, then Bete ducks
 * and Akumu rams the target for 6 more, knocking them away. Ignores Akumu's block.
 *
 * Easy to dodge, as in the original: after she appears there is a short wind-up. Moving out of the spear's line
 * (running away, strafing) makes it miss, and so does running right up to her - the aim breaks when you are too close.
 */
public final class Aicophobia extends AbilityTask {
	private static final int RECOVER_TICKS = 8;

	private static final int RAM_GROW_TICKS = 4;
	private static final int STRANDS = 5;
	private static final double NEEDLE_LEN = 3.0;

	private enum Phase { CONJURE, STAB_WINDUP, RAM_WAIT, RAM_GROW, RECOVER }

	private final LivingEntity target;
	private Phase phase = Phase.CONJURE;
	private int phaseAge;
	private Vec3 stabDir = new Vec3(0, 0, 1);

	// 3D effects
	private Vfx.Part bodyAura;
	private Vfx.Part rune;
	private Vfx.Part stabNeedle;
	private final Vfx.Part[] strands = new Vfx.Part[STRANDS];
	private boolean ended;

	private Aicophobia(ServerPlayer player, BeteData data, LivingEntity target) {
		super(player, data);
		this.target = target;
	}

	public static boolean cast(ServerPlayer player, BeteData data) {
		LivingEntity target = BeteLock.get(player, data);
		if (target == null) {
			player.displayClientMessage(Component.literal("Aicophobia needs a lock-on target (aim at someone and press the lock key)")
					.withStyle(ChatFormatting.GRAY), true);
			return false;
		}
		if (findSpot(player, target) == null) {
			player.displayClientMessage(Component.literal("There is no room to appear behind them")
					.withStyle(ChatFormatting.GRAY), true);
			return false;
		}
		return BeteTasks.start(player, data, new Aicophobia(player, data, target));
	}

	// ------------------------------------------------------------------ teleport spot

	/** A free spot directly behind the target (or failing that beside them), or null. */
	private static Vec3 findSpot(ServerPlayer player, LivingEntity target) {
		double yaw = Math.toRadians(target.getYRot());
		Vec3 facing = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
		Vec3 side = new Vec3(-facing.z, 0, facing.x);
		Vec3[] directions = {facing.scale(-1), side, side.scale(-1), facing};
		double[] distances = {1.7, 1.3, 2.3};
		for (Vec3 dir : directions) {
			for (double dist : distances) {
				for (double lift : new double[] {0.0, 1.0}) {
					Vec3 spot = target.position().add(dir.scale(dist)).add(0, lift, 0);
					if (isFree(player, spot)) {
						return spot;
					}
				}
			}
		}
		return null;
	}

	private static boolean isFree(ServerPlayer player, Vec3 spot) {
		AABB box = player.getBoundingBox().move(spot.x - player.getX(), spot.y - player.getY(), spot.z - player.getZ());
		return ((net.minecraft.server.level.ServerLevel) player.level()).noCollision(player, box);
	}

	// ------------------------------------------------------------------ the sequence

	@Override
	public boolean tick() {
		age++;
		phaseAge++;
		if (Stun.isStunned(player) || target.isRemoved() || !target.isAlive() || target.level() != level) {
			end();
			return false;
		}
		switch (phase) {
			case CONJURE -> {
				if (!tickConjure()) {
					end();
					return false;
				}
			}
			case STAB_WINDUP -> tickStabWindup();
			case RAM_WAIT -> {
				if (phaseAge >= BeteBalance.AICO_RAM_DELAY_TICKS) {
					ramSpawn();
					next(Phase.RAM_GROW);
				}
			}
			case RAM_GROW -> {
				tickRamGrow();
				if (phaseAge >= RAM_GROW_TICKS) {
					ram();
					next(Phase.RECOVER);
				}
			}
			case RECOVER -> {
				tickRecover();
				if (phaseAge >= RECOVER_TICKS) {
					end();
					return false;
				}
			}
		}
		if (!ended) {
			cameraShot();
		}
		return true;
	}

	@Override
	public void onCancel() {
		end();
	}

	/** Cleans up every effect, gives the camera back and shrinks Akumu. Safe to call more than once. */
	private void end() {
		if (ended) {
			return;
		}
		ended = true;
		killConjureFx(0);
		if (rune != null) {
			rune.kill();
		}
		if (stabNeedle != null) {
			stabNeedle.vanish(4);
		}
		AkumuManager.setSize(player, 1);
		Cinematic.end(player);
	}

	private void next(Phase p) {
		phase = p;
		phaseAge = 0;
	}

	/** Spear materialises beside her while a ring closes in around the target's feet. @return false to abort. */
	private boolean tickConjure() {
		Vec3 look = player.getLookAngle();
		Vec3[] basis = BeteFx.viewBasis(look);
		double frac = Math.min(1.0, phaseAge / 10.0);
		Vec3 base = player.getEyePosition().add(basis[0].scale(0.55)).subtract(0, 0.2, 0).add(look.scale(0.3));
		BeteFx.spearLine(level, base.subtract(look.scale(0.9)), look, 2.2, frac, BeteFx.LIGHT, BeteFx.HOT);
		conjureFx();

		double r = 1.8 - 1.1 * (phaseAge / (double) BeteBalance.AICO_CONJURE_TICKS);
		BeteFx.ring(level, target.position().add(0, 0.15, 0), new Vec3(1, 0, 0), new Vec3(0, 0, 1), r,
				BeteFx.HOT, 0.9f, 14, age * 0.4);

		if (phaseAge == 1) {
			BeteFx.sound(level, player.position(), SoundEvents.AMETHYST_BLOCK_RESONATE, 1.2f, 0.6f);
		}
		if (phaseAge == 10) {
			BeteFx.sound(level, player.position(), SoundEvents.WARDEN_SONIC_CHARGE, 0.8f, 1.6f);
			BeteFx.sound(level, target.position(), SoundEvents.WARDEN_SONIC_CHARGE, 0.8f, 1.6f);
		}
		if (phaseAge < BeteBalance.AICO_CONJURE_TICKS) {
			return true;
		}

		Vec3 spot = findSpot(player, target);
		if (spot == null) {
			player.displayClientMessage(Component.literal("There is no room to appear behind them")
					.withStyle(ChatFormatting.GRAY), true);
			return false;
		}
		teleportTo(spot);
		next(Phase.STAB_WINDUP);
		return true;
	}

	private void teleportTo(Vec3 spot) {
		Vec3 from = player.position();
		killConjureFx(4);
		VfxKit.streak(level, Vfx.Model.BEAM, from.add(0, 1.0, 0), spot.add(0, 1.0, 0), 1.0, 8);
		VfxKit.impact(level, from.add(0, 1.0, 0), 2.6);
		VfxKit.streak(level, Vfx.Model.BEAM, from, from.add(0, 6, 0), 0.9, 8);
		VfxKit.impact(level, spot.add(0, 1.0, 0), 2.6);
		VfxKit.streak(level, Vfx.Model.BEAM, spot, spot.add(0, 6, 0), 0.9, 8);
		VfxKit.shock(level, spot.add(0, 0.1, 0), 3.0, 5);
		int n = (int) Math.min(40, from.distanceTo(spot) / 0.6);
		for (int i = 0; i <= n; i++) { // afterimage streak
			BeteFx.puff(level, from.lerp(spot, n == 0 ? 1.0 : i / (double) n).add(0, 1.0, 0), BeteFx.PINK, 1.4f, 2, 0.15, 0);
		}
		BeteFx.puff(level, from.add(0, 1.0, 0), BeteFx.HOT, 2.0f, 40, 0.4, 0.1);
		BeteFx.point(level, ParticleTypes.REVERSE_PORTAL, from.add(0, 1.0, 0), 30, 0.3, 0.2);
		BeteFx.sound(level, from, SoundEvents.ENDERMAN_TELEPORT, 1.0f, 1.4f);

		// face the target from the new spot
		Vec3 eyeAtSpot = spot.add(0, player.getEyeHeight(), 0);
		Vec3 toTarget = BeteLock.center(target).subtract(eyeAtSpot);
		double flat = Math.sqrt(toTarget.x * toTarget.x + toTarget.z * toTarget.z);
		float yaw = (float) (Math.toDegrees(Math.atan2(toTarget.z, toTarget.x)) - 90.0);
		float pitch = (float) -Math.toDegrees(Math.atan2(toTarget.y, flat));
		stabDir = toTarget.normalize();

		if (player.isPassenger()) {
			player.stopRiding();
		}
		player.connection.teleport(spot.x, spot.y, spot.z, yaw, pitch);

		BeteFx.puff(level, spot.add(0, 1.0, 0), BeteFx.HOT, 2.0f, 40, 0.4, 0.1);
		BeteFx.point(level, ParticleTypes.REVERSE_PORTAL, spot.add(0, 1.0, 0), 30, 0.3, 0.2);
		BeteFx.sound(level, spot, SoundEvents.ENDERMAN_TELEPORT, 1.0f, 1.0f);
	}

	/** Spear drawn back along the stab line - the target's only warning, and their window to move. */
	private void tickStabWindup() {
		Vec3 eye = player.getEyePosition();
		stabFx(eye);
		BeteFx.spearLine(level, eye.add(stabDir.scale(-0.6)), stabDir, 2.2, 1.0, BeteFx.LIGHT, BeteFx.HOT);
		if (phaseAge >= BeteBalance.AICO_STAB_DELAY_TICKS) {
			thrust();
		}
	}

	private void thrust() {
		Vec3 eye = player.getEyePosition();
		Vec3 end = eye.add(stabDir.scale(BeteBalance.AICO_STAB_REACH));

		// the thrust streak
		for (double s = 0.4; s <= BeteBalance.AICO_STAB_REACH; s += 0.3) {
			BeteFx.puff(level, eye.add(stabDir.scale(s)), BeteFx.LIGHT, 1.1f, 1, 0.03, 0);
		}
		BeteFx.spearLine(level, eye.add(stabDir.scale(0.8)), stabDir, 2.2, 1.0, BeteFx.LIGHT, BeteFx.HOT);
		BeteFx.sound(level, player.position(), SoundEvents.TRIDENT_THROW, 1.2f, 1.5f);
		if (stabNeedle != null) {
			stabNeedle.at(eye.add(stabDir.scale(BeteBalance.AICO_STAB_REACH * 0.55 + NEEDLE_LEN * 0.3)));
		}
		VfxKit.streak(level, Vfx.Model.BEAM, eye, end.add(stabDir.scale(0.5)), 0.6, 6);

		// does the spear actually meet them? (they may have run, strafed, or run up to her)
		AABB box = target.getBoundingBox().inflate(0.4);
		boolean inLine = box.clip(eye, end).isPresent();
		boolean tooClose = eye.distanceTo(BeteLock.center(target)) < BeteBalance.AICO_TOO_CLOSE;
		boolean landed = inLine && !tooClose
				&& BeteCombat.damage(player, target, BeteBalance.AICO_STAB_DAMAGE, true); // ignores Akumu's block

		if (landed) {
			Vec3 at = BeteLock.center(target);
			VfxKit.impact(level, at, 3.4);
			VfxKit.crack(level, target.position().add(0, 0.04, 0), 2.4, 40);
			BeteFx.puff(level, at, BeteFx.HOT, 2.0f, 40, 0.4, 0.15);
			BeteFx.point(level, ParticleTypes.CRIT, at, 16, 0.4, 0.3);
			BeteFx.sound(level, at, SoundEvents.TRIDENT_HIT, 1.3f, 1.0f);
			BeteFx.sound(level, at, SoundEvents.PLAYER_ATTACK_CRIT, 1.3f, 0.8f);
			BeteNet.broadcastPose(player, BetePose.DUCK, BeteBalance.AICO_RAM_DELAY_TICKS);
			next(Phase.RAM_WAIT);
		} else {
			player.displayClientMessage(Component.literal(tooClose ? "Too close - the aim broke" : "The spear missed")
					.withStyle(ChatFormatting.GRAY), true);
			next(Phase.RECOVER);
		}
	}

	/** Bete ducks; Akumu appears in front of the enemy and starts to swell. */
	private void ramSpawn() {
		if (!target.isAlive()) {
			return;
		}
		if (rune != null) {
			rune.kill();
			rune = null;
		}
		Vec3 front = ramFront();
		AkumuManager.perch(player, front, RAM_GROW_TICKS + 2);
		AkumuManager.setSize(player, 2);
		VfxKit.impact(level, front.add(0, 0.5, 0), 2.4);
		VfxKit.shock(level, front.subtract(0, 0.4, 0), 2.5, 4);
		BeteFx.puff(level, front, BeteFx.PINK, 2.4f, 40, 0.5, 0.1);
		BeteFx.sound(level, front, SoundEvents.SLIME_BLOCK_PLACE, 1.4f, 0.5f);
	}

	/** Akumu hovers in front of the target, growing each tick. */
	private void tickRamGrow() {
		Vec3 front = ramFront();
		AkumuManager.perch(player, front, 2);
		if (phaseAge == 1) {
			AkumuManager.setSize(player, 3);
			VfxKit.flash(level, front.add(0, 1.0, 0), 3.0);
		} else if (phaseAge == 3) {
			AkumuManager.setSize(player, 4);
			VfxKit.flare(level, front.add(0, 1.2, 0), 3.4);
		}
		BeteFx.puff(level, front.add(0, 0.8, 0), BeteFx.PINK, 1.8f, 6, 0.6, 0.02);
	}

	private Vec3 ramFront() {
		Vec3 from = player.position().add(0, 0.9, 0);
		Vec3 to = BeteLock.center(target);
		return to.subtract(to.subtract(from).normalize().scale(2.6)).subtract(0, 0.6, 0);
	}

	/** The big Akumu slams into the target. */
	private void ram() {
		if (!target.isAlive()) {
			return;
		}
		Vec3 from = ramFront();
		Vec3 to = BeteLock.center(target);
		AkumuManager.perch(player, to.subtract(0, 0.8, 0), 6); // Akumu rams
		for (int i = 0; i <= 6; i++) {
			BeteFx.puff(level, from.lerp(to, i / 6.0), BeteFx.PINK, 2.4f, 8, 0.25, 0.02);
		}
		VfxKit.streak(level, Vfx.Model.SLIME_BEAM, from.add(0, 0.8, 0), to, 1.4, 6);
		VfxKit.impact(level, to, 4.4);
		VfxKit.shock(level, target.position().add(0, 0.1, 0), 4.0, 4);
		Vfx.later(3, () -> VfxKit.shock(level, target.position().add(0, 0.1, 0), 7.0, 6));
		BeteFx.puff(level, to, BeteFx.HOT, 2.6f, 50, 0.5, 0.2);
		BeteFx.point(level, ParticleTypes.POOF, to, 12, 0.4, 0.1);
		BeteFx.sound(level, to, SoundEvents.SLIME_BLOCK_HIT, 1.4f, 0.5f);
		BeteFx.sound(level, to, SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1.2f, 0.9f);

		if (BeteCombat.damage(player, target, BeteBalance.AICO_RAM_DAMAGE, true)) {
			BeteCombat.knockback(player, target, BeteBalance.AICO_RAM_KNOCKBACK);
		}
	}

	// ------------------------------------------------------------------ 3D effects + camera

	private Vec3 bodyCenter() {
		return player.position().add(0, 1.0, 0);
	}

	/** Akumu wraps her whole body in pink slime, which then squeezes down into a needle. */
	private void conjureFx() {
		Vec3 c = bodyCenter();
		if (phaseAge == 1) {
			bodyAura = Vfx.make(level, Vfx.Model.AURA).at(c).billboard().scale(2.8).pop(12).tp(1).spawn();
			for (int i = 0; i < STRANDS; i++) {
				strands[i] = Vfx.make(level, Vfx.Model.SLIME_BEAM).at(c).scale(0.16, 0.16, 0.9).tp(1).spawn();
			}
			rune = Vfx.make(level, Vfx.Model.RUNES).at(target.position().add(0, 0.06, 0)).rot(Vfx.flat(0)).scale(0.5).tp(1).spawn();
			Vfx.later(2, () -> {
				if (rune != null && rune.alive()) {
					rune.set(Vfx.flat(1.0), 6.0, 6.0, 6.0, 6);
				}
			});
			Vfx.later(9, () -> {
				if (rune != null && rune.alive()) {
					rune.set(Vfx.flat(3.2), 2.4, 2.4, 2.4, BeteBalance.AICO_CONJURE_TICKS - 10);
				}
			});
			VfxKit.flare(level, c, 2.0);
		}
		double prog = phaseAge / (double) BeteBalance.AICO_CONJURE_TICKS;
		if (bodyAura != null) {
			bodyAura.at(c);
		}
		if (rune != null) {
			rune.at(target.position().add(0, 0.06, 0));
		}
		double radius = 0.95 * (1 - prog * 0.75);
		for (int i = 0; i < STRANDS; i++) {
			if (strands[i] == null) {
				continue;
			}
			double cycle = (phaseAge / 11.0 + i / (double) STRANDS) % 1.0;
			double ang = phaseAge * 0.5 + i * 2 * Math.PI / STRANDS;
			Vec3 at = player.position().add(Math.cos(ang) * radius, 0.1 + 1.8 * cycle, Math.sin(ang) * radius);
			Vec3 tangent = new Vec3(-Math.sin(ang), 0, Math.cos(ang));
			Vec3 dir = tangent.scale(0.8).add(0, 1, 0).normalize();
			strands[i].at(at);
			strands[i].set(Vfx.beamAlong(dir), 0.16, 0.16, 0.9, 2);
		}
		if (phaseAge == BeteBalance.AICO_CONJURE_TICKS - 4 && bodyAura != null) { // squeeze into the needle
			bodyAura.set(new Quaternionf(), 0.5, 0.5, 0.5, 4);
		}
	}

	private void killConjureFx(int fade) {
		if (bodyAura != null) {
			if (fade > 0) {
				bodyAura.vanish(fade);
			} else {
				bodyAura.kill();
			}
			bodyAura = null;
		}
		for (int i = 0; i < STRANDS; i++) {
			if (strands[i] != null) {
				strands[i].kill();
				strands[i] = null;
			}
		}
	}

	/** She appears behind them holding the needle drawn back along the stab line. */
	private void stabFx(Vec3 eye) {
		double draw = 0.2 - 0.2 * Math.min(1.0, phaseAge / (double) BeteBalance.AICO_STAB_DELAY_TICKS);
		Vec3 center = eye.add(stabDir.scale(0.3 + draw));
		if (stabNeedle == null) {
			stabNeedle = Vfx.make(level, Vfx.Model.NEEDLE).at(center).rot(Vfx.needleAlong(stabDir))
					.scale(NEEDLE_LEN / 4, NEEDLE_LEN / 4, NEEDLE_LEN).pop(3).tp(2).spawn();
		}
		stabNeedle.at(center);
		if (phaseAge % 2 == 0) {
			VfxKit.flare(level, eye.add(stabDir.scale(NEEDLE_LEN * 0.8)), 0.8);
		}
	}

	/** The shot for the current phase: orbit round her while she conjures, over her shoulder for the stab, wide for the hits. */
	private void cameraShot() {
		if (!Cinematic.enabled(player)) {
			return;
		}
		switch (phase) {
			case CONJURE -> {
				double prog = phaseAge / (double) BeteBalance.AICO_CONJURE_TICKS;
				double yaw = Math.toRadians(player.getYRot());
				Vec3 fwd = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
				double ang = Math.toRadians(-40 + 70 * prog);
				Vec3 dir = new Vec3(fwd.x * Math.cos(ang) - fwd.z * Math.sin(ang), 0, fwd.x * Math.sin(ang) + fwd.z * Math.cos(ang));
				Vec3 cam = player.position().add(dir.scale(4.0 - 1.2 * prog)).add(0, 1.0 + 0.7 * prog, 0);
				Cinematic.shot(player, cam, bodyCenter().add(0, 0.3, 0));
			}
			case STAB_WINDUP -> {
				double prog = phaseAge / (double) Math.max(1, BeteBalance.AICO_STAB_DELAY_TICKS);
				Vec3 side = stabDir.cross(new Vec3(0, 1, 0));
				side = side.lengthSqr() < 1.0e-4 ? new Vec3(1, 0, 0) : side.normalize();
				Vec3 cam = player.getEyePosition().subtract(stabDir.scale(2.6 - 0.9 * prog)).add(side.scale(1.0)).add(0, 0.5, 0);
				Cinematic.shot(player, cam, BeteLock.center(target));
			}
			default -> {
				Vec3 mid = bodyCenter().lerp(BeteLock.center(target), 0.5);
				Vec3 side = stabDir.cross(new Vec3(0, 1, 0));
				side = side.lengthSqr() < 1.0e-4 ? new Vec3(1, 0, 0) : side.normalize();
				Cinematic.shot(player, mid.add(side.scale(5.5)).add(0, 1.4, 0), mid.add(0, 0.3, 0));
			}
		}
	}

	private void tickRecover() {
		if (phaseAge == 1 && stabNeedle != null) {
			stabNeedle.vanish(5);
			stabNeedle = null;
		}
		if (phaseAge == 4) {
			AkumuManager.setSize(player, 2);
		}
	}
}
