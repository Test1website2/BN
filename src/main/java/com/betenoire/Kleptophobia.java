package com.betenoire;

import org.joml.Quaternionf;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * 1 - Kleptophobia (Soul Steal).
 * Bete pulls out her pink soul, it beats twice, then twists into a spear. After the windup she throws it along
 * her crosshair. Anything it hits dies instantly (ignoring totems) and its soul flies to her, giving
 * +5 max HP / +5 attack / +5 defense per soul, up to 6.
 */
public final class Kleptophobia extends AbilityTask {
	private static final int POINTS = 24;
	private static final int MORPH_START = 12;
	private static final int MORPH_END = 26;

	// 3D choreography (ticks into the windup)
	private static final int STRAND_START = 6;
	private static final int STRAND_END = 18;
	private static final int DROP_AT = 19;
	private static final int MERGE_AT = 22;
	private static final int NEEDLE_AT = 23;
	private static final int STRANDS = 6;
	private static final int SOUL_PINK = 0xFF4FA8;

	private Vfx.Part heart;
	private Vfx.Part glow;
	private Vfx.Part needle;
	private Vfx.Part droplet;
	private final Vfx.Part[] strands = new Vfx.Part[STRANDS];
	private Quaternionf needleRot = new Quaternionf();

	private Kleptophobia(ServerPlayer player, BeteData data) {
		super(player, data);
	}

	/** @return true if the cast started. */
	public static boolean cast(ServerPlayer player, BeteData data) {
		return BeteTasks.start(player, data, new Kleptophobia(player, data));
	}

	@Override
	public boolean tick() {
		age++;
		Vec3 look = player.getLookAngle();
		Vec3 right = look.cross(new Vec3(0, 1, 0));
		if (right.lengthSqr() < 1.0e-4) {
			right = new Vec3(1, 0, 0);
		}
		right = right.normalize();
		Vec3 up = right.cross(look).normalize();

		double m = clamp01((age - MORPH_START) / (double) (MORPH_END - MORPH_START));
		double e = m * m * (3 - 2 * m); // smoothstep
		double drawBack = age > MORPH_END
				? 0.35 * clamp01((age - MORPH_END) / (double) (BeteBalance.KLEPTO_WINDUP_TICKS - MORPH_END))
				: 0.0;
		double pulse = 1.0 + 0.1 * Math.sin(age * 1.3) * (1 - e);
		Vec3 center = player.getEyePosition().add(look.scale(1.25 - drawBack)).subtract(0, 0.3, 0);
		int color = BeteFx.lerpColor(BeteFx.HOT, BeteFx.LIGHT, e);

		// the soul outline morphs point-by-point from a heart into a spear
		for (int i = 0; i < POINTS; i++) {
			Vec3 heart = heartPoint(i, right, up, 0.028 * pulse * (1 - 0.15 * e));
			Vec3 spear = spearPoint(i, look, right);
			Vec3 offset = heart.scale(1 - e).add(spear.scale(e));
			BeteFx.puff(level, center.add(offset), color, 0.9f, 1, 0, 0);
		}
		if (age % 2 == 0) {
			BeteFx.point(level, ParticleTypes.END_ROD, center, 1, 0.05, 0.0);
		}

		visuals(center, look);

		if (age == 1 || age == 9) {
			BeteFx.sound(level, player.position(), SoundEvents.WARDEN_HEARTBEAT, 1.2f, 1.0f);
		}
		if (age == MORPH_START) {
			BeteFx.sound(level, player.position(), SoundEvents.AMETHYST_BLOCK_RESONATE, 1.2f, 0.7f);
		}
		if (age == MORPH_END) {
			BeteFx.point(level, ParticleTypes.END_ROD, center.add(look.scale(1.3)), 10, 0.15, 0.05);
			BeteFx.sound(level, player.position(), SoundEvents.AMETHYST_CLUSTER_BREAK, 1.3f, 1.2f);
		}

		if (age >= BeteBalance.KLEPTO_WINDUP_TICKS) {
			release(look);
			return false;
		}
		return true;
	}

	@Override
	public void onCancel() {
		cleanup(0);
	}

	private void cleanup(int fade) {
		for (Vfx.Part p : new Vfx.Part[] {heart, glow, needle, droplet}) {
			if (p != null) {
				if (fade > 0) {
					p.vanish(fade);
				} else {
					p.kill();
				}
			}
		}
		for (Vfx.Part p : strands) {
			if (p != null) {
				p.kill();
			}
		}
		heart = glow = needle = droplet = null;
	}

	/**
	 * The 3D windup: a pink heart appears in her hand and beats, glowing threads spiral up around it, gather into a
	 * droplet that falls into the heart, and the heart stretches into a long needle that she draws back to throw.
	 */
	private void visuals(Vec3 center, Vec3 look) {
		if (age == 1) {
			heart = Vfx.make(level, Vfx.Model.HEART).at(center).billboard().tint(SOUL_PINK).scale(0.55).pop(5).tp(1).spawn();
			glow = Vfx.make(level, Vfx.Model.GLOW).at(center).billboard().scale(1.5).pop(6).tp(1).spawn();
			VfxKit.flare(level, center, 1.6);
			VfxKit.shock(level, player.position().add(0, 0.1, 0), 1.6, 5);
		}
		if (heart != null) {
			heart.at(center);
			glow.at(center);
		}
		if (age == 4 || age == 9) { // heartbeat
			Vfx.later(0, () -> heart.set(new Quaternionf(), 0.75, 0.75, 0.75, 2));
			Vfx.later(3, () -> {
				if (heart != null && heart.alive() && age < MERGE_AT) {
					heart.set(new Quaternionf(), 0.55, 0.55, 0.55, 4);
				}
			});
		}

		// threads wrapping upward round the heart and closing in on its top
		if (age == STRAND_START) {
			for (int i = 0; i < STRANDS; i++) {
				strands[i] = Vfx.make(level, Vfx.Model.BEAM).at(center).scale(0.07, 0.07, 0.7).tp(1).spawn();
			}
		}
		if (age >= STRAND_START && age <= STRAND_END) {
			double prog = (age - STRAND_START) / (double) (STRAND_END - STRAND_START);
			double radius = 0.45 * (1 - prog) + 0.04;
			double rise = -0.3 + 0.85 * prog;
			for (int i = 0; i < STRANDS; i++) {
				double ang = age * 0.55 + i * 2 * Math.PI / STRANDS;
				Vec3 at = center.add(Math.cos(ang) * radius, rise, Math.sin(ang) * radius);
				Vec3 tangent = new Vec3(-Math.sin(ang), 0, Math.cos(ang));
				Vec3 dir = tangent.scale(0.7 * (1 - prog * 0.6)).add(0, 1, 0).normalize();
				strands[i].at(at);
				strands[i].set(Vfx.beamAlong(dir), 0.07, 0.07, 0.7, 2);
			}
		}
		if (age == STRAND_END + 1) {
			for (int i = 0; i < STRANDS; i++) {
				strands[i].vanish(2);
			}
		}

		// the droplet forms above the heart and falls into it
		if (age == DROP_AT) {
			droplet = Vfx.make(level, Vfx.Model.GLOW).at(center.add(0, 0.6, 0)).billboard().scale(0.45).pop(2).tp(2).spawn();
		}
		if (age > DROP_AT && age < MERGE_AT && droplet != null) {
			double t = (age - DROP_AT) / (double) (MERGE_AT - DROP_AT);
			droplet.at(center.add(0, 0.6 * (1 - t), 0));
		}
		if (age == MERGE_AT) { // the soul takes the drop: bright pulse
			if (droplet != null) {
				droplet.kill();
				droplet = null;
			}
			heart.set(new Quaternionf(), 1.0, 1.0, 1.0, 2);
			VfxKit.flash(level, center, 2.2);
			VfxKit.ringFacing(level, center, 0.9, 4);
		}

		// heart stretches into the needle
		if (age == NEEDLE_AT) {
			needleRot = Vfx.needleAlong(look);
			needle = Vfx.make(level, Vfx.Model.NEEDLE).at(center.add(look.scale(0.9))).rot(needleRot)
					.scale(3.2 / 4, 3.2 / 4, 3.2).pop(4).tp(1).spawn();
			heart.vanish(4);
		}
		if (needle != null) {
			needle.at(center.add(look.scale(0.9)));
			Quaternionf r = Vfx.needleAlong(look);
			if (Math.abs(needleRot.dot(r)) < 0.9996) {
				needleRot = r;
				needle.set(r, 3.2 / 4, 3.2 / 4, 3.2, 2);
			}
			if (age % 3 == 0) {
				VfxKit.flare(level, center.add(look.scale(2.4)), 0.7);
			}
		}
	}

	private void release(Vec3 look) {
		cleanup(2);
		Vec3 start = player.getEyePosition().add(look.scale(0.5)).subtract(0, 0.2, 0);
		Vec3 aim = BeteLock.aim(player, data, start); // crosshair, or the locked target
		BeteProjectiles.add(new SpearProjectile(level, player, start, aim,
				BeteBalance.KLEPTO_SPEED, BeteBalance.KLEPTO_MAX_AGE, BeteBalance.KLEPTO_HIT_INFLATE,
				(spear, target) -> strike(player, target)).soulStyle());
		BeteFx.sound(level, player.position(), SoundEvents.TRIDENT_THROW, 1.3f, 0.6f);
		BeteFx.puff(level, start, BeteFx.HOT, 1.6f, 20, 0.25, 0.1);
	}

	// ------------------------------------------------------------------ the hit

	/** The hit itself; also used when a Negative Dome turns a soul spear back on its thrower. */
	static void strike(ServerPlayer caster, LivingEntity target) {
		ServerLevel level = (ServerLevel) target.level();
		Vec3 at = target.position().add(0, target.getBbHeight() * 0.5, 0);

		boolean protectedPlayer = target instanceof ServerPlayer sp
				&& (sp.isCreative() || !caster.canHarmPlayer(sp));
		if (protectedPlayer) {
			BeteFx.puff(level, at, BeteFx.PURPLE, 1.2f, 20, 0.3, 0.05); // fizzles
			return;
		}
		if (target instanceof EnderDragon || target instanceof WitherBoss) {
			BeteCombat.damage(caster, target, BeteBalance.KLEPTO_BOSS_DAMAGE, true); // bosses can't be one-shot
			BeteFx.puff(level, at, BeteFx.HOT, 1.8f, 30, 0.5, 0.1);
			return;
		}

		boolean hasSoul = target instanceof Player || target instanceof Enemy || target instanceof Merchant; // villagers + wandering traders

		// the needle goes through them: big star, shock ring, a pillar of pink light
		VfxKit.impact(level, at, 3.0);
		VfxKit.shock(level, target.position().add(0, 0.1, 0), 3.0, 5);
		VfxKit.streak(level, Vfx.Model.BEAM, target.position(), target.position().add(0, 5, 0), 0.8, 8);

		// Instant death. The generic-kill damage type bypasses invulnerability, so Totems of Undying do nothing.
		BeteFx.puff(level, at, BeteFx.HOT, 2.0f, 40, 0.5, 0.15);
		BeteFx.point(level, ParticleTypes.SOUL, at, 12, 0.4, 0.05);
		target.invulnerableTime = 0;
		DamageSource kill = level.damageSources().genericKill();
		target.hurtServer(level, kill, Float.MAX_VALUE);

		if (target instanceof ServerPlayer victim) {
			level.getServer().getPlayerList().broadcastSystemMessage(
					Component.literal("").append(caster.getDisplayName())
							.append(Component.literal(" stole the soul of "))
							.append(victim.getDisplayName()).withStyle(ChatFormatting.LIGHT_PURPLE), false);
		}
		if (hasSoul) {
			BeteProjectiles.add(new SoulOrb(level, caster, at, target instanceof ServerPlayer));
		}
	}

	// ------------------------------------------------------------------ shapes

	/** Classic parametric heart, in the view plane, centred on the origin. */
	private static Vec3 heartPoint(int i, Vec3 right, Vec3 up, double scale) {
		double t = 2 * Math.PI * i / POINTS;
		double hx = 16 * Math.pow(Math.sin(t), 3);
		double hy = 13 * Math.cos(t) - 5 * Math.cos(2 * t) - 2 * Math.cos(3 * t) - Math.cos(4 * t);
		return right.scale(hx * scale).add(up.scale((hy + 2.5) * scale));
	}

	/** Spear laid along the look direction: 16 shaft points, then 8 for a leaf-shaped head. */
	private static Vec3 spearPoint(int i, Vec3 look, Vec3 right) {
		if (i < 16) {
			double s = i / 15.0;
			return look.scale(-0.9 + 1.8 * s);
		}
		double j = (i - 16) / 7.0;
		double forward = 0.8 + 0.5 * j;
		double lateral = 0.22 * Math.sin(Math.PI * j) * (i % 2 == 0 ? 1 : -1);
		return look.scale(forward).add(right.scale(lateral));
	}

	private static double clamp01(double v) {
		return Math.max(0.0, Math.min(1.0, v));
	}
}
