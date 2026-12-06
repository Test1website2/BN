package com.betenoire.net;

import com.betenoire.BeteNoireMod;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Server -> one client: put the camera here (a cutscene shot) or give it back. Sent every tick while a shot runs;
 * the client also gives the camera back on its own if the packets stop (see ClientCam).
 */
public record CamS2C(boolean active, double x, double y, double z, float yaw, float pitch)
		implements CustomPacketPayload {

	public static final CustomPacketPayload.Type<CamS2C> TYPE =
			new CustomPacketPayload.Type<>(BeteNoireMod.id("cam"));

	public static final StreamCodec<RegistryFriendlyByteBuf, CamS2C> CODEC =
			StreamCodec.ofMember(CamS2C::write, CamS2C::read);

	private void write(RegistryFriendlyByteBuf buf) {
		buf.writeBoolean(active);
		buf.writeDouble(x);
		buf.writeDouble(y);
		buf.writeDouble(z);
		buf.writeFloat(yaw);
		buf.writeFloat(pitch);
	}

	private static CamS2C read(RegistryFriendlyByteBuf buf) {
		return new CamS2C(buf.readBoolean(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
				buf.readFloat(), buf.readFloat());
	}

	@Override
	public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
