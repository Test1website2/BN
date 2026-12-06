package com.betenoire.client;

import com.betenoire.net.CamS2C;

/**
 * The cutscene camera the server asked for. The mixin reads this every frame. If packets stop arriving for a few
 * ticks the camera is handed back automatically, so a cutscene can never get stuck. Client thread only.
 */
public final class ClientCam {
	private ClientCam() {}

	private static final int TIMEOUT_TICKS = 5;

	private static boolean active;
	private static double px, py, pz, cx, cy, cz;
	private static float pyaw, ppitch, cyaw, cpitch;
	private static int sinceUpdate;

	public static void apply(CamS2C p) {
		if (!p.active()) {
			active = false;
			return;
		}
		if (!active) {
			px = p.x(); py = p.y(); pz = p.z(); pyaw = p.yaw(); ppitch = p.pitch();
		} else {
			px = cx; py = cy; pz = cz; pyaw = cyaw; ppitch = cpitch;
		}
		cx = p.x(); cy = p.y(); cz = p.z(); cyaw = p.yaw(); cpitch = p.pitch();
		// take the short way round when the yaw wraps
		while (cyaw - pyaw > 180f) {
			pyaw += 360f;
		}
		while (cyaw - pyaw < -180f) {
			pyaw -= 360f;
		}
		active = true;
		sinceUpdate = 0;
	}

	public static void clientTick() {
		if (active && ++sinceUpdate > TIMEOUT_TICKS) {
			active = false;
		}
	}

	public static void reset() {
		active = false;
	}

	public static boolean active() {
		return active;
	}

	/** Interpolated camera: {x, y, z, yaw, pitch} for a partial tick in 0..1. */
	public static double[] at(float t) {
		return new double[] {
				px + (cx - px) * t, py + (cy - py) * t, pz + (cz - pz) * t,
				pyaw + (cyaw - pyaw) * t, ppitch + (cpitch - ppitch) * t};
	}
}
