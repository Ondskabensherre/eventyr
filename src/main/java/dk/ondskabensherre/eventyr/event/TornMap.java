package dk.ondskabensherre.eventyr.event;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.AdvancementDef;
import dk.ondskabensherre.eventyr.content.Content;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.MapDecorations;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCursor;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The Lost Duelist's reward: a filled map with a red X on the nearest structure that starts a quest the player has
 * not finished. Structure positions come from StructureModule (reflective {@code nearest/locate(String, Location)});
 * without it the map still names the place and the quest.
 */
final class TornMap {
    private TornMap() {}

    private static final TextColor PARCHMENT = TextColor.color(0xE3C98F);
    private static final TextColor INK = TextColor.color(0x9A8A6A);

    record Target(String structureId, String structureName, String questName, String dimension, Location at) {}

    static ItemStack create(Player p) {
        Target t = find(p);
        ItemStack map = new ItemStack(Material.FILLED_MAP);
        List<Component> lore = new ArrayList<>();
        lore.add(text("A corner of a map, torn from a duelist's journal.", INK));
        if (t == null) {
            lore.add(text("Whatever it marked, you have already found.", INK));
        } else {
            lore.add(text("It marks: " + t.structureName(), PARCHMENT));
            lore.add(text("Where \"" + t.questName() + "\" begins.", INK));
            if (t.at() == null) lore.add(text("The ink is smudged; the place is out there somewhere.", INK));
        }
        map.editMeta(MapMeta.class, meta -> {
            meta.displayName(text("Torn Map", PARCHMENT));
            meta.lore(lore);
            if (t != null && t.at() != null) {
                MapView view = Bukkit.createMap(t.at().getWorld());
                view.setCenterX(t.at().getBlockX());
                view.setCenterZ(t.at().getBlockZ());
                view.setScale(MapView.Scale.FAR);
                view.setTrackingPosition(true);
                view.setUnlimitedTracking(true);
                meta.setMapView(view);
            }
            meta.getPersistentDataContainer().set(Keys.key("torn_map"), PersistentDataType.STRING, t == null ? "" : t.structureId());
        });
        if (t != null && t.at() != null) {
            map.setData(DataComponentTypes.MAP_DECORATIONS, MapDecorations.mapDecorations(Map.of("eventyr_torn_map",
                    MapDecorations.decorationEntry(MapCursor.Type.RED_X, t.at().getBlockX(), t.at().getBlockZ(), 180f))));
        }
        return map;
    }

    private static Component text(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    /** Nearest located quest structure (preferring the player's dimension), else any unfinished one. */
    private static Target find(Player p) {
        Content content = Eventyr.get().content();
        Map<String, String> questNames = new java.util.HashMap<>();
        JsonElement quests = content.raw("quests");
        if (quests != null && quests.isJsonArray()) {
            for (JsonElement q : quests.getAsJsonArray()) {
                JsonObject o = q.getAsJsonObject();
                questNames.put(o.get("id").getAsString(), o.has("name") ? o.get("name").getAsString() : o.get("id").getAsString());
            }
        }
        JsonElement structures = content.raw("structures");
        if (structures == null || !structures.isJsonArray()) return null;
        Target best = null, fallback = null;
        double bestD = Double.MAX_VALUE;
        String dim = switch (p.getWorld().getEnvironment()) {
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> "overworld";
        };
        for (JsonElement el : structures.getAsJsonArray()) {
            JsonObject s = el.getAsJsonObject();
            JsonElement q = s.get("quest_lectern");
            if (q == null || q.isJsonNull()) continue;
            String quest = q.getAsString();
            if (questDone(p, quest)) continue;
            String id = s.get("id").getAsString();
            String name = s.has("name") ? s.get("name").getAsString() : id;
            Location at = locate(id, p.getLocation());
            Target t = new Target(id, name, questNames.getOrDefault(quest, quest), str(s, "dimension"), at);
            if (at != null) {
                double d = at.getWorld().equals(p.getWorld()) ? at.distanceSquared(p.getLocation()) : 1e15;
                if (d < bestD) { bestD = d; best = t; }
            } else if (fallback == null || (dim.equals(t.dimension()) && !dim.equals(fallback.dimension()))) {
                fallback = t;
            }
        }
        return best != null ? best : fallback;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    private static boolean questDone(Player p, String quest) {
        for (AdvancementDef a : Eventyr.get().content().advancements) {
            if (("quest:" + quest).equals(a.criterion)) return AdvancementModule.has(p, a.id);
        }
        return false;
    }

    /** Asks StructureModule where the nearest placed copy of a structure is. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Location locate(String structureId, Location from) {
        try {
            Class cls = Class.forName("dk.ondskabensherre.eventyr.structure.StructureModule");
            for (String name : new String[]{"nearest", "locate", "nearestPlaced", "find"}) {
                Method m;
                try {
                    m = cls.getMethod(name, String.class, Location.class);
                } catch (NoSuchMethodException e) {
                    continue;
                }
                if (!Location.class.isAssignableFrom(m.getReturnType())) continue;
                Object target = Modifier.isStatic(m.getModifiers()) ? null : Eventyr.get().module(cls);
                if (target == null && !Modifier.isStatic(m.getModifiers())) return null;
                return (Location) m.invoke(target, structureId, from);
            }
        } catch (ClassNotFoundException e) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Eventyr.get().getLogger().warning("StructureModule lookup failed for " + structureId + ": " + e);
        }
        return null;
    }
}
