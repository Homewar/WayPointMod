package com.example.waypoint;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.lmnx.gwp.Wire;

public record GlobalPayload(byte[] bytes) implements CustomPacketPayload {
    public static final Type<GlobalPayload> TYPE = new Type<>(Identifier.parse(Wire.CHANNEL));
    public static final StreamCodec<RegistryFriendlyByteBuf, GlobalPayload> CODEC = StreamCodec.of(
            (buffer, payload) -> buffer.writeBytes(payload.bytes),
            buffer -> {
                int length = buffer.readableBytes();
                if (length > Wire.MAX_BYTES) {
                    buffer.skipBytes(length);
                    return new GlobalPayload(new byte[0]);
                }
                byte[] bytes = new byte[length];
                buffer.readBytes(bytes);
                return new GlobalPayload(bytes);
            });

    @Override public Type<GlobalPayload> type() { return TYPE; }
}
