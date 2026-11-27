package dev.femboychik;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

final class CompanionMenu extends ChestMenu {
    private static final int STORAGE = 27;
    private static final int MENU_END = 36;
    private static final String[] LEVELS = {"I", "II", "III"};
    private final Companion npc;
    private final boolean skillsPage;

    CompanionMenu(int id, Inventory inventory, Companion npc, boolean skillsPage) {
        super(MenuType.GENERIC_9x4, id, inventory, new Panel(npc.pack, skillsPage), 4);
        this.npc = npc;
        this.skillsPage = skillsPage;
        refreshButtons();
    }

    private void refreshButtons() {
        Container panel = getContainer();
        if (skillsPage) {
            showSkillLevels(1, Items.IRON_AXE, Companion.Skill.FOREST,
                "Открывает следующий уровень рубки", "Быстрая рубка и крафт топоров", "Мостики через небольшие разрывы");
            showSkillLevels(3, Items.IRON_PICKAXE, Companion.Skill.CAVE,
                "Спуск и добыча открытой руды рядом с хозяином",
                "Алмазы, изумруды и древние обломки подходящей киркой",
                "Самостоятельная добыча, крафт кирок и доставка к сундуку");
            showSkillLevels(5, Items.IRON_SWORD, Companion.Skill.COMBAT,
                "Помощь против одиночных врагов", "Противостоит более опасным врагам", "Частые атаки и крафт мечей");
            panel.setItem(34, button(Items.EXPERIENCE_BOTTLE, "Опыт · " + npc.experience(),
                "Опыт начисляется за добычу и совместные бои."));
            panel.setItem(35, button(Items.ARROW, "Назад к инвентарю"));
            return;
        }
        panel.setItem(27, button(Items.COMPASS, "Следуй за мной", "Текущая задача · " + task()));
        panel.setItem(28, button(Items.SHIELD, "Жди здесь"));
        panel.setItem(29, button(Items.OAK_LOG, "Руби деревья поблизости"));
        panel.setItem(30, button(Items.IRON_PICKAXE, "Добывай руду", "Открывается на I уровне шахты"));
        panel.setItem(31, button(Items.LANTERN, "Запомнить вход в шахту", position(npc.mine())));
        panel.setItem(32, button(Items.RED_BED, "Иди домой", position(npc.home()), "Сундук · " + position(npc.storage())));
        panel.setItem(33, button(Items.APPLE, "Самочувствие", npc.status().getString(),
            "Здоровье · " + (int) Math.ceil(npc.getHealth()) + " / " + (int) npc.getMaxHealth(),
            "Бодрость · " + npc.energy() + " / 100", "Сытость · " + npc.food() + " / 20",
            "Координаты · " + position(npc.blockPosition()), "Клик · посмотреть его глазами"));
        panel.setItem(34, button(Items.EXPERIENCE_BOTTLE, "Дерево навыков", "Доступный опыт · " + npc.experience()));
        panel.setItem(35, button(Items.BOOK, "Подсказка",
            "Переложи еду или инструменты в верхние ячейки.",
            "Нажми ПКМ с едой, чтобы угостить Фембойчика.",
            "Shift + ПКМ компасом по кровати или сундуку · привязать."));
    }

    private String task() {
        return switch (npc.mode()) {
            case FOLLOW -> "следовать";
            case WAIT -> "ждать";
            case LOG -> "рубить деревья";
            case MINE -> "добывать руду";
            case HOME -> "вернуться домой";
        };
    }

    private static String position(net.minecraft.core.BlockPos pos) {
        return pos == null ? "Координаты пока неизвестны" : pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }

    private void showSkillLevels(int column, Item icon, Companion.Skill skill, String... benefits) {
        Container panel = getContainer();
        int rank = npc.rank(skill);
        for (int index = 0; index < LEVELS.length; index++) {
            panel.setItem(index * 9 + column, button(icon, skill.title + " · уровень " + LEVELS[index],
                benefits[index], index < rank ? "Открыт" : "Цена · " + Companion.price(index) + " опыта"));
        }

        String action = rank == 3 ? "Развит полностью" : "Клик · купить уровень " + LEVELS[rank]
            + " за " + Companion.price(rank) + " опыта";
        panel.setItem(STORAGE + column, button(icon, skill.title + " · " + rank + " / 3", action));
    }

    private static ItemStack button(Item icon, String label, String... lore) {
        ItemStack display = new ItemStack(icon);
        display.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        if (lore.length > 0) display.set(DataComponents.LORE, new ItemLore(
            java.util.Arrays.stream(lore).<Component>map(Component::literal).toList()));
        return display;
    }

    @Override
    public boolean stillValid(Player player) {
        return npc.isAlive() && player.isAlive() && !player.isSpectator() && player.level() == npc.level()
            && npc.isOwnedBy(player) && player.distanceToSqr(npc) <= 64;
    }

    @Override
    public void clicked(int slot, int key, ClickType click, Player viewer) {
        if (!stillValid(viewer)) return;
        if (slot >= STORAGE && slot < MENU_END) {
            if (click != ClickType.PICKUP || !(viewer instanceof ServerPlayer player)) return;
            if (skillsPage) {
                switch (slot) {
                    case 28 -> npc.buySkill(player, Companion.Skill.FOREST);
                    case 30 -> npc.buySkill(player, Companion.Skill.CAVE);
                    case 32 -> npc.buySkill(player, Companion.Skill.COMBAT);
                    case 35 -> openPage(player, false);
                    default -> { }
                }
            } else {
                switch (slot) {
                    case 27 -> npc.setMode(player, Companion.Mode.FOLLOW);
                    case 28 -> npc.setMode(player, Companion.Mode.WAIT);
                    case 29 -> npc.setMode(player, Companion.Mode.LOG);
                    case 30 -> npc.setMode(player, Companion.Mode.MINE);
                    case 31 -> npc.rememberMine(player);
                    case 32 -> npc.setMode(player, Companion.Mode.HOME);
                    case 33 -> openView(player);
                    case 34 -> openPage(player, true);
                    default -> { }
                }
            }
            if (player.containerMenu == this) broadcastFullState();
            return;
        }
        if (skillsPage && slot >= 0 && slot < STORAGE) {
            broadcastFullState();
            return;
        }
        // The vanilla client predicts a generic chest. Keep button slots server-owned even
        // when the player double-clicks, number-swaps or drags across multiple slots.
        super.clicked(slot, key, click, viewer);
        refreshButtons();
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.index >= MENU_END || !skillsPage && slot.index < STORAGE;
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return slot.index >= MENU_END || !skillsPage && slot.index < STORAGE;
    }

    @Override
    public void broadcastChanges() {
        if (npc.tickCount % 10 == 0) refreshButtons();
        super.broadcastChanges();
    }

    @Override
    public void broadcastFullState() {
        refreshButtons();
        super.broadcastFullState();
    }

    private void openView(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, CompanionView.TYPE)) {
            player.closeContainer();
            ServerPlayNetworking.send(player, new CompanionView(npc.getId()));
        }
    }

    private void openPage(ServerPlayer player, boolean skills) {
        player.openMenu(new SimpleMenuProvider(
            (id, inventory, viewer) -> new CompanionMenu(id, inventory, npc, skills),
            Component.literal(skills ? "Фембойчик · навыки" : "Фембойчик · инвентарь")));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()
                || index >= STORAGE && index < MENU_END || skillsPage) {
            return ItemStack.EMPTY;
        }
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack current = slot.getItem();
        ItemStack before = current.copy();
        boolean moved = index < STORAGE
            ? moveItemStackTo(current, MENU_END, slots.size(), true)
            : moveItemStackTo(current, 0, STORAGE, false);
        if (!moved) return ItemStack.EMPTY;
        if (current.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, current);
        return before;
    }

    private static final class Panel extends SimpleContainer {
        private final SimpleContainer pack;
        private final boolean skillsPage;

        Panel(SimpleContainer pack, boolean skillsPage) {
            super(MENU_END);
            this.pack = pack;
            this.skillsPage = skillsPage;
        }

        @Override
        public ItemStack getItem(int slot) {
            return slot >= 0 && slot < STORAGE && !skillsPage ? pack.getItem(slot) : super.getItem(slot);
        }

        @Override
        public ItemStack removeItem(int slot, int count) {
            return slot >= 0 && slot < STORAGE && !skillsPage ? pack.removeItem(slot, count) : super.removeItem(slot, count);
        }

        @Override
        public ItemStack removeItemNoUpdate(int slot) {
            return slot >= 0 && slot < STORAGE && !skillsPage ? pack.removeItemNoUpdate(slot) : super.removeItemNoUpdate(slot);
        }

        @Override
        public void setItem(int slot, ItemStack item) {
            if (slot >= 0 && slot < STORAGE && !skillsPage) pack.setItem(slot, item);
            else super.setItem(slot, item);
        }

        @Override
        public void setChanged() {
            pack.setChanged();
            super.setChanged();
        }
    }
}
