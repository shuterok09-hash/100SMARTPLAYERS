package dev.shuterok.smartplayers.client;

import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

public final class XaeroWaypointCompat {
    private static final String PREFIX = "100SP_MAP_V1:";
    private static final String WAYPOINT_PREFIX = "100SP/";

    private XaeroWaypointCompat() {
    }

    public static void onSystemChat(ClientChatReceivedEvent.System event) {
        String message = event.getMessage().getString();
        if (!message.startsWith(PREFIX)) return;
        event.setCanceled(true);
        String encoded = message.substring(PREFIX.length()).trim();
        try {
            String payload = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            sync(payload);
        } catch (RuntimeException ignored) {
            // The marker transport is optional; malformed data must never interrupt the client.
        }
    }

    private static int sync(String payload) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return -1;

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

            Class<?> waypointClass = Class.forName("xaero.common.minimap.waypoints.Waypoint");
            Class<?> colorClass = Class.forName("xaero.hud.minimap.waypoint.WaypointColor");
            Class<?> purposeClass = Class.forName("xaero.hud.minimap.waypoint.WaypointPurpose");
            Constructor<?> constructor = waypointClass.getConstructor(
                    int.class, int.class, int.class, String.class, String.class,
                    colorClass, purposeClass, boolean.class
            );
            Method add = waypointSet.getClass().getMethod("add", waypointClass);
            Method remove = waypointSet.getClass().getMethod("remove", waypointClass);
            Method getWaypoints = waypointSet.getClass().getMethod("getWaypoints");
            Method getName = waypointClass.getMethod("getName");

            Object stored = getWaypoints.invoke(waypointSet);
            if (!(stored instanceof Iterable<?> iterable)) return -1;

            // Remove only markers owned by this mod; do not touch player-created Xaero points.
            List<Object> obsolete = new ArrayList<>();
            for (Object waypoint : iterable) {
                Object name = getName.invoke(waypoint);
                if (name instanceof String text && text.startsWith(WAYPOINT_PREFIX)) {
                    obsolete.add(waypoint);
                }
            }
            for (Object waypoint : obsolete) remove.invoke(waypointSet, waypoint);

            Object normal = enumValue(purposeClass, "NORMAL");
            int added = 0;
            for (String row : payload.split("\\R")) {
                String[] parts = row.split("\\t", -1);
                if (parts.length != 6) continue;
                String type = parts[0];
                if (!type.equals("C") && !type.equals("N")) continue;

                String name = parts[2];
                int x = Integer.parseInt(parts[3]);
                int y = Integer.parseInt(parts[4]);
                int z = Integer.parseInt(parts[5]);
                String label = WAYPOINT_PREFIX + (type.equals("C") ? "Clan/" : "NPC/") + name;
                String symbol = type.equals("C") ? "C" : "N";
                Object color = enumValue(colorClass, type.equals("C") ? "GREEN" : "RED");
                Object waypoint = constructor.newInstance(x, y, z, label, symbol, color, normal, false);
                add.invoke(waypointSet, waypoint);
                added++;
            }
            // Xaero persists waypoint sets with its normal world/session save lifecycle.
            return added;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            return -1;
        }
    }

    private static Object invoke(Object target, String methodName) throws ReflectiveOperationException {
        Method method = target.getClass().getMethod(methodName);
        method.setAccessible(true);
        return method.invoke(target);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Object enumValue(Class<?> type, String name) {
        return Enum.valueOf((Class<? extends Enum>) type.asSubclass(Enum.class), name);
    }
}
