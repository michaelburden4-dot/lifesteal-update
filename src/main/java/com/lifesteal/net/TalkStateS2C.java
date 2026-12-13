package com.lifesteal.net;

import com.lifesteal.Lifesteal;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * Server -> client: the state of a conversation with a bot (how much they like you, what is possible, what they
 * just said). {@code open} = open the talk screen if it isn't up yet; otherwise just refresh it.
 */
public record TalkStateS2C(String name, int relation, int hearts, int flags, String info, String line, boolean open)
        implements CustomPayload {
    /** Bits of {@code flags}. */
    public static final int F_TEAMMATE = 1, F_ALLIED = 2, F_WAR = 4, F_CAN_JOIN = 8, F_CAN_INVITE = 16, F_BASE = 32,
            F_HOSTILE = 64, F_CH2 = 128;

    public static final CustomPayload.Id<TalkStateS2C> ID =
            new CustomPayload.Id<>(Identifier.of(Lifesteal.MOD_ID, "talk_state"));
    public static final PacketCodec<RegistryByteBuf, TalkStateS2C> CODEC = PacketCodec.of(
            (payload, buf) -> {
                buf.writeString(payload.name());
                buf.writeVarInt(payload.relation() + 100); // -100..100 -> non-negative
                buf.writeVarInt(payload.hearts() + 1);     // -1 (unknown) .. n
                buf.writeVarInt(payload.flags());
                buf.writeString(payload.info());
                buf.writeString(payload.line());
                buf.writeBoolean(payload.open());
            },
            buf -> new TalkStateS2C(buf.readString(), buf.readVarInt() - 100, buf.readVarInt() - 1, buf.readVarInt(),
                    buf.readString(), buf.readString(), buf.readBoolean()));

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
