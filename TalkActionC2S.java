package com.lifesteal.net;

import com.lifesteal.Lifesteal;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Client -> server: something you said or did in the talk screen (see Dialogue for the action numbers). */
public record TalkActionC2S(String name, int action) implements CustomPayload {
    /** What you did in the talk screen. */
    public static final int CHAT = 0, GIVE = 1, ALLIANCE = 2, JOIN = 3, INVITE = 4, COME = 5, STAY = 6, INSULT = 7, PEACE = 8;

    public static final CustomPayload.Id<TalkActionC2S> ID =
            new CustomPayload.Id<>(Identifier.of(Lifesteal.MOD_ID, "talk_action"));
    public static final PacketCodec<RegistryByteBuf, TalkActionC2S> CODEC = PacketCodec.of(
            (payload, buf) -> {
                buf.writeString(payload.name());
                buf.writeVarInt(payload.action());
            },
            buf -> new TalkActionC2S(buf.readString(), buf.readVarInt()));

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
