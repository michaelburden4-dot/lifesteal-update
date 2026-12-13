package com.lifesteal.net;

import com.lifesteal.Lifesteal;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Client -> server: start a chapter, or stop the one that is running. */
public record ChapterActionC2S(int chapter, boolean start) implements CustomPayload {
    public static final CustomPayload.Id<ChapterActionC2S> ID =
            new CustomPayload.Id<>(Identifier.of(Lifesteal.MOD_ID, "chapter_action"));
    public static final PacketCodec<RegistryByteBuf, ChapterActionC2S> CODEC = PacketCodec.of(
            (payload, buf) -> {
                buf.writeVarInt(payload.chapter());
                buf.writeBoolean(payload.start());
            },
            buf -> new ChapterActionC2S(buf.readVarInt(), buf.readBoolean()));

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
