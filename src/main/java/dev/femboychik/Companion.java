package dev.femboychik;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class Companion extends PathfinderMob {
    private static final EntityDataAccessor<Integer> EXPRESSION =
        SynchedEntityData.defineId(Companion.class, EntityDataSerializers.INT);
    enum Mode { FOLLOW, WAIT, LOG, MINE, HOME }
    enum Skill {
        FOREST("Лес"), CAVE("Шахта"), COMBAT("Бой");
        final String title;
        Skill(String title) { this.title = title; }
    }

    final SimpleContainer pack = new SimpleContainer(27);
    final CompanionWork work = new CompanionWork(this);
    private final int[] skills = new int[Skill.values().length];
    private UUID owner;
    private BlockPos home;
    private GlobalPos storage;
    private BlockPos mine;
    private Mode mode = Mode.FOLLOW;
    private int experience;
    private float energy = 100;
    private float food = 20;
    private boolean resting;
    private boolean sheltered;
    private int nextSpeech;
    private int attackCooldown;
    private int onTask;
    private int stareTicks;
    private int lastDayPart = -1;
    private boolean wasWet;
    private int stuckTicks;
    private Vec3 lastFollow = Vec3.ZERO;
    private UUID lastEvent;
    private Component status = Component.literal("Осматриваюсь");

    public Companion(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        lookControl = new LookControl(this) {
            @Override
            protected boolean resetXRotOnTick() {
                return !work.isAiming();
            }
        };
        GroundPathNavigation navigator = (GroundPathNavigation) getNavigation();
        navigator.setCanOpenDoors(true);
        navigator.setCanPassDoors(true);
        navigator.setCanFloat(true);
        setPathfindingMalus(PathType.WATER, 12);
        setPathfindingMalus(PathType.DANGER_FIRE, 16);
        setPathfindingMalus(PathType.DAMAGE_FIRE, -1);
        setDropChance(EquipmentSlot.MAINHAND, 0);
    }

    static AttributeSupplier.Builder attributes() {
        return createMobAttributes().add(Attributes.MAX_HEALTH, 24).add(Attributes.MOVEMENT_SPEED, 0.29)
            .add(Attributes.FOLLOW_RANGE, 36).add(Attributes.ATTACK_DAMAGE, 2);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(EXPRESSION, 0);
    }

    public int expression() { return entityData.get(EXPRESSION); }
    int rank(Skill skill) { return skills[skill.ordinal()]; }
    int experience() { return experience; }
    int energy() { return Math.round(energy); }
    int food() { return Math.round(food); }
    BlockPos home() { return home; }
    BlockPos storage() {
        return storage != null && storage.dimension().equals(level().dimension()) ? storage.pos() : null;
    }

    BlockPos storageDestination(ServerLevel level) {
        BlockPos linked = storage();
        return linked != null || level.getServer().isPublished() ? linked : home;
    }
    BlockPos mine() { return mine; }
    Mode mode() { return mode; }
    Component status() { return status; }
    boolean isOwnedBy(Player player) { return player.getUUID().equals(owner); }
    ServerPlayer owner(ServerLevel level) {
        return owner != null && level.getPlayerByUUID(owner) instanceof ServerPlayer player
            && player.isAlive() && !player.isSpectator() ? player : null;
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (player.isSpectator()) return InteractionResult.PASS;
        if (owner != null && !isOwnedBy(player)) {
            if (!level().isClientSide) player.displayClientMessage(Component.literal("Фембойчик уже путешествует с другим игроком."), true);
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.SUCCESS;
        if (owner == null) {
            owner = player.getUUID();
            setCustomName(Component.literal("Фембойчик"));
            setCustomNameVisible(true);
            speak(serverPlayer, true, "Привет. Можно я пойду с тобой?");
        }
        ItemStack held = player.getItemInHand(hand);
        var nutrition = held.get(DataComponents.FOOD);
        if (nutrition != null && !player.isShiftKeyDown() && food < 19.5) {
            food = Math.min(20, food + nutrition.nutrition());
            if (!player.getAbilities().instabuild) held.shrink(1);
            playSound(SoundEvents.GENERIC_EAT, 0.65F, 1.1F);
            speak(serverPlayer, true, "Спасибо! Поделим дорогу и ужин.");
        } else {
            serverPlayer.openMenu(new SimpleMenuProvider(
                (id, inventory, viewer) -> new CompanionMenu(id, inventory, this, false),
                Component.literal("Фембойчик · инвентарь")));
        }
        return InteractionResult.CONSUME;
    }

    boolean setMode(ServerPlayer player, Mode next) {
        if (next == Mode.HOME && home == null) return sayNo(player, "Пока не нашёл дом. Нужны крыша и мебель.");
        if (next == Mode.MINE && rank(Skill.CAVE) < 1) return sayNo(player, "Открой первый уровень шахты, чтобы я мог добывать руду.");
        mode = next;
        work.reset();
        getNavigation().stop();
        sheltered = false;
        String line = switch (next) {
            case FOLLOW -> "Иду за тобой.";
            case WAIT -> "Подожду здесь.";
            case LOG -> "Поищу деревья и помогу с дровами.";
            case MINE -> "Проверю доступные жилы. Всё найденное принесу.";
            case HOME -> "Возвращаюсь домой.";
        };
        speak(player, true, line);
        return true;
    }

    void rememberMine(ServerPlayer player) {
        mine = player.blockPosition().immutable();
        speak(player, true, "Запомнил этот вход в шахту.");
    }

    void bindHomeOrStorage(ServerPlayer player, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof BedBlock) {
            if (resting || isSleeping()) stopResting(null);
            home = (state.getValue(BedBlock.PART) == BedPart.FOOT ? pos.relative(state.getValue(BedBlock.FACING)) : pos).immutable();
            speak(player, true, "Запомнил эту кровать как дом.");
        } else {
            storage = GlobalPos.of(level().dimension(), pos.immutable());
            speak(player, true, "Буду брать еду и складывать руду сюда.");
        }
    }

    boolean buySkill(ServerPlayer player, Skill skill) {
        int rank = rank(skill);
        if (rank == 3) return sayNo(player, "Этот навык уже развит полностью.");
        int price = price(rank);
        if (experience < price) return sayNo(player, "Мне нужно ещё " + (price - experience) + " опыта.");
        experience -= price;
        skills[skill.ordinal()]++;
        speak(player, true, skill.title + " · уровень " + (rank + 1) + " открыт.");
        return true;
    }

    static int price(int rank) { return 6 + 7 * rank; }

    void gainExperience(int amount) {
        if (owner != null) experience = Math.min(9999, experience + amount);
    }

    void offerLogging(BlockPos origin) {
        if (mode == Mode.FOLLOW && distanceToSqr(Vec3.atCenterOf(origin)) <= 100) work.offerLogging(origin);
    }

    private boolean sayNo(ServerPlayer player, String line) {
        speak(player, true, line);
        return false;
    }

    void speak(ServerPlayer player, boolean forced, String line) {
        if (player == null || (!forced && tickCount < nextSpeech) || distanceToSqr(player) > 1024) return;
        player.displayClientMessage(Component.literal("Фембойчик · " + line), true);
        playSound(SoundEvents.ALLAY_AMBIENT_WITHOUT_ITEM, 0.38F, 0.85F + random.nextFloat() * 0.25F);
        nextSpeech = tickCount + 180;
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (!(level() instanceof ServerLevel level) || owner == null) return;
        ServerPlayer player = owner(level);
        animateStatus();
        if (player == null) {
            if (isSleeping()) stopResting(null);
            setStatus("Жду возвращения хозяина");
            getNavigation().stop();
            work.clearAim();
            return;
        }
        if (attackCooldown > 0) attackCooldown--;
        updateNeeds(level, player);
        if (tickCount % 5 == 0) work.serviceDoor(level, player);
        if (tickCount % 140 == 0) {
            if (!level.getServer().isPublished() && distanceToSqr(player) < 225) findHome(level, player);
            observe(level, player);
        }
        if (tickCount % 4 != 0) {
            work.lookAtActiveBlock();
            return;
        }

        if (resting) {
            setStatus(isSleeping() ? "Сплю" : "Отдыхаю на месте");
            getNavigation().stop();
            return;
        }
        if (danger(level, player)) return;
        if (energy < 22) {
            if (tryRest(level, player)) return;
        }
        if (sheltered || wetAt(blockPosition()) && mode != Mode.HOME) {
            if (shelter(level, player)) return;
        }
        if (work.huntForFood(level, player)) return;
        if (food <= 9 && goToStorageForFood(level, player)) return;

        switch (mode) {
            case FOLLOW -> {
                if (!work.assistLogging(level, player)) follow(level, player);
            }
            case WAIT -> {
                setStatus("Жду");
                getNavigation().stop();
                if (distanceToSqr(player) < 36) getLookControl().setLookAt(player, 20, 30);
            }
            case HOME -> {
                setStatus("Иду домой");
                if (home == null || distanceToSqr(Vec3.atCenterOf(home)) < 8) {
                    mode = Mode.WAIT;
                    getNavigation().stop();
                } else if (tickCount % 20 == 0) goTo(home, 1);
            }
            case LOG -> work.run(level, player, false);
            case MINE -> work.run(level, player, true);
        }
    }

    private void animateStatus() {
        int expression = isSleeping() || resting ? 3 : energy < 32 ? 2 : attackCooldown > 0 || sheltered ? 1 : 0;
        if (entityData.get(EXPRESSION) != expression) entityData.set(EXPRESSION, expression);
    }

    void setStatus(String line) { status = Component.literal(line); }

    private void updateNeeds(ServerLevel level, ServerPlayer player) {
        if (onTask > 0) onTask--;
        if (isSleeping()) {
            energy = Math.min(100, energy + 0.12F);
            if (energy >= 99 || food <= 2) stopResting(player);
        } else if (resting) {
            energy = Math.min(100, energy + 0.08F);
            if (energy >= 36) stopResting(player);
        } else {
            boolean moving = getDeltaMovement().horizontalDistanceSqr() > 0.002 || onTask > 0;
            if (moving || tickCount % 5 == 0) energy = Math.max(0, energy - (moving ? 0.007F : 0.002F) * (food <= 6 ? 2 : 1));
            if (tickCount % 40 == 0) food = Math.max(0, food - (moving ? 0.12F : 0.035F));
        }
        if (tickCount % 40 != 0) return;
        if (food <= 13) {
            if (!eatFrom(pack, 0, pack.getContainerSize(), 13)) work.eatAtHome(level, player);
        }
        if (food == 0) hurt(damageSources().starve(), 1);
        if (food >= 16 && getHealth() < getMaxHealth() && tickCount % 120 == 0) {
            heal(1);
            food = Math.max(0, food - 0.25F);
        }
        if (player != null && player.distanceToSqr(this) < 25 && player.getFoodData().getFoodLevel() <= 8 && food >= 12) {
            for (int slot = 0; slot < pack.getContainerSize(); slot++) {
                ItemStack ration = pack.getItem(slot);
                if (ration.has(DataComponents.FOOD)) {
                    ItemStack serving = pack.removeItem(slot, 1);
                    if (!player.addItem(serving)) player.drop(serving, false);
                    speak(player, false, "Держи немного еды.");
                    break;
                }
            }
        }
    }

    boolean eatFrom(net.minecraft.world.Container inventory, int first, int end, int maximum) {
        if (food >= maximum) return false;
        for (int slot = first; slot < end; slot++) {
            ItemStack item = inventory.getItem(slot);
            var nutrition = item.get(DataComponents.FOOD);
            if (nutrition != null && nutrition.nutrition() > 0) {
                inventory.removeItem(slot, 1);
                food = Math.min(20, food + nutrition.nutrition());
                playSound(SoundEvents.GENERIC_EAT, 0.6F, 1.0F);
                return true;
            }
        }
        return false;
    }

    void tire(float effort) {
        energy = Math.max(0, energy - effort);
        food = Math.max(0, food - effort * 0.14F);
        onTask = 24;
    }

    private boolean hasUsableBed(ServerLevel level) {
        return home != null && level.getBlockState(home).getBlock() instanceof net.minecraft.world.level.block.BedBlock
            && !level.getBlockState(home).getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED);
    }

    private boolean tryRest(ServerLevel level, ServerPlayer player) {
        if (isSleeping()) return true;
        if (food > 2 && hasUsableBed(level)) {
            setStatus("Ищу кровать");
            if (distanceToSqr(Vec3.atCenterOf(home)) < 3.1) {
                resting = true;
                startSleeping(home);
                getNavigation().stop();
                return true;
            }
            if (tickCount % 20 == 0 && goTo(home, 0.8)) {
                speak(player, false, "Я уже еле стою. Пойду отосплюсь.");
                return true;
            }
            if (!getNavigation().isDone()) return true;
        }
        if (energy < 4) {
            speak(player, false, "Нужна передышка…");
            resting = true;
            setStatus("Отдыхаю на месте");
            getNavigation().stop();
            setPose(net.minecraft.world.entity.Pose.SWIMMING);
            return true;
        }
        return false;
    }

    private void stopResting(ServerPlayer player) {
        if (isSleeping()) stopSleeping();
        setPose(net.minecraft.world.entity.Pose.STANDING);
        resting = false;
        speak(player, false, "Передышка помогла. Я снова на ногах.");
    }

    private boolean goToStorageForFood(ServerLevel level, ServerPlayer player) {
        BlockPos destination = storageDestination(level);
        if (destination == null || !work.hasFoodAtHome(level, player)) return false;
        setStatus("Иду за едой");
        if (tickCount % 20 == 0) goTo(destination, 0.95);
        return distanceToSqr(Vec3.atCenterOf(destination)) < 25 || !getNavigation().isDone();
    }

    private void follow(ServerLevel level, ServerPlayer player) {
        double distance = distanceToSqr(player);
        if (rank(Skill.CAVE) > 0 && !level.canSeeSky(player.blockPosition()) && level.getMaxLocalRawBrightness(player.blockPosition()) <= 7
                && tickCount % 80 == 0) {
            work.noticeOre(level, player);
        }
        if (rank(Skill.CAVE) == 0 && player.getY() + 3 < getY()
                && level.getMaxLocalRawBrightness(player.blockPosition()) <= 3) {
            setStatus("Боюсь тёмной шахты");
            getNavigation().stop();
            speak(player, false, "Подожду наверху. Мне пока страшно идти в темноту.");
            return;
        }
        if (distance <= 9) {
            getNavigation().stop();
            setStatus("Рядом с тобой");
            getLookControl().setLookAt(player, 15, 30);
            stuckTicks = 0;
            return;
        }
        setStatus("Иду за тобой");
        if (isInWater() && distance > 9) getMoveControl().setWantedPosition(player.getX(), player.getY(), player.getZ(), 1);
        if (tickCount % 12 != 0) return;
        boolean walking = getNavigation().moveTo(player, speed(distance > 100 ? 1.25 : 1.05));
        if (position().distanceToSqr(lastFollow) <= 0.0225) stuckTicks += 12;
        else stuckTicks = 0;
        lastFollow = position();
        if ((!walking || stuckTicks >= 36) && distance <= 144 && work.traverseGap(level, player)) {
            stuckTicks = 0;
        } else if (distance > 25 && onClimbable() && player.getY() > getY() + 1) {
            setDeltaMovement(getDeltaMovement().x, 0.18, getDeltaMovement().z);
        }
    }

    double speed(double base) { return energy < 28 ? base * 0.65 : base; }

    boolean goTo(BlockPos pos, double pace) {
        ServerLevel level = (ServerLevel) level();
        if (!level.hasChunkAt(pos)) return false;
        return getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, speed(pace));
    }

    private boolean danger(ServerLevel level, ServerPlayer player) {
        List<PrimedTnt> tnt = level.getEntitiesOfClass(PrimedTnt.class, getBoundingBox().inflate(8));
        List<LightningBolt> lightning = level.getEntitiesOfClass(LightningBolt.class, getBoundingBox().inflate(10));
        List<Bee> bees = level.getEntitiesOfClass(Bee.class, getBoundingBox().inflate(4.5), this::hasLineOfSight);
        if (!tnt.isEmpty()) return retreat(level, player, tnt.getFirst(), "Отходим, динамит!", "Убегаю от ТНТ");
        if (!lightning.isEmpty()) return retreat(level, player, lightning.getFirst(), "Вот это громыхнуло!", "Ищу укрытие");
        if (!bees.isEmpty()) return retreat(level, player, bees.getFirst(), "Пчела! Я лучше обойду.", "Избегаю пчёл");

        LivingEntity nearbyThreat = player != null ? player.getLastHurtMob() : null;
        List<Monster> enemies = level.getEntitiesOfClass(Monster.class, getBoundingBox().inflate(12),
            enemy -> enemy.isAlive() && (hasLineOfSight(enemy) || enemy == nearbyThreat));
        if (enemies.isEmpty()) return false;
        Monster target = enemies.stream().min(Comparator.comparingDouble(this::distanceToSqr)).orElseThrow();
        double danger = enemies.stream().mapToDouble(enemy -> enemy instanceof Creeper ? 3.6 : enemy instanceof Skeleton ? 1.8 : 1).sum();
        double courage = rank(Skill.COMBAT) == 0 ? 0 : rank(Skill.COMBAT) * 1.65 * getHealth() / getMaxHealth();
        boolean urgent = distanceToSqr(target) < 30 || target == nearbyThreat || target == getLastHurtByMob();
        if (!urgent && (mode == Mode.WAIT || mode == Mode.MINE)) return false;
        if (courage < danger) return retreat(level, player, target, "Их многовато. Прикрою тебя отсюда!", "Держусь подальше от мобов");

        setStatus("Помогаю в бою");
        getLookControl().setLookAt(target, 35, 35);
        work.equipWeapon();
        if (distanceToSqr(target) < 4.6 && hasLineOfSight(target)) {
            getNavigation().stop();
            if (attackCooldown == 0) {
                swing(InteractionHand.MAIN_HAND, true);
                if (doHurtTarget(target)) {
                    work.wearWeapon(level);
                    gainExperience(target.isAlive() ? 1 : 3);
                    tire(0.55F);
                }
                attackCooldown = rank(Skill.COMBAT) == 3 ? 14 : 21;
            }
        } else if (tickCount % 12 == 0) getNavigation().moveTo(target, speed(1.26));
        speak(player, false, "Я рядом, справимся!");
        return true;
    }

    private boolean retreat(ServerLevel level, ServerPlayer player, Entity threat, String line, String action) {
        setStatus(action);
        if (!threat.getUUID().equals(lastEvent)) speak(player, false, line);
        if (tickCount % 12 == 0 || !threat.getUUID().equals(lastEvent)) {
            Vec3 away = position().subtract(threat.position()).multiply(1, 0, 1).normalize();
            if (away.lengthSqr() < 0.01) away = new Vec3(1, 0, 0);
            Vec3 retreat = position().add(away.scale(8));
            if (player != null && (threat instanceof Monster) && player.distanceToSqr(threat) + 4 < distanceToSqr(threat)) {
                retreat = player.position().add(away.scale(4));
            }
            if (mode != Mode.WAIT && home != null && distanceToSqr(Vec3.atCenterOf(home)) < 225
                    && threat.distanceToSqr(Vec3.atCenterOf(home)) > 81 && goTo(home, 1.30)) {
                lastEvent = threat.getUUID();
                return true;
            }
            for (int height = 1; height >= -2 && !goTo(BlockPos.containing(retreat).offset(0, height, 0), 1.32); height--) {
                // Try a nearby floor height when the straight retreat ends off the ground.
            }
        }
        lastEvent = threat.getUUID();
        return true;
    }

    private boolean wetAt(BlockPos pos) { return level().isRainingAt(pos); }

    private boolean shelter(ServerLevel level, ServerPlayer player) {
        if (!level.isRaining()) {
            sheltered = false;
            return false;
        }
        if (!wetAt(blockPosition())) {
            setStatus("Пережидаю дождь");
            getNavigation().stop();
            return true;
        }
        setStatus("Ищу крышу");
        speak(player, false, "Дождь. Поищу сухое место.");
        if (tickCount % 20 != 0) return sheltered;
        if (home != null && goTo(home, 1.10)) return sheltered = true;
        BlockPos origin = blockPosition();
        int attempts = 0;
        for (BlockPos candidate : BlockPos.withinManhattan(origin, 8, 2, 8)) {
            if (wetAt(candidate) || !work.walkable(level, candidate)) continue;
            if (goTo(candidate, 1.08)) return sheltered = true;
            if (++attempts == 12) break;
        }
        sheltered = false;
        return false;
    }

    private void observe(ServerLevel level, ServerPlayer player) {
        if (player == null) return;
        boolean wet = isInWater();
        if (wet != wasWet) speak(player, false, wet ? "Холодная вода. Очень холодная." : "Суша. Вот теперь можно выдохнуть.");
        wasWet = wet;
        if (player.distanceToSqr(this) < 40 && hasLineOfSight(player)) {
            Vec3 direction = getEyePosition().subtract(player.getEyePosition()).normalize();
            stareTicks = player.getViewVector(1).dot(direction) > 0.98 ? stareTicks + 140 : 0;
            if (stareTicks >= 280) speak(player, false, "У меня что-то на лице?");
        }
        if (tickCount < nextSpeech) return;
        List<LivingEntity> animals = level.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(9),
            entity -> (entity instanceof Chicken || entity instanceof Cow || entity instanceof Horse) && hasLineOfSight(entity));
        for (LivingEntity animal : animals) {
            if (animal.getUUID().equals(lastEvent)) continue;
            String line = animal instanceof Chicken ? "Эта курица явно что-то замышляет."
                : animal instanceof Cow ? "Спокойная у неё жизнь. Тоже хочу так."
                : "Я бы пошёл пешком. Лошади слишком быстро набирают скорость.";
            if (random.nextBoolean()) {
                getLookControl().setLookAt(animal, 30, 30);
                speak(player, false, line);
                lastEvent = animal.getUUID();
                return;
            }
        }
        int dayPart = level.isThundering() ? 2 : level.isDay() ? 0 : 1;
        if (dayPart != lastDayPart && level.canSeeSky(blockPosition())) {
            speak(player, false, switch (dayPart) {
                case 0 -> "Утром даже знакомая дорога выглядит по-другому.";
                case 1 -> "Посмотри на небо. Луна уже вышла.";
                default -> "Слышишь гром? Я предпочту держаться под крышей.";
            });
            lastDayPart = dayPart;
        }
    }

    private void findHome(ServerLevel level, ServerPlayer player) {
        if (home != null && !level.hasChunkAt(home)) return;
        if (home != null && level.getBlockState(home).is(BlockTags.BEDS)) return;
        home = work.findHome(level, player.blockPosition());
        if (home != null) {
            speak(player, false, level.canSeeSky(home.above(4))
                ? "Тут есть крыша, кровать и мебель. Буду считать это домом."
                : "Уютно даже под землёй. Запомню это место.");
        }
    }

    static boolean isOre(BlockState state) {
        return state.is(BlockTags.COAL_ORES) || state.is(BlockTags.IRON_ORES) || state.is(BlockTags.COPPER_ORES)
            || state.is(BlockTags.GOLD_ORES) || state.is(BlockTags.REDSTONE_ORES) || state.is(BlockTags.LAPIS_ORES)
            || state.is(BlockTags.DIAMOND_ORES) || state.is(BlockTags.EMERALD_ORES)
            || state.is(net.minecraft.world.level.block.Blocks.NETHER_QUARTZ_ORE)
            || state.is(net.minecraft.world.level.block.Blocks.ANCIENT_DEBRIS);
    }

    boolean seesBlock(ServerLevel level, BlockPos pos) {
        var hit = level.clip(new ClipContext(getEyePosition(), Vec3.atCenterOf(pos), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(pos);
    }

    @Override
    protected void dropEquipment() {
        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        super.dropEquipment();
        net.minecraft.world.Containers.dropContents(level(), this, pack);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (owner != null) tag.putUUID("Owner", owner);
        if (home != null) tag.put("Home", NbtUtils.writeBlockPos(home));
        if (mine != null) tag.put("Mine", NbtUtils.writeBlockPos(mine));
        if (storage != null) GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, storage).result().ifPresent(value -> tag.put("Storage", value));
        tag.putString("Task", mode.name());
        var items = net.minecraft.core.NonNullList.withSize(pack.getContainerSize(), ItemStack.EMPTY);
        for (int slot = 0; slot < items.size(); slot++) items.set(slot, pack.getItem(slot));
        var packTag = new CompoundTag();
        net.minecraft.world.ContainerHelper.saveAllItems(packTag, items, registryAccess());
        tag.put("Pack", packTag);
        tag.putFloat("Energy", energy);
        tag.putFloat("Food", food);
        tag.putInt("Experience", experience);
        tag.putIntArray("Skills", skills);
        tag.putBoolean("Resting", resting);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        home = NbtUtils.readBlockPos(tag, "Home").orElse(null);
        mine = NbtUtils.readBlockPos(tag, "Mine").orElse(null);
        storage = tag.contains("Storage") ? GlobalPos.CODEC.parse(NbtOps.INSTANCE, tag.get("Storage")).result().orElse(null) : null;
        try {
            mode = Mode.valueOf(tag.getString("Task"));
        } catch (IllegalArgumentException ignored) {
            mode = Mode.FOLLOW;
        }
        var items = net.minecraft.core.NonNullList.withSize(pack.getContainerSize(), ItemStack.EMPTY);
        net.minecraft.world.ContainerHelper.loadAllItems(tag.getCompound("Pack"), items, registryAccess());
        for (int slot = 0; slot < items.size(); slot++) pack.setItem(slot, items.get(slot));
        energy = tag.contains("Energy") ? Mth.clamp(tag.getFloat("Energy"), 0, 100) : 100;
        food = tag.contains("Food") ? Mth.clamp(tag.getFloat("Food"), 0, 20) : 20;
        experience = Mth.clamp(tag.getInt("Experience"), 0, 9999);
        int[] savedSkills = tag.getIntArray("Skills");
        for (int i = 0; i < skills.length && i < savedSkills.length; i++) skills[i] = Mth.clamp(savedSkills[i], 0, 3);
        resting = tag.getBoolean("Resting");
        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        setDropChance(EquipmentSlot.MAINHAND, 0);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean hit = super.hurt(source, amount);
        if (hit && source.getEntity() instanceof Monster && isSleeping()) {
            stopSleeping();
            resting = false;
        }
        return hit;
    }
}
