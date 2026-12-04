package dk.ondskabensherre.eventyr.loot;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseLootEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Chest;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Content loot tables (content/loot_tables.json). {@link #fill} stocks structure chests; tables with
 * {@code vanilla_tables} also roll into those vanilla chests and vault rewards. Secret items never roll, and a mythic
 * only rolls while it is unclaimed.
 */
public final class LootModule implements Module, Listener {

    /** Chest PDC: the loot table whose mythics this chest may still give, rolled once for its first opener. */
    public static final NamespacedKey MYTHIC_POOL = Keys.key("mythic_pool");
    /** Set on a hoard chest once its single mythic roll has happened, so an old chest is never rolled twice. */
    public static final NamespacedKey MYTHIC_ROLLED = Keys.key("mythic_rolled");

    private volatile Map<String, LootTableDef> tables = Map.of();
    private volatile Map<String, List<LootTableDef>> injections = Map.of();

    public static LootModule get() {
        return Eventyr.get().module(LootModule.class);
    }

    @Override
    public void enable() {
        index();
    }

    @Override
    public void reload() {
        index();
    }

    private void index() {
        Map<String, LootTableDef> t = new LinkedHashMap<>();
        Map<String, List<LootTableDef>> inj = new HashMap<>();
        for (LootTableDef d : Eventyr.get().content().parse("loot_tables", LootTableDef.class)) {
            if (d.id == null) continue;
            t.put(d.id, d);
            if (d.vanilla_tables != null) for (String v : d.vanilla_tables) inj.computeIfAbsent(v, k -> new ArrayList<>()).add(d);
        }
        tables = t;
        injections = inj;
    }

    public boolean has(String tableId) {
        return tables.containsKey(tableId);
    }

    /** Rolls a table and scatters the result over random empty slots of {@code inv} (like vanilla chests). */
    public void fill(Inventory inv, String tableId, Random random) {
        List<ItemStack> loot = roll(tableId, random);
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s == null || s.isEmpty()) free.add(i);
        }
        Collections.shuffle(free, random);
        int next = 0;
        for (ItemStack s : loot) {
            if (next < free.size()) inv.setItem(free.get(next++), s);
            else inv.addItem(s);
        }
    }

    /** Rolls a table: [min,max] rolls, each a weighted pick, amounts within the entry's [min,max]. */
    public List<ItemStack> roll(String tableId, Random random) {
        LootTableDef t = tables.get(tableId);
        List<ItemStack> out = new ArrayList<>();
        if (t == null || t.entries.isEmpty()) return out;
        List<LootTableDef.Entry> pool = new ArrayList<>();
        int total = 0;
        for (LootTableDef.Entry e : t.entries) {
            if (e.weight <= 0 || !eligible(e.item)) continue;
            pool.add(e);
            total += e.weight;
        }
        if (total <= 0) return out;
        int lo = t.rolls != null && t.rolls.length > 0 ? t.rolls[0] : 1;
        int hi = t.rolls != null && t.rolls.length > 1 ? t.rolls[1] : lo;
        int rolls = lo + (hi > lo ? random.nextInt(hi - lo + 1) : 0);
        ItemModule items = ItemModule.get();
        for (int i = 0; i < rolls; i++) {
            int pick = random.nextInt(total);
            for (LootTableDef.Entry e : pool) {
                pick -= e.weight;
                if (pick >= 0) continue;
                int n = e.min + (e.max > e.min ? random.nextInt(e.max - e.min + 1) : 0);
                if (n > 0 && items != null) {
                    ItemStack s = items.resolve(e.item, n);
                    if (s != null) {
                        BossLoot.armor(s, t.armor_tier);
                        // Chance is for this whole fill, not its individual weighted roll.
                        RareFinds.mark(s,RareFinds.chance(e.weight,total,lo,hi));
                        out.addAll(split(s, n));
                    }
                }
                break;
            }
        }
        return out;
    }

    private static List<ItemStack> split(ItemStack s, int n) {
        List<ItemStack> out = new ArrayList<>();
        int max = Math.max(1, s.getMaxStackSize());
        while (n > 0) {
            ItemStack c = s.clone();
            c.setAmount(Math.min(max, n));
            out.add(c);
            n -= c.getAmount();
            if (max == 1 && out.size() >= 8) break;
        }
        return out;
    }

    private static boolean eligible(String ref) {
        if (!LootPolicy.allows(ref)) return false;
        if (!ref.startsWith("eventyr:")) return true;
        String id = ref.substring(8);
        ItemDef d = Eventyr.get().content().items.get(id);
        if (d == null) return Eventyr.get().content().materials.containsKey(id);
        if ("secret".equals(d.rarity) || d.isAscended()) return false;
        return !d.isMythic();   // mythics are rolled once per chest for its first opener (see onChestOpen)
    }

    // ------------------------------------------------------------------ mythics: one roll for a chest's first opener

    /** True if the table lists a mythic, so its chests get a {@link #MYTHIC_POOL} mark. */
    public boolean hasMythics(String tableId) {
        LootTableDef t = tables.get(tableId);
        if (t == null) return false;
        for (LootTableDef.Entry e : t.entries) if (mythicId(e.item) != null) return true;
        return false;
    }

    private static String mythicId(String ref) {
        if (ref == null || !ref.startsWith("eventyr:")) return null;
        ItemDef d = Eventyr.get().content().items.get(ref.substring(8));
        return d != null && d.isMythic() ? d.id : null;
    }

    private static double mythicChance(Player p, String mythic) {
        var cfg = Eventyr.get().getConfig();
        if (dk.ondskabensherre.eventyr.admin.OwnerControl.member(p, "mythics.chest_favored", List.of("gabbycph2018")))
            return dk.ondskabensherre.eventyr.admin.OwnerControl.number("mythicroll");
        return MythicDropRates.chance(mythic, cfg.getDouble("mythics.chest_chance", 0.05));
    }

    @EventHandler(ignoreCancelled = true)
    public void onChestOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p)) return;
        Object holder = e.getInventory().getHolder(false);
        Chest c = holder instanceof Chest chest ? chest : holder instanceof org.bukkit.block.DoubleChest pair
                ? pair.getLeftSide() instanceof Chest left && (left.getPersistentDataContainer().has(MYTHIC_POOL)
                        || left.getPersistentDataContainer().has(MYTHIC_ROLLED)) ? left
                : pair.getRightSide() instanceof Chest right ? right : null : null;
        if (c == null) return;
        var pdc = c.getPersistentDataContainer();
        String table = pdc.get(MYTHIC_POOL, PersistentDataType.STRING);
        if (table == null && !pdc.has(MYTHIC_ROLLED)) {
            // a hoard chest filled before the per-opener roll existed: it gets its one roll now
            var sm = dk.ondskabensherre.eventyr.structure.StructureModule.get();
            table = sm == null ? null : sm.hoardTableAt(c.getBlock());
        }
        if (table == null || pdc.has(MYTHIC_ROLLED) || e.getInventory().firstEmpty() < 0) return;
        pdc.remove(MYTHIC_POOL);
        pdc.set(MYTHIC_ROLLED, PersistentDataType.BYTE, (byte) 1);
        c.update();
        LootTableDef t = tables.get(table);
        if (t == null) return;
        List<String> open = new ArrayList<>();
        for (LootTableDef.Entry en : t.entries) {
            String id = mythicId(en.item);
            if (id != null && Mythics.isAvailable(id)) open.add(id);
        }
        if (open.isEmpty() || ItemModule.get() == null) return;
        String winner = open.get(ThreadLocalRandom.current().nextInt(open.size()));
        if (ThreadLocalRandom.current().nextDouble() >= mythicChance(p, winner)) return;
        ItemStack s = ItemModule.get().create(winner, 1);
        if (s != null) e.getInventory().addItem(s);
    }

    // ------------------------------------------------------------------ vanilla injection

    @EventHandler(ignoreCancelled = true)
    public void onLootGenerate(LootGenerateEvent e) {
        if (e.getLootTable() == null) return;
        List<LootTableDef> extra = injections.get(e.getLootTable().getKey().toString());
        if (extra == null) return;
        Random r = ThreadLocalRandom.current();
        for (LootTableDef t : extra) e.getLoot().addAll(roll(t.id, r));
    }

    @EventHandler(ignoreCancelled = true)
    public void onVault(BlockDispenseLootEvent e) {
        if (e.getLootTable() == null) return;
        List<LootTableDef> extra = injections.get(e.getLootTable().getKey().toString());
        if (extra == null) return;
        Random r = ThreadLocalRandom.current();
        List<ItemStack> loot = new ArrayList<>(e.getDispensedLoot());
        // vaults eject one reward per player: add a single roll instead of a whole chest's worth
        for (LootTableDef t : extra) {
            List<ItemStack> roll = roll(t.id, r);
            if (!roll.isEmpty()) loot.add(roll.get(r.nextInt(roll.size())));
        }
        e.setDispensedLoot(loot);
    }
}
