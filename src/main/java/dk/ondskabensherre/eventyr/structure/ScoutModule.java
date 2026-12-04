package dk.ondskabensherre.eventyr.structure;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.journal.JournalModule;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * /scout: buy the location of a structure or boss arena for emeralds. The nearest placed copy you were not sent to
 * before (in its own dimension) becomes a waypoint the locator bar points at. Prices grow with how deep into the game the place is.
 */
public final class ScoutModule implements Module {

    private static final TextColor GOLD = TextColor.color(0xE8C547);
    private static final TextColor MUTED = TextColor.color(0x9A90A8);

    /** One place you can scout: structure id, display name, dimension, price, boss name (or null). */
    private record Place(String id, String name, String dimension, int price, String boss, org.bukkit.NamespacedKey vanilla) {
        Place(String id, String name, String dimension, int price, String boss) { this(id, name, dimension, price, boss, null); }
    }

    private final Map<String, Place> places = new LinkedHashMap<>();
    private final Map<String, String> bossIds = new LinkedHashMap<>();

    private int price(Place place) {
        String boss = bossIds.get(place.id);
        return boss == null ? place.price : dk.ondskabensherre.eventyr.bounty.BossBountyLedger.scoutPrice(place.price,
                dk.ondskabensherre.eventyr.bounty.BossBounties.killed(boss));
    }

    @Override
    public void enable() {
        load();
        CommandHub.register(Commands.literal("scout")
                .executes(ctx -> { list(ctx.getSource().getSender()); return 1; })
                .then(Commands.argument("place", StringArgumentType.greedyString())
                        .suggests((ctx, b) -> { places.keySet().forEach(b::suggest); return b.buildFuture(); })
                        .executes(ctx -> {
                            if (ctx.getSource().getSender() instanceof Player p) buy(p, StringArgumentType.getString(ctx, "place"));
                            return 1;
                        })), "Buy the location of a structure or boss arena for emeralds");
    }

    @Override
    public void reload() {
        load();
    }

    private void load() {
        places.clear();
        bossIds.clear();
        Map<String, JsonObject> bosses = new LinkedHashMap<>();
        JsonElement b = Eventyr.get().content().raw("bosses");
        for (JsonElement e : array(b, "bosses")) {
            JsonObject o = e.getAsJsonObject();
            bosses.put(o.get("id").getAsString(), o);
        }
        for (JsonElement e : array(Eventyr.get().content().raw("structures"), "structures")) {
            JsonObject s = e.getAsJsonObject();
            String id = s.get("id").getAsString();
            String bossId = s.has("boss") && !s.get("boss").isJsonNull() ? s.get("boss").getAsString() : null;
            JsonObject boss = bossId == null ? null : bosses.get(bossId);
            if (boss != null && !dk.ondskabensherre.eventyr.boss.BossReserve.enabled(bossId,
                    !boss.has("enabled") || boss.get("enabled").getAsBoolean(), false)) continue;
            if (boss != null) bossIds.put(id, bossId);
            int tier = boss != null && boss.has("tier") ? boss.get("tier").getAsInt() : 0;
            String dim = s.has("dimension") ? s.get("dimension").getAsString() : "overworld";
            // ruins 4, Nether 8, End 16; boss arenas 8 + 5 per boss tier (up to 48)
            int price = boss != null ? 8 + 5 * tier : dim.equals("nether") ? 8 : dim.equals("end") ? 16 : 4;
            places.put(id, new Place(id, s.get("name").getAsString(), dim, price,
                    boss == null ? null : boss.get("name").getAsString()));
        }
        loadVanilla();
    }

    /** Owner 2026-11-04: /scout also finds every vanilla structure (ancient cities, trial chambers, ...). */
    private void loadVanilla() {
        for (org.bukkit.generator.structure.Structure st : org.bukkit.Registry.STRUCTURE) {
            org.bukkit.NamespacedKey key = org.bukkit.Registry.STRUCTURE.getKey(st);
            if (key == null || !org.bukkit.NamespacedKey.MINECRAFT.equals(key.getNamespace())) continue;
            String path = key.getKey();
            String dim = path.equals("fortress") || path.startsWith("bastion") || path.equals("nether_fossil")
                    || path.equals("ruined_portal_nether") ? "nether" : path.equals("end_city") ? "end" : "overworld";
            int price = switch (path) {
                case "ancient_city" -> 24;
                case "end_city" -> 20;
                case "stronghold", "mansion" -> 16;
                case "trial_chambers", "monument", "bastion_remnant" -> 12;
                case "fortress" -> 10;
                default -> 6;
            };
            String id = places.containsKey(path) ? "minecraft_" + path : path;
            StringBuilder name = new StringBuilder();
            for (String w : path.split("_")) if (!w.isEmpty()) name.append(name.length() == 0 ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            places.put(id, new Place(id, name.toString(), dim, price, null, key));
        }
    }

    /** Nearest copy of a vanilla structure, skipping ones this player was already sent to (up to 4 searches). */
    private static Location nextVanilla(Player p, Place pl, Location from) {
        org.bukkit.generator.structure.Structure st = org.bukkit.Registry.STRUCTURE.get(pl.vanilla);
        if (st == null) return null;
        String raw = p.getPersistentDataContainer().get(SEEN, org.bukkit.persistence.PersistentDataType.STRING);
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        if (raw != null && !raw.isEmpty()) seen.addAll(java.util.Arrays.asList(raw.split(";")));
        Location origin = from.clone(), first = null;
        org.bukkit.util.Vector away = from.getDirection().setY(0);
        if (away.lengthSquared() < 1e-4) away = new org.bukkit.util.Vector(1, 0, 0);
        away.normalize();
        for (int i = 0; i < 4; i++) {
            org.bukkit.util.StructureSearchResult r = origin.getWorld().locateNearestStructure(origin, st, 100, false);
            if (r == null) break;
            Location at = r.getLocation();
            if (first == null) first = at;
            String k = pl.id + ":" + at.getBlockX() + ":" + at.getBlockZ();
            if (!seen.contains(k)) {
                seen.add(k);
                p.getPersistentDataContainer().set(SEEN, org.bukkit.persistence.PersistentDataType.STRING, String.join(";", seen));
                return at;
            }
            origin = at.clone().add(away.clone().multiply(1200));
        }
        if (first != null) {   // every nearby copy shown already: start over
            seen.removeIf(k -> k.startsWith(pl.id + ":"));
            seen.add(pl.id + ":" + first.getBlockX() + ":" + first.getBlockZ());
            p.getPersistentDataContainer().set(SEEN, org.bukkit.persistence.PersistentDataType.STRING, String.join(";", seen));
        }
        return first;
    }

    private static Iterable<JsonElement> array(JsonElement root, String key) {
        if (root == null) return java.util.List.of();
        if (root.isJsonArray()) return root.getAsJsonArray();
        if (root.isJsonObject() && root.getAsJsonObject().has(key)) return root.getAsJsonObject().getAsJsonArray(key);
        return java.util.List.of();
    }

    private void list(org.bukkit.command.CommandSender s) {
        s.sendMessage(Component.text("Scout: pay emeralds to learn where a place is. Click one, or type /scout <name>, e.g. /scout leviathans maw.", GOLD));
        for (Place pl : places.values()) {
            Component line = Component.text("  " + price(pl) + " emeralds  ", NamedTextColor.GREEN)
                    .append(Component.text(pl.name, NamedTextColor.WHITE))
                    .append(Component.text(pl.boss != null ? "  (boss: " + pl.boss + ")" : "", TextColor.color(0xFF7A6A)))
                    .append(Component.text("  " + pl.dimension, MUTED))
                    .clickEvent(ClickEvent.runCommand("/scout " + pl.id))
                    .hoverEvent(HoverEvent.showText(Component.text("Buy the location of the nearest " + pl.name)));
            s.sendMessage(line);
        }
    }

    private void buy(Player p, String raw) {
        String want = norm(raw);
        Place pl = places.get(raw.trim().toLowerCase(Locale.ROOT));
        if (pl == null) {   // by name ("Leviathan's Maw", "leviathans maw") or by its boss ("Deepmaw")
            for (Place x : places.values()) {
                if (norm(x.name).equals(want) || norm(x.id).equals(want) || (x.boss != null && norm(x.boss).equals(want))) { pl = x; break; }
            }
        }
        if (pl == null) {   // a unique partial match ("tempest", "crucible")
            Place only = null;
            for (Place x : places.values()) {
                if (norm(x.name).contains(want) || (x.boss != null && norm(x.boss).contains(want))) {
                    if (only != null) { only = null; break; }
                    only = x;
                }
            }
            pl = only;
        }
        if (pl == null) { p.sendMessage(Component.text("No such place. Type /scout for the list.", NamedTextColor.RED)); return; }
        StructureModule sm = StructureModule.get();
        World w = world(pl.dimension);
        if (sm == null || w == null) { p.sendMessage(Component.text("Scouting is not available right now.", NamedTextColor.RED)); return; }
        Location from = p.getLocation().clone();
        if (from.getWorld() != w) { // compare in the target dimension's coordinates
            double scale = p.getWorld().getEnvironment() == World.Environment.NETHER ? 8 : w.getEnvironment() == World.Environment.NETHER ? 0.125 : 1;
            from = new Location(w, from.getX() * scale, 64, from.getZ() * scale);
        }
        String previousSeen = p.getPersistentDataContainer().get(SEEN, org.bukkit.persistence.PersistentDataType.STRING);
        Location at = pl.vanilla != null ? nextVanilla(p, pl, from) : nextUnseen(p, sm, pl.id, from);
        if (at == null) {
            p.sendMessage(Component.text("No " + pl.name + " has been found in the world yet. Explore further, or ask an admin to run /structure ensure.", NamedTextColor.RED));
            return;
        }
        int price = price(pl);
        if (!pay(p, price)) {
            if (previousSeen == null) p.getPersistentDataContainer().remove(SEEN);
            else p.getPersistentDataContainer().set(SEEN, org.bukkit.persistence.PersistentDataType.STRING, previousSeen);
            p.sendMessage(Component.text("You need " + price + " emeralds to scout " + pl.name + " (emerald blocks count as 9).", NamedTextColor.RED));
            return;
        }
        JournalModule jm = JournalModule.get();
        String saved = jm == null ? null : jm.addWaypoint(p, pl.name, at, "#7FD4FF");
        p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1f, 1f);
        p.sendMessage(Component.text("Scouted: " + pl.name + " at " + at.getBlockX() + ", " + at.getBlockZ()
                + " (" + pl.dimension + ")" + (saved != null ? ". Waypoint '" + saved + "' added; /wp track " + saved + " points the way." : "."), GOLD));
    }

    /** Player PDC: copies this player was already sent to, "id:x:z" joined by ';'. */
    private static final org.bukkit.NamespacedKey SEEN = dk.ondskabensherre.eventyr.Keys.key("scout_seen");

    /**
     * The nearest copy this player has not been sent to yet, so every /scout points somewhere new (owner 2026-11-03:
     * "scout changes area each time"); once all copies were shown, the list starts over. Recorded right away;
     * a failed payment forgets it again.
     */
    private static Location nextUnseen(Player p, StructureModule sm, String id, Location from) {
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        String raw = p.getPersistentDataContainer().get(SEEN, org.bukkit.persistence.PersistentDataType.STRING);
        if (raw != null && !raw.isEmpty()) seen.addAll(java.util.Arrays.asList(raw.split(";")));
        Location best = null, nearestAny = null;
        double bd = Double.MAX_VALUE, ad = Double.MAX_VALUE;
        for (Location c : sm.locations(id)) {
            if (c.getWorld() == null || !c.getWorld().equals(from.getWorld())) continue;
            double d = c.distanceSquared(from);
            if (d < ad) { ad = d; nearestAny = c; }
            if (!seen.contains(id + ":" + c.getBlockX() + ":" + c.getBlockZ()) && d < bd) { bd = d; best = c; }
        }
        if (best == null) {   // every copy shown already: start over for this place
            seen.removeIf(k -> k.startsWith(id + ":"));
            best = nearestAny;
        }
        if (best != null) {
            seen.add(id + ":" + best.getBlockX() + ":" + best.getBlockZ());
            p.getPersistentDataContainer().set(SEEN, org.bukkit.persistence.PersistentDataType.STRING, String.join(";", seen));
        }
        return best;
    }

    private static void forget(Player p, String id, Location at) {
        String raw = p.getPersistentDataContainer().get(SEEN, org.bukkit.persistence.PersistentDataType.STRING);
        if (raw == null) return;
        String key = id + ":" + at.getBlockX() + ":" + at.getBlockZ();
        java.util.List<String> keep = new java.util.ArrayList<>(java.util.Arrays.asList(raw.split(";")));
        keep.remove(key);
        p.getPersistentDataContainer().set(SEEN, org.bukkit.persistence.PersistentDataType.STRING, String.join(";", keep));
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Takes {@code price} emeralds, using emerald blocks (9 each) when loose emeralds run out; change is given back. */
    private static boolean pay(Player p, int price) {
        var inv = p.getInventory();
        int loose = 0, blocks = 0;
        for (ItemStack s : inv.getContents()) {
            if (s == null) continue;
            if (s.getType() == Material.EMERALD && !s.hasItemMeta()) loose += s.getAmount();
            if (s.getType() == Material.EMERALD_BLOCK && !s.hasItemMeta()) blocks += s.getAmount();
        }
        if (loose + blocks * 9 < price) return false;
        int fromLoose = Math.min(loose, price), rest = price - fromLoose;
        int useBlocks = (rest + 8) / 9, change = useBlocks * 9 - rest;
        if (fromLoose > 0) inv.removeItem(new ItemStack(Material.EMERALD, fromLoose));
        if (useBlocks > 0) inv.removeItem(new ItemStack(Material.EMERALD_BLOCK, useBlocks));
        if (change > 0) inv.addItem(new ItemStack(Material.EMERALD, change)).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
        return true;
    }

    private static World world(String dimension) {
        World.Environment env = switch (dimension) {
            case "nether" -> World.Environment.NETHER;
            case "end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
        for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == env) return w;
        return null;
    }
}
