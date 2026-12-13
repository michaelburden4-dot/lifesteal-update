package com.lifesteal.net;

import com.lifesteal.Lifesteal;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.LinkedHashMap;
import java.util.Map;

/** Server -> client: the current skill level (1-10) of every roster player. */
public record SkillStateS2C(Map<String, Integer> levels) implements CustomPayload {
    public static final CustomPayload.Id<SkillStateS2C> ID =
            new CustomPayload.Id<>(Identifier.of(Lifesteal.MOD_ID, "skill_state"));
    public static final PacketCodec<RegistryByteBuf, SkillStateS2C> CODEC = PacketCodec.of(
            (payload, buf) -> {
                buf.writeVarInt(payload.levels().size());
                payload.levels().forEach((name, level) -> {
                    buf.writeString(name);
                    buf.writeVarInt(level);
                });
            },
            buf -> {
                int n = buf.readVarInt();
                Map<String, Integer> out = new LinkedHashMap<>();
                for (int i = 0; i < n; i++) out.put(buf.readString(), buf.readVarInt());
                return new SkillStateS2C(out);
            });

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
