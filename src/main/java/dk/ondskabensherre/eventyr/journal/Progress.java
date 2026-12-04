package dk.ondskabensherre.eventyr.journal;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.AdvancementDef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Bukkit;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * What one player has found so far, read from advancement progress and the comma-separated PDC sets other modules
 * write (eventyr:set_unique_*, set_fish_caught, set_fish_variants, set_meals_known), plus the journal's own records.
 * Built fresh for every open; {@link #signature()} keys the page cache.
 */
final class Progress {

    final Set<String> discoveries = new HashSet<>();
    final Set<String> bosses = new HashSet<>();
    final Set<String> structures = new HashSet<>();
    final Set<String> quests = new HashSet<>();
    final Set<String> secrets = new HashSet<>();
    final Set<String> fish = new HashSet<>();
    /** "species:variant". */
    final Set<String> variants = new HashSet<>();
    final Set<String> meals = new HashSet<>();
    final Set<String> worldBosses = new HashSet<>();
    final Set<String> advancements = new HashSet<>();
    /** Highest tier among the Eventyr gear the player carries. */
    int gearTier;
    boolean hasWaypoint;

    Progress() {}

    Progress(Player p, JournalData data) {
        discoveries.addAll(set(p, "unique_discoveries"));
        bosses.addAll(set(p, "unique_bosses"));
        structures.addAll(set(p, "unique_structures"));
        quests.addAll(set(p, "unique_quests"));
        fish.addAll(set(p, "fish_caught"));
        fish.addAll(set(p, "unique_fish"));
        variants.addAll(set(p, "fish_variants"));
        meals.addAll(set(p, "meals_known"));
        meals.addAll(set(p, "unique_meals"));
        worldBosses.addAll(set(p, "unique_worldbosses"));
        for (String v : variants) if (v.contains(":")) fish.add(v.substring(0, v.indexOf(':')));
        if (data != null) {
            structures.addAll(data.structures.keySet());
            secrets.addAll(data.secrets);
            hasWaypoint = !data.waypoints.isEmpty();
        }
        for (AdvancementDef a : Eventyr.get().content().advancements) {
            String c = a.criterion;
            Advancement adv = Bukkit.getAdvancement(Keys.key(a.key()));
            boolean done = adv != null && p.getAdvancementProgress(adv).isDone();
            if (!done) continue;
            advancements.add(a.key());
            if (c == null) continue;
            String id = c.substring(c.indexOf(':') + 1);
            if (c.startsWith("discover:")) discoveries.add(id);
            else if (c.startsWith("kill_boss:")) bosses.add(id);
            else if (c.startsWith("structure:")) structures.add(id);
            else if (c.startsWith("quest:")) quests.add(id);
            else if (c.startsWith("obtain:") && "laurits".equals(a.tab)) secrets.add(id);
        }
        for (ItemStack s : p.getInventory().getContents()) {
            ItemDef d = ItemModule.defOf(s);
            if (d == null) continue;
            gearTier = Math.max(gearTier, d.tier);
            if (("secret".equals(d.rarity) || "immortal".equals(d.rarity))) secrets.add(d.id);
        }
    }

    /** Changes whenever anything shown differently in the wiki changes. */
    String signature() {
        StringBuilder sb = new StringBuilder();
        for (Set<String> s : List.of(discoveries, bosses, structures, quests, secrets, fish, variants, meals, worldBosses))
            sb.append(new TreeSet<>(s).hashCode()).append('.').append(s.size()).append('|');
        return sb.append(gearTier).toString();
    }

    /** A comma-separated PDC set written by AdvancementModule.addUnique (or another module the same way). */
    static List<String> set(Player p, String name) {
        try {
            String raw = p.getPersistentDataContainer().getOrDefault(Keys.key("set_" + name), PersistentDataType.STRING, "");
            return raw.isEmpty() ? List.of() : List.of(raw.split(","));
        } catch (IllegalArgumentException e) {
            return List.of(); // stored with another type by someone else
        }
    }
}
