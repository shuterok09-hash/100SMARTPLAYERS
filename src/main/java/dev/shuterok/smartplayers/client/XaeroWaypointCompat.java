package dev.shuterok.smartplayers.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

public final class XaeroWaypointCompat {
    private static final String PREFIX = "100SP_MAP_V1:";
    private static final String WAYPOINT_PREFIX = "100SP/";
    private static boolean warnedAboutMissingXaero;

    private XaeroWaypointCompat() {
    }

    public static void onSystemChat(ClientChatReceivedEvent.System event) {
        String message = event.getMessage().getString();
        if (!message.startsWith(PREFIX)) return;
        event.setCanceled(true);
        String encoded = message.substring(PREFIX.length()).trim();
        try {
            String payload = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            int added = sync(payload);
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.player != null) {
                minecraft.player.displayClientMessage(Component.literal(
                        added >= 0 ? "100 Smart Players: Xaero-маркеры обновлены (" + added + ")."
                                : "100 Smart Players: Xaero's Minimap не обнаружен или его API несовместим."
                ), false);
            }
        } catch (RuntimeException exception) {
            Minecraft.getInstance().execute(() -> {
                if (Minecraft.getInstance().player != null) {
                    Minecraft.getInstance().player.displayClientMessage(
                            Component.literal("100 Smart Players: не удалось прочитать данные маркеров."), false);
                }
            });
        }
    }

    private static int sync(String payload) {
        try {
            Class<?> modules = Class.forName("xaero.hud.minimap.BuiltInHudModules");
            Object minimap = modules.getField("MINIMAP").get(null);
            Object session = invoke(minimap, "getCurrentSession");
            if (session == null) return -1;
            Object worldManager = invoke(session, "getWorldManager");
            Object world = invoke(worldManager, "getCurrentWorld");
            if (world == null) return -1;
            Object waypointSet = invoke(world, "getCurrentWaypointSet");
            if (waypointSet == null) return -1;

            Field listField = findField(waypointSet.getClass(), "list");
            if (listField == null) return -1;
            listField.setAccessible(true);
            Object value = listField.get(waypointSet);
            if (!(value instanceof List<?> rawList)) return -1;
            @SuppressWarnings("unchecked")
            List<Object> waypoints = (List<Object>) rawList;
            waypoints.removeIf(XaeroWaypointCompat::isOurWaypoint);

            Class<?> waypointClass = Class.forName("xaero.common.minimap.waypoints.Waypoint");
            Class<?> colorClass = Class.forName("xaero.hud.minimap.waypoint.WaypointColor");
            Class<?> purposeClass = Class.forName("xaero.hud.minimap.waypoint.WaypointPurpose");
            Constructor<?> constructor = waypointClass.getConstructor(
                    int.class, int.class, int.class, String.class, String.class,
                    colorClass, purposeClass, boolean.class
            );
            Object normal = enumValue(purposeClass, "NORMAL");
            int added = 0;
            for (String row : payload.split("\\R")) {
                String[] parts = row.split("\\t", -1);
                if (parts.length != 6) continue;
                String type = parts[0];
                String name = parts[2];
                int x = Integer.parseInt(parts[3]);
                int y = Integer.parseInt(parts[4]);
                int z = Integer.parseInt(parts[5]);
                String label = WAYPOINT_PREFIX + (type.equals("C") ? "Clan/" : "NPC/") + name;
                String symbol = type.equals("C") ? "C" : "N";
                Object color = enumValue(colorClass, type.equals("C") ? "GREEN" : "RED");
                Object waypoint = constructor.newInstance(x, y, z, label, symbol, color, normal, true);
                waypoints.add(waypoint);
                added++;
            }
            invokeOptional(waypointSet, "save");
            invokeOptional(worldManager, "save");
            invokeOptional(session, "save");
            return added;
        } catch (ClassNotFoundException exception) {
            if (!warnedAboutMissingXaero) warnedAboutMissingXaero = true;
            return -1;
        } catch (ReflectiveOperationException | LinkageError exception) {
            return -1;
        }
    }

    private static boolean isOurWaypoint(Object waypoint) {
        try {
            Class<?> type = waypoint.getClass();
            for (Field field : allFields(type)) {
                if (field.getType() != String.class) continue;
                field.setAccessible(true);
                Object value = field.get(waypoint);
                if (value instanceof String text && text.startsWith(WAYPOINT_PREFIX)) return true;
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return false;
    }

    private static Object invoke(Object target, String methodName) throws ReflectiveOperationException {
        Method method = target.getClass().getMethod(methodName);
        method.setAccessible(true);
        return method.invoke(target);
    }

    private static void invokeOptional(Object target, String methodName) {
        if (target == null) return;
        try {
            invoke(target, methodName);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    private static Field findField(Class<?> type, String fieldName) {
        for (Field field : allFields(type)) {
            if (field.getName().equals(fieldName)) return field;
        }
        return null;
    }

    private static List<Field> allFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) fields.add(field);
        }
        return fields;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Object enumValue(Class<?> type, String name) {
        return Enum.valueOf((Class<? extends Enum>) type.asSubclass(Enum.class), name);
    }
}
