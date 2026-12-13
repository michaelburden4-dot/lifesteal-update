package com.lifesteal.net;

import com.lifesteal.Lifesteal;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/** Server -> client: the names currently on your team. */
public record TeamStateS2C(List<String> team) implements CustomPayload {
    public static final CustomPayload.Id<TeamStateS2C> ID =
            new CustomPayload.Id<>(Identifier.of(Lifesteal.MOD_ID, "team_state"));
    public static final PacketCodec<RegistryByteBuf, TeamStateS2C> CODEC = PacketCodec.of(
            (payload, buf) -> {
                buf.writeVarInt(payload.team().size());
                for (String name : payload.team()) buf.writeString(name);
            },
            buf -> {
                int n = buf.readVarInt();
                List<String> out = new ArrayList<>();
                for (int i = 0; i < n; i++) out.add(buf.readString());
                return new TeamStateS2C(out);
            });

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
