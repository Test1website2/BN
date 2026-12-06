package com.betenoire;

import java.util.concurrent.ThreadLocalRandom;

import org.joml.Quaternionf;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;

/**
 * A stolen soul pulled out of the victim on a pink thread and reeled into Bete. Grants the soul when it arrives.
 * Monsters and villagers give a white upside-down heart; players give a heart in a random soul colour
 * (red, blue, cyan, green, yellow, orange or purple).
 */
public final class SoulOrb implements Tickable {
	private static final int[] PLAYER_COLORS = {
			0xFF2A2A, 0x2E6BFF, 0x28E8FF, 0x35FF55, 0xFFE62E, 0xFF8C28, 0xB448FF};

	private final ServerLevel level;
	private final ServerPlayer owner;
	private final Vec3 from;
	private final boolean playerSoul;
	private final int color;
	private int age;

	private Vfx.Part heart;
	private Vfx.Part glow;
	private VfxKit.Beam thread;

	public SoulOrb(ServerLevel level, ServerPlayer owner, Vec3 from, boolean playerSoul) {
		this.level = level;
		this.owner = owner;
		this.from = from;
		this.playerSoul = playerSoul;
		this.color = playerSoul ? PLAYER_COLORS[ThreadLocalRandom.current().nextInt(PLAYER_COLORS.length)] : -1;
	}

	/** Where the thread is tied: her right hand. */
	private Vec3 hand() {
		Vec3 look = owner.getLookAngle();
		Vec3 right = look.cross(new Vec3(0, 1, 0));
		right = right.lengthSqr() < 1.0e-4 ? new Vec3(1, 0, 0) : right.normalize();
		return owner.position().add(0, 1.1, 0).add(right.scale(0.4)).add(look.scale(0.3));
	}

	@Override
	public boolean tick() {
		if (owner.isRemoved() || owner.level() != level) {
			finish();
			return false;
		}
		age++;
		double t = Math.min(1.0, age / (double) BeteBalance.SOUL_ORB_TICKS);
		double e = t * t * (3 - 2 * t);
		Vec3 to = owner.position().add(0, owner.getBbHeight() * 0.6, 0);
		Vec3 pos = from.lerp(to, e).add(0, Math.sin(e * Math.PI) * 0.6, 0);
		Vec3 hand = hand();

		if (age == 1) {
			// the soul pops out of the body and a pink thread snaps tight between it and her hand
			Quaternionf rot = playerSoul ? new Quaternionf() : new Quaternionf().rotateZ((float) Math.PI); // mobs: upside down
			Vfx.Builder hb = Vfx.make(level, Vfx.Model.HEART).at(from).rot(rot).billboard().scale(0.95).pop(4).tp(1);
			if (playerSoul) {
				hb.tint(color);
			}
			heart = hb.spawn();
			glow = Vfx.make(level, Vfx.Model.GLOW).at(from).billboard().scale(1.8).pop(4).tp(1).spawn();
			thread = VfxKit.Beam.spawn(level, Vfx.Model.BEAM, hand, from, 0.14);
			VfxKit.flare(level, from, 2.2);
			VfxKit.ringFacing(level, from, 0.9, 4);
		}
		if (heart != null) {
			heart.at(pos);
			glow.at(pos);
			thread.update(hand, pos, 1);
		}

		BeteFx.puff(level, pos, BeteFx.HOT, 1.8f, 3, 0.06, 0);
		BeteFx.puff(level, pos, BeteFx.LIGHT, 1.0f, 2, 0.18, 0);
		BeteFx.point(level, ParticleTypes.END_ROD, pos, 1, 0.05, 0.0);

		if (age >= BeteBalance.SOUL_ORB_TICKS) {
			finish();
			arrive();
			return false;
		}
		return true;
	}

	private void finish() {
		if (heart != null) {
			heart.vanish(3);
			glow.vanish(3);
			thread.vanish(3);
			heart = null;
		}
	}

	private void arrive() {
		BeteData d = BeteManager.peek(owner);
		Vec3 chest = owner.position().add(0, 1.0, 0);
		if (d == null || !d.active) {
			return;
		}
		VfxKit.flash(level, chest, 2.4);
		VfxKit.ringFacing(level, chest, 1.2, 5);
		VfxKit.shock(level, owner.position().add(0, 0.1, 0), 2.0, 6);
		if (d.souls >= BeteBalance.MAX_SOULS) {
			BeteFx.puff(level, chest, BeteFx.PINK, 1.2f, 20, 0.4, 0.05);
			owner.displayClientMessage(Component.literal("Soul absorbed - already at " + BeteBalance.MAX_SOULS + " souls")
					.withStyle(ChatFormatting.LIGHT_PURPLE), true);
			return;
		}

		BeteManager.setSouls(owner, d.souls + 1);

		// expanding ring + rising spiral
		for (int i = 0; i < 28; i++) {
			double a = 2 * Math.PI * i / 28;
			Vec3 ring = chest.add(Math.cos(a) * 1.3, 0, Math.sin(a) * 1.3);
			BeteFx.puff(level, ring, BeteFx.HOT, 1.4f, 1, 0, 0);
			Vec3 spiral = chest.add(Math.cos(a * 2) * 0.6, -0.8 + i * 0.1, Math.sin(a * 2) * 0.6);
			BeteFx.puff(level, spiral, BeteFx.LIGHT, 1.0f, 1, 0, 0);
		}
		BeteFx.sound(level, owner.position(), SoundEvents.PLAYER_LEVELUP, 1.0f, 1.6f);
		BeteFx.sound(level, owner.position(), SoundEvents.AMETHYST_BLOCK_CHIME, 1.2f, 0.6f);
		owner.displayClientMessage(Component.literal("Soul stolen! " + d.souls + "/" + BeteBalance.MAX_SOULS
				+ "   +5 HP  +5 ATK  +5 DEF").withStyle(ChatFormatting.LIGHT_PURPLE), true);
	}
}
