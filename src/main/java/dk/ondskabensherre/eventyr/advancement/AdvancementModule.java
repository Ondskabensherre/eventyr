package dk.ondskabensherre.eventyr.advancement;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AdvancementDef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Awards the advancements from content/advancements.json (datapack eventyr:&lt;tab&gt;/&lt;id&gt;, impossible trigger).
 *
 * Other modules report what happened through the static helpers:
 * <pre>
 *   AdvancementModule.event(player, "heliarch_fire");         // criterion event:heliarch_fire
 *   AdvancementModule.criterion(player, "kill_boss:nyxareth"); // any exact criterion
 *   AdvancementModule.discover(player, "mimic");               // discover:mimic (+ unique_discoveries stat)
 *   AdvancementModule.addStat(player, "abilities_used", 1);    // stat:abilities_used:N
 *   AdvancementModule.addUnique(player, "unique_bosses", "nyxareth"); // counts distinct keys
 * </pre>
 * obtain:&lt;item&gt; and tier:&lt;n&gt; are checked automatically on pickup, craft and join (and via {@link #checkInventory}).
 */
public final class AdvancementModule implements Module, Listener {

    private final Map<String, List<AdvancementDef>> byCriterion = new HashMap<>();
    private final Map<String, List<AdvancementDef>> statThresholds = new HashMap<>();

    public static AdvancementModule get() {
        return Eventyr.get().module(AdvancementModule.class);
    }

    @Override
    public void enable() {
        index();
        AbilityModule abilities = AbilityModule.get();
        if (abilities != null) abilities.onUse(ctx -> {
            if (ctx.player() == null) return;
            addStat(ctx.player(), "abilities_used", 1);
            if (ctx.ability().id.startsWith("sig:")) {
                addStat(ctx.player(), "signatures_used", 1);
                addUnique(ctx.player(), "unique_signatures", ctx.ability().id.substring(4));
            }
        });
    }

    @Override
    public void reload() {
        index();
    }

    private void index() {
        byCriterion.clear();
        statThresholds.clear();
        for (AdvancementDef a : Eventyr.get().content().advancements) {
            if (a.criterion.startsWith("stat:")) {
                String name = a.criterion.substring(5, a.criterion.lastIndexOf(':'));
                statThresholds.computeIfAbsent(name, k -> new ArrayList<>()).add(a);
            } else {
                byCriterion.computeIfAbsent(a.criterion, k -> new ArrayList<>()).add(a);
            }
        }
    }

    // ------------------------------------------------------------------ static API

    public static void event(Player p, String name) {
        criterion(p, "event:" + name);
    }

    public static void discover(Player p, String discoveryId) {
        criterion(p, "discover:" + discoveryId);
        addUnique(p, "unique_discoveries", discoveryId);
    }

    public static void criterion(Player p, String criterion) {
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)) return;
        AdvancementModule m = get();
        if (m == null || p == null) return;
        for (AdvancementDef a : m.byCriterion.getOrDefault(criterion, List.of())) award(p, a);
    }

    /** Adds to a named counter stored on the player and awards stat:&lt;name&gt;:&lt;n&gt; advancements it reaches. */
    public static void addStat(Player p, String name, int delta) {
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)) return;
        AdvancementModule m = get();
        if (m == null || p == null) return;
        NamespacedKey key = Keys.key("stat_" + name);
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        int value = pdc.getOrDefault(key, PersistentDataType.INTEGER, 0) + delta;
        pdc.set(key, PersistentDataType.INTEGER, value);
        m.checkStat(p, name, value);
    }

    public static int stat(Player p, String name) {
        return p.getPersistentDataContainer().getOrDefault(Keys.key("stat_" + name), PersistentDataType.INTEGER, 0);
    }

    /** Records {@code key} in a named set on the player; the stat is the number of distinct keys. */
    public static void addUnique(Player p, String name, String key) {
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)) return;
        AdvancementModule m = get();
        if (m == null || p == null) return;
        NamespacedKey k = Keys.key("set_" + name);
        String raw = p.getPersistentDataContainer().getOrDefault(k, PersistentDataType.STRING, "");
        Set<String> set = new HashSet<>(raw.isEmpty() ? List.of() : List.of(raw.split(",")));
        if (!set.add(key)) return;
        p.getPersistentDataContainer().set(k, PersistentDataType.STRING, String.join(",", set));
        m.checkStat(p, name, set.size());
    }

    public static boolean has(Player p, String advancementId) {
        AdvancementModule m = get();
        if (m == null) return false;
        for (AdvancementDef a : Eventyr.get().content().advancements) {
            if (a.id.equals(advancementId)) {
                Advancement adv = Bukkit.getAdvancement(Keys.key(a.key()));
                return adv != null && p.getAdvancementProgress(adv).isDone();
            }
        }
        return false;
    }

    private void checkStat(Player p, String name, int value) {
        for (AdvancementDef a : statThresholds.getOrDefault(name, List.of())) {
            int need = Integer.parseInt(a.criterion.substring(a.criterion.lastIndexOf(':') + 1));
            if (value >= need) award(p, a);
        }
    }

    private static void award(Player p, AdvancementDef a) {
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)) return;
        Advancement adv = Bukkit.getAdvancement(Keys.key(a.key()));
        if (adv == null) return;
        AdvancementProgress progress = p.getAdvancementProgress(adv);
        if (progress.isDone()) return;
        for (String c : progress.getRemainingCriteria()) progress.awardCriteria(c);
    }

    // ------------------------------------------------------------------ automatic: obtain / tier

    /** Awards obtain:&lt;id&gt;, tier:&lt;n&gt; and collection stats for everything the player carries. */
    public void checkInventory(Player p) {
        Set<Integer> tiers = new HashSet<>();
        for (ItemStack s : p.getInventory().getContents()) {
            String id = ItemModule.idOf(s);
            if (id == null) continue;
            obtained(p, id);
            ItemDef d = Eventyr.get().content().items.get(id);
            if (d != null) tiers.add(d.tier);
        }
        if (tiers.size() >= 9) event(p, "all_tiers_held");
    }

    private void obtained(Player p, String id) {
        criterion(p, "obtain:" + id);
        ItemDef d = Eventyr.get().content().items.get(id);
        if (d == null) return;
        criterion(p, "tier:" + d.tier);
        if ("Laurits".equals(d.credit)) addUnique(p, "laurits_weapons", id);
        if (d.isMythic()) event(p, "mythic_seen");
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        String id = ItemModule.idOf(e.getItem().getItemStack());
        if (id != null) obtained(p, id);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onCraft(CraftItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        String id = ItemModule.idOf(e.getRecipe().getResult());
        if (id != null) obtained(p, id);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        event(e.getPlayer(), "join");
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.advancement.AdvancementModule").runTaskLater(Eventyr.get(), () -> checkInventory(e.getPlayer()), 40L);
    }
}
