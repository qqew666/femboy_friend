package dev.femboychik;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SpawnEggItem;

public final class FemboychikMod implements ModInitializer {
    public static final String ID = "femboychik";
    public static final EntityType<Companion> COMPANION = Registry.register(
        BuiltInRegistries.ENTITY_TYPE, id("companion"),
        EntityType.Builder.of(Companion::new, MobCategory.CREATURE)
            .sized(0.6F, 1.8F).eyeHeight(1.62F).clientTrackingRange(10)
            .build("femboychik:companion"));
    public static final Item SPAWN_EGG = Registry.register(BuiltInRegistries.ITEM,
        id("companion_spawn_egg"), new SpawnEggItem(COMPANION, 0x362B38, 0xF4AFC7, new Item.Properties()));

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ID, path);
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(CompanionView.TYPE, CompanionView.CODEC);
        FabricDefaultAttributeRegistry.register(COMPANION, Companion.attributes());
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.SPAWN_EGGS).register(entries -> entries.accept(SPAWN_EGG));

        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (state.is(BlockTags.LOGS)) {
                nearbyCompanions(player, 10).forEach(npc -> npc.offerLogging(pos));
            } else if (Companion.isOre(state)) {
                nearbyCompanions(player, 12).forEach(npc -> npc.gainExperience(2));
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((victim, source) -> {
            if (victim instanceof Monster && source.getEntity() instanceof Player player) {
                nearbyCompanions(player, 20).forEach(npc -> npc.gainExperience(3));
            }
        });
    }

    private static java.util.List<Companion> nearbyCompanions(Player player, double radius) {
        return player.level().getEntitiesOfClass(Companion.class, player.getBoundingBox().inflate(radius),
            npc -> npc.isOwnedBy(player));
    }
}
