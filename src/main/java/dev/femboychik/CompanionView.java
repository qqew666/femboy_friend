package dev.femboychik;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CompanionView(int entityId) implements CustomPacketPayload {
    public static final Type<CompanionView> TYPE = new Type<>(FemboychikMod.id("companion_view"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CompanionView> CODEC =
        StreamCodec.composite(ByteBufCodecs.VAR_INT, CompanionView::entityId, CompanionView::new);

    @Override
    public Type<CompanionView> type() { return TYPE; }
}
