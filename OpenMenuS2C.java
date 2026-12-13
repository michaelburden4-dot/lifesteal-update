package com.lifesteal.net;

import com.lifesteal.Lifesteal;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Server -> client: "open the Lifesteal Story Mode menu". */
public record OpenMenuS2C() implements CustomPayload {
    public static final CustomPayload.Id<OpenMenuS2C> ID =
            new CustomPayload.Id<>(Identifier.of(Lifesteal.MOD_ID, "open_menu"));
    public static final PacketCodec<RegistryByteBuf, OpenMenuS2C> CODEC =
            PacketCodec.of((payload, buf) -> {}, buf -> new OpenMenuS2C());

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
