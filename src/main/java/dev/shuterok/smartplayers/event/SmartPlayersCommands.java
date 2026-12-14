package dev.shuterok.smartplayers.event;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.shuterok.smartplayers.data.NpcClan;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

public final class SmartPlayersCommands {
    private static final long CLAN_CREATION_COST = 50L;
    private static final int MAP_MARKER_RADIUS = 1000;

    private SmartPlayersCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("sp")
                .then(Commands.literal("status")
                        .executes(context -> showStatus(context.getSource())))
                .then(Commands.literal("npc")
                        .then(Commands.literal("list")
                                .executes(context -> listNpcs(context.getSource())))
                        .then(Commands.literal("info")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(context -> npcInfo(context.getSource(), StringArgumentType.getString(context, "name")))))
                        .then(Commands.literal("loot")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(context -> lootNpc(context.getSource(), StringArgumentType.getString(context, "name")))))
                        .then(Commands.literal("gift")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(context -> giftNpc(context.getSource(), StringArgumentType.getString(context, "name")))))
                        .then(Commands.literal("follow")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(context -> commandNpc(context.getSource(), StringArgumentType.getString(context, "name"), "follow"))))
                        .then(Commands.literal("guard")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(context -> commandNpc(context.getSource(), StringArgumentType.getString(context, "name"), "guard"))))
                        .then(Commands.literal("stay")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(context -> commandNpc(context.getSource(), StringArgumentType.getString(context, "name"), "stay"))))
                        .then(Commands.literal("release")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(context -> commandNpc(context.getSource(), StringArgumentType.getString(context, "name"), "autonomous")))))
                .then(Commands.literal("group")
                        .then(Commands.literal("list")
                                .executes(context -> listGroups(context.getSource())))
                        .then(Commands.literal("info")
                                .then(Commands.argument("id", IntegerArgumentType.integer(-1))
                                        .executes(context -> groupInfo(context.getSource(), IntegerArgumentType.getInteger(context, "id"))))))
                .then(Commands.literal("clan")
                        .then(Commands.literal("list")
                                .executes(context -> listClans(context.getSource())))
                        .then(Commands.literal("create")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .executes(context -> createClan(context.getSource(), StringArgumentType.getString(context, "name")))))
                        .then(Commands.literal("members")
                                .executes(context -> clanMembers(context.getSource())))
                        .then(Commands.literal("kickplayer")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .executes(context -> kickPlayer(context.getSource(), StringArgumentType.getString(context, "player")))))
                        .then(Commands.literal("invite")
                                .then(Commands.argument("npc", StringArgumentType.word())
                                        .executes(context -> inviteNpc(context.getSource(), StringArgumentType.getString(context, "npc")))))
                        .then(Commands.literal("inviteplayer")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .executes(context -> invitePlayer(context.getSource(), StringArgumentType.getString(context, "player")))))
                        .then(Commands.literal("accept")
                                .executes(context -> acceptClanInvite(context.getSource())))
                        .then(Commands.literal("decline")
                                .executes(context -> declineClanInvite(context.getSource())))
                        .then(Commands.literal("promote")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .executes(context -> promotePlayer(context.getSource(), StringArgumentType.getString(context, "player")))))
                        .then(Commands.literal("kick")
                                .then(Commands.argument("npc", StringArgumentType.word())
                                        .executes(context -> kickNpc(context.getSource(), StringArgumentType.getString(context, "npc")))))
                        .then(Commands.literal("sethome")
                                .executes(context -> setClanHome(context.getSource())))
                        .then(Commands.literal("ally")
                                .then(Commands.argument("clan", StringArgumentType.string())
                                        .executes(context -> setDiplomacy(context.getSource(), StringArgumentType.getString(context, "clan"), 75, "alliance"))))
                        .then(Commands.literal("war")
                                .then(Commands.argument("clan", StringArgumentType.string())
                                        .executes(context -> setDiplomacy(context.getSource(), StringArgumentType.getString(context, "clan"), -80, "war"))))
                        .then(Commands.literal("peace")
                                .then(Commands.argument("clan", StringArgumentType.string())
                                        .executes(context -> setDiplomacy(context.getSource(), StringArgumentType.getString(context, "clan"), 0, "peace"))))
                        .then(Commands.literal("treasury")
                                .executes(context -> showTreasury(context.getSource()))
                                .then(Commands.literal("deposit")
                                        .then(Commands.argument("amount", LongArgumentType.longArg(1L))
                                                .executes(context -> transferTreasury(context.getSource(), LongArgumentType.getLong(context, "amount"), true))))
                                .then(Commands.literal("withdraw")
                                        .then(Commands.argument("amount", LongArgumentType.longArg(1L))
                                                .executes(context -> transferTreasury(context.getSource(), LongArgumentType.getLong(context, "amount"), false)))))
                        .then(Commands.literal("territory")
                                .executes(context -> showClanTerritory(context.getSource())))
                        .then(Commands.literal("radius")
                                .then(Commands.argument("blocks", IntegerArgumentType.integer(16, 512))
                                        .executes(context -> setClanRadius(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "blocks")))))
                        .then(Commands.literal("leave")
                                .executes(context -> leaveClan(context.getSource())))
                        .then(Commands.literal("disband")
                                .executes(context -> disbandClan(context.getSource()))))
                .then(Commands.literal("territory")
                        .executes(context -> queryTerritory(context.getSource())))
                .then(Commands.literal("relation")
                        .then(Commands.argument("npc", StringArgumentType.word())
                                .executes(context -> relation(context.getSource(), StringArgumentType.getString(context, "npc")))))
                .then(Commands.literal("map")
                        .then(Commands.literal("sync")
                                .executes(context -> syncMap(context.getSource())))));
    }

    private static int showStatus(CommandSourceStack source) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(source.getServer());
        long alive = data.profiles.values().stream().filter(profile -> profile.alive).count();
        long dead = data.profiles.size() - alive;
        long aligned = data.profiles.values().stream().filter(profile -> !profile.clanId.isBlank()).count();
        source.sendSuccess(() -> Component.literal(
                "100 SMART PLAYERS | NPC: " + alive + " alive / " + dead + " dead"
                        + " | clans: " + data.clans.size()
                        + " | clan members: " + aligned
                        + " | auction lots: " + data.auction.size()
        ), false);
        return 1;
    }

    private static int listNpcs(CommandSourceStack source) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(source.getServer());
        source.sendSuccess(() -> Component.literal("=== NPC Directory (first 25) ==="), false);
        data.profiles.values().stream()
                .sorted(Comparator.comparing(profile -> profile.name, String.CASE_INSENSITIVE_ORDER))
                .limit(25)
                .forEach(profile -> {
                    String clan = data.clan(profile.clanId) == null ? "no clan" : data.clan(profile.clanId).name;
                    String line = profile.name + " | " + (profile.alive ? "alive" : "dead")
                            + " | group " + (profile.groupId < 0 ? "solo" : profile.groupId)
                            + " | " + clan + " | " + profile.x + " " + profile.y + " " + profile.z;
                    source.sendSuccess(() -> Component.literal(line), false);
                });
        return 1;
    }

    private static int npcInfo(CommandSourceStack source, String name) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(source.getServer());
        NpcProfile profile = data.findProfile(name);
        if (profile == null) {
            source.sendFailure(Component.literal("NPC not found: " + name));
            return 0;
        }
        NpcClan clan = data.clan(profile.clanId);
        source.sendSuccess(() -> Component.literal(
                profile.name + " | " + (profile.alive ? "alive" : "dead")
                        + " | profession: " + profile.profession
                        + " | group: " + (profile.groupId < 0 ? "solo" : profile.groupId)
                        + " | clan: " + (clan == null ? "none" : clan.name)
                        + " | HP: " + profile.health + "/20 | hunger: " + profile.hunger + "/100"
                        + " | coins: " + profile.coins
                        + " | inventory: " + profile.totalItems()
                        + " | home: " + (profile.homeBuilt
                        ? profile.homeX + " " + profile.homeY + " " + profile.homeZ : "not built")
                        + " | last action: " + profile.lastAction
        ), false);
        return 1;
    }


    private static int lootNpc(CommandSourceStack source, String name)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcProfile npc = data.findProfile(name);
        if (npc == null) {
            source.sendFailure(Component.literal("NPC не найден: " + name));
            return 0;
        }
        if (npc.alive) {
            source.sendFailure(Component.literal("Нельзя обыскать живого NPC."));
            return 0;
        }
        if (!player.level().dimension().identifier().toString().equals("minecraft:overworld")) {
            source.sendFailure(Component.literal("Офлайн-корпуса NPC доступны для обыска в обычном мире."));
            return 0;
        }
        if (!isNear(player, npc, 16)) {
            source.sendFailure(Component.literal("Подойди к месту гибели NPC ближе чем на 16 блоков."));
            return 0;
        }

        int deliveredStacks = 0;
        int deliveredItems = 0;
        for (var entry : new ArrayList<>(npc.inventory.entrySet())) {
            String itemId = entry.getKey();
            Integer amount = entry.getValue();
            if (itemId == null || amount == null || amount <= 0) continue;

            Item item;
            try {
                item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
            } catch (RuntimeException exception) {
                continue;
            }
            if (item == net.minecraft.world.item.Items.AIR) continue;

            int remaining = amount;
            int stackLimit = Math.max(1, new ItemStack(item).getMaxStackSize());
            while (remaining > 0) {
                int count = Math.min(stackLimit, remaining);
                ItemStack stack = new ItemStack(item, count);
                if (!player.getInventory().add(stack)) {
                    player.level().addFreshEntity(new ItemEntity(
                            player.level(), player.getX(), player.getY(), player.getZ(), stack));
                }
                deliveredStacks++;
                deliveredItems += count;
                remaining -= count;
            }
            npc.inventory.remove(itemId);
        }

        if (npc.equippedTool != null && !npc.equippedTool.isBlank()) {
            try {
                Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(npc.equippedTool));
                if (item != net.minecraft.world.item.Items.AIR) {
                    ItemStack stack = new ItemStack(item);
                    if (!player.getInventory().add(stack)) {
                        player.level().addFreshEntity(new ItemEntity(
                                player.level(), player.getX(), player.getY(), player.getZ(), stack));
                    }
                    deliveredStacks++;
                    deliveredItems++;
                }
                npc.equippedTool = "";
            } catch (RuntimeException exception) {
                // Keep an unrecognized equipment ID so it can be recovered after a mod/API update.
            }
        }

        long coins = Math.max(0L, npc.coins);
        if (coins > 0L) {
            data.addBalance(player.getUUID(), coins);
            npc.coins = 0L;
        }
        data.changed();

        if (deliveredStacks == 0 && coins == 0L) {
            source.sendFailure(Component.literal("В профиле погибшего NPC больше не осталось добычи. Его физические предметы могли выпасть на землю при смерти."));
            return 0;
        }
        final int itemsFound = deliveredItems;
        final int stacksFound = deliveredStacks;
        final long coinsFound = coins;
        source.sendSuccess(() -> Component.literal("Обыск " + npc.name + " завершён: "
                + itemsFound + " предметов в " + stacksFound
                + " стеках, " + coinsFound + " coins. Предметы, не поместившиеся в инвентарь, выброшены рядом."), false);
        return deliveredStacks + (coins > 0L ? 1 : 0);
    }

    private static int giftNpc(CommandSourceStack source, String name) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcProfile npc = data.findProfile(name);
        if (npc == null || !npc.alive) {
            source.sendFailure(Component.literal("NPC not found or no longer alive."));
            return 0;
        }
        if (!isNear(player, npc, 12)) {
            source.sendFailure(Component.literal("Подойди к NPC ближе чем на 12 блоков."));
            return 0;
        }
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty()) {
            source.sendFailure(Component.literal("Возьми еду в основную руку."));
            return 0;
        }
        String itemId = BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
        if (!NpcProfile.isFood(itemId)) {
            source.sendFailure(Component.literal("NPC принимает только съедобные предметы."));
            return 0;
        }
        held.shrink(1);
        npc.addItem(itemId, 1);
        int trust = data.adjustRelationship(npc.uuid, player.getUUID().toString(), 15);
        npc.lastAction = "received food from " + player.getName().getString();
        data.changed();
        source.sendSuccess(() -> Component.literal(
                npc.name + " принял " + itemId + ". Отношение: " + trust + "/100."
        ), false);
        return 1;
    }


    private static int commandNpc(CommandSourceStack source, String name, String mode)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcProfile npc = data.findProfile(name);
        if (npc == null || !npc.alive) {
            source.sendFailure(Component.literal("NPC not found or no longer alive."));
            return 0;
        }
        if (!isNear(player, npc, 12)) {
            source.sendFailure(Component.literal("Подойди к NPC ближе чем на 12 блоков."));
            return 0;
        }
        NpcClan ownClan = data.playerClan(player.getUUID());
        boolean clanMember = ownClan != null && ownClan.id.equals(npc.clanId);
        int trust = data.relationship(npc.uuid, player.getUUID().toString());
        if (!clanMember && trust < 20) {
            source.sendFailure(Component.literal("NPC должен доверять тебе на 20 или больше, либо состоять в твоём клане."));
            return 0;
        }

        npc.commandMode = mode;
        npc.commandPlayerId = player.getUUID().toString();
        npc.commandX = player.blockPosition().getX();
        npc.commandY = player.blockPosition().getY();
        npc.commandZ = player.blockPosition().getZ();
        npc.commandRadius = 8;
        npc.lastAction = switch (mode) {
            case "follow" -> "following " + player.getName().getString();
            case "guard" -> "guarding a location";
            case "stay" -> "holding position";
            default -> "returned to autonomous behavior";
        };
        data.changed();
        source.sendSuccess(() -> Component.literal(npc.name + ": " + npc.lastAction + "."), false);
        return 1;
    }


    private static int listGroups(CommandSourceStack source) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(source.getServer());
        Map<Integer, Long> counts = new TreeMap<>();
        for (NpcProfile npc : data.profiles.values()) {
            counts.merge(npc.groupId, 1L, Long::sum);
        }
        source.sendSuccess(() -> Component.literal("=== Random starter groups (independent of clans) ==="), false);
        for (Map.Entry<Integer, Long> entry : counts.entrySet()) {
            if (entry.getKey() == -1) continue;
            int id = entry.getKey();
            long count = entry.getValue();
            source.sendSuccess(() -> Component.literal("Group " + id + " | " + count + " NPCs"), false);
        }
        long solo = counts.getOrDefault(-1, 0L);
        source.sendSuccess(() -> Component.literal("Solo NPCs | " + solo), false);
        return counts.size();
    }

    private static int groupInfo(CommandSourceStack source, int groupId) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(source.getServer());
        List<NpcProfile> members = data.profiles.values().stream()
                .filter(npc -> npc.groupId == groupId)
                .sorted(Comparator.comparing(npc -> npc.name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (members.isEmpty()) {
            source.sendFailure(Component.literal(groupId == -1
                    ? "Список одиночных NPC пуст."
                    : "Стартовая группа " + groupId + " не найдена."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(
                (groupId == -1 ? "=== Solo NPCs ===" : "=== Starter Group " + groupId + " ===")
                        + " | " + members.size() + " members"), false);
        for (NpcProfile npc : members) {
            NpcClan clan = data.clan(npc.clanId);
            source.sendSuccess(() -> Component.literal(npc.name + " | "
                    + (npc.alive ? "alive" : "dead")
                    + " | clan: " + (clan == null ? "none" : clan.name)
                    + " | " + npc.x + " " + npc.y + " " + npc.z), false);
        }
        return members.size();
    }

    private static int listClans(CommandSourceStack source) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(source.getServer());
        source.sendSuccess(() -> Component.literal("=== Independent NPC / Player Clans ==="), false);
        if (data.clans.isEmpty()) {
            source.sendSuccess(() -> Component.literal("Пока нет кланов."), false);
            return 0;
        }
        data.clans.values().stream()
                .sorted(Comparator.comparing(clan -> clan.name, String.CASE_INSENSITIVE_ORDER))
                .forEach(clan -> {
                    String kind = clan.npcFounded ? "NPC clan" : "player clan";
                    source.sendSuccess(() -> Component.literal(
                            clan.name + " | " + kind + " | " + clan.memberCount()
                                    + " members | home " + clan.homeX + " " + clan.homeY + " " + clan.homeZ
                    ), false);
                });
        return data.clans.size();
    }

    private static int createClan(CommandSourceStack source, String name) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        if (data.playerClan(player.getUUID()) != null) {
            source.sendFailure(Component.literal("Ты уже состоишь в клане."));
            return 0;
        }
        if (data.getBalance(player.getUUID()) < CLAN_CREATION_COST) {
            source.sendFailure(Component.literal("Создание клана стоит " + CLAN_CREATION_COST + " coins. Баланс: "
                    + data.getBalance(player.getUUID())));
            return 0;
        }
        String clanName = SmartPlayersSavedData.normalizeClanName(name);
        if (data.clans.values().stream().anyMatch(clan -> clan.name.equalsIgnoreCase(clanName))) {
            source.sendFailure(Component.literal("Клан с таким названием уже существует."));
            return 0;
        }
        if (!data.withdraw(player.getUUID(), CLAN_CREATION_COST)) return 0;
        NpcClan clan = data.createPlayerClan(clanName, player.getUUID(),
                player.blockPosition().getX(), player.blockPosition().getY(), player.blockPosition().getZ(),
                player.level().getGameTime(), player.level().dimension().identifier().toString());
        if (clan == null) {
            data.addBalance(player.getUUID(), CLAN_CREATION_COST);
            source.sendFailure(Component.literal("Не удалось создать клан."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Создан клан " + clan.name + ". Пригласи NPC командой /sp clan invite <name>."), false);
        return 1;
    }

    private static int clanMembers(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan clan = data.playerClan(player.getUUID());
        if (clan == null) {
            source.sendFailure(Component.literal("Ты не состоишь в клане."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("=== " + clan.name + " members ==="), false);
        for (String uuid : clan.playerMembers) {
            source.sendSuccess(() -> Component.literal("Player " + uuid), false);
        }
        for (String uuid : clan.npcMembers) {
            NpcProfile npc = data.profile(uuid);
            if (npc != null) source.sendSuccess(() -> Component.literal(
                    npc.name + " | " + (npc.alive ? "alive" : "dead") + " | group " + npc.groupId
            ), false);
        }
        return clan.memberCount();
    }


    private static int inviteNpc(CommandSourceStack source, String name) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan clan = data.playerClan(player.getUUID());
        NpcProfile npc = data.findProfile(name);
        if (clan == null || !clan.isPlayerLeader(player.getUUID().toString())) {
            source.sendFailure(Component.literal("Только глава собственного клана может приглашать NPC."));
            return 0;
        }
        if (npc == null || !npc.alive || !isNear(player, npc, 64)) {
            source.sendFailure(Component.literal("NPC должен быть жив и находиться не дальше 64 блоков."));
            return 0;
        }
        if (!data.inviteNpcToPlayerClan(player.getUUID(), npc.uuid)) {
            source.sendFailure(Component.literal("NPC состоит в другом клане. Сначала повысь его доверие до 30: корми его через /sp npc gift <name>."));
            return 0;
        }
        data.adjustRelationship(npc.uuid, player.getUUID().toString(), 5);
        npc.lastAction = "joined " + clan.name;
        source.sendSuccess(() -> Component.literal(npc.name + " присоединился к клану " + clan.name + "."), false);
        return 1;
    }



    private static int kickPlayer(CommandSourceStack source, String playerName)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer leader = source.getPlayerOrException();
        ServerPlayer target = findOnlinePlayer(source, playerName);
        if (target == null) {
            source.sendFailure(Component.literal("Игрок должен быть онлайн."));
            return 0;
        }
        SmartPlayersSavedData data = SmartPlayersSavedData.get(leader.level().getServer());
        if (!data.removePlayerFromClan(leader.getUUID(), target.getUUID())) {
            source.sendFailure(Component.literal("Исключить можно только участника собственного клана."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(target.getName().getString() + " исключён из клана."), false);
        target.sendSystemMessage(Component.literal("Ты исключён из клана."));
        return 1;
    }

    private static ServerPlayer findOnlinePlayer(CommandSourceStack source, String playerName) {
        return source.getServer().getPlayerList().getPlayers().stream()
                .filter(candidate -> candidate.getName().getString().equalsIgnoreCase(playerName))
                .findFirst().orElse(null);
    }

    private static int invitePlayer(CommandSourceStack source, String playerName)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer inviter = source.getPlayerOrException();
        ServerPlayer invitee = findOnlinePlayer(source, playerName);
        if (invitee == null) {
            source.sendFailure(Component.literal("Игрок должен быть онлайн, чтобы получить приглашение."));
            return 0;
        }
        SmartPlayersSavedData data = SmartPlayersSavedData.get(inviter.level().getServer());
        NpcClan clan = data.playerClan(inviter.getUUID());
        if (clan == null || !clan.isPlayerLeader(inviter.getUUID().toString())) {
            source.sendFailure(Component.literal("Только глава собственного клана может приглашать игроков."));
            return 0;
        }
        if (data.playerClan(invitee.getUUID()) != null) {
            source.sendFailure(Component.literal("Этот игрок уже состоит в клане."));
            return 0;
        }
        if (!data.createPlayerInvite(inviter.getUUID(), invitee.getUUID())) {
            source.sendFailure(Component.literal("Не удалось создать приглашение."));
            return 0;
        }
        invitee.sendSystemMessage(Component.literal("Приглашение в клан " + clan.name
                + ". Введи /sp clan accept, чтобы вступить."));
        source.sendSuccess(() -> Component.literal("Приглашение отправлено игроку "
                + invitee.getName().getString() + "."), false);
        return 1;
    }

    private static int acceptClanInvite(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        if (data.playerClan(player.getUUID()) != null) {
            source.sendFailure(Component.literal("Ты уже состоишь в клане."));
            return 0;
        }
        NpcClan clan = data.acceptPlayerInvite(player.getUUID());
        if (clan == null) {
            source.sendFailure(Component.literal("Действующего приглашения в клан нет."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Ты вступил в клан " + clan.name + "."), false);
        return 1;
    }

    private static int declineClanInvite(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        data.declinePlayerInvite(player.getUUID());
        source.sendSuccess(() -> Component.literal("Приглашение в клан отклонено."), false);
        return 1;
    }

    private static int promotePlayer(CommandSourceStack source, String playerName)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer leader = source.getPlayerOrException();
        ServerPlayer nextLeader = findOnlinePlayer(source, playerName);
        if (nextLeader == null) {
            source.sendFailure(Component.literal("Новый глава должен быть онлайн."));
            return 0;
        }
        SmartPlayersSavedData data = SmartPlayersSavedData.get(leader.level().getServer());
        NpcClan clan = data.playerClan(leader.getUUID());
        if (clan == null || !clan.isPlayerLeader(leader.getUUID().toString())
                || !clan.id.equals(data.playerClans.get(nextLeader.getUUID().toString()))) {
            source.sendFailure(Component.literal("Новый глава должен быть участником твоего клана."));
            return 0;
        }
        if (!data.transferClanLeadership(leader.getUUID(), nextLeader.getUUID())) return 0;
        source.sendSuccess(() -> Component.literal(nextLeader.getName().getString()
                + " теперь глава клана " + clan.name + "."), false);
        nextLeader.sendSystemMessage(Component.literal("Ты назначен главой клана " + clan.name + "."));
        return 1;
    }

    private static int kickNpc(CommandSourceStack source, String name) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan clan = data.playerClan(player.getUUID());
        NpcProfile npc = data.findProfile(name);
        if (clan == null || !clan.isPlayerLeader(player.getUUID().toString())) {
            source.sendFailure(Component.literal("Только глава собственного клана может исключать NPC."));
            return 0;
        }
        if (npc == null || !clan.id.equals(npc.clanId)) {
            source.sendFailure(Component.literal("Этот NPC не состоит в твоём клане."));
            return 0;
        }
        data.removeNpcFromClan(npc.uuid);
        npc.lastAction = "left " + clan.name;
        source.sendSuccess(() -> Component.literal(npc.name + " исключён из клана."), false);
        return 1;
    }

    private static int leaveClan(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan clan = data.playerClan(player.getUUID());
        if (clan == null) {
            source.sendFailure(Component.literal("Ты не состоишь в клане."));
            return 0;
        }
        if (clan.isPlayerLeader(player.getUUID().toString()) && clan.memberCount() > 1) {
            source.sendFailure(Component.literal("Сначала используй /sp clan promote <player>, исключи всех NPC или распусти клан."));
            return 0;
        }
        data.removePlayerFromClan(player.getUUID());
        source.sendSuccess(() -> Component.literal("Ты покинул клан " + clan.name + "."), false);
        return 1;
    }

    private static int disbandClan(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan clan = data.playerClan(player.getUUID());
        if (clan == null || !clan.isPlayerLeader(player.getUUID().toString())) {
            source.sendFailure(Component.literal("Распустить можно только собственный клан."));
            return 0;
        }
        String name = clan.name;
        data.disbandClan(clan.id);
        source.sendSuccess(() -> Component.literal("Клан " + name + " распущен."), false);
        return 1;
    }

    private static int relation(CommandSourceStack source, String name) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcProfile npc = data.findProfile(name);
        if (npc == null) {
            source.sendFailure(Component.literal("NPC not found: " + name));
            return 0;
        }
        int trust = data.relationship(npc.uuid, player.getUUID().toString());
        String attitude = trust >= 60 ? "друг" : trust >= 20 ? "доброжелателен"
                : trust <= -60 ? "враждебен" : trust <= -20 ? "насторожен" : "нейтрален";
        source.sendSuccess(() -> Component.literal(npc.name + ": " + attitude + " (" + trust + "/100)."), false);
        return 1;
    }

    private static int syncMap(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        String dimension = player.level().dimension().identifier().toString();
        List<String> rows = new ArrayList<>();
        for (NpcClan clan : data.clans.values()) {
            if (!dimension.equals(clan.dimension)) continue;
            rows.add("C\t" + safe(clan.id) + "\t" + safe(clan.name) + "\t"
                    + clan.homeX + "\t" + clan.homeY + "\t" + clan.homeZ);
        }
        if ("minecraft:overworld".equals(dimension)) {
            for (NpcProfile npc : data.profiles.values()) {
                if (!npc.alive) continue;
                rows.add("N\t" + safe(npc.uuid) + "\t" + safe(npc.name) + "\t"
                        + npc.x + "\t" + npc.y + "\t" + npc.z);
            }
        }
        String payload = String.join("\n", rows);
        String encoded = Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        player.sendSystemMessage(Component.literal("100SP_MAP_V1:" + encoded));
        int count = rows.size();
        source.sendSuccess(() -> Component.literal("Отправлено " + count + " маркеров. Если установлен Xaero's Minimap, они появятся в текущем наборе точек."), false);
        return count;
    }


    private static int setClanHome(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan clan = data.playerClan(player.getUUID());
        if (clan == null || !clan.isPlayerLeader(player.getUUID().toString())) {
            source.sendFailure(Component.literal("Только глава собственного клана может менять расположение базы."));
            return 0;
        }
        clan.homeX = player.blockPosition().getX();
        clan.homeY = player.blockPosition().getY();
        clan.homeZ = player.blockPosition().getZ();
        clan.dimension = player.level().dimension().identifier().toString();
        data.changed();
        source.sendSuccess(() -> Component.literal("База клана " + clan.name + " перенесена на "
                + clan.homeX + " " + clan.homeY + " " + clan.homeZ + "."), false);
        return 1;
    }

    private static int setDiplomacy(CommandSourceStack source, String targetName, int relation, String action)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan own = data.playerClan(player.getUUID());
        NpcClan target = data.clans.values().stream()
                .filter(clan -> clan.name.equalsIgnoreCase(targetName))
                .findFirst().orElse(null);
        if (own == null || !own.isPlayerLeader(player.getUUID().toString())) {
            source.sendFailure(Component.literal("Только глава собственного клана может менять дипломатию."));
            return 0;
        }
        if (target == null || target.id.equals(own.id)) {
            source.sendFailure(Component.literal("Укажи название другого существующего клана."));
            return 0;
        }
        data.setClanRelation(own.id, target.id, relation);
        source.sendSuccess(() -> Component.literal("Клан " + own.name + " установил " + action
                + " с " + target.name + " (отношение " + relation + ")."), false);
        return 1;
    }

    private static int showTreasury(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        NpcClan clan = SmartPlayersSavedData.get(player.level().getServer()).playerClan(player.getUUID());
        if (clan == null) {
            source.sendFailure(Component.literal("Ты не состоишь в клане."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Казна " + clan.name + ": " + clan.treasury + " coins."), false);
        return 1;
    }

    private static int transferTreasury(CommandSourceStack source, long amount, boolean deposit)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan clan = data.playerClan(player.getUUID());
        if (clan == null || !clan.isPlayerLeader(player.getUUID().toString())) {
            source.sendFailure(Component.literal("Операции с казной доступны только главе собственного клана."));
            return 0;
        }
        if (deposit) {
            if (!data.withdraw(player.getUUID(), amount)) {
                source.sendFailure(Component.literal("Недостаточно coins на личном балансе."));
                return 0;
            }
            clan.treasury = SmartPlayersSavedData.saturatingAdd(
                    clan.treasury, amount, Long.MAX_VALUE / 2L);
        } else {
            if (clan.treasury < amount) {
                source.sendFailure(Component.literal("В казне недостаточно coins."));
                return 0;
            }
            clan.treasury -= amount;
            data.addBalance(player.getUUID(), amount);
        }
        data.changed();
        source.sendSuccess(() -> Component.literal((deposit ? "Внесено в" : "Снято из")
                + " казну " + clan.name + ": " + amount + " coins."), false);
        return 1;
    }


    private static int setClanRadius(CommandSourceStack source, int radius)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        NpcClan clan = data.playerClan(player.getUUID());
        if (clan == null || !clan.isPlayerLeader(player.getUUID().toString())) {
            source.sendFailure(Component.literal("Только глава собственного клана может менять радиус территории."));
            return 0;
        }
        clan.territoryRadius = radius;
        data.changed();
        source.sendSuccess(() -> Component.literal("Радиус территории клана " + clan.name
                + " установлен на " + radius + " блоков."), false);
        return 1;
    }

    private static int showClanTerritory(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        NpcClan clan = SmartPlayersSavedData.get(player.level().getServer()).playerClan(player.getUUID());
        if (clan == null) {
            source.sendFailure(Component.literal("Ты не состоишь в клане."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Территория " + clan.name + ": центр "
                + clan.homeX + " " + clan.homeY + " " + clan.homeZ
                + ", радиус " + clan.territoryRadius + " блоков, измерение " + clan.dimension + "."), false);
        return 1;
    }

    private static int queryTerritory(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
        int x = player.blockPosition().getX();
        int z = player.blockPosition().getZ();
        String dimension = player.level().dimension().identifier().toString();
        NpcClan nearest = null;
        long best = Long.MAX_VALUE;
        for (NpcClan clan : data.clans.values()) {
            if (!dimension.equals(clan.dimension)) continue;
            long dx = (long) x - clan.homeX;
            long dz = (long) z - clan.homeZ;
            long distance = dx * dx + dz * dz;
            long radius = clan.territoryRadius;
            if (distance <= radius * radius && distance < best) {
                nearest = clan;
                best = distance;
            }
        }
        if (nearest == null) {
            source.sendSuccess(() -> Component.literal("Ты находишься на нейтральной территории."), false);
            return 1;
        }
        NpcClan clan = nearest;
        source.sendSuccess(() -> Component.literal("Территория клана " + clan.name
                + (clan.npcFounded ? " (NPC)" : " (player)")
                + ". Дипломатическое отношение: "
                + (data.playerClan(player.getUUID()) == null ? "нейтральное"
                : data.clanRelation(data.playerClan(player.getUUID()).id, clan.id))), false);
        return 1;
    }

    private static boolean isNear(ServerPlayer player, NpcProfile npc, int radius) {
        long dx = (long) player.blockPosition().getX() - npc.x;
        long dy = (long) player.blockPosition().getY() - npc.y;
        long dz = (long) player.blockPosition().getZ() - npc.z;
        return dx * dx + dy * dy + dz * dz <= (long) radius * radius;
    }

    private static String safe(String value) {
        return value == null ? "" : value.replace("\t", " ").replace("\n", " ").replace("|", " ");
    }
}
