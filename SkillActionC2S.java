package com.lifesteal.net;

import com.lifesteal.Lifesteal;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Client -> server: change a player's skill level by +1 / -1 (or any small delta). */
public record SkillActionC2S(String name, int delta) implements CustomPayload {
    public static final CustomPayload.Id<SkillActionC2S> ID =
            new CustomPayload.Id<>(Identifier.of(Lifesteal.MOD_ID, "skill_action"));
    public static final PacketCodec<RegistryByteBuf, SkillActionC2S> CODEC = PacketCodec.of(
            (payload, buf) -> {
                buf.writeString(payload.name());
                buf.writeVarInt(payload.delta() + 100); // keep it non-negative for varint
            },
            buf -> new SkillActionC2S(buf.readString(), buf.readVarInt() - 100));

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
