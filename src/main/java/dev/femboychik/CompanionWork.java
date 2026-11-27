package dev.femboychik;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

final class CompanionWork {
    private final Companion npc;
    private final Map<BlockPos, Integer> unreachable = new HashMap<>();
    private BlockPos target;
    private BlockPos stand;
    private BlockPos assistOrigin;
    private BlockPos activeDoor;
    private int closeDoorAt;
    private int assistUntil;
    private int searchAt;
    private int startedWorking;
    private int aimAt;
    private int lastAimTick;
    private int collected;
    private int huntAt;
    private int weaponSlot = -1;
    private boolean delivering;

    CompanionWork(Companion npc) { this.npc = npc; }

    void reset() {
        clearTarget();
        assistOrigin = null;
        delivering = false;
        collected = 0;
        searchAt = 0;
    }

    private void clearTarget() {
        target = null;
        stand = null;
        startedWorking = 0;
        clearAim();
    }

    void clearAim() {
        aimAt = 0;
    }

    boolean isAiming() {
        return aimAt != 0 && npc.tickCount - lastAimTick < 4;
    }

    void lookAtActiveBlock() {
        if (isAiming()) npc.getLookControl().setLookAt(
            target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5, 12, 12);
    }

    void offerLogging(BlockPos pos) {
        if (assistOrigin == null) assistOrigin = pos.immutable();
        assistUntil = npc.tickCount + 360;
    }

    boolean assistLogging(ServerLevel level, ServerPlayer owner) {
        if (assistOrigin == null) return false;
        if (npc.tickCount > assistUntil || npc.distanceToSqr(Vec3.atCenterOf(assistOrigin)) > 144
            || owner.distanceToSqr(npc) > 144) {
            assistOrigin = null;
            clearTarget();
            return false;
        }
        return workInArea(level, owner, assistOrigin, false, 5);
    }

    void run(ServerLevel level, ServerPlayer owner, boolean mining) {
        int rank = npc.rank(Companion.Skill.CAVE);
        BlockPos delivery = mining && rank == 3 ? npc.storageDestination(level) : null;
        if (delivery != null && (delivering || collected >= 8) && chest(level, owner, false) != null) {
            npc.setStatus("Несу добычу к сундуку");
            if (npc.distanceToSqr(Vec3.atCenterOf(delivery)) >= 16) {
                delivering = true;
                if (npc.tickCount % 20 == 0 && !npc.goTo(delivery, 0.95)) searchAt = npc.tickCount + 30;
                return;
            }
            depositOres(level, owner);
            delivering = false;
            collected = 0;
            clearTarget();
            npc.speak(owner, false, "Я принёс руду.");
        }
        BlockPos center = mining && rank == 3 && npc.mine() != null ? npc.mine() : owner.blockPosition();
        if (mining && rank < 3 && owner.distanceToSqr(npc) > 289) {
            npc.setStatus("Жду тебя для похода в шахту");
            npc.getNavigation().stop();
            return;
        }
        if (npc.distanceToSqr(Vec3.atCenterOf(center)) > 81 && target == null) {
            npc.setStatus(mining ? "Иду ко входу в шахту" : "Иду искать деревья");
            if (npc.tickCount % 20 == 0) npc.goTo(center, 1);
            return;
        }
        if (!workInArea(level, owner, center, mining, mining ? 10 : 12)) {
            npc.setStatus(mining ? "Ищу доступную руду" : "Ищу деревья");
            if (delivery != null && collected > 0 && chest(level, owner, false) != null) delivering = true;
        }
    }

    private boolean workInArea(ServerLevel level, ServerPlayer owner, BlockPos center, boolean mining, int radius) {
        if (!level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            npc.setStatus("Работа с блоками выключена правилом mobGriefing");
            return true;
        }
        if (target != null && (!eligible(level, target, mining) || !level.mayInteract(owner, target))) clearTarget();
        if (target == null) {
            if (npc.tickCount < searchAt) return false;
            searchAt = npc.tickCount + 44;
            unreachable.entrySet().removeIf(entry -> entry.getValue() <= npc.tickCount);
            selectTarget(level, owner, center, mining, radius);
            if (target == null) {
                npc.speak(owner, false, mining ? "Доступных жил поблизости не вижу." : "Поблизости нет дерева, до которого я могу добраться.");
                return false;
            }
        }

        BlockState state = level.getBlockState(target);
        ItemStack tool = selectTool(state, mining);
        if (mining && tool.isEmpty()) {
            npc.setStatus("Нужна подходящая кирка");
            npc.speak(owner, false, npc.rank(Companion.Skill.CAVE) == 3
                ? "Дай мне подходящую кирку или оставь материалы для крафта."
                : "Положи подходящую кирку в мой инвентарь.");
            unreachable.put(target, npc.tickCount + 100);
            clearTarget();
            searchAt = npc.tickCount + 12;
            return true;
        }
        setHeld(tool);
        npc.setStatus(mining ? "Добываю руду" : "Рублю дерево");
        if (npc.getEyePosition().distanceToSqr(Vec3.atCenterOf(target)) > 14.44 || !npc.seesBlock(level, target)) {
            clearAim();
            if (npc.tickCount - startedWorking > 160) {
                unreachable.put(target, npc.tickCount + 300);
                clearTarget();
                return false;
            }
            if (npc.tickCount % 16 == 0 || npc.getNavigation().isDone()) npc.goTo(stand, 1.08);
            return true;
        }

        npc.getNavigation().stop();
        if (aimAt == 0 || npc.tickCount - lastAimTick > 4) aimAt = npc.tickCount;
        lastAimTick = npc.tickCount;
        lookAtActiveBlock();
        if ((npc.tickCount - aimAt) % 12 == 0) npc.swing(InteractionHand.MAIN_HAND, true);
        float hardness = state.getDestroySpeed(level, target);
        if (hardness < 0) {
            clearTarget();
            return false;
        }
        float toolSpeed = tool.isEmpty() ? 1 : Math.max(1, tool.getDestroySpeed(state));
        int duration = Math.max(10, Math.round(30 * hardness / toolSpeed));
        if (!mining && npc.rank(Companion.Skill.FOREST) >= 2) duration = Math.max(8, duration * 3 / 4);
        if (npc.tickCount - aimAt < duration) return true;
        var blockEntity = level.getBlockEntity(target);
        if (!PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, owner, target, state, blockEntity)
                || level.getBlockState(target) != state) {
            unreachable.put(target, npc.tickCount + 300);
            clearTarget();
            return false;
        }
        var drops = Block.getDrops(state, level, target, blockEntity, npc, tool);
        if (level.destroyBlock(target, false, npc)) {
            drops.forEach(this::store);
            wearTool(level, tool);
            npc.gainExperience(mining ? 3 : 1);
            npc.tire(mining ? 0.8F : 0.5F);
            collected++;
        }
        clearTarget();
        searchAt = npc.tickCount + 8;
        return true;
    }

    private void selectTarget(ServerLevel level, ServerPlayer owner, BlockPos center, boolean mining, int radius) {
        int attempts = 0;
        BlockPos origin = npc.blockPosition();
        for (BlockPos pos : BlockPos.withinManhattan(origin, radius, mining ? 5 : 8, radius)) {
            if (pos.distSqr(center) > (radius + 4) * (radius + 4) || unreachable.containsKey(pos)
                    || !eligible(level, pos, mining) || !level.mayInteract(owner, pos)) continue;
            if (npc.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= 14.44 && npc.seesBlock(level, pos)) {
                target = pos.immutable();
                stand = origin;
                break;
            }

            for (Direction face : Direction.values()) {
                if (!level.getBlockState(pos.relative(face)).getCollisionShape(level, pos.relative(face)).isEmpty()) continue;
                BlockPos floor = pos.relative(face);
                for (int height = 0; height <= 2; height++) {
                    BlockPos candidate = floor.below(height);
                    if (!walkable(level, candidate)) continue;
                    Path path = npc.getNavigation().createPath(candidate, 0);
                    attempts++;
                    if (path != null && path.canReach()) {
                        target = pos.immutable();
                        stand = candidate;
                        break;
                    }
                    if (attempts >= 24) return;
                }
                if (target != null) break;
            }
            if (target != null) break;
            unreachable.put(pos.immutable(), npc.tickCount + 240);
        }
        if (target != null) startedWorking = npc.tickCount;
    }

    private boolean eligible(ServerLevel level, BlockPos pos, boolean mining) {
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (mining) {
            int rank = npc.rank(Companion.Skill.CAVE);
            if (rank == 0 || !Companion.isOre(state)) return false;
            if (rank == 1 && (state.is(BlockTags.DIAMOND_ORES)
                || state.is(BlockTags.EMERALD_ORES) || state.is(Blocks.ANCIENT_DEBRIS))) return false;
            for (Direction face : Direction.values()) {
                BlockPos adjacent = pos.relative(face);
                if (level.getBlockState(adjacent).getCollisionShape(level, adjacent).isEmpty()) return true;
            }
            return false;
        }
        if (!state.is(BlockTags.LOGS)) return false;
        for (BlockPos leaf : BlockPos.withinManhattan(pos, 2, 6, 2)) {
            BlockState canopy = level.getBlockState(leaf);
            if (leaf.getY() >= pos.getY() && (canopy.is(BlockTags.LEAVES)
                || canopy.is(Blocks.NETHER_WART_BLOCK) || canopy.is(Blocks.WARPED_WART_BLOCK))) return true;
        }
        return false;
    }

    void noticeOre(ServerLevel level, ServerPlayer owner) {
        for (BlockPos pos : BlockPos.withinManhattan(npc.blockPosition(), 6, 4, 6)) {
            if (Companion.isOre(level.getBlockState(pos)) && npc.seesBlock(level, pos)) {
                npc.speak(owner, false, "Вижу: " + level.getBlockState(pos).getBlock().getName().getString()
                    + " (" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ").");
                return;
            }
        }
    }

    private ItemStack selectTool(BlockState state, boolean mining) {
        ItemStack best = ItemStack.EMPTY;
        float speed = 0;
        for (int slot = 0; slot < npc.pack.getContainerSize(); slot++) {
            ItemStack item = npc.pack.getItem(slot);
            if (!item.is(mining ? ItemTags.PICKAXES : ItemTags.AXES)) continue;
            if (mining && !item.isCorrectToolForDrops(state)) continue;
            float candidate = item.getDestroySpeed(state);
            if (candidate > speed) {
                best = item;
                speed = candidate;
            }
        }
        if (!best.isEmpty()) return best;
        if (mining ? npc.rank(Companion.Skill.CAVE) >= 3 : npc.rank(Companion.Skill.FOREST) >= 2) {
            return craftTool(mining ? Items.IRON_PICKAXE : Items.IRON_AXE,
                mining ? Items.STONE_PICKAXE : Items.STONE_AXE,
                mining ? Items.WOODEN_PICKAXE : Items.WOODEN_AXE, state, mining);
        }
        return ItemStack.EMPTY;
    }

    void equipWeapon() {
        weaponSlot = -1;
        ItemStack best = ItemStack.EMPTY;
        double damage = 2;
        for (int slot = 0; slot < npc.pack.getContainerSize(); slot++) {
            ItemStack item = npc.pack.getItem(slot);
            if (!item.is(ItemTags.SWORDS) && !item.is(ItemTags.AXES)) continue;
            double[] candidate = {2};
            item.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
                if (attribute.equals(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)) {
                    candidate[0] += modifier.amount();
                }
            });
            if (candidate[0] > damage) {
                best = item;
                damage = candidate[0];
                weaponSlot = slot;
            }
        }
        if (best.isEmpty() && npc.rank(Companion.Skill.COMBAT) == 3) {
            best = craftTool(Items.IRON_SWORD, Items.STONE_SWORD, Items.WOODEN_SWORD, Blocks.STONE.defaultBlockState(), false);
            for (int slot = 0; !best.isEmpty() && slot < npc.pack.getContainerSize(); slot++) {
                if (npc.pack.getItem(slot) == best) {
                    weaponSlot = slot;
                    break;
                }
            }
        }
        setHeld(best);
    }

    void wearWeapon(ServerLevel level) {
        if (weaponSlot >= 0) wearTool(level, npc.pack.getItem(weaponSlot));
    }

    private void wearTool(ServerLevel level, ItemStack tool) {
        if (tool.isDamageableItem()) {
            tool.hurtAndBreak(1, level, null, item -> {});
            npc.pack.setChanged();
            setHeld(tool);
        }
    }

    private void setHeld(ItemStack best) {
        ItemStack visual = best.isEmpty() ? ItemStack.EMPTY : best.copyWithCount(1);
        if (!ItemStack.matches(npc.getMainHandItem(), visual)) npc.setItemSlot(EquipmentSlot.MAINHAND, visual);
    }

    private ItemStack craftTool(Item iron, Item stone, Item wood, BlockState state, boolean checkHarvest) {
        int materials = stone == Items.STONE_SWORD ? 2 : 3;
        int sticks = stone == Items.STONE_SWORD ? 1 : 2;
        int slot = freeSlot();
        if (slot == -1) return ItemStack.EMPTY;
        Predicate<ItemStack> planks = item -> item.is(ItemTags.PLANKS);
        Predicate<ItemStack> stick = item -> item.is(Items.STICK);
        boolean makeSticks = count(stick) < sticks;
        for (ToolMaterial recipe : new ToolMaterial[] {
            new ToolMaterial(iron, item -> item.is(Items.IRON_INGOT)),
            new ToolMaterial(stone, item -> item.is(ItemTags.STONE_TOOL_MATERIALS)),
            new ToolMaterial(wood, planks)
        }) {
            ItemStack tool = new ItemStack(recipe.result);
            if (checkHarvest && !tool.isCorrectToolForDrops(state)) continue;
            int reservedPlanks = makeSticks && recipe.result == wood ? 2 : 0;
            if (count(recipe.material) < materials + reservedPlanks || makeSticks && count(planks) < 2) continue;
            consume(recipe.material, materials);
            if (makeSticks) {
                consume(planks, 2);
                npc.pack.setItem(slot, tool);
                store(new ItemStack(Items.STICK, 4 - sticks));
            } else {
                consume(stick, sticks);
                npc.pack.setItem(slot, tool);
            }
            return tool;
        }
        return ItemStack.EMPTY;
    }

    private record ToolMaterial(Item result, Predicate<ItemStack> material) { }

    private int freeSlot() {
        for (int slot = 0; slot < npc.pack.getContainerSize(); slot++) {
            if (npc.pack.getItem(slot).isEmpty()) return slot;
        }
        return -1;
    }

    private int count(Predicate<ItemStack> itemType) {
        int total = 0;
        for (int slot = 0; slot < npc.pack.getContainerSize(); slot++) {
            ItemStack item = npc.pack.getItem(slot);
            if (itemType.test(item)) total += item.getCount();
        }
        return total;
    }

    private void consume(Predicate<ItemStack> itemType, int amount) {
        for (int slot = 0; slot < npc.pack.getContainerSize() && amount > 0; slot++) {
            if (itemType.test(npc.pack.getItem(slot))) amount -= npc.pack.removeItem(slot, amount).getCount();
        }
    }

    private void store(ItemStack stack) {
        ItemStack remaining = npc.pack.addItem(stack);
        if (!remaining.isEmpty()) npc.spawnAtLocation(remaining);
    }

    boolean huntForFood(ServerLevel level, ServerPlayer player) {
        if (npc.food() > 8 || hasFoodAtHome(level, player) || npc.pack.hasAnyMatching(item -> item.has(DataComponents.FOOD))) return false;
        var prey = level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, npc.getBoundingBox().inflate(12),
            animal -> (animal instanceof Chicken || animal instanceof Cow || animal instanceof Sheep || animal instanceof Pig)
                && animal.isAlive() && !animal.isBaby() && !animal.hasCustomName() && npc.hasLineOfSight(animal))
            .stream().min(Comparator.comparingDouble(npc::distanceToSqr)).orElse(null);
        if (prey == null) {
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, npc.getBoundingBox().inflate(2),
                    item -> item.getItem().has(DataComponents.FOOD) && !item.hasPickUpDelay())) {
                store(item.getItem());
                item.discard();
            }
            return false;
        }
        npc.setStatus("Добываю еду");
        npc.speak(player, false, "Проголодался. Поищу еду поблизости.");
        if (npc.distanceToSqr(prey) <= 3.6) {
            npc.getNavigation().stop();
            if (npc.tickCount >= huntAt) {
                huntAt = npc.tickCount + 20;
                npc.swing(InteractionHand.MAIN_HAND, true);
                equipWeapon();
                if (npc.doHurtTarget(prey)) wearWeapon(level);
                for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, prey.getBoundingBox().inflate(1.4),
                        item -> item.getItem().has(DataComponents.FOOD))) {
                    store(item.getItem());
                    item.discard();
                }
                npc.tire(0.25F);
            }
        } else if (npc.tickCount % 12 == 0) npc.getNavigation().moveTo(prey, npc.speed(1.05));
        return true;
    }

    BlockPos findHome(ServerLevel level, BlockPos origin) {
        BlockPos best = null;
        int bestRating = 6;
        for (BlockPos pos : BlockPos.withinManhattan(origin, 13, 4, 13)) {
            if (!level.hasChunkAt(pos) || level.canSeeSky(pos.above())) continue;
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof BedBlock) || state.getValue(BedBlock.PART) != BedPart.HEAD) continue;
            int rating = 3;
            boolean storage = false, crafting = false, furnace = false, door = false;
            for (BlockPos close : BlockPos.withinManhattan(pos, 5, 2, 5)) {
                BlockState furniture = level.getBlockState(close);
                if (!storage && level.getBlockEntity(close) instanceof Container) { storage = true; rating += 2; }
                if (!crafting && furniture.is(Blocks.CRAFTING_TABLE)) { crafting = true; rating += 2; }
                if (!furnace && (furniture.is(Blocks.FURNACE) || furniture.is(Blocks.SMOKER))) { furnace = true; rating++; }
                if (!door && furniture.is(BlockTags.DOORS)) { door = true; rating++; }
            }
            if (rating > bestRating) {
                bestRating = rating;
                best = pos.immutable();
            }
        }
        return best;
    }

    static boolean isStorage(BlockState state) {
        return state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST) || state.is(Blocks.BARREL);
    }

    private Container chest(ServerLevel level, ServerPlayer owner, boolean needsFood) {
        BlockPos destination = npc.storageDestination(level);
        if (destination == null || !level.hasChunkAt(destination)) return null;
        if (npc.storage() != null) return storageAt(level, owner, destination, needsFood);
        for (BlockPos pos : BlockPos.withinManhattan(destination, 5, 2, 5)) {
            Container storage = storageAt(level, owner, pos, needsFood);
            if (storage != null) return storage;
        }
        return null;
    }

    private Container storageAt(ServerLevel level, ServerPlayer owner, BlockPos pos, boolean needsFood) {
        if (!level.hasChunkAt(pos) || !level.mayInteract(owner, pos) || !isStorage(level.getBlockState(pos))) return null;
        if (level.getBlockEntity(pos) instanceof Container storage
                && (!needsFood || storage.hasAnyMatching(item -> item.has(DataComponents.FOOD)))) return storage;
        return null;
    }

    boolean hasFoodAtHome(ServerLevel level, ServerPlayer owner) { return chest(level, owner, true) != null; }

    void eatAtHome(ServerLevel level, ServerPlayer owner) {
        BlockPos destination = npc.storageDestination(level);
        if (destination == null || npc.distanceToSqr(Vec3.atCenterOf(destination)) >= 25) return;
        Container storage = chest(level, owner, true);
        if (storage != null) npc.eatFrom(storage, 0, storage.getContainerSize(), 13);
    }

    private void depositOres(ServerLevel level, ServerPlayer owner) {
        Container storage = chest(level, owner, false);
        if (storage == null) return;
        for (int source = 0; source < npc.pack.getContainerSize(); source++) {
            ItemStack stack = npc.pack.getItem(source);
            String item = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            if (!item.startsWith("raw_") && !item.endsWith("_ore")
                    && !stack.is(Items.COAL) && !stack.is(Items.REDSTONE) && !stack.is(Items.LAPIS_LAZULI)
                    && !stack.is(Items.DIAMOND) && !stack.is(Items.EMERALD) && !stack.is(Items.QUARTZ)
                    && !stack.is(Items.ANCIENT_DEBRIS) && !stack.is(Items.GOLD_NUGGET)) continue;
            for (int dest = 0; dest < storage.getContainerSize() && !stack.isEmpty(); dest++) {
                ItemStack existing = storage.getItem(dest);
                if (existing.isEmpty()) {
                    storage.setItem(dest, stack.split(Math.min(stack.getCount(), Math.min(stack.getMaxStackSize(), storage.getMaxStackSize()))));
                } else if (ItemStack.isSameItemSameComponents(existing, stack)) {
                    int move = Math.min(stack.getCount(), Math.min(existing.getMaxStackSize(), storage.getMaxStackSize()) - existing.getCount());
                    if (move > 0) {
                        existing.grow(move);
                        stack.shrink(move);
                    }
                }
            }
        }
        npc.pack.setChanged();
        storage.setChanged();
    }

    boolean walkable(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return false;
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
            && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()
            && level.getFluidState(pos).isEmpty()
            && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
            && !level.getBlockState(pos.below()).is(Blocks.MAGMA_BLOCK);
    }

    void serviceDoor(ServerLevel level, ServerPlayer owner) {
        if (activeDoor != null && npc.tickCount >= closeDoorAt && activeDoor.distSqr(npc.blockPosition()) > 4) {
            changeDoor(level, owner, activeDoor, false);
            activeDoor = null;
        }
        if (activeDoor != null) return;
        Path path = npc.getNavigation().getPath();
        if (path == null || path.isDone()) return;
        BlockPos step = path.getNextNodePos();
        if (step.distSqr(npc.blockPosition()) > 6) return;
        if (changeDoor(level, owner, step, true)) {
            activeDoor = step;
            closeDoorAt = npc.tickCount + 30;
        }
    }

    private boolean changeDoor(ServerLevel level, ServerPlayer owner, BlockPos pos, boolean open) {
        if (!level.mayInteract(owner, pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (!state.hasProperty(BlockStateProperties.OPEN) || state.getValue(BlockStateProperties.OPEN) == open
                || state.hasProperty(BlockStateProperties.POWERED) && state.getValue(BlockStateProperties.POWERED)) return false;
        if (!open && !level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
            new net.minecraft.world.phys.AABB(pos).inflate(0.3)).isEmpty()) return false;
        if (state.getBlock() instanceof DoorBlock door && state.is(BlockTags.WOODEN_DOORS)) {
            door.setOpen(npc, level, state, pos, open);
            return true;
        }
        if (state.getBlock() instanceof FenceGateBlock) {
            level.setBlock(pos, state.setValue(BlockStateProperties.OPEN, open), Block.UPDATE_ALL);
            level.playSound(null, pos, open ? net.minecraft.sounds.SoundEvents.FENCE_GATE_OPEN
                : net.minecraft.sounds.SoundEvents.FENCE_GATE_CLOSE, SoundSource.BLOCKS, 0.8F, 1F);
            return true;
        }
        return false;
    }

    boolean traverseGap(ServerLevel level, ServerPlayer owner) {
        if (!npc.onGround()) return false;
        BlockPos start = npc.blockPosition();
        BlockPos difference = owner.blockPosition().subtract(start);
        if (difference.getX() == 0 && difference.getZ() == 0) return false;
        Direction direction = Math.abs(difference.getX()) >= Math.abs(difference.getZ())
            ? (difference.getX() > 0 ? Direction.EAST : Direction.WEST)
            : (difference.getZ() > 0 ? Direction.SOUTH : Direction.NORTH);
        BlockPos step = start.relative(direction);
        if (changeDoor(level, owner, step, true)) {
            activeDoor = step;
            closeDoorAt = npc.tickCount + 35;
            return true;
        }
        if (!level.isEmptyBlock(step) || !level.isEmptyBlock(step.above()) || !level.isEmptyBlock(start.above(2))
                || walkable(level, step)) return false;
        BlockPos far = step.relative(direction);
        if (walkable(level, far) && level.isEmptyBlock(step.above(2)) && level.isEmptyBlock(far.above(2))) {
            npc.getNavigation().stop();
            npc.setDeltaMovement(direction.getStepX() * 0.35, 0.42, direction.getStepZ() * 0.35);
            npc.tire(0.35F);
            return true;
        }
        if (npc.rank(Companion.Skill.FOREST) < 3 || !level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) return false;
        BlockPos support = step.below();
        if (!level.mayInteract(owner, support) || !level.isEmptyBlock(support)
                || level.isEmptyBlock(support.below()) && level.isEmptyBlock(start.below())) return false;
        for (int slot = 0; slot < npc.pack.getContainerSize(); slot++) {
            ItemStack material = npc.pack.getItem(slot);
            if (!(material.getItem() instanceof BlockItem block) || !material.is(Items.COBBLESTONE)
                    && !material.is(Items.DIRT) && !material.is(ItemTags.PLANKS)) continue;
            BlockState state = block.getBlock().defaultBlockState();
            if (level.setBlock(support, state, Block.UPDATE_ALL)) {
                npc.pack.removeItem(slot, 1);
                npc.swing(InteractionHand.MAIN_HAND, true);
                npc.tire(0.4F);
                return true;
            }
        }
        return false;
    }
}
