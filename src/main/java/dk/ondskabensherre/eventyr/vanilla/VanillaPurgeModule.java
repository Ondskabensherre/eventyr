package dk.ondskabensherre.eventyr.vanilla;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PiglinBarterEvent;
import org.bukkit.event.entity.VillagerAcquireTradeEvent;
import org.bukkit.event.entity.VillagerCareerChangeEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.Recipe;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Takes vanilla weapons, tools and armor out of the game: their recipes (netherite upgrades included) are removed and
 * every place they can still appear — mob equipment and drops, loot chests, trades, bartering, hero gifts, fishing, item
 * entities, inventories — swaps them for the same-tier Eventyr item. Also applies content/replacements.json
 * (extra mob drops, chest additions, gifts and trades). Shields, elytra, rods, flint and steel, shears and brushes stay.
 * Piglins treat Iron-tier Eventyr armor like gold armor.
 */
public final class VanillaPurgeModule implements Module, Listener {

    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD,
            EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    /** Entities that share the zombie rule ("also husks and zombie villagers"). */
    private static final Map<String, String> ALIASES = Map.of("minecraft:zombie_villager", "minecraft:zombie",
            "minecraft:husk", "minecraft:zombie");

    private volatile Map<String, ReplacementDef> rules = Map.of();

    @Override
    public void enable() {
        index();
        purgeRecipes();
    }

    @Override
    public void reload() {
        index();
        purgeRecipes();
    }

    private void index() {
        Gear.index();
        Map<String, ReplacementDef> m = new HashMap<>();
        for (ReplacementDef r : Eventyr.get().content().parse("replacements", ReplacementDef.class)) {
            if (r.source != null) m.put(r.source, r);
        }
        rules = m;
    }

    // ------------------------------------------------------------------ recipes

    /** Removes every vanilla recipe whose result is removed gear. Called again after /minecraft:reload. */
    private void purgeRecipes() {
        List<NamespacedKey> keys = new ArrayList<>();
        for (Iterator<Recipe> it = Bukkit.recipeIterator(); it.hasNext(); ) {
            Recipe r = it.next();
            if (!(r instanceof Keyed k) || Keys.NS.equals(k.getKey().getNamespace())) continue;
            ItemStack result = r.getResult();
            if (result != null && Gear.isGearType(result.getType())) keys.add(k.getKey());
        }
        if (keys.isEmpty()) return;
        Bukkit.removeRecipes(keys);
        Eventyr.get().getLogger().info("Removed " + keys.size() + " vanilla gear recipes");
    }

    @EventHandler
    public void onResourcesReloaded(ServerResourcesReloadedEvent e) {
        purgeRecipes();
    }

    // ------------------------------------------------------------------ helpers

    private static void scrub(Inventory inv) {
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (Gear.isVanillaGear(contents[i])) inv.setItem(i, Gear.equivalent(contents[i]));
        }
    }

    private static void scrub(List<ItemStack> list) {
        for (ListIterator<ItemStack> it = list.listIterator(); it.hasNext(); ) {
            ItemStack s = it.next();
            if (!Gear.isVanillaGear(s)) continue;
            ItemStack eq = Gear.equivalent(s);
            if (eq == null) it.remove();
            else it.set(eq);
        }
    }

    private static List<ItemStack> roll(ReplacementDef r) {
        List<ItemStack> out = new ArrayList<>();
        ItemModule items = ItemModule.get();
        if (r == null || items == null) return out;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (ReplacementDef.Give g : r.gives) {
            if (rnd.nextDouble() >= g.chance) continue;
            ItemStack s = items.resolve(g.item, g.min + (g.max > g.min ? rnd.nextInt(g.max - g.min + 1) : 0));
            if (s != null) out.add(s);
        }
        return out;
    }

    /** Weighted pick (chance used as weight) among gives; null if there are none. */
    private static ReplacementDef.Give pick(List<ReplacementDef.Give> gives) {
        double total = 0;
        for (ReplacementDef.Give g : gives) total += Math.max(0, g.chance);
        if (total <= 0) return gives.isEmpty() ? null : gives.getFirst();
        double x = ThreadLocalRandom.current().nextDouble(total);
        for (ReplacementDef.Give g : gives) {
            x -= Math.max(0, g.chance);
            if (x < 0) return g;
        }
        return gives.getLast();
    }

    private static boolean playing(HumanEntity p) {
        return p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR;
    }

    // ------------------------------------------------------------------ mobs

    /** Ranged mobs keep a working bow/crossbow (an Eventyr one that never drops); everything else is stripped. */
    private static void strip(Mob mob) {
        EntityEquipment eq = mob.getEquipment();
        for (EquipmentSlot slot : SLOTS) {
            ItemStack s = eq.getItem(slot);
            if (!Gear.isVanillaGear(s)) continue;
            String type = Gear.type(s.getType());
            boolean ranged = slot == EquipmentSlot.HAND && ("bow".equals(type) || "crossbow".equals(type));
            ItemStack rep = ranged ? Gear.equivalent(s) : null;
            eq.setItem(slot, rep);
            eq.setDropChance(slot, 0f);
        }
    }

    private static boolean hasGear(Mob mob) {
        EntityEquipment eq = mob.getEquipment();
        for (EquipmentSlot slot : SLOTS) if (Gear.isVanillaGear(eq.getItem(slot))) return true;
        return false;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getEntity() instanceof Mob mob) strip(mob);
    }

    /** Entities placed by world generation or loaded from old chunks. */
    @EventHandler
    public void onAdd(EntityAddToWorldEvent e) {
        if (!(e.getEntity() instanceof Mob mob) || !hasGear(mob)) return;
        mob.getScheduler().run(Eventyr.get(), dk.ondskabensherre.eventyr.Perf.entity("dk.ondskabensherre.eventyr.vanilla.VanillaPurgeModule", t -> strip(mob)), null);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        // a player's drops are their inventory: the corpse module would keep a converted copy next to the original
        if (dead instanceof Player) return;
        scrub(e.getDrops());
        if (dead.getKiller() == null) return;
        if (dead.getPersistentDataContainer().has(Keys.MOB_ID, PersistentDataType.STRING)) return;
        String key = dead.getType().getKey().toString();
        e.getDrops().addAll(roll(rules.get(key)));
        String alias = ALIASES.get(key);
        if (alias != null) e.getDrops().addAll(roll(rules.get(alias)));
    }

    /**
     * Gold armor is gone, so piglins accept Iron-tier (or better) Eventyr armor instead (vanilla gold maps to that tier):
     * wearing any such piece keeps them neutral unless the player attacks.
     */
    @EventHandler(ignoreCancelled = true)
    public void onPiglinTarget(EntityTargetLivingEntityEvent e) {
        if (e.getEntityType() != EntityType.PIGLIN || !(e.getTarget() instanceof Player p)) return;
        if (e.getReason() != EntityTargetEvent.TargetReason.CLOSEST_PLAYER) return;
        for (ItemStack s : p.getInventory().getArmorContents()) {
            ItemDef d = ItemModule.defOf(s);
            if (d != null && d.isArmor() && d.tier >= 2) {
                e.setCancelled(true);
                return;
            }
        }
    }

    // ------------------------------------------------------------------ loot, bartering, fishing, item entities

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onLoot(LootGenerateEvent e) {
        List<ItemStack> loot = new ArrayList<>(e.getLoot());
        scrub(loot);
        if (e.getLootTable() != null) loot.addAll(roll(rules.get(e.getLootTable().getKey().toString())));
        e.setLoot(loot);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBarter(PiglinBarterEvent e) {
        scrub(e.getOutcome());
        e.getOutcome().addAll(roll(rules.get("minecraft:gameplay/piglin_bartering")));
    }

    /** FishingModule owns catches; this only converts vanilla gear that still slips through. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH || !(e.getCaught() instanceof Item item)) return;
        ItemStack s = item.getItemStack();
        if (!Gear.isVanillaGear(s)) return;
        ItemStack eq = Gear.equivalent(s);
        if (eq == null) item.remove();
        else item.setItemStack(eq);
    }

    /** Safety net for every dropped gear item; also turns Hero of the Village gifts into the content gifts. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onItemSpawn(ItemSpawnEvent e) {
        Item item = e.getEntity();
        ItemStack s = item.getItemStack();
        if (!Gear.isVanillaGear(s)) return;
        ItemStack gift = heroGift(item);
        ItemStack eq = gift != null ? gift : Gear.equivalent(s);
        if (eq == null) e.setCancelled(true);
        else item.setItemStack(eq);
    }

    private ItemStack heroGift(Item item) {
        for (var ent : item.getNearbyEntities(2.5, 2.5, 2.5)) {
            if (!(ent instanceof Villager v)) continue;
            String prof = v.getProfession().key().value();
            ReplacementDef r = rules.get("minecraft:gameplay/hero_of_the_village/" + prof + "_gift");
            if (r == null || r.gives.isEmpty()) continue;
            boolean hero = false;
            for (Player p : v.getLocation().getNearbyPlayers(12)) {
                if (p.hasPotionEffect(PotionEffectType.HERO_OF_THE_VILLAGE)) { hero = true; break; }
            }
            if (!hero) continue;
            ReplacementDef.Give g = pick(r.gives);
            ItemModule items = ItemModule.get();
            return g == null || items == null ? null : items.resolve(g.item, 1);
        }
        return null;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onPickup(EntityPickupItemEvent e) {
        ItemStack s = e.getItem().getItemStack();
        if (!Gear.isVanillaGear(s)) return;
        if (e.getEntity() instanceof Player p && !playing(p)) return;
        ItemStack eq = Gear.equivalent(s);
        if (eq == null) {
            e.setCancelled(true);
            e.getItem().remove();
        } else {
            e.getItem().setItemStack(eq);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (!playing(e.getPlayer())) return;
        scrub(e.getView().getTopInventory());
        scrub(e.getPlayer().getInventory());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (playing(e.getPlayer())) scrub(e.getPlayer().getInventory());
    }

    // ------------------------------------------------------------------ villagers

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onTrade(VillagerAcquireTradeEvent e) {
        MerchantRecipe fixed = fix(e.getEntity(), e.getRecipe());
        if (fixed == null) e.setCancelled(true);
        else if (fixed != e.getRecipe()) e.setRecipe(fixed);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCareer(VillagerCareerChangeEvent e) {
        Villager v = e.getEntity();
        v.getScheduler().runDelayed(Eventyr.get(), dk.ondskabensherre.eventyr.Perf.entity("dk.ondskabensherre.eventyr.vanilla.VanillaPurgeModule", t -> scrubTrades(v)), null, 2L);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (e.getRightClicked() instanceof AbstractVillager v) scrubTrades(v);
    }

    private void scrubTrades(AbstractVillager v) {
        List<MerchantRecipe> list = v.getRecipes();
        boolean changed = false;
        List<MerchantRecipe> out = new ArrayList<>(list.size());
        for (MerchantRecipe r : list) {
            MerchantRecipe f = fix(v, r);
            if (f != r) changed = true;
            if (f != null) out.add(f);
        }
        if (changed) v.setRecipes(out);
    }

    /** Returns the recipe itself when it has no gear, a rebuilt trade with an Eventyr result, or null to drop it. */
    private MerchantRecipe fix(AbstractVillager v, MerchantRecipe r) {
        boolean gearIn = false;
        for (ItemStack in : r.getIngredients()) gearIn |= Gear.isVanillaGear(in);
        if (!Gear.isVanillaGear(r.getResult()) && !gearIn) return r;
        if (gearIn) return null;
        ItemStack result = tradeResult(v, r.getResult());
        if (result == null) return null;
        ItemDef d = ItemModule.defOf(result);
        int tier = d == null ? Gear.tier(r.getResult().getType()) : d.tier;
        int price = Math.min(64, 3 + tier * 5 + ThreadLocalRandom.current().nextInt(3));
        MerchantRecipe m = new MerchantRecipe(result, 0, r.getMaxUses(), r.hasExperienceReward(),
                r.getVillagerExperience(), r.getPriceMultiplier(), r.getDemand(), r.getSpecialPrice());
        m.setIngredients(List.of(new ItemStack(Material.EMERALD, price)));
        return m;
    }

    /**
     * The trade's Eventyr item: from the profession's replacement list, restricted to the tier band of the villager's
     * level (novice/apprentice lowest, journeyman/expert middle, master highest); else the plain equivalent.
     */
    private ItemStack tradeResult(AbstractVillager v, ItemStack vanilla) {
        ItemModule items = ItemModule.get();
        if (items == null) return null;
        if (v instanceof Villager villager) {
            ReplacementDef r = rules.get("villager:" + villager.getProfession().key().value());
            if (r != null && !r.gives.isEmpty()) {
                Map<ReplacementDef.Give, Integer> tiers = new HashMap<>();
                TreeSet<Integer> distinct = new TreeSet<>();
                for (ReplacementDef.Give g : r.gives) {
                    ItemDef d = g.item.startsWith("eventyr:") ? Eventyr.get().content().items.get(g.item.substring(8)) : null;
                    int t = d == null ? 0 : d.tier;
                    tiers.put(g, t);
                    distinct.add(t);
                }
                List<Integer> band = new ArrayList<>(distinct);
                int level = villager.getVillagerLevel();
                int want = level <= 2 ? band.getFirst() : level >= 5 ? band.getLast() : band.get(Math.min(1, band.size() - 1));
                List<ReplacementDef.Give> pool = new ArrayList<>();
                for (ReplacementDef.Give g : r.gives) if (tiers.get(g) == want) pool.add(g);
                ReplacementDef.Give g = pick(pool);
                ItemStack s = g == null ? null : items.resolve(g.item, 1);
                if (s != null) return s;
            }
        }
        return Gear.equivalent(vanilla);
    }

    /** Exposed for other modules: true if this stack is removed vanilla gear. */
    public static boolean isRemovedGear(ItemStack s) {
        return Gear.isVanillaGear(s);
    }

    /** Exposed for other modules: the Eventyr replacement of a removed vanilla item (null if none or not gear). */
    public static ItemStack replacementFor(ItemStack s) {
        return Gear.isVanillaGear(s) ? Gear.equivalent(s) : null;
    }
}
