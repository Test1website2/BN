package com.betenoire;

import com.betenoire.net.BeteNet;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 3 - Basophobia ("get dunked on").
 * Akumu fuses with Bete's left hand and stretches out to latch onto the target: 1 HP and they are thrown into the
 * air. Akumu then fuses with her right foot, she leaps up after them and kicks them back down (6 HP); when they hit
 * the floor they take 6 more and are knocked flat for a moment. Works on grounded targets too.
 * A raised shield, or Akumu's own block, stops the grab / kick.
 */
public final class Basophobia extends AbilityTask {
	private static final int RISE_TICKS = 4;
	private static final int RECOVER_TICKS = 8;
	private static final int SLAM_TIMEOUT_TICKS = 30;

	private enum Phase { GRAB, RISE, CHASE, SLAM, RECOVER }

	private final LivingEntity target;
	private Phase phase = Phase.GRAB;
	private int phaseAge;
	private boolean hovering;
	private int airTicks;

	// 3D effects
	private VfxKit.Beam arm;
	private Vfx.Part handAura;
	private Vfx.Part footAura;
	private Vec3 lastPos;

	private Basophobia(ServerPlayer player, BeteData data, LivingEntity target) {
		super(player, data);
		this.target = target;
	}

	public static boolean cast(ServerPlayer player, BeteData data) {
		LivingEntity target = BeteLock.pickTarget(player, data, BeteBalance.BASO_RANGE);
		if (target == null) {
			player.displayClientMessage(Component.literal("Nothing within reach to grab")
					.withStyle(ChatFormatting.GRAY), true);
			return false;
		}
		return BeteTasks.start(player, data, new Basophobia(player, data, target));
	}

	// ------------------------------------------------------------------ driver

	@Override
	public boolean tick() {
		age++;
		phaseAge++;
		long now = level.getGameTime();
		data.noFallUntil = now + 40;
		player.resetFallDistance();

		if (Stun.isStunned(player) || target.isRemoved() || !target.isAlive() || target.level() != level) {
			cleanup();
			return false;
		}

		switch (phase) {
			case GRAB -> tickGrab();
			case RISE -> tickRise();
			case CHASE -> tickChase();
			case SLAM -> tickSlam();
			case RECOVER -> {
				if (phaseAge >= RECOVER_TICKS) {
					cleanup();
					return false;
				}
			}
		}
		return true;
	}

	@Override
	public void onCancel() {
		cleanup();
	}

	private void next(Phase p) {
		phase = p;
		phaseAge = 0;
	}

	private void killVisuals() {
		if (arm != null) {
			arm.vanish(3);
			arm = null;
		}
		if (handAura != null) {
			handAura.vanish(3);
			handAura = null;
		}
		if (footAura != null) {
			footAura.vanish(4);
			footAura = null;
		}
	}

	private void cleanup() {
		killVisuals();
		if (hovering) {
			target.setNoGravity(false);
			hovering = false;
		}
		data.noFallUntil = level.getGameTime() + 40;
	}

	// ------------------------------------------------------------------ 3D helpers

	/** Akumu's slime arm from her hand out to `tip` (re-aimed every tick), with a glowing fist at the hand. */
	private void armTo(Vec3 hand, Vec3 tip) {
		if (arm == null) {
			arm = VfxKit.Beam.spawn(level, Vfx.Model.SLIME_BEAM, hand, tip, 0.5);
			handAura = Vfx.make(level, Vfx.Model.AURA).at(hand).billboard().scale(1.4).pop(3).tp(1).spawn();
		}
		arm.update(hand, tip, 1);
		handAura.at(tip);
	}

	private void killArm() {
		if (arm != null) {
			arm.vanish(3);
			arm = null;
		}
		if (handAura != null) {
			handAura.vanish(3);
			handAura = null;
		}
	}

	// ------------------------------------------------------------------ helpers

	private Vec3 leftHand() {
		Vec3 look = player.getLookAngle();
		Vec3[] basis = BeteFx.viewBasis(look);
		return player.position().add(0, 1.15, 0).subtract(basis[0].scale(0.4)).add(look.scale(0.3));
	}

	private Vec3 horizontalToTarget() {
		Vec3 d = new Vec3(target.getX() - player.getX(), 0, target.getZ() - player.getZ());
		return d.lengthSqr() < 1.0e-6 ? new Vec3(0, 0, 1) : d.normalize();
	}

	/** True if the target has a shield up and is facing Bete. */
	private boolean shieldUp() {
		Vec3 toBete = horizontalToTarget().scale(-1);
		return target.isBlocking() && target.getLookAngle().dot(toBete) > 0.2;
	}

	// ------------------------------------------------------------------ 1. Akumu's hand reaches out

	private void tickGrab() {
		double frac = Math.min(1.0, phaseAge / (double) BeteBalance.BASO_GRAB_TICKS);
		Vec3 hand = leftHand();
		Vec3 aim = BeteLock.center(target);
		double reach = frac * (2 - frac);
		BeteFx.tendril(level, hand, aim, reach, age * 0.7, BeteFx.PINK, 1.5f);
		AkumuManager.perch(player, hand.lerp(aim, reach), 3); // Akumu is the hand
		armTo(hand, hand.lerp(aim, reach));
		if (phaseAge == 1) {
			VfxKit.flare(level, hand, 1.8);
			VfxKit.ringFacing(level, hand, 0.7, 4); // Akumu fuses into her hand
			BeteNet.broadcastPose(player, BetePose.LEFT_ARM_FORWARD, BeteBalance.BASO_GRAB_TICKS + RISE_TICKS + 2);
			BeteFx.sound(level, player.position(), SoundEvents.SLIME_BLOCK_PLACE, 1.2f, 0.7f);
		}
		if (phaseAge < BeteBalance.BASO_GRAB_TICKS) {
			return;
		}

		// latch on
		Vec3 at = BeteLock.center(target);
		double dist = player.position().distanceTo(target.position());
		if (dist > BeteBalance.BASO_RANGE + 2.0 || !BeteCombat.clearLine(level, player.getEyePosition(), at, player)) {
			player.displayClientMessage(Component.literal("Akumu missed").withStyle(ChatFormatting.GRAY), true);
			next(Phase.RECOVER);
			return;
		}
		if (shieldUp()) {
			BeteFx.puff(level, at, BeteFx.PINK, 1.6f, 20, 0.3, 0.05);
			BeteFx.sound(level, at, SoundEvents.SLIME_BLOCK_HIT, 1.0f, 0.6f);
			player.displayClientMessage(Component.literal("Blocked by a shield").withStyle(ChatFormatting.GRAY), true);
			next(Phase.RECOVER);
			return;
		}
		if (!BeteCombat.damage(player, target, BeteBalance.BASO_GRAB_DAMAGE, false)) {
			player.displayClientMessage(Component.literal("Blocked").withStyle(ChatFormatting.GRAY), true);
			next(Phase.RECOVER);
			return;
		}

		// thrown into the air; held in place for the juggle
		Stun.applySilent(target, 45);
		BeteCombat.launch(target, new Vec3(0, BeteBalance.BASO_LAUNCH_SPEED, 0));
		VfxKit.impact(level, at, 2.4);
		BeteFx.puff(level, at, BeteFx.HOT, 2.2f, 36, 0.4, 0.12);
		BeteFx.sound(level, at, SoundEvents.SLIME_BLOCK_BREAK, 1.3f, 0.6f);
		next(Phase.RISE);
	}

	// ------------------------------------------------------------------ 2. Akumu moves to her right foot

	private void tickRise() {
		holdAtApex();
		// the arm snaps back while her foot glows
		BeteFx.tendril(level, leftHand(), BeteLock.center(target), 1.0 - phaseAge / (double) RISE_TICKS, age * 0.7,
				BeteFx.PINK, 1.3f);
		armTo(leftHand(), leftHand().lerp(BeteLock.center(target), Math.max(0.0, 1.0 - phaseAge / (double) RISE_TICKS)));
		footGlow();

		if (phaseAge < RISE_TICKS) {
			return;
		}
		Vec3 toT = horizontalToTarget();
		BeteCombat.launch(player, new Vec3(toT.x * 0.08, 0.95, toT.z * 0.08));
		BeteFx.sound(level, player.position(), SoundEvents.SLIME_BLOCK_BREAK, 1.2f, 1.2f);
		BeteFx.puff(level, player.position().add(0, 0.1, 0), BeteFx.PINK, 2.0f, 30, 0.4, 0.1);
		killArm();
		VfxKit.rune(level, Vfx.Model.RUNES, player.position().add(0, 0.05, 0), 2.4, 22);
		VfxKit.shock(level, player.position().add(0, 0.1, 0), 3.2, 5);
		VfxKit.streak(level, Vfx.Model.BEAM, player.position(), player.position().add(0, 4, 0), 0.9, 8);
		lastPos = player.position().add(0, 1.0, 0);
		next(Phase.CHASE);
	}

	private void footGlow() {
		Vec3[] basis = BeteFx.viewBasis(player.getLookAngle());
		Vec3 foot = player.position().add(basis[0].scale(0.2)).add(0, 0.1, 0);
		AkumuManager.perch(player, foot.add(0, 0.3, 0), 3); // Akumu fuses with her right foot
		if (footAura == null) {
			footAura = Vfx.make(level, Vfx.Model.AURA).at(foot).billboard().scale(1.3).pop(3).tp(1).spawn();
			VfxKit.flare(level, foot, 1.4);
		}
		footAura.at(foot.add(0, 0.1, 0));
		BeteFx.puff(level, foot, BeteFx.PINK, 2.0f, 5, 0.12, 0.01);
		BeteFx.puff(level, foot, BeteFx.LIGHT, 1.0f, 2, 0.1, 0.01);
	}

	/** Once the target stops rising, freeze them in mid-air so the kick always has something to hit. */
	private void holdAtApex() {
		if (hovering) {
			return;
		}
		airTicks++;
		// mobs report their real velocity; players' server-side velocity is unreliable, so also use a timer (~apex)
		if (target.getDeltaMovement().y <= 0.03 || airTicks >= 9) {
			hovering = true;
			target.setNoGravity(true);
			BeteCombat.launch(target, Vec3.ZERO);
		}
	}

	// ------------------------------------------------------------------ 3. the leap and the kick

	private void tickChase() {
		holdAtApex();
		footGlow();
		Vec3 want = BeteLock.center(target).add(0, 0.3, 0).subtract(player.position().add(0, 1.0, 0));
		double dist = want.length();
		BeteFx.puff(level, player.position().add(0, 0.8, 0), BeteFx.PINK, 1.4f, 3, 0.2, 0);
		Vec3 now = player.position().add(0, 1.0, 0);
		if (lastPos != null && lastPos.distanceToSqr(now) > 0.04) {
			VfxKit.streak(level, Vfx.Model.BEAM, lastPos, now, 0.7, 6);
		}
		VfxKit.afterimage(level, now, 1.3, 8);
		lastPos = now;

		if (dist < BeteBalance.BASO_KICK_DISTANCE || phaseAge >= BeteBalance.BASO_CHASE_MAX_TICKS) {
			kick();
			return;
		}
		BeteCombat.launch(player, want.scale(1.15 / dist));
	}

	private void kick() {
		Vec3 toT = horizontalToTarget();
		Vec3 at = BeteLock.center(target);
		if (shieldUp()) {
			releaseTarget();
			BeteFx.puff(level, at, BeteFx.PINK, 1.6f, 20, 0.3, 0.05);
			player.displayClientMessage(Component.literal("Blocked by a shield").withStyle(ChatFormatting.GRAY), true);
			next(Phase.RECOVER);
			return;
		}
		boolean landed = BeteCombat.damage(player, target, BeteBalance.BASO_KICK_DAMAGE, false);
		releaseTarget();
		if (!landed) {
			next(Phase.RECOVER);
			return;
		}

		// slam them down, kick off them
		BeteCombat.launch(target, new Vec3(toT.x * 0.15, -BeteBalance.BASO_SLAM_SPEED, toT.z * 0.15));
		BeteCombat.launch(player, new Vec3(-toT.x * 0.25, 0.3, -toT.z * 0.25));
		VfxKit.impact(level, at, 3.4);
		VfxKit.streak(level, Vfx.Model.BEAM, at.add(0, 2.5, 0), at.subtract(0, 1.5, 0), 0.9, 6); // the downward blow
		killVisuals();
		BeteFx.puff(level, at, BeteFx.HOT, 2.4f, 40, 0.4, 0.15);
		BeteFx.point(level, ParticleTypes.SWEEP_ATTACK, at, 1, 0, 0);
		BeteFx.point(level, ParticleTypes.CRIT, at, 14, 0.4, 0.3);
		BeteFx.sound(level, at, SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1.4f, 0.7f);
		BeteFx.sound(level, at, SoundEvents.PLAYER_ATTACK_CRIT, 1.2f, 0.7f);
		next(Phase.SLAM);
	}

	private void releaseTarget() {
		if (hovering) {
			target.setNoGravity(false);
			hovering = false;
		}
	}

	// ------------------------------------------------------------------ 4. impact

	private void tickSlam() {
		BeteFx.puff(level, target.position().add(0, 0.8, 0), BeteFx.PINK, 1.6f, 4, 0.2, 0);
		if ((phaseAge >= 2 && target.onGround()) || phaseAge > SLAM_TIMEOUT_TICKS) {
			impact();
		}
	}

	private void impact() {
		Vec3 base = target.position();
		BeteCombat.damage(player, target, BeteBalance.BASO_IMPACT_DAMAGE, true); // the floor does this one
		Stun.applySilent(target, BeteBalance.BASO_KNOCKDOWN_TICKS);              // knocked flat

		VfxKit.crack(level, base.add(0, 0.04, 0), 3.6, 50);
		VfxKit.rune(level, Vfx.Model.RUNES, base.add(0, 0.06, 0), 3.0, 26);
		VfxKit.impact(level, base.add(0, 0.6, 0), 3.6);
		VfxKit.shock(level, base.add(0, 0.1, 0), 3.0, 4);
		Vfx.later(3, () -> VfxKit.shock(level, base.add(0, 0.1, 0), 6.0, 6));
		VfxKit.streak(level, Vfx.Model.BEAM, base, base.add(0, 6, 0), 1.1, 10);
		for (int i = 1; i <= 4; i++) { // shockwave rings
			BeteFx.ring(level, base.add(0, 0.1, 0), new Vec3(1, 0, 0), new Vec3(0, 0, 1), i * 0.8, BeteFx.HOT, 1.4f, 10 + i * 4, i);
		}
		BeteFx.puff(level, base.add(0, 0.4, 0), BeteFx.PINK, 2.6f, 60, 0.7, 0.15);
		BeteFx.point(level, ParticleTypes.POOF, base.add(0, 0.2, 0), 20, 0.6, 0.15);
		BeteFx.sound(level, base, SoundEvents.ANVIL_LAND, 1.0f, 0.6f);
		BeteFx.sound(level, base, SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1.4f, 0.6f);
		next(Phase.RECOVER);
	}
}
