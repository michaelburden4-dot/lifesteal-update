package com.lifesteal.net;

import com.lifesteal.Lifesteal;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Client -> server: add (+) or remove (-) a player from my team. */
public record TeamActionC2S(boolean add, String name) implements CustomPayload {
    public static final CustomPayload.Id<TeamActionC2S> ID =
            new CustomPayload.Id<>(Identifier.of(Lifesteal.MOD_ID, "team_action"));
    public static final PacketCodec<RegistryByteBuf, TeamActionC2S> CODEC = PacketCodec.of(
            (payload, buf) -> {
                buf.writeBoolean(payload.add());
                buf.writeString(payload.name());
            },
            buf -> new TeamActionC2S(buf.readBoolean(), buf.readString()));

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
