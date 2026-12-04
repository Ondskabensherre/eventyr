package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MythicDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Allay;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The one-copy rules of content/mythics.json "bond_rules": claiming, serials and anti-dupe, several different mythics,
 * no hiding in containers, indestructible drops, kill-to-take, inactive holders and the lineage line on the tooltip.
 */
final class Bond implements Listener {

    static final TextColor MYTHIC = TextColor.color(0xFF5FD2);
    private static final TextColor PALE = TextColor.color(0xD8C8E8);
    private static final NamespacedKey LORE_MARK = Keys.key("mythic_lore");
    private static final long DAY_MS = 86_400_000L;

    private final MythicStore store;
    /** Mythic item entities lying in loaded chunks. */
    private final Set<Item> drops = new HashSet<>();
    /** Item entities this class removed itself (not to be rescued again). */
    private final Set<UUID> handled = new HashSet<>();
    private final Map<UUID, Long> warned = new HashMap<>();
    private String consolationVersion = "";
    private final Map<String, String> consolation = new HashMap<>();

    Bond(MythicStore store) {
        this.store = store;
    }

    // ------------------------------------------------------------------ lookups

    static String serial(ItemStack s) {
        return s.getPersistentDataContainer().get(Keys.MYTHIC_SERIAL, PersistentDataType.STRING);
    }

    /**
     * True if {@code s} is the one real copy of mythic {@code id}. Admins play by these rules like everyone else
     * (DEV.md "Admins play normally"): a copy from /eventyr give claims the mythic only while it is unclaimed.
     */
    boolean current(String id, ItemStack s) {
        MythicStore.Rec r = store.all().get(id);
        if (r == null || r.serial == null) return false;
        return r.serial.equals(serial(s));
    }

    /**
     * Gives the one real copy of mythic {@code id} back to its pool (the Axiom forge consumes it). Only the current
     * holder's real copy qualifies. True if it was released.
     */
    boolean release(String id, ItemStack s, org.bukkit.entity.Player p, String how) {
        return id != null && id.equals(MythicModule.mythicId(s)) && release(List.of(s), p, how);
    }

    /** Pre-checks every sacrifice, then commits all releases together before any crafting ingredient is consumed. */
    boolean release(List<ItemStack> stacks, Player p, String how) {
        if (!store.writable() || stacks.isEmpty()) return false;
        Set<String> ids = new java.util.LinkedHashSet<>();
        for (ItemStack s : stacks) {
            String id = MythicModule.mythicId(s);
            MythicStore.Rec r = store.all().get(id);
            if (id == null || !ids.add(id) || s.getAmount() != 1 || r == null || !r.held()
                    || !p.getUniqueId().equals(r.holder) || !current(id, s)) return false;
        }
        if (!store.release(ids, p.getUniqueId(), p.getName(), how == null ? "released" : how)) return false;
        for (String id : ids) Bukkit.broadcast(Component.text(name(id) + " returns to the world. It waits to be won again.", MYTHIC));
        return true;
    }

    static String name(String id) {
        ItemDef d = Eventyr.get().content().items.get(id);
        return d == null ? id : d.name;
    }

    boolean available(String id) {
        if (!Eventyr.get().content().mythics.containsKey(id)) return true;
        MythicStore.Rec r = store.all().get(id);
        return store.writable() && (r == null || !r.held() && !MythicStore.WORLD.equals(r.status));
    }

    boolean issue(ItemStack stack) {
        String id = MythicModule.mythicId(stack);
        if (id == null) return true;
        if (!available(id)) return false;
        MythicStore.Rec r = store.get(id);
        r.serial = MythicStore.newSerial();
        r.status = MythicStore.WORLD;
        stack.setAmount(1);
        stamp(stack, r.serial);
        store.dirty();
        return store.save(false);
    }

    Map<String, String> holders() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String id : Eventyr.get().content().mythics.keySet()) {
            MythicStore.Rec r = store.all().get(id);
            out.put(id, r != null && r.held() ? r.holderName : "");
        }
        return out;
    }

    /** A legendary of the same type and tier (nearest tier, then any type of that tier); stable per content version. */
    String consolation(String id) {
        Content c = Eventyr.get().content();
        if (!c.version.equals(consolationVersion)) {
            consolation.clear();
            consolationVersion = c.version;
        }
        return consolation.computeIfAbsent(id, k -> {
            ItemDef d = c.items.get(k);
            if (d == null) return null;
            List<ItemDef> legend = new ArrayList<>();
            for (ItemDef i : c.items.values()) if ("legendary".equals(i.rarity) && !"awakening_stone".equals(i.id)) legend.add(i);
            legend.sort(Comparator.comparing(i -> i.id));
            List<ItemDef> pool = new ArrayList<>();
            for (ItemDef i : legend) if (i.type.equals(d.type) && i.tier == d.tier) pool.add(i);
            if (pool.isEmpty()) {
                int best = Integer.MAX_VALUE;
                for (ItemDef i : legend) {
                    if (!i.type.equals(d.type)) continue;
                    int gap = Math.abs(i.tier - d.tier);
                    if (gap < best) { best = gap; pool.clear(); }
                    if (gap == best) pool.add(i);
                }
            }
            if (pool.isEmpty()) {
                for (ItemDef i : legend) if (i.tier == d.tier && i.isMelee() == d.isMelee() && i.isWeapon()) pool.add(i);
            }
            if (pool.isEmpty()) for (ItemDef i : legend) if (i.tier == d.tier) pool.add(i);
            return pool.isEmpty() ? null : pool.get(Math.floorMod(k.hashCode(), pool.size())).id;
        });
    }

    /**
     * A fresh copy (no serial yet) that lost the race to a copy someone already claimed - a second chest or boss
     * roll made before the first one was picked up - becomes this mythic's consolation legendary instead of dust.
     * Null when there is no consolation.
     */
    private ItemStack consolationStack(String id) {
        String cons = consolation(id);
        ItemModule im = ItemModule.get();
        return cons == null || im == null ? null : im.create(cons, 1);
    }

    /** Tells {@code p} (if any) that their copy came too late, and shows it fading. */
    private void tooLate(Location at, Player p, String id, ItemStack cons) {
        if (cons == null) {
            dust(at, p, id);
            return;
        }
        World w = at.getWorld();
        w.spawnParticle(Particle.END_ROD, at.clone().add(0, 1, 0), 16, 0.3, 0.4, 0.3, 0.03);
        w.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.PLAYERS, 0.8f, 0.6f);
        if (p != null) {
            MythicStore.Rec r = store.get(id);
            p.sendMessage(Component.text(name(id) + " already belongs to " + (r.holderName == null || r.holderName.isEmpty() ? "someone" : r.holderName)
                    + ". This copy became " + name(ItemModule.idOf(cons)) + " instead.", PALE));
        }
    }

    boolean canLoot(Player looter, ItemStack mythic, UUID owner) {
        String id = MythicModule.mythicId(mythic);
        if (id == null) return true;
        if (looter.getUniqueId().equals(owner)) return true;
        MythicStore.Rec r = store.get(id);
        if (owner == null || !owner.equals(r.deathVictim) || r.deathKiller == null) return false;
        if (looter.getUniqueId().equals(r.deathKiller)) return true;
        long window = Eventyr.get().getConfig().getLong("mythics.killer_loot_minutes", 5) * 60_000L;
        return System.currentTimeMillis() - r.deathTime >= window;
    }

    /** All real mythics carried in the inventory, crafting grid, Reforge Anvil or cursor. */
    Set<String> carried(Player p) {
        Set<String> ids = new HashSet<>();
        for (ItemStack s : p.getInventory().getContents()) {
            String id = MythicModule.mythicId(s);
            if (id != null && current(id, s)) ids.add(id);
        }
        for (ItemStack s : parked(p)) {
            String id = MythicModule.mythicId(s);
            if (id != null && current(id, s)) ids.add(id);
        }
        ItemStack cur = p.getItemOnCursor();
        String id = MythicModule.mythicId(cur);
        if (id != null && current(id, cur)) ids.add(id);
        return ids;
    }

    /**
     * Items of the player that sit outside their inventory for a moment and come back on close: the crafting grid
     * (the Axiom forge asks for the mythic there) and the Reforge Anvil.
     */
    private static List<ItemStack> parked(Player p) {
        List<ItemStack> out = new ArrayList<>();
        if (p.getOpenInventory().getTopInventory() instanceof org.bukkit.inventory.CraftingInventory ci) {
            for (ItemStack s : ci.getMatrix()) if (s != null) out.add(s);
        }
        ItemStack anvil = dk.ondskabensherre.eventyr.reforge.ReforgeModule.onAnvil(p);
        if (anvil != null) out.add(anvil);
        Inventory station = p.getOpenInventory().getTopInventory();
        if (station instanceof org.bukkit.inventory.AnvilInventory || station instanceof org.bukkit.inventory.EnchantingInventory) {
            ItemStack input = station.getItem(0);
            if (input != null) out.add(input); // result previews are not a second physical serial
        }
        return out;
    }

    // ------------------------------------------------------------------ judging stacks

    /**
     * Looks at every mythic in a player's own inventory: claims unclaimed ones, takes over ones that belong to
     * someone else, and turns false copies to dust.
     */
    void check(Player p) {
        if (!store.writable()) return; // never judge inventories against a missing/corrupt ownership ledger
        if (dk.ondskabensherre.eventyr.admin.InvseeModule.pendingEdit(p)) return; // the source file must commit before a serial transfer
        PlayerInventory inv = p.getInventory();
        Set<String> kept = new HashSet<>();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (purgeNested(s, p.getLocation(), 0)) inv.setItem(i, s);
            String id = MythicModule.mythicId(s);
            if (id == null) continue;
            ItemStack r = judge(p, id, s, kept);
            if (r != s) inv.setItem(i, r);
        }
        ItemStack cur = p.getItemOnCursor();
        String id = MythicModule.mythicId(cur);
        if (id != null) {
            ItemStack r = judge(p, id, cur, kept);
            if (r != cur) p.setItemOnCursor(r);
        }
        Set<String> enderKept = new HashSet<>(kept);
        Inventory ender = p.getEnderChest();
        for (int i = 0; i < ender.getSize(); i++) {
            ItemStack stack = ender.getItem(i);
            if (purgeNested(stack, p.getLocation(), 0)) ender.setItem(i, stack);
            String mid = MythicModule.mythicId(stack);
            if (mid == null) continue;
            if (enderKept.contains(mid) || !current(mid, stack)) ender.setItem(i, null);
            else { stack.setAmount(1); enderKept.add(mid); }
        }
        seen(p);
        if (store.hasPending(p.getUniqueId())) {
            // Ownership changes journal a recovery copy before touching the physical stack. Retire that recovery
            // only after a real inventory/ender copy is saved; a cursor is not durable player-file storage.
            p.saveData();
            for (String mid : kept) if (savedCopy(p, mid)) store.dropPending(mid);
            store.save(false);
        }
    }

    private boolean savedCopy(Player p, String id) {
        for (ItemStack stack : p.getInventory().getContents()) if (id.equals(MythicModule.mythicId(stack)) && current(id, stack)) return true;
        for (ItemStack stack : p.getEnderChest().getContents()) if (id.equals(MythicModule.mythicId(stack)) && current(id, stack)) return true;
        return false;
    }

    /** True if {@code p} carries a real copy of {@code id} anywhere in their inventory. */
    private boolean carries(Player p, String id) {
        for (ItemStack s : p.getInventory().getContents()) if (id.equals(MythicModule.mythicId(s)) && current(id, s)) return true;
        for (ItemStack s : parked(p)) if (id.equals(MythicModule.mythicId(s)) && current(id, s)) return true;
        for (ItemStack s : p.getEnderChest().getContents()) if (id.equals(MythicModule.mythicId(s)) && current(id, s)) return true;
        ItemStack cur = p.getItemOnCursor();
        return id.equals(MythicModule.mythicId(cur)) && current(id, cur);
    }

    /** Activity applies to every ownership record, including prizes waiting for inventory space. */
    private void seen(Player p) {
        long now = System.currentTimeMillis();
        for (MythicStore.Rec r : store.all().values()) {
            if (!r.held() || !p.getUniqueId().equals(r.holder)) continue;
            r.lastSeen = now;
            store.dirty();
        }
    }

    /**
     * Returns the stack to keep in the slot (null = it turned to dust). {@code kept} collects the ids already
     * accepted in this inventory, so a second stack of the same mythic (even with the right serial, e.g. a creative
     * middle-click clone) is a duplicate.
     */
    private ItemStack judge(Player p, String id, ItemStack s, Set<String> kept) {
        MythicStore.Rec r = store.get(id);
        String serial = serial(s);
        if (kept.contains(id)) {
            ItemStack cons = serial == null ? consolationStack(id) : null;
            tooLate(p.getLocation(), p, id, cons);
            return cons;
        }
        s.setAmount(1); // stacked creative/NBT copies never survive a judgement
        if (serial == null) {
            if (available(id)) {
                claim(p, r, s);
                kept.add(id);
                return s;
            }
            ItemStack cons = consolationStack(id);
            tooLate(p.getLocation(), p, id, cons);
            return cons;
        }
        if (!serial.equals(r.serial)) {
            dust(p.getLocation(), p, id);
            return null;
        }
        if (!r.held()) {
            claim(p, r, s);
            kept.add(id);
            return s;
        }
        if (!r.holder.equals(p.getUniqueId())) {
            Player h = Bukkit.getPlayer(r.holder);
            if (h != null && carries(h, id)) {
                // the holder still has the real one: this is a clone with a copied serial
                dust(p.getLocation(), p, id);
                return null;
            }
            transfer(p, r, s);
        } else if (!loreCurrent(s, r)) {
            lore(s, r);
        }
        kept.add(id);
        return s;
    }

    private static void stamp(ItemStack s, String serial) {
        s.editPersistentDataContainer(pdc -> pdc.set(Keys.MYTHIC_SERIAL, PersistentDataType.STRING, serial));
    }

    boolean canClaimCrate(Player p) {
        return store.writable();
    }

    /** Claims and journals the real serial before a spinner consumes its crate. */
    boolean reserveCrate(Player p, String id) {
        if (!canClaimCrate(p) || !available(id)) return false;
        ItemStack prize = ItemModule.get().template(id, 1);
        if (prize == null) return false;
        claim(p, store.get(id), prize, false);
        prize.editPersistentDataContainer(pdc -> pdc.set(MythicCrate.PRIZE, PersistentDataType.BYTE, (byte) 1));
        store.addPending(p.getUniqueId(), prize);
        return store.save(false);
    }

    private void claim(Player p, MythicStore.Rec r, ItemStack s) {
        claim(p, r, s, true);
    }

    private void claim(Player p, MythicStore.Rec r, ItemStack s, boolean announce) {
        r.serial = MythicStore.newSerial();
        r.status = MythicStore.HELD;
        r.holder = p.getUniqueId();
        r.holderName = p.getName();
        r.lastSeen = System.currentTimeMillis();
        r.addLineage(p.getName(), p.getUniqueId(), "claimed");
        r.clearDeath();
        store.dropPending(r.item);
        store.dirty();
        if (announce) {
            ItemStack recovery = s.clone(); stamp(recovery, r.serial);
            store.addPending(p.getUniqueId(), recovery);
            if (!store.save(false)) return;
        }
        stamp(s, r.serial);
        lore(s, r);
        if (!announce) return;
        String name = name(r.item);
        Bukkit.broadcast(Component.text(p.getName() + " has claimed " + name + ".", MYTHIC));
        for (Player o : Bukkit.getOnlinePlayers()) o.playSound(o.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.WEATHER, 0.7f, 0.8f);
        Location at = p.getLocation();
        MFx.line(at, at.clone().add(0, 18, 0), 0.5, l -> MFx.fx(Particle.END_ROD, l, 1, 0.04, 0));
        MFx.ring(at.clone().add(0, 0.1, 0), 1.6, 24, l -> MFx.dust(l, 0xFF5FD2, 1.4f, 1, 0));
        MFx.flash(at.clone().add(0, 1, 0), 0xFF5FD2);
        MFx.sound(at, Sound.BLOCK_BEACON_ACTIVATE, 1f, 0.7f);
        MythicDef md = Eventyr.get().content().mythics.get(r.item);
        p.showTitle(Title.title(Component.text(name, MYTHIC), Component.text(md == null || md.epithet == null ? "" : md.epithet, PALE)));
        if (md != null && md.whisper_on_claim != null) {
            MFx.later(50, () -> {
                if (!p.isOnline()) return;
                p.sendActionBar(Component.text(md.whisper_on_claim, PALE).decorate(TextDecoration.ITALIC));
                MythicModule.pauseHud(p, 70);
            });
        }
        MythicModule.pauseHud(p, 120);
        AdvancementModule.event(p, "mythic_claim");
        ninth();
    }

    private void transfer(Player p, MythicStore.Rec r, ItemStack s) {
        String old = r.holderName;
        // An unseen copy in an offline file, corpse or unloaded container must immediately become obsolete.
        r.serial = MythicStore.newSerial();
        store.dropPending(r.item);
        r.holder = p.getUniqueId();
        r.holderName = p.getName();
        r.lastSeen = System.currentTimeMillis();
        r.addLineage(p.getName(), p.getUniqueId(), "took");
        r.clearDeath();
        store.dirty();
        ItemStack recovery = s.clone(); stamp(recovery, r.serial);
        store.addPending(p.getUniqueId(), recovery);
        if (!store.save(false)) return;
        stamp(s, r.serial);
        lore(s, r);
        Bukkit.broadcast(Component.text(p.getName() + " took " + name(r.item) + " from " + (old.isEmpty() ? "its last holder" : old) + ".", MYTHIC));
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 0.8f, 0.7f);
        for (Player o : Bukkit.getOnlinePlayers()) o.playSound(o.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.WEATHER, 0.4f, 1.1f);
        MFx.dust(p.getLocation().add(0, 1, 0), 0xFF5FD2, 1.4f, 12, 0.5);
        AdvancementModule.discover(p, "mythic_lineage");
        ninth();
    }

    /** All eight held at once: everyone holding one sees it. */
    private void ninth() {
        Set<String> ids = Eventyr.get().content().mythics.keySet();
        for (String id : ids) {
            MythicStore.Rec r = store.all().get(id);
            if (r == null || !r.held()) return;
        }
        for (String id : ids) {
            Player h = Bukkit.getPlayer(store.get(id).holder);
            if (h != null) AdvancementModule.discover(h, "the_ninth");
        }
    }

    /** A false copy crumbles: ash, a dry crack and a line for whoever had it. */
    static void dust(Location at, Player owner, String id) {
        World w = at.getWorld();
        Location c = at.clone().add(0, 1, 0);
        w.spawnParticle(Particle.ASH, c, 40, 0.35, 0.5, 0.35, 0.02);
        w.spawnParticle(Particle.WHITE_ASH, c, 20, 0.3, 0.4, 0.3, 0.02);
        w.spawnParticle(Particle.LARGE_SMOKE, c, 6, 0.2, 0.3, 0.2, 0.01);
        w.playSound(c, Sound.BLOCK_SAND_BREAK, SoundCategory.PLAYERS, 1f, 0.6f);
        w.playSound(c, Sound.ENTITY_ITEM_BREAK, SoundCategory.PLAYERS, 0.6f, 0.5f);
        if (owner != null) owner.sendMessage(Component.text("The false " + name(id) + " crumbles to dust. There is only one.", NamedTextColor.GRAY));
    }

    private void warn(Player p, String text) {
        long now = System.currentTimeMillis();
        Long last = warned.get(p.getUniqueId());
        if (last != null && now - last < 2000) return;
        warned.put(p.getUniqueId(), now);
        p.sendActionBar(Component.text(text, NamedTextColor.RED));
        MythicModule.pauseHud(p, 40);
    }

    // ------------------------------------------------------------------ lineage on the tooltip

    private static String loreText(MythicStore.Rec r) {
        return String.join(" → ", r.lastHolders(3)) + (r.awakened ? "|awakened" : "");
    }

    private static boolean loreCurrent(ItemStack s, MythicStore.Rec r) {
        String mark = s.getPersistentDataContainer().get(LORE_MARK, PersistentDataType.STRING);
        String ver = s.getPersistentDataContainer().get(Keys.VERSION, PersistentDataType.STRING);
        return mark != null && mark.equals(ver + "#" + loreText(r).hashCode());
    }

    /** Appends (or replaces) the lineage lines at the end of the stack's lore without rebuilding the item. */
    static void lore(ItemStack s, MythicStore.Rec r) {
        String ver = s.getPersistentDataContainer().get(Keys.VERSION, PersistentDataType.STRING);
        String mark = s.getPersistentDataContainer().get(LORE_MARK, PersistentDataType.STRING);
        ItemLore old = s.getData(DataComponentTypes.LORE);
        List<Component> lines = new ArrayList<>(old == null ? List.of() : old.lines());
        Integer added = s.getPersistentDataContainer().get(Keys.key("mythic_lore_lines"), PersistentDataType.INTEGER);
        // only strip what we appended to this very build of the item (a rebuilt item has fresh lore)
        if (mark != null && added != null && mark.startsWith(ver + "#")) {
            for (int i = 0; i < added && !lines.isEmpty(); i++) lines.removeLast();
        }
        List<Component> mine = new ArrayList<>();
        List<String> names = r.lastHolders(3);
        if (!names.isEmpty()) {
            mine.add(Component.empty());
            mine.add(Component.text("Lineage: " + String.join(" → ", names), TextColor.color(0x9A8FB0)).decoration(TextDecoration.ITALIC, false));
        }
        if (r.awakened) {
            MythicDef md = Eventyr.get().content().mythics.get(r.item);
            String an = md == null || md.awakening == null ? "Awakened" : md.awakening.name;
            mine.add(Component.text("Awakened · " + an, MYTHIC).decoration(TextDecoration.ITALIC, false));
        }
        lines.addAll(mine);
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lines));
        int n = mine.size();
        s.editPersistentDataContainer(pdc -> {
            pdc.set(LORE_MARK, PersistentDataType.STRING, ver + "#" + loreText(r).hashCode());
            pdc.set(Keys.key("mythic_lore_lines"), PersistentDataType.INTEGER, n);
            if (r.awakened) pdc.set(Keys.key("mythic_awakened"), PersistentDataType.BYTE, (byte) 1);
        });
    }

    /** Re-applies lineage lore to the holder's copy (after a lineage change or awakening). */
    void refreshLore(String id) {
        MythicStore.Rec r = store.get(id);
        if (!r.held()) return;
        Player h = Bukkit.getPlayer(r.holder);
        if (h == null) return;
        PlayerInventory inv = h.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (id.equals(MythicModule.mythicId(s)) && current(id, s)) {
                lore(s, r);
                inv.setItem(i, s);
            }
        }
    }

    // ------------------------------------------------------------------ periodic work

    /** Every 5 s: judge every online player's inventory. */
    void scanAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            check(p);
            if (store.hasPending(p.getUniqueId()) && !MythicModule.spinning(p)) deliverPending(p);
        }
    }

    /** Every 10 ticks: rescue drops that fell below the world. */
    void tickDrops() {
        Set<String> seen = new HashSet<>();
        for (Item item : List.copyOf(drops)) {
            if (!item.isValid()) { drops.remove(item); continue; }
            ItemStack stack = item.getItemStack();
            String id = MythicModule.mythicId(stack);
            MythicStore.Rec rec = id == null ? null : store.get(id);
            Player holder = rec == null || rec.holder == null ? null : Bukkit.getPlayer(rec.holder);
            if (id == null || !current(id, stack) || !seen.add(id) || holder != null && carries(holder, id)) {
                drops.remove(item); handled.add(item.getUniqueId()); item.remove(); continue;
            }
            if (item.getLocation().getY() < item.getWorld().getMinHeight() + 1) {
                drops.remove(item);
                handled.add(item.getUniqueId());
                ItemStack s = item.getItemStack();
                Location at = item.getLocation();
                item.remove();
                rescue(s, at);
            }
        }
        handled.removeIf(u -> Bukkit.getEntity(u) == null);
    }

    /** Hourly: a holder offline for mythics.inactive_days loses their mythic. */
    void lapseCheck() {
        long limit = Eventyr.get().getConfig().getLong("mythics.inactive_days", 14) * DAY_MS;
        long now = System.currentTimeMillis();
        for (MythicStore.Rec r : store.all().values()) {
            if (!r.held() || Bukkit.getPlayer(r.holder) != null) continue;
            if (r.lastSeen > 0 && now - r.lastSeen < limit) continue;
            String old = r.holderName;
            r.addLineage(old, r.holder, MythicStore.LAPSED);
            r.serial = MythicStore.newSerial();
            r.status = MythicStore.LAPSED;
            r.holder = null;
            r.holderName = "";
            r.clearDeath();
            store.dropPending(r.item);
            store.dirty();
            store.save(true);
            Bukkit.broadcast(Component.text(name(r.item) + " has slipped from " + old + "'s grasp after "
                    + (limit / DAY_MS) + " days away. It waits to be won again.", MYTHIC));
        }
    }

    // ------------------------------------------------------------------ rescue

    /** Puts a real mythic back where it belongs: its holder, their ender chest, a pending list, or a safe spot. */
    void rescue(ItemStack s, Location from) {
        String id = MythicModule.mythicId(s);
        if (id == null || !current(id, s)) return;
        MythicStore.Rec r = store.get(id);
        if (r.held()) {
            Player h = Bukkit.getPlayer(r.holder);
            if (h == null) {
                store.addPending(r.holder, s);
                store.save(false);
                return;
            }
            if (carries(h, id)) return; // a removed clone must never rescue itself into a second copy
            give(h, s, true);
            return;
        }
        Location spot = safeSpot(from);
        Item dropped = spot.getWorld().dropItem(spot, s, i -> i.setVelocity(new Vector()));
        protect(dropped);
        Bukkit.broadcast(Component.text(name(id) + " has come to rest at " + spot.getBlockX() + ", " + spot.getBlockY() + ", "
                + spot.getBlockZ() + " in " + worldName(spot.getWorld()) + ".", MYTHIC));
    }

    private void give(Player h, ItemStack s, boolean tell) {
        Map<Integer, ItemStack> left = h.getInventory().addItem(s);
        String where = "your inventory";
        if (!left.isEmpty()) {
            left = h.getEnderChest().addItem(left.values().toArray(new ItemStack[0]));
            where = "your ender chest";
        }
        if (!left.isEmpty()) {
            for (ItemStack l : left.values()) protect(h.getWorld().dropItem(h.getLocation(), l));
            where = "your feet";
        }
        if(Shadowblade.ID.equals(MythicModule.mythicId(s)))MonarchGuide.firstUse(h);
        if (tell) {
            h.sendMessage(Component.text(name(MythicModule.mythicId(s)) + " refused to be lost and returned to " + where + ".", MYTHIC));
            h.playSound(h.getLocation(), Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, SoundCategory.PLAYERS, 0.8f, 1.2f);
        }
    }

    private static String worldName(World w) {
        return switch (w.getEnvironment()) {
            case NETHER -> "the Nether";
            case THE_END -> "the End";
            default -> w.getName().equals("world") ? "the Overworld" : w.getName();
        };
    }

    /** The nearest standable surface around {@code from} (spiral search), or the world spawn. */
    private static Location safeSpot(Location from) {
        World w = from.getWorld();
        int bx = from.getBlockX(), bz = from.getBlockZ();
        for (int r = 0; r <= 16; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = bx + dx, z = bz + dz;
                    if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                    Block top = w.getHighestBlockAt(x, z);
                    if (top.getY() <= w.getMinHeight() || !top.getType().isSolid()) continue;
                    if (w.getEnvironment() == World.Environment.NETHER && top.getY() >= 127) continue;
                    return top.getLocation().add(0.5, 1.2, 0.5);
                }
            }
        }
        return w.getSpawnLocation().add(0.5, 0.5, 0.5);
    }

    /** Makes a dropped mythic unkillable and permanent, and tracks it for the void check. */
    void protect(Item item) {
        item.setInvulnerable(true);
        item.setUnlimitedLifetime(true);
        item.setCanMobPickup(false);
        item.setGlowing(true);
        drops.add(item);
    }

    // ------------------------------------------------------------------ deaths

    /** Records who killed a holder carrying their mythic (for the killer's loot window). */
    void onHolderDeath(Player victim) {
        for (MythicStore.Rec r : store.all().values()) {
            if (!r.held() || !r.holder.equals(victim.getUniqueId())) continue;
            boolean carrying = false;
            for (ItemStack s : victim.getInventory().getContents()) {
                if (r.item.equals(MythicModule.mythicId(s)) && current(r.item, s)) { carrying = true; break; }
            }
            if (!carrying) continue;
            Player killer = victim.getKiller();
            r.deathVictim = victim.getUniqueId();
            r.deathKiller = killer != null && !killer.equals(victim) ? killer.getUniqueId() : null;
            r.deathTime = System.currentTimeMillis();
            store.dirty();
            store.save(true);
        }
    }

    // ------------------------------------------------------------------ listeners: players

    /** HIGH, after every keepInventory decision: a death that keeps the inventory never opens a killer loot window. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        if (!e.getKeepInventory()) onHolderDeath(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        MFx.later(2, () -> {
            if (!p.isOnline()) return;
            deliverPending(p);
            check(p);
        });
    }

    void deliverPending(Player p) {
        if (!store.writable() || p.isDead()) return;
        for (ItemStack s : store.takePending(p.getUniqueId())) {
            String id = MythicModule.mythicId(s);
            if (id != null && !current(id, s)) continue;
            if (id != null && savedCopy(p, id)) continue;
            if (id != null && carries(p, id) || p.getInventory().firstEmpty() < 0) {
                store.addPending(p.getUniqueId(), s);
                p.sendActionBar(Component.text("Free inventory space: your mythic rewards are waiting.", NamedTextColor.GOLD));
                continue;
            }
            MythicCrate.present(p, s);
            give(p, s, false);
            if (MythicCrate.ID.equals(ItemModule.idOf(s))) p.sendMessage(Component.text(
                    "World-boss reward: Mythic Crate. Place it and right-click to open.", NamedTextColor.GOLD));
        }
        p.saveData(); // a crash replay sees the delivered serial before the queue is retired
        store.save(false);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        seen(e.getPlayer());
        warned.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPickup(EntityPickupItemEvent e) {
        ItemStack s = e.getItem().getItemStack();
        String id = MythicModule.mythicId(s);
        if (id == null) return;
        if (!(e.getEntity() instanceof Player p)) {
            e.setCancelled(true);
            return;
        }
        String serial = serial(s);
        MythicStore.Rec r = store.get(id);
        boolean fake = serial != null ? !serial.equals(r.serial) : r.held() && !r.holder.equals(p.getUniqueId());
        if (fake) {
            e.setCancelled(true);
            handled.add(e.getItem().getUniqueId());
            Location at = e.getItem().getLocation();
            e.getItem().remove();
            ItemStack cons = serial == null ? consolationStack(id) : null;
            if (cons != null) at.getWorld().dropItem(at, cons);
            tooLate(at.clone().subtract(0, 1, 0), p, id, cons);
            return;
        }
        MFx.later(0, () -> { if (p.isOnline()) check(p); });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        Item item = e.getItemDrop();
        String id = MythicModule.mythicId(item.getItemStack());
        if (id == null) return;
        if (Shadowblade.ID.equals(id) && current(id,item.getItemStack()) && MythicModule.owns(e.getPlayer(),id)) {
            e.setCancelled(true);MythicModule.openArmy(e.getPlayer());return;
        }
        if (!current(id, item.getItemStack())) {
            if (serial(item.getItemStack()) == null && available(id)) {
                protect(item); // an unclaimed fresh copy is still the real one until someone keeps it
                return;
            }
            handled.add(item.getUniqueId());
            item.remove();
            dust(e.getPlayer().getLocation(), e.getPlayer(), id);
            return;
        }
        protect(item);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack cursor = e.getCursor();
        ItemStack current = e.getCurrentItem();
        if (e instanceof org.bukkit.event.inventory.InventoryCreativeEvent
                && (containsMythic(cursor, 0) || containsMythic(current, 0))) { e.setCancelled(true); return; }
        ItemStack hotbar = e.getHotbarButton() >= 0 ? p.getInventory().getItem(e.getHotbarButton()) : null;
        ItemStack offhand = e.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND ? p.getInventory().getItemInOffHand() : null;
        boolean mCursor = isMythic(cursor), mCurrent = isMythic(current), mHotbar = isMythic(hotbar), mOff = isMythic(offhand);
        if ((mCurrent || mCursor) && (e.getAction() == InventoryAction.CLONE_STACK
                || e instanceof org.bukkit.event.inventory.InventoryCreativeEvent)) { e.setCancelled(true); return; }
        if (!mCursor && !mCurrent && !mHotbar && !mOff) return;
        // bundles
        if ((mCursor && isBundle(current)) || (mCurrent && isBundle(cursor))) {
            e.setCancelled(true);
            return;
        }
        Inventory top = e.getView().getTopInventory();
        boolean ownTop = isOwn(top);
        if (!ownTop) {
            boolean inTop = e.getRawSlot() >= 0 && e.getRawSlot() < top.getSize();
            if (inTop) {
                if (mCursor || mHotbar || mOff) {
                    e.setCancelled(true);
                    warn(p, "A mythic cannot be stored. It lives in your hands.");
                    return;
                }
            } else if (mCurrent && (e.isShiftClick() || e.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY)) {
                e.setCancelled(true);
                warn(p, "A mythic cannot be stored. It lives in your hands.");
                return;
            }
        }
        MFx.later(0, () -> { if (p.isOnline()) check(p); });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (!isMythic(e.getOldCursor())) return;
        Inventory top = e.getView().getTopInventory();
        if (isOwn(top)) return;
        for (int raw : e.getRawSlots()) {
            if (raw < top.getSize()) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(InventoryMoveItemEvent e) {
        if (isMythic(e.getItem())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHopperPickup(InventoryPickupItemEvent e) {
        if (isMythic(e.getItem().getItemStack())) e.setCancelled(true);
    }

    @EventHandler
    public void onOpen(InventoryOpenEvent e) {
        Inventory top = e.getInventory();
        if (e.getPlayer() instanceof Player p) MFx.later(0, () -> { if (p.isOnline()) check(p); });
        if (isOwn(top)) return;
        Set<String> seen = new HashSet<>();
        Boolean container = null;
        for (int i = 0; i < top.getSize(); i++) {
            ItemStack s = top.getItem(i);
            if (purgeNested(s, e.getPlayer().getLocation(), 0)) top.setItem(i, s);
            String id = MythicModule.mythicId(s);
            if (id == null) continue;
            if (!seen.add(id)) { top.setItem(i, null); continue; }
            s.setAmount(1);
            if (!current(id, s)) {
                // an unclaimed fresh copy in generated loot is the real one until someone takes it
                if (serial(s) == null && issue(s)) { top.setItem(i, s); continue; }
                ItemStack cons = serial(s) == null ? consolationStack(id) : null;
                top.setItem(i, cons);
                tooLate(e.getPlayer().getLocation(), e.getPlayer() instanceof Player op ? op : null, id, cons);
                continue;
            }
            if (MythicStore.WORLD.equals(store.get(id).status)) continue; // /stash and generated chest: take it from here
            // a real mythic hidden in a world container (not a plugin menu such as a corpse, not the ender chest it
            // may have been returned to) goes home
            if (container == null) {
                var holder = top.getHolder(false);
                container = top.getType() != InventoryType.ENDER_CHEST && (holder instanceof org.bukkit.block.BlockState
                        || holder instanceof org.bukkit.block.DoubleChest || holder instanceof Entity);
            }
            if (container) {
                top.setItem(i, null);
                rescue(s, e.getPlayer().getLocation());
            }
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player p) MFx.later(0, () -> { if (p.isOnline()) check(p); });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if (!(t instanceof ItemFrame || t instanceof Allay || t instanceof ArmorStand || t instanceof Mannequin)) return;
        ItemStack hand = e.getHand() == EquipmentSlot.OFF_HAND ? e.getPlayer().getInventory().getItemInOffHand()
                : e.getPlayer().getInventory().getItemInMainHand();
        if (containsMythic(hand, 0)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (isMythic(e.getPlayerItem())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlockUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (!isMythic(e.getItem()) && containsMythic(e.getItem(), 0)) { e.setCancelled(true); return; }
        if (!isMythic(e.getItem())) return;
        Material m = e.getClickedBlock().getType();
        String n = m.name();
        if (m == Material.DECORATED_POT || m == Material.CHISELED_BOOKSHELF || m == Material.LECTERN || m == Material.FLOWER_POT
                || n.endsWith("_SHELF") || n.endsWith("CAMPFIRE") || m == Material.JUKEBOX || m == Material.VAULT) {
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    // ------------------------------------------------------------------ listeners: item entities

    @EventHandler(priority = EventPriority.LOW)
    public void onItemSpawn(ItemSpawnEvent e) {
        ItemStack s = e.getEntity().getItemStack();
        String id = MythicModule.mythicId(s);
        if (id == null) return;
        String serial = serial(s);
        if (serial == null) {
            if (!issue(s)) { e.setCancelled(true); return; }
            e.getEntity().setItemStack(s);
            serial = serial(s);
        }
        if (serial != null && !serial.equals(store.get(id).serial)) {
            e.setCancelled(true);
            dust(e.getLocation().subtract(0, 1, 0), null, id);
            return;
        }
        protect(e.getEntity());
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity ent : e.getEntities()) {
            if (ent instanceof ItemFrame frame) {
                ItemStack framed = frame.getItem();
                if (isMythic(framed)) { frame.setItem(null); rescue(framed, frame.getLocation()); }
                else if (purgeNested(framed, frame.getLocation(), 0)) frame.setItem(framed);
            }
            if (!(ent instanceof Item item)) continue;
            ItemStack s = item.getItemStack();
            if (purgeNested(s, item.getLocation(), 0)) item.setItemStack(s);
            String id = MythicModule.mythicId(s);
            if (id == null) continue;
            String serial = serial(s);
            if (serial == null && issue(s)) { item.setItemStack(s); serial = serial(s); }
            if (serial == null) { handled.add(item.getUniqueId()); item.remove(); continue; }
            if (serial != null && !serial.equals(store.get(id).serial)) {
                handled.add(item.getUniqueId());
                item.remove();
                continue;
            }
            protect(item);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onItemDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Item item) || !isMythic(item.getItemStack())) return;
        e.setCancelled(true);
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID && handled.add(item.getUniqueId())) {
            drops.remove(item);
            ItemStack s = item.getItemStack();
            Location at = item.getLocation();
            item.remove();
            rescue(s, at);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onItemBurn(EntityCombustEvent e) {
        if (e.getEntity() instanceof Item item && isMythic(item.getItemStack())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDespawn(ItemDespawnEvent e) {
        if (!isMythic(e.getEntity().getItemStack())) return;
        e.setCancelled(true);
        protect(e.getEntity());
    }

    @EventHandler
    public void onRemove(EntityRemoveEvent e) {
        if (!(e.getEntity() instanceof Item item) || !isMythic(item.getItemStack())) return;
        drops.remove(item);
        if (!handled.add(item.getUniqueId())) return;
        switch (e.getCause()) {
            case DEATH, DESPAWN, OUT_OF_WORLD, EXPLODE, ENTER_BLOCK, HIT, DISCARD -> rescue(item.getItemStack(), item.getLocation());
            default -> { }
        }
    }

    // ------------------------------------------------------------------ helpers

    static boolean isMythic(ItemStack s) {
        return MythicModule.mythicId(s) != null;
    }

    private static boolean isBundle(ItemStack s) {
        return s != null && s.getType().name().endsWith("BUNDLE");
    }

    private static boolean containsMythic(ItemStack stack, int depth) {
        if (stack == null || stack.isEmpty()) return false;
        if (depth >= 16 || isMythic(stack)) return true;
        var bundle = stack.getData(DataComponentTypes.BUNDLE_CONTENTS);
        if (bundle != null) for (ItemStack child : bundle.contents()) if (containsMythic(child, depth + 1)) return true;
        var box = stack.getData(DataComponentTypes.CONTAINER);
        if (box != null) for (ItemStack child : box.contents()) if (containsMythic(child, depth + 1)) return true;
        return false;
    }

    /** Containers and bundles are never a second place to hide an issued serial (including creative NBT). */
    private boolean purgeNested(ItemStack stack, Location at, int depth) {
        if (stack == null || stack.isEmpty() || depth >= 16) return false;
        if (stack.getItemMeta() instanceof org.bukkit.inventory.meta.BlockStateMeta meta
                && meta.getBlockState() instanceof org.bukkit.block.Container box) {
            boolean changed = false;
            Inventory inv = box.getInventory();
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack child = inv.getItem(i);
                if (isMythic(child)) { inv.setItem(i, null); rescue(child, at); changed = true; }
                else if (purgeNested(child, at, depth + 1)) { inv.setItem(i, child); changed = true; }
            }
            if (changed) { meta.setBlockState(box); stack.setItemMeta(meta); }
            return changed;
        }
        if (stack.getItemMeta() instanceof org.bukkit.inventory.meta.BundleMeta meta) {
            List<ItemStack> keep = new ArrayList<>(); boolean changed = false;
            for (ItemStack child : meta.getItems()) {
                if (isMythic(child)) { rescue(child, at); changed = true; }
                else { changed |= purgeNested(child, at, depth + 1); keep.add(child); }
            }
            if (changed) { meta.setItems(keep); stack.setItemMeta(meta); }
            return changed;
        }
        return false;
    }

    private static boolean isOwn(Inventory top) {
        InventoryType t = top.getType();
        return t == InventoryType.CRAFTING || t == InventoryType.CREATIVE || t == InventoryType.PLAYER
                || t == InventoryType.ANVIL || t == InventoryType.ENCHANTING
                || t == InventoryType.GRINDSTONE;   // owner 2026-11-06: mythics may be grindstoned
    }
}
