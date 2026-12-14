package dev.shuterok.smartplayers.event;

import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.StringArgument;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.serialization.JsonOps;
import dev.shuterok.smartplayers.data.AuctionListing;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.SimpleMenuProvider;

import java.util.UUID;

public final class AuctionCommands {
    private AuctionCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("money")
                .executes(context -> showMoney(context.getSource())));
        dispatcher.register(Commands.literal("ah")
                .executes(context -> open(context.getSource(), "", false))
                .then(Commands.literal("list")
                        .executes(context -> open(context.getSource(), "", false)))
                .then(Commands.literal("search")
                        .then(Commands.argument("query", StringArgument.greedyString())
                                .executes(context -> open(context.getSource(),
                                        StringArgument.getString(context, "query"), false))))
                .then(Commands.literal("mailbox")
                        .executes(context -> open(context.getSource(), "", true)))
                .then(Commands.literal("sell")
                        .then(Commands.argument("price", StringArgument.word())
                                .executes(context -> sell(context.getSource(), parsePositiveLong(context, "price")))))
                .then(Commands.literal("buy")
                        .then(Commands.argument("id", StringArgument.word())
                                .executes(context -> buy(context.getSource(), parsePositiveLong(context, "id")))))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("id", StringArgument.word())
                                .executes(context -> cancel(context.getSource(), parsePositiveLong(context, "id"))))));
    }

    private static long parsePositiveLong(CommandContext<CommandSourceStack> context, String name)
            throws CommandSyntaxException {
        String raw = StringArgument.getString(context, name);
        try {
            long value = Long.parseLong(raw);
            if (value > 0L) return value;
        } catch (NumberFormatException ignored) {
            // Use one clear command error for non-numeric, overflowed, or non-positive input.
        }
        throw new SimpleCommandExceptionType(
                Component.literal("Укажи положительное целое число в диапазоне long.")
        ).create();
    }

    private static int showMoney(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        long balance = SmartPlayersSavedData.get(player.level().getServer()).getBalance(player.getUUID());
        source.sendSuccess(() -> Component.literal("Баланс: " + balance + " coins"), false);
        return 1;
    }

    private static int open(CommandSourceStack source, String search, boolean mailbox)
            throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        player.openMenu(new SimpleMenuProvider(
                (containerId, inventory, viewer) -> new AuctionMenu(
                        containerId, inventory, (ServerPlayer) viewer, search, mailbox),
                Component.literal(mailbox ? "Почтовый ящик" : "Аукцион / Auction House")
        ));
        return 1;
    }

    private static String describeStack(String serialized) {
        try {
            ItemStack stack = ItemStack.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(serialized)).getOrThrow();
            return stack.getCount() + "x " + stack.getHoverName().getString();
        } catch (RuntimeException exception) {
            return "повреждённый предмет";
        }
    }

    private static int sell(CommandSourceStack source, long price) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty()) {
            source.sendFailure(Component.literal("Возьми предмет в основную руку."));
            return 0;
        }

        String encoded;
        try {
            encoded = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, held.copy()).getOrThrow().toString();
        } catch (RuntimeException exception) {
            source.sendFailure(Component.literal("Не удалось сериализовать предмет."));
            return 0;
        }

        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        long id = data.createListing(player.getUUID().toString(), player.getName().getString(), encoded, price);
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        source.sendSuccess(() -> Component.literal("Лот #" + id + " выставлен за " + price + " coins."), false);
        return 1;
    }

    private static int buy(CommandSourceStack source, long id) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer buyer = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(buyer.level().getServer());
        AuctionListing listing = data.auction.get(id);
        if (listing == null) {
            source.sendFailure(Component.literal("Такого лота нет."));
            return 0;
        }
        if (listing.sellerUuid.equals(buyer.getUUID().toString())) {
            source.sendFailure(Component.literal("Нельзя купить собственный лот."));
            return 0;
        }

        ItemStack stack;
        try {
            stack = ItemStack.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(listing.stackData)).getOrThrow();
        } catch (RuntimeException exception) {
            source.sendFailure(Component.literal("Лот повреждён; покупка отменена."));
            return 0;
        }

        if (data.getBalance(buyer.getUUID()) < listing.price) {
            source.sendFailure(Component.literal("Недостаточно денег."));
            return 0;
        }

        if (!data.withdraw(buyer.getUUID(), listing.price)) return 0;
        if (data.removeListing(id) == null) {
            data.addBalance(buyer.getUUID(), listing.price);
            source.sendFailure(Component.literal("Лот уже недоступен; деньги возвращены."));
            return 0;
        }
        NpcProfile npcSeller = data.profile(listing.sellerUuid);
        if (npcSeller != null) {
            npcSeller.coins = SmartPlayersSavedData.saturatingAdd(
                    npcSeller.coins, listing.price, Long.MAX_VALUE / 2L);
            data.changed();
        } else {
            try {
                UUID sellerId = UUID.fromString(listing.sellerUuid);
                data.addBalance(sellerId, listing.price);
            } catch (IllegalArgumentException ignored) {
            }
        }

        deliverOrMailbox(data, buyer, stack);
        source.sendSuccess(() -> Component.literal("Ты купил лот #" + id + " за " + listing.price + " coins."), false);
        return 1;
    }

    private static void deliverOrMailbox(SmartPlayersSavedData data, ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return;
        player.getInventory().add(stack);
        if (stack.isEmpty()) return;
        String encoded;
        try {
            encoded = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, stack.copy()).getOrThrow().toString();
        } catch (RuntimeException exception) {
            encoded = null;
        }
        if (encoded != null && data.addMailboxItem(player.getUUID().toString(), encoded)) {
            player.sendSystemMessage(Component.literal("Инвентарь заполнен: остаток отправлен в /ah mailbox."));
            return;
        }
        player.level().addFreshEntity(new ItemEntity(
                player.level(), player.getX(), player.getY(), player.getZ(), stack));
    }

    private static int cancel(CommandSourceStack source, long id) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer seller = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(seller.level().getServer());
        AuctionListing listing = data.auction.get(id);
        if (listing == null) {
            source.sendFailure(Component.literal("Такого лота нет."));
            return 0;
        }
        if (!listing.sellerUuid.equals(seller.getUUID().toString())) {
            source.sendFailure(Component.literal("Отменить можно только собственный лот."));
            return 0;
        }

        ItemStack stack;
        try {
            stack = ItemStack.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(listing.stackData)).getOrThrow();
        } catch (RuntimeException exception) {
            source.sendFailure(Component.literal("Не удалось вернуть предмет: данные лота повреждены."));
            return 0;
        }
        if (data.removeListing(id) == null) {
            source.sendFailure(Component.literal("Лот уже недоступен; повторите открытие аукциона."));
            return 0;
        }
        deliverOrMailbox(data, seller, stack);
        source.sendSuccess(() -> Component.literal("Лот #" + id + " отменён, предмет возвращён."), false);
        return 1;
    }
}
