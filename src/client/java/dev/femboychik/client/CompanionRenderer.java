package dev.femboychik.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.femboychik.Companion;
import dev.femboychik.FemboychikMod;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.resources.ResourceLocation;

final class CompanionRenderer extends MobRenderer<Companion, PlayerModel<Companion>> {
    private static final ResourceLocation NORMAL = texture("companion");
    private static final ResourceLocation BLINK = texture("blink");
    private static final ResourceLocation ALERT = texture("alert");
    private static final ResourceLocation TIRED = texture("tired");

    CompanionRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER_SLIM), true), 0.45F);
        addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
    }

    @Override
    public ResourceLocation getTextureLocation(Companion npc) {
        ResourceLocation personal = FemboychikClient.personalSkin();
        if (personal != null) return personal;
        int blinkTime = Math.floorMod(npc.tickCount + npc.getId() * 19, 102);
        if (blinkTime <= 3 || npc.expression() == 3) return BLINK;
        return switch (npc.expression()) {
            case 1 -> ALERT;
            case 2 -> TIRED;
            default -> NORMAL;
        };
    }

    @Override
    protected void setupRotations(Companion npc, PoseStack stack, float bob, float bodyYaw, float partialTick, float scale) {
        super.setupRotations(npc, stack, bob, bodyYaw, partialTick, scale);
        if (npc.expression() == 3 && !npc.isSleeping()) {
            stack.translate(0, 0.08F, 0);
            stack.mulPose(Axis.XP.rotationDegrees(83));
        }
    }

    private static ResourceLocation texture(String name) {
        return FemboychikMod.id("textures/entity/" + name + ".png");
    }
}
