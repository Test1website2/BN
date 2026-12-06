package com.betenoire.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.betenoire.client.ClientCam;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;

/**
 * Cutscene camera: after vanilla has placed the camera, move it to the shot the server asked for and mark it
 * "detached" (so Bete's own body is drawn and the first-person hand is hidden). The mixin config is optional, so if
 * a Minecraft update renames these members the game still runs, it just has no cutscenes.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
	@Shadow
	protected abstract void setPosition(double x, double y, double z);

	@Shadow
	protected abstract void setRotation(float yRot, float xRot);

	@Shadow
	private boolean detached;

	@Inject(method = {"setup", "update"}, at = @At("TAIL"), require = 0)
	private void betenoire$cutscene(CallbackInfo ci) {
		if (!ClientCam.active()) {
			return;
		}
		float t = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		double[] c = ClientCam.at(Math.max(0f, Math.min(1f, t)));
		this.setPosition(c[0], c[1], c[2]);
		this.setRotation((float) c[3], (float) c[4]);
		this.detached = true;
	}
}
