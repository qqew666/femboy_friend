package dev.femboychik.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.femboychik.Companion;
import dev.femboychik.CompanionView;
import dev.femboychik.FemboychikMod;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import org.slf4j.LoggerFactory;

public final class FemboychikClient implements ClientModInitializer {
    private static final ResourceLocation PERSONAL_SKIN = FemboychikMod.id("personal_skin");
    private static ResourceLocation skin;
    private static boolean skinChecked;
    private static Companion viewed;
    private static CameraType previousCamera;

    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(FemboychikMod.COMPANION, CompanionRenderer::new);
        var exitView = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.femboychik.exit_view",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F6, "entity.femboychik.companion"));
        ClientPlayNetworking.registerGlobalReceiver(CompanionView.TYPE, (packet, context) -> {
            var client = context.client();
            if (client.level != null && client.level.getEntity(packet.entityId()) instanceof Companion npc) {
                viewed = npc;
                previousCamera = client.options.getCameraType();
                client.options.setCameraType(CameraType.FIRST_PERSON);
                client.setCameraEntity(npc);
                client.gui.setOverlayMessage(Component.literal("Глазами Фембойчика · выход ")
                    .append(exitView.getTranslatedKeyMessage()), false);
            }
        });
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            boolean exit = exitView.consumeClick();
            if (viewed == null) return;
            var options = client.options;
            boolean moving = options.keyUp.isDown() || options.keyDown.isDown()
                || options.keyLeft.isDown() || options.keyRight.isDown() || options.keyJump.isDown();
            if (exit || moving || client.screen != null || client.getCameraEntity() != viewed || !viewed.isAlive()) {
                restoreView(client);
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (viewed != null) restoreView(client);
        });
    }

    private static void restoreView(Minecraft client) {
        viewed = null;
        client.options.setCameraType(previousCamera);
        client.setCameraEntity(client.player);
    }

    static ResourceLocation personalSkin() {
        if (skinChecked) return skin;
        skinChecked = true;
        Path path = FabricLoader.getInstance().getConfigDir().resolve("femboychik-skin.png");
        if (!Files.isRegularFile(path)) return null;
        try (var input = Files.newInputStream(path)) {
            NativeImage image = NativeImage.read(input);
            if (image.getWidth() != 64 || image.getHeight() != 64) {
                image.close();
                throw new IOException("Ожидается скин формата PNG 64×64");
            }
            Minecraft.getInstance().getTextureManager().register(PERSONAL_SKIN, new DynamicTexture(image));
            skin = PERSONAL_SKIN;
        } catch (IOException | RuntimeException failure) {
            LoggerFactory.getLogger("femboychik").warn("Не удалось загрузить {}", path, failure);
        }
        return skin;
    }
}
