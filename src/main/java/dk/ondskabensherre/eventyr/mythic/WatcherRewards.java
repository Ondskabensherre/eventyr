package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import java.util.HashSet;
import java.util.Set;

/** A separate never-released pool, using the existing atomic serial store. No mythic definitions or limits. */
public final class WatcherRewards implements Listener {
    public static final String BLADE = "nightclaw", VEIL = "veil_of_the_unseen";
    private static final NamespacedKey SERIAL = Keys.key("watcher_serial");
    private static WatcherRewards instance;
    private final MythicStore store = new MythicStore(Eventyr.get().getDataPath().resolve("watcher-relics.yml"));
    private final Set<Item> drops = new HashSet<>();
    public static boolean unique(String id) { return BLADE.equals(id) || VEIL.equals(id); }
    public static boolean hidden(String id) { return VEIL.equals(id); }
    /** Kept outside the public content catalogue: even panel consumers of raw items.json cannot enumerate it. */
    public static dk.ondskabensherre.eventyr.content.ItemDef privateDefinition(String id) {
        if (!hidden(id)) return null;
        var d=new dk.ondskabensherre.eventyr.content.ItemDef();
        d.id=VEIL; d.name="Veil of the Unseen"; d.type="artifact"; d.tier=8; d.rarity="secret"; d.element="shadow";
        d.stats=java.util.Map.of("max_health",6.0,"armor",2.0,"move_speed",.025);
        d.lore="Wear the silence between footsteps. F (or rebind Swap Offhand to G): step through fog to the creature you look at; watch for four seconds. 45s rest. Wear it in /artifacts.";
        return d;
    }
    public static boolean valid(Player p, ItemStack item) {
        if (instance == null || item == null) return false;
        String id = ItemModule.idOf(item);
        if (!unique(id)) return false;
        MythicStore.Rec r = instance.store.all().get(id);
        return instance.store.writable() && r != null && p.getUniqueId().equals(r.holder)
                && r.serial != null && r.serial.equals(item.getPersistentDataContainer().get(SERIAL, PersistentDataType.STRING))
                && item.getAmount() == 1;
    }
    void enable() { store.load(); instance = this;
        for(var w:Bukkit.getWorlds())for(var c:w.getLoadedChunks())for(var e:c.getEntities())
            if(e instanceof Item i && unique(ItemModule.idOf(i.getItemStack())))drops.add(i);
    }
    void disable() { store.save(false); drops.clear(); instance = null; }
    void award(Player p) {
        if (!store.writable()) return;
        // Reserve BOTH before delivery. A later winner receives ordinary top loot, never replacement relics.
        for (String id : Set.of(BLADE, VEIL)) {
            MythicStore.Rec r = store.get(id);
            if (r.serial != null) continue;
            r.serial = MythicStore.newSerial(); r.holder = p.getUniqueId(); r.holderName = p.getName();
            r.status = MythicStore.WORLD; r.addLineage(p.getName(), p.getUniqueId(), "faced_the_watcher");
            store.dirty();
        }
        if (store.save(false)) deliver(p);
    }
    private void deliver(Player p) {
        if(!store.writable())return;
        for (MythicStore.Rec r : store.all().values()) {
            if (!p.getUniqueId().equals(r.holder) || !MythicStore.WORLD.equals(r.status)) continue;
            boolean carried = ArtifactModule.worn(p).stream().anyMatch(s -> r.item.equals(ItemModule.idOf(s)) && valid(p,s));
            for (ItemStack s : p.getInventory()) if (r.item.equals(ItemModule.idOf(s)) && valid(p,s)) carried = true;
            if (!carried) {
                if (p.getInventory().firstEmpty() < 0) continue; // durable escrow; never spill a second physical copy
                ItemStack s = ItemModule.get().template(r.item, 1);
                if (s == null) continue;
                s.editPersistentDataContainer(c -> c.set(SERIAL, PersistentDataType.STRING, r.serial));
                p.getInventory().addItem(s);
            }
            p.saveData(); // also retry the player save when a previous delivery is already visible in memory
            r.status = MythicStore.HELD; store.dirty(); store.save(false);
        }
    }
    void scan() {
        if(!store.writable())return; // preserve legitimate physical items while a damaged journal is repaired
        Set<String> seen = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            ArtifactModule a = ArtifactModule.get();
            if (a != null) a.filterWorn(p, s -> !unique(ItemModule.idOf(s)) || valid(p,s) && seen.add(ItemModule.idOf(s)));
            for (int i = 0; i < p.getInventory().getSize(); i++) {
                ItemStack s = p.getInventory().getItem(i); String id = ItemModule.idOf(s);
                if (unique(id) && (!valid(p,s) || !seen.add(id))) p.getInventory().setItem(i,null);
            }
            deliver(p);
        }
        drops.removeIf(i->!i.isValid());
        for(Item i:Set.copyOf(drops)){
            ItemStack stack=i.getItemStack();String id=ItemModule.idOf(stack);MythicStore.Rec r=store.all().get(id);
            if(!unique(id) || r==null || r.serial==null || !r.serial.equals(stack.getPersistentDataContainer().get(SERIAL,PersistentDataType.STRING))
                    || stack.getAmount()!=1 || !seen.add(id)){i.remove();drops.remove(i);}
        }
    }
    @EventHandler public void join(PlayerJoinEvent e) { deliver(e.getPlayer()); }
    @EventHandler(priority=EventPriority.LOWEST, ignoreCancelled=true)
    public void pickup(EntityPickupItemEvent e) {
        ItemStack s = e.getItem().getItemStack();
        if (unique(ItemModule.idOf(s)) && (!(e.getEntity() instanceof Player p) || !valid(p,s))) e.setCancelled(true);
        else if(e.getEntity() instanceof Player p && unique(ItemModule.idOf(s))){
            boolean duplicate=ArtifactModule.worn(p).stream().anyMatch(w->ItemModule.idOf(s).equals(ItemModule.idOf(w)));
            for(ItemStack own:p.getInventory())if(ItemModule.idOf(s).equals(ItemModule.idOf(own)))duplicate=true;
            if(duplicate){e.setCancelled(true);e.getItem().remove();}
        }
    }
    @EventHandler public void itemSpawn(org.bukkit.event.entity.ItemSpawnEvent e){if(unique(ItemModule.idOf(e.getEntity().getItemStack())))drops.add(e.getEntity());}
    @EventHandler public void itemsLoaded(org.bukkit.event.world.EntitiesLoadEvent e){for(var entity:e.getEntities())if(entity instanceof Item i && unique(ItemModule.idOf(i.getItemStack())))drops.add(i);}
    @EventHandler(priority=EventPriority.LOWEST,ignoreCancelled=true)
    public void falseWeapon(org.bukkit.event.entity.EntityDamageByEntityEvent e){
        if(e.getDamager() instanceof Player p && BLADE.equals(ItemModule.idOf(p.getInventory().getItemInMainHand()))
                && !valid(p,p.getInventory().getItemInMainHand()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOWEST, ignoreCancelled=true)
    public void click(InventoryClickEvent e) {
        boolean relic = unique(ItemModule.idOf(e.getCurrentItem())) || unique(ItemModule.idOf(e.getCursor()));
        if (e.getHotbarButton() >= 0) relic |= unique(ItemModule.idOf(e.getWhoClicked().getInventory().getItem(e.getHotbarButton())));
        if(e.getClick()==ClickType.SWAP_OFFHAND)relic|=unique(ItemModule.idOf(e.getWhoClicked().getInventory().getItemInOffHand()));
        if (!relic) return;
        if(e.getCurrentItem()!=null && e.getCurrentItem().getType()==org.bukkit.Material.BUNDLE
                || e.getCursor()!=null && e.getCursor().getType()==org.bukkit.Material.BUNDLE){e.setCancelled(true);return;}
        boolean ownSlots = e.getView().getTopInventory().getType() == InventoryType.CRAFTING;
        // Artifact slots manage their own moves and validate before equip. All other storage/creative copying is refused.
        boolean artifact = ArtifactModule.artifactMenu(e.getView().getTopInventory());
        if (e instanceof InventoryCreativeEvent || !ownSlots && !artifact || e.getAction() == InventoryAction.CLONE_STACK
                || e.getAction() == InventoryAction.COLLECT_TO_CURSOR) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOWEST, ignoreCancelled=true)
    public void drag(InventoryDragEvent e) {
        if (unique(ItemModule.idOf(e.getOldCursor())) && e.getView().getTopInventory().getType()!=InventoryType.CRAFTING) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOWEST, ignoreCancelled=true)
    public void move(InventoryMoveItemEvent e) { if(unique(ItemModule.idOf(e.getItem()))) e.setCancelled(true); }
    @EventHandler(priority=EventPriority.LOWEST, ignoreCancelled=true)
    public void hopper(InventoryPickupItemEvent e) { if(unique(ItemModule.idOf(e.getItem().getItemStack()))) e.setCancelled(true); }
    @EventHandler(priority=EventPriority.LOWEST, ignoreCancelled=true)
    public void frame(PlayerInteractEntityEvent e) {
        if (unique(ItemModule.idOf(e.getPlayer().getInventory().getItem(e.getHand())))) e.setCancelled(true);
    }
}
