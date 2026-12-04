package dk.ondskabensherre.eventyr.casino;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Wandering Gambler: a mannequin in the pack's gambler skin that shows up near a random player now and then (about
 * once an hour), stays about 20 minutes and then leaves. Right-click him for the free daily spin, loot crates for
 * emeralds and a coin flip. Can't be hurt or pushed.
 */
final class Gambler implements Listener {

    static final NamespacedKey MARK = Keys.key("gambler");
    private static final int[] CRATE_PRICE = {80, 200, 480};   // owner 2026-11-03: 5x the earlier 16/40/96

    private final CasinoModule casino;
    private BukkitTask task;
    private Mannequin current;
    private long leaveAt;

    Gambler(CasinoModule casino) {
        this.casino = casino;
    }

    void start() {
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.casino.Gambler").runTaskTimer(Eventyr.get(), this::tick, 1200L, 1200L);   // every minute
    }

    void stop() {
        if (task != null) task.cancel();
        leave(false);
    }

    private void tick() {
        if (current != null && (!current.isValid() || System.currentTimeMillis() > leaveAt)) leave(true);
        if (current != null) return;
        if (ThreadLocalRandom.current().nextDouble() > 1.0 / 50) return;     // about once every 50 minutes
        List<Player> ps = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().getEnvironment() == World.Environment.NORMAL && !p.isDead() && p.getVehicle() == null
                    && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)) ps.add(p);
        }
        if (ps.isEmpty()) return;
        spawnNear(ps.get(ThreadLocalRandom.current().nextInt(ps.size())));
    }

    /** Spawns the gambler 12-24 blocks from {@code p}; false if no spot was found. */
    boolean spawnNear(Player p) {
        World w = p.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int tries = 0; tries < 12; tries++) {
            double a = r.nextDouble() * Math.PI * 2, d = 12 + r.nextDouble() * 12;
            int x = (int) (p.getLocation().getX() + Math.cos(a) * d), z = (int) (p.getLocation().getZ() + Math.sin(a) * d);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Location at = dk.ondskabensherre.eventyr.util.SpawnSpots.near(w, x, z, p.getLocation().getBlockY(), 12);   // surface or cave
            if (at == null) continue;
            at.setDirection(p.getLocation().toVector().subtract(at.toVector()));   // faces the player he came for
            at.setPitch(0);
            current = w.spawn(at, Mannequin.class, t -> {
                // a player-shaped NPC wearing the pack's own skin (assets/eventyr/textures/entity/gambler.png)
                t.setProfile(ResolvableProfile.resolvableProfile().name("Gambler")
                        .skinPatch(skin -> skin.body(Key.key("eventyr", "entity/gambler")).model(PlayerTextures.SkinModel.CLASSIC))
                        .build());
                t.customName(Component.text("Wandering Gambler", TextColor.color(0xFFD34D)));
                t.setCustomNameVisible(true);
                t.setDescription(Component.text("Free spin & loot crates", NamedTextColor.GRAY));
                t.setImmovable(true);
                t.setInvulnerable(true);
                t.setPersistent(false);
                t.getPersistentDataContainer().set(MARK, PersistentDataType.BYTE, (byte) 1);
                dress(t.getEquipment());
            });
            leaveAt = System.currentTimeMillis() + 20 * 60_000L;
            w.spawnParticle(Particle.HAPPY_VILLAGER, at.clone().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0);
            for (Player near : w.getPlayers()) {
                if (near.getLocation().distanceSquared(at) < 120 * 120) {
                    near.sendMessage(Component.text("🎲 A Wandering Gambler has set up nearby (" + at.getBlockX() + ", " + at.getBlockZ()
                            + "). Find him for a free spin and loot crates! He leaves in 20 minutes.", TextColor.color(0xFFD34D)));
                    near.playSound(near.getLocation(), Sound.ENTITY_WANDERING_TRADER_YES, 1f, 1.2f);
                }
            }
            return true;
        }
        return false;
    }

    /** An emerald block in one hand, gold in the other; none of it ever drops. */
    private static void dress(EntityEquipment eq) {
        eq.setItemInMainHand(new ItemStack(Material.EMERALD_BLOCK));
        eq.setItemInOffHand(new ItemStack(Material.GOLD_INGOT));
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            try { eq.setDropChance(slot, 0f); } catch (IllegalArgumentException ignored) { }   // slots a mannequin lacks
        }
    }

    private void leave(boolean poof) {
        if (current != null && current.isValid()) {
            if (poof) current.getWorld().spawnParticle(Particle.POOF, current.getLocation().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.02);
            current.remove();
        }
        current = null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTalk(PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if (!t.getPersistentDataContainer().has(MARK)) return;
        e.setCancelled(true);
        open(e.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(MARK)) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ menu

    static final class Menu implements InventoryHolder {
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static ItemStack named(Material m, String name, NamedTextColor c, String... lore) {
        ItemStack s = new ItemStack(m);
        s.editMeta(meta -> {
            meta.displayName(Component.text(name, c).decoration(TextDecoration.ITALIC, false));
            List<Component> l = new ArrayList<>();
            for (String x : lore) l.add(Component.text(x, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            meta.lore(l);
        });
        return s;
    }

    void open(Player p) {
        Menu m = new Menu();
        m.inv = Bukkit.createInventory(m, 27, Component.text("Wandering Gambler"));
        draw(p, m.inv);
        p.openInventory(m.inv);
        p.playSound(p.getLocation(), Sound.ENTITY_WANDERING_TRADER_TRADE, 1f, 1.1f);
    }

    private void draw(Player p, Inventory inv) {
        ItemStack bg = named(Material.BLACK_STAINED_GLASS_PANE, " ", NamedTextColor.GRAY);
        for (int i = 0; i < 27; i++) inv.setItem(i, bg);
        long left = casino.dailyLeft(p);
        inv.setItem(10, left == 0
                ? named(Material.CLOCK, "Free daily spin!", NamedTextColor.GREEN, "Click: emeralds, XP or a loot crate.", "Once a day.")
                : named(Material.GRAY_DYE, "Free spin used", NamedTextColor.GRAY, "Next one in " + left / 3600_000L + " h " + left / 60_000L % 60 + " min."));
        String[] names = {"Common", "Rare", "Epic"};
        Material[] icons = {Material.LIGHT_GRAY_SHULKER_BOX, Material.BLUE_SHULKER_BOX, Material.PURPLE_SHULKER_BOX};
        for (int i = 0; i < 3; i++) {
            inv.setItem(12 + i, named(icons[i], "Buy a " + names[i] + " loot crate", NamedTextColor.AQUA,
                    "Price: " + CRATE_PRICE[i] + " emeralds", "Right-click the ground with it to open."));
        }
        inv.setItem(16, named(Material.GOLD_NUGGET, "Coin flip: 5 emeralds", NamedTextColor.GOLD, "Heads: you get 10 back.", "Tails: he keeps them."));
    }

    private static boolean pay(Player p, int n) {
        if (!p.getInventory().containsAtLeast(new ItemStack(Material.EMERALD), n)) return false;
        p.getInventory().removeItem(new ItemStack(Material.EMERALD, n));
        return true;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int s = e.getRawSlot();
        if (s == 10) {
            casino.daily(p);
        } else if (s >= 12 && s <= 14) {
            int i = s - 12;
            // build the crate before taking emeralds: a crate missing from content must never eat the payment
            ItemStack crate = ItemModule.get().create(CasinoModule.CRATES[i], 1);
            if (crate == null) { p.sendActionBar(Component.text("He's out of crates right now.", NamedTextColor.RED)); return; }
            if (!pay(p, CRATE_PRICE[i])) { p.sendActionBar(Component.text("You need " + CRATE_PRICE[i] + " emeralds.", NamedTextColor.RED)); return; }
            CasinoModule.give(p, crate);
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1.2f);
        } else if (s == 16) {
            if (!pay(p, 5)) { p.sendActionBar(Component.text("You need 5 emeralds.", NamedTextColor.RED)); return; }
            if (ThreadLocalRandom.current().nextDouble() < 0.48) {
                CasinoModule.give(p, new ItemStack(Material.EMERALD, 10));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.6f);
                p.sendActionBar(Component.text("Heads! +10 emeralds", NamedTextColor.GREEN));
            } else {
                p.playSound(p.getLocation(), Sound.ENTITY_WANDERING_TRADER_NO, 1f, 1f);
                p.sendActionBar(Component.text("Tails. Better luck next time!", NamedTextColor.GRAY));
            }
        } else {
            return;
        }
        draw(p, e.getView().getTopInventory());
    }
}
