package dev.shuterok.smartplayers.event;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.shuterok.smartplayers.data.AuctionListing;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.market.NpcMarketEconomy;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Server-authoritative Auction House rendered through vanilla's six-row chest screen.
 * The client only sees display stacks; every click is resolved again against SavedData.
 */
public final class AuctionMenu extends ChestMenu {
    private static final int GUI_SIZE = 54;
    private static final int ITEM_SLOTS = 45;
    private static final int PAGE_SIZE = 45;
    private static final String[] CATEGORIES = {
            "Все", "Блоки", "Ресурсы", "Инструменты", "Броня", "Еда", "Редкое"
    };
    private static final String[] SORTS = {"Сначала новые", "Сначала дешёвые", "Сначала дорогие"};

    private enum View {
        MARKET, CONFIRM_BUY, MY_LISTINGS, CONFIRM_CANCEL, MAILBOX
    }

    private final ServerPlayer viewer;
    private final SimpleContainer display;
    private final List<Long> visibleListingIds = new ArrayList<>();
    private String search;
    private int category;
    private int sort;
    private int page;
    private View view = View.MARKET;
    private long selectedListingId = -1L;

    public AuctionMenu(int containerId, Inventory inventory, ServerPlayer viewer, String search) {
        this(containerId, inventory, viewer, search, false);
    }

    public AuctionMenu(int containerId, Inventory inventory, ServerPlayer viewer,
                       String search, boolean openMailbox) {
        this(containerId, inventory, viewer, search == null ? "" : search,
                new SimpleContainer(GUI_SIZE), openMailbox);
    }

    private AuctionMenu(int containerId, Inventory inventory, ServerPlayer viewer,
                        String search, SimpleContainer display, boolean openMailbox) {
        super(MenuType.GENERIC_9x6, containerId, inventory, display, 6);
        this.viewer = viewer;
        this.search = search;
        this.display = display;
        if (openMailbox) renderMailbox();
        else renderMarket();
    }

    @Override
    public void clicked(int slotIndex, int buttonNum, ContainerInput containerInput, Player player) {
        if (slotIndex >= 0 && slotIndex < GUI_SIZE) {
            if (player instanceof ServerPlayer serverPlayer
                    && serverPlayer.getUUID().equals(viewer.getUUID())) {
                handleGuiClick(slotIndex);
            }
            return;
        }
        // GUI icons are never movable; player inventory clicks remain vanilla.
        super.clicked(slotIndex, buttonNum, containerInput, player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }

    private SmartPlayersSavedData data() {
        return SmartPlayersSavedData.get(viewer.level().getServer());
    }

    private void handleGuiClick(int slot) {
        switch (view) {
            case MARKET -> handleMarketClick(slot);
            case CONFIRM_BUY -> {
                if (slot == 30) purchaseSelected();
                else if (slot == 32 || slot == 49) renderMarket();
            }
            case MY_LISTINGS -> handleMyListingsClick(slot);
            case CONFIRM_CANCEL -> {
                if (slot == 30) cancelSelected();
                else if (slot == 32 || slot == 49) renderMyListings();
            }
            case MAILBOX -> handleMailboxClick(slot);
        }
    }

    private void handleMarketClick(int slot) {
        if (slot < ITEM_SLOTS) {
            if (slot < visibleListingIds.size()) {
                selectedListingId = visibleListingIds.get(slot);
                renderPurchaseConfirmation();
            }
            return;
        }
        switch (slot) {
            case 45 -> {
                page = Math.max(0, page - 1);
                renderMarket();
            }
            case 46 -> {
                category = (category + 1) % CATEGORIES.length;
                page = 0;
                renderMarket();
            }
            case 47 -> {
                sort = (sort + 1) % SORTS.length;
                page = 0;
                renderMarket();
            }
            case 48 -> viewer.sendSystemMessage(Component.literal(
                    "Поиск: /ah search <название предмета или продавца>"));
            case 50 -> {
                page++;
                renderMarket();
            }
            case 51 -> renderMyListings();
            case 52 -> renderMailbox();
            case 53 -> viewer.closeContainer();
            default -> {
            }
        }
    }

    private void handleMyListingsClick(int slot) {
        if (slot < ITEM_SLOTS) {
            if (slot < visibleListingIds.size()) {
                selectedListingId = visibleListingIds.get(slot);
                renderCancelConfirmation();
            }
            return;
        }
        switch (slot) {
            case 45 -> {
                page = Math.max(0, page - 1);
                renderMyListings();
            }
            case 50 -> {
                page++;
                renderMyListings();
            }
            case 52 -> renderMailbox();
            case 53 -> renderMarket();
            default -> {
            }
        }
    }

    private void handleMailboxClick(int slot) {
        if (slot < ITEM_SLOTS) {
            claimMailboxItem(page * PAGE_SIZE + slot);
            renderMailbox();
            return;
        }
        switch (slot) {
            case 45 -> {
                page = Math.max(0, page - 1);
                renderMailbox();
            }
            case 50 -> {
                page++;
                renderMailbox();
            }
            case 53 -> renderMarket();
            default -> {
            }
        }
    }

    private void renderMarket() {
        view = View.MARKET;
        clearDisplay();
        visibleListingIds.clear();

        List<AuctionListing> listings = data().auction.values().stream()
                .filter(listing -> matchesListing(listing, false))
                .sorted(listingComparator())
                .toList();
        int pages = Math.max(1, (listings.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.min(page, pages - 1);
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(listings.size(), start + PAGE_SIZE); index++) {
            AuctionListing listing = listings.get(index);
            ItemStack stack = decode(listing.stackData);
            if (stack.isEmpty()) continue;
            String name = stack.getHoverName().getString();
            long remainingTicks = listing.expiresAtTick <= 0L ? NpcMarketEconomy.LISTING_LIFETIME_TICKS
                    : Math.max(0L, listing.expiresAtTick - viewer.level().getGameTime());
            long remainingDays = Math.max(1L, (remainingTicks + 23_999L) / 24_000L);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(
                    name + " | " + listing.price + " coins | " + listing.sellerName
                            + " | осталось " + remainingDays + " дн."));
            display.setItem(visibleListingIds.size(), stack);
            visibleListingIds.add(listing.id);
        }

        display.setItem(45, named(Items.ARROW, "Предыдущая страница"));
        display.setItem(46, named(Items.COMPASS, "Категория: " + CATEGORIES[category]));
        display.setItem(47, named(Items.HOPPER, "Сортировка: " + SORTS[sort]));
        display.setItem(48, named(Items.PAPER, search.isBlank()
                ? "Поиск: /ah search <текст>" : "Поиск: " + search));
        display.setItem(49, named(Items.CLOCK, "Страница " + (page + 1) + " / " + pages
                + " | Лотов: " + listings.size()));
        display.setItem(50, named(Items.ARROW, "Следующая страница"));
        display.setItem(51, named(Items.CHEST, "Мои лоты"));
        display.setItem(52, named(Items.BARREL, "Почтовый ящик (" + data().mailboxItems(
                viewer.getUUID().toString()).size() + ")"));
        display.setItem(53, named(Items.BARRIER, "Закрыть"));
    }

    private void renderPurchaseConfirmation() {
        view = View.CONFIRM_BUY;
        clearDisplay();
        AuctionListing listing = data().auction.get(selectedListingId);
        if (listing == null) {
            viewer.sendSystemMessage(Component.literal("Этот лот уже недоступен."));
            renderMarket();
            return;
        }
        ItemStack stack = decode(listing.stackData);
        if (stack.isEmpty()) {
            viewer.sendSystemMessage(Component.literal("Лот повреждён; покупка недоступна."));
            renderMarket();
            return;
        }
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(
                stack.getHoverName().getString() + " | " + listing.price + " coins"));
        display.setItem(22, stack);
        display.setItem(30, named(Items.EMERALD_BLOCK, "Подтвердить покупку"));
        display.setItem(32, named(Items.REDSTONE_BLOCK, "Отмена"));
        display.setItem(40, named(Items.PAPER, "Продавец: " + listing.sellerName));
        display.setItem(41, named(Items.GOLD_INGOT, "Цена: " + listing.price + " coins"));
        display.setItem(49, named(Items.ARROW, "Назад к аукциону"));
    }

    private void renderMyListings() {
        view = View.MY_LISTINGS;
        clearDisplay();
        visibleListingIds.clear();
        List<AuctionListing> listings = data().auction.values().stream()
                .filter(listing -> listing.sellerUuid.equals(viewer.getUUID().toString()))
                .sorted(Comparator.comparingLong((AuctionListing listing) -> listing.id).reversed())
                .toList();
        int pages = Math.max(1, (listings.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.min(page, pages - 1);
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(listings.size(), start + PAGE_SIZE); index++) {
            AuctionListing listing = listings.get(index);
            ItemStack stack = decode(listing.stackData);
            if (stack.isEmpty()) continue;
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(
                    stack.getHoverName().getString() + " | " + listing.price + " coins | снять лот"));
            display.setItem(visibleListingIds.size(), stack);
            visibleListingIds.add(listing.id);
        }
        display.setItem(45, named(Items.ARROW, "Предыдущая страница"));
        display.setItem(49, named(Items.CLOCK, "Мои лоты: " + listings.size()
                + " | Страница " + (page + 1) + " / " + pages));
        display.setItem(50, named(Items.ARROW, "Следующая страница"));
        display.setItem(52, named(Items.BARREL, "Почтовый ящик"));
        display.setItem(53, named(Items.ARROW, "Назад к аукциону"));
    }

    private void renderCancelConfirmation() {
        view = View.CONFIRM_CANCEL;
        clearDisplay();
        AuctionListing listing = data().auction.get(selectedListingId);
        if (listing == null || !listing.sellerUuid.equals(viewer.getUUID().toString())) {
            viewer.sendSystemMessage(Component.literal("Лот уже недоступен."));
            renderMyListings();
            return;
        }
        ItemStack stack = decode(listing.stackData);
        if (stack.isEmpty()) {
            viewer.sendSystemMessage(Component.literal("Не удалось прочитать предмет лота."));
            renderMyListings();
            return;
        }
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(stack.getHoverName().getString()));
        display.setItem(22, stack);
        display.setItem(30, named(Items.EMERALD_BLOCK, "Снять лот и вернуть предмет"));
        display.setItem(32, named(Items.REDSTONE_BLOCK, "Оставить лот"));
        display.setItem(40, named(Items.PAPER, "Лот #" + listing.id));
        display.setItem(49, named(Items.ARROW, "Назад к моим лотам"));
    }

    private void renderMailbox() {
        view = View.MAILBOX;
        clearDisplay();
        for (String message : data().drainMailboxMessages(viewer.getUUID().toString())) {
            viewer.sendSystemMessage(Component.literal("[Аукцион] " + message));
        }
        List<String> inbox = data().mailboxItems(viewer.getUUID().toString());
        int pages = Math.max(1, (inbox.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.min(page, pages - 1);
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(inbox.size(), start + PAGE_SIZE); index++) {
            ItemStack stack = decode(inbox.get(index));
            if (stack.isEmpty()) continue;
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(
                    stack.getHoverName().getString() + " | нажми, чтобы забрать"));
            display.setItem(index - start, stack);
        }
        display.setItem(45, named(Items.ARROW, "Предыдущая страница"));
        display.setItem(49, named(Items.CLOCK, "Почтовый ящик: " + inbox.size()
                + " | Страница " + (page + 1) + " / " + pages));
        display.setItem(50, named(Items.ARROW, "Следующая страница"));
        display.setItem(53, named(Items.ARROW, "Назад к аукциону"));
    }

    private void purchaseSelected() {
        SmartPlayersSavedData data = data();
        AuctionListing listing = data.auction.get(selectedListingId);
        if (listing == null || listing.sellerUuid.equals(viewer.getUUID().toString())) {
            viewer.sendSystemMessage(Component.literal("Лот больше недоступен."));
            renderMarket();
            return;
        }
        ItemStack stack = decode(listing.stackData);
        if (stack.isEmpty()) {
            viewer.sendSystemMessage(Component.literal("Лот повреждён; покупка отменена."));
            renderMarket();
            return;
        }
        if (data.getBalance(viewer.getUUID()) < listing.price
                || !data.withdraw(viewer.getUUID(), listing.price)) {
            viewer.sendSystemMessage(Component.literal("Недостаточно денег."));
            renderMarket();
            return;
        }

        // All state changes happen on the server thread after revalidating the listing and balance.
        if (data.removeListing(selectedListingId) == null) {
            data.addBalance(viewer.getUUID(), listing.price);
            viewer.sendSystemMessage(Component.literal("Лот уже купили; деньги возвращены."));
            renderMarket();
            return;
        }
        long proceeds = NpcMarketEconomy.sellerProceeds(listing.price);
        paySeller(data, listing, proceeds);
        NpcMarketEconomy.recordTrade(data,
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                stack.getCount(), viewer.level().getGameTime());
        data.addMailboxMessage(listing.sellerUuid, "Продан лот #" + listing.id + ": "
                + stack.getCount() + "x " + stack.getHoverName().getString()
                + "; начислено " + proceeds + " coins после комиссии.");
        deliverOrMailbox(data, stack);
        data.addMailboxMessage(viewer.getUUID().toString(), "Покупка лота #" + listing.id
                + " завершена за " + listing.price + " coins.");
        data.changed();
        viewer.sendSystemMessage(Component.literal("Покупка #" + listing.id + " завершена за "
                + listing.price + " coins; продавец получил " + proceeds + "."));
        renderMarket();
    }

    private void cancelSelected() {
        SmartPlayersSavedData data = data();
        AuctionListing listing = data.auction.get(selectedListingId);
        if (listing == null || !listing.sellerUuid.equals(viewer.getUUID().toString())) {
            viewer.sendSystemMessage(Component.literal("Лот уже недоступен."));
            renderMyListings();
            return;
        }
        ItemStack stack = decode(listing.stackData);
        if (stack.isEmpty()) {
            viewer.sendSystemMessage(Component.literal("Предмет не удалось восстановить."));
            renderMyListings();
            return;
        }
        if (data.removeListing(selectedListingId) == null) {
            renderMyListings();
            return;
        }
        deliverOrMailbox(data, stack);
        data.addMailboxMessage(viewer.getUUID().toString(), "Лот #" + listing.id
                + " снят; предмет возвращён.");
        data.changed();
        viewer.sendSystemMessage(Component.literal("Лот снят; предмет возвращён или помещён в почту."));
        renderMyListings();
    }

    private void claimMailboxItem(int index) {
        SmartPlayersSavedData data = data();
        String key = viewer.getUUID().toString();
        List<String> inbox = data.mailboxItems(key);
        if (index < 0 || index >= inbox.size()) return;
        ItemStack stored = decode(inbox.get(index));
        if (stored.isEmpty()) {
            viewer.sendSystemMessage(Component.literal("Повреждённая запись почты не удалена."));
            return;
        }
        ItemStack remaining = stored.copy();
        viewer.getInventory().add(remaining);
        if (remaining.isEmpty()) {
            data.removeMailboxItem(key, index);
            viewer.sendSystemMessage(Component.literal("Предмет забран из почты."));
        } else {
            String encoded = encode(remaining);
            if (encoded != null) data.replaceMailboxItem(key, index, encoded);
            viewer.sendSystemMessage(Component.literal("В инвентаре не хватило места; остаток остался в почте."));
        }
        data.changed();
    }

    private void deliverOrMailbox(SmartPlayersSavedData data, ItemStack stack) {
        ItemStack remaining = stack.copy();
        viewer.getInventory().add(remaining);
        if (remaining.isEmpty()) return;
        String encoded = encode(remaining);
        if (encoded != null && data.addMailboxItem(viewer.getUUID().toString(), encoded)) return;
        viewer.level().addFreshEntity(new ItemEntity(viewer.level(),
                viewer.getX(), viewer.getY(), viewer.getZ(), remaining));
    }

    private static void paySeller(SmartPlayersSavedData data, AuctionListing listing, long amount) {
        NpcProfile npcSeller = data.profile(listing.sellerUuid);
        if (npcSeller != null) {
            data.addNpcCoins(npcSeller.uuid, amount);
            return;
        }
        try {
            data.addBalance(UUID.fromString(listing.sellerUuid), amount);
        } catch (IllegalArgumentException ignored) {
            // Invalid legacy seller ids do not invalidate the item delivery.
        }
    }

    private boolean matchesListing(AuctionListing listing, boolean ownOnly) {
        if (ownOnly && !listing.sellerUuid.equals(viewer.getUUID().toString())) return false;
        ItemStack stack = decode(listing.stackData);
        if (stack.isEmpty()) return false;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        String text = (id + " " + stack.getHoverName().getString() + " " + listing.sellerName)
                .toLowerCase(Locale.ROOT);
        if (!search.isBlank() && !text.contains(search.toLowerCase(Locale.ROOT))) return false;
        return matchesCategory(stack, id);
    }

    private boolean matchesCategory(ItemStack stack, String id) {
        return switch (category) {
            case 1 -> stack.getItem() instanceof BlockItem;
            case 2 -> id.contains("_ore") || id.endsWith("_ingot") || id.startsWith("minecraft:raw_")
                    || id.endsWith(":coal") || id.contains("diamond") || id.contains("emerald")
                    || id.contains("gold") || id.contains("iron") || id.contains("copper");
            case 3 -> id.endsWith("_pickaxe") || id.endsWith("_axe") || id.endsWith("_sword")
                    || id.endsWith("_shovel") || id.endsWith("_hoe");
            case 4 -> id.endsWith("_helmet") || id.endsWith("_chestplate")
                    || id.endsWith("_leggings") || id.endsWith("_boots") || id.endsWith(":shield");
            case 5 -> NpcProfile.isFood(id);
            case 6 -> id.contains("diamond") || id.contains("emerald")
                    || id.contains("netherite") || id.contains("ancient_debris");
            default -> true;
        };
    }

    private Comparator<AuctionListing> listingComparator() {
        return switch (sort) {
            case 1 -> Comparator.comparingLong((AuctionListing listing) -> listing.price)
                    .thenComparing(Comparator.comparingLong((AuctionListing listing) -> listing.id).reversed());
            case 2 -> Comparator.comparingLong((AuctionListing listing) -> listing.price).reversed()
                    .thenComparing(Comparator.comparingLong((AuctionListing listing) -> listing.id).reversed());
            default -> Comparator.comparingLong((AuctionListing listing) -> listing.id).reversed();
        };
    }

    private void clearDisplay() {
        for (int slot = 0; slot < GUI_SIZE; slot++) display.setItem(slot, ItemStack.EMPTY);
    }

    private static ItemStack named(net.minecraft.world.item.Item item, String name) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    private static ItemStack decode(String serialized) {
        try {
            return ItemStack.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(serialized)).getOrThrow();
        } catch (RuntimeException exception) {
            return ItemStack.EMPTY;
        }
    }

    private static String encode(ItemStack stack) {
        try {
            return ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, stack.copy()).getOrThrow().toString();
        } catch (RuntimeException exception) {
            return null;
        }
    }
}
