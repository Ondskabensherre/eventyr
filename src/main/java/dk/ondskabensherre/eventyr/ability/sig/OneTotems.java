package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.EntityEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.WorldBorder;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Totems of part one: cinderborn, hearthbound_return and last_fury (on lethal damage), kept_soul (keeps the
 * inventory on death, any slot) and kinbond (off-hand, saves a nearby teammate). Activation order: a held vanilla
 * Totem of Undying resolves first, then the off-hand Eventyr totem, then the main hand.
 */
final class OneTotems implements Listener {

    private static final String KEPT_SOUL = "kept_soul_totem";
    private static final String KINBOND = "kinbond_totem";

    private record Fury(long until, UUID killer, double healPercent, BukkitTask task) {}

    private static final Map<UUID, Fury> FURY = new HashMap<>();

    private OneTotems() {}

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new OneTotems(), OneFx.pl());
        m.registerSignature("cinderborn", OneTotems::cinderborn);
        m.registerSignature("hearthbound_return", OneTotems::hearthbound);
        m.registerSignature("last_fury", OneTotems::lastFury);
        m.registerSignature("kept_soul", ctx -> false);   // resolved in the death listener (any slot)
        m.registerSignature("kinbond", ctx -> false);     // resolved in the teammate damage listener
        OneFx.onDisable(() -> {
            for (UUID u : FURY.keySet()) {
                Player p = Bukkit.getPlayer(u);
                if (p != null) p.setWorldBorder(null);
            }
            FURY.clear();
        });
    }

    // ------------------------------------------------------------------ shared

    private static boolean vanillaTotem(LivingEntity p) {
        var eq = p.getEquipment();
        if (eq == null) return false;
        for (ItemStack s : new ItemStack[]{eq.getItemInMainHand(), eq.getItemInOffHand()}) {
            if (s.getType() == Material.TOTEM_OF_UNDYING && !ItemModule.isCustom(s)) return true;
        }
        return false;
    }

    /** An Eventyr totem that saves its own holder from lethal damage. */
    private static boolean savesLife(ItemStack s) {
        String id = ItemModule.idOf(s);
        ItemDef def = ItemModule.defOf(s);
        return id != null && id.endsWith("_totem") && AbilityModule.has(def, "on_hurt");
    }

    private static boolean anyTotem(LivingEntity p) {
        if (vanillaTotem(p)) return true;
        var eq = p.getEquipment();
        if (eq == null) return false;
        for (ItemStack s : new ItemStack[]{eq.getItemInMainHand(), eq.getItemInOffHand()}) {
            String id = ItemModule.idOf(s);
            if (id != null && id.endsWith("_totem")) return true;
        }
        return false;
    }

    private static boolean lethal(EntityDamageEvent e, LivingEntity v) {
        return e.getFinalDamage() >= v.getHealth() + v.getAbsorptionAmount();
    }

    /** The holder if this totem should save them now, else null. */
    private static Player saving(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || !(ctx.event() instanceof EntityDamageEvent e) || e.isCancelled() || !lethal(e, p)) return null;
        if (vanillaTotem(p)) return null;
        String id = ItemModule.idOf(ctx.item());
        if (id == null) return null;
        PlayerInventory inv = p.getInventory();
        if (!id.equals(ItemModule.idOf(inv.getItemInOffHand()))) {
            if (!id.equals(ItemModule.idOf(inv.getItemInMainHand()))) return null;
            if (TotemRules.offhandSaves(inv.getItemInOffHand(), e, p)) return null; // the off-hand totem resolves first
        }
        return p;
    }

    /** Removes one totem of {@code id} from the hands (off-hand first) and plays the totem animation. */
    private static void consume(Player p, String id, Color colour) {
        PlayerInventory inv = p.getInventory();
        EquipmentSlot slot = id.equals(ItemModule.idOf(inv.getItemInOffHand())) ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND;
        p.playEffect(EntityEffect.PROTECTED_FROM_DEATH);
        ItemStack s = inv.getItem(slot);
        if (id.equals(ItemModule.idOf(s))) {
            s.setAmount(s.getAmount() - 1);
            inv.setItem(slot, s.getAmount() <= 0 ? null : s);
        }
        Location c = OneFx.center(p);
        OneFx.dust(c, colour, 1.6f, 40, 0.6);
        OneFx.fx(c, Particle.TOTEM_OF_UNDYING, 30, 0.4, 0.5);
        AdvancementModule.event(p, "totem_saved");
        AdvancementModule.addUnique(p, "unique_totems", id);
    }

    private static void revive(Player p, EntityDamageEvent e, double health) {
        e.setCancelled(true);
        p.setHealth(Math.max(1, Math.min(OneFx.maxHealth(p), health)));
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setNoDamageTicks(20);
    }

    private static LivingEntity attacker(EntityDamageEvent e) {
        if (!(e instanceof EntityDamageByEntityEvent be)) return null;
        Entity d = be.getDamager();
        if (d instanceof Projectile pr && pr.getShooter() instanceof LivingEntity le) return le;
        return d instanceof LivingEntity le ? le : null;
    }

    // ------------------------------------------------------------------ cinderborn

    private static boolean cinderborn(AbilityContext ctx) {
        Player p = saving(ctx);
        if (p == null) return false;
        EntityDamageEvent e = (EntityDamageEvent) ctx.event();
        boolean lava = e.getCause() == EntityDamageEvent.DamageCause.LAVA;
        revive(p, e, ctx.num("health", 10));
        p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, (int) ctx.num("fire_res_ticks", 600), 0, false, true, true));
        consume(p, ItemModule.idOf(ctx.item()), Color.fromRGB(0xFF7A1A));
        if (lava) p.setVelocity(new Vector(0, 1.0, 0));
        double radius = ctx.num("radius", 5);
        double dmg = ctx.num("damage", 8);
        int ignite = (int) (ctx.num("ignite_seconds", 5) * 20);
        Location at = p.getLocation();
        OneFx.snd(at, Sound.ITEM_FIRECHARGE_USE, 1.4f, 0.6f);
        OneFx.snd(at, Sound.ENTITY_BLAZE_SHOOT, 1.2f, 0.5f);
        OneFx.snd(at, Sound.ITEM_TOTEM_USE, 0.8f, 0.8f);
        OneFx.fx(at.clone().add(0, 1, 0), Particle.LAVA, 20, 0.5, 0);
        OneFx.loop(0, 1, t -> {
            double r = radius * Math.min(1, (t + 1) / 8.0);
            Location c = at.clone().add(0, 0.2, 0);
            OneFx.ring(c, r, (int) (12 + r * 6), Particle.FLAME, null);
            OneFx.ring(c.clone().add(0, 0.4, 0), r * 0.92, (int) (6 + r * 3), Particle.SMALL_FLAME, null);
            if (t == 7) {
                OneFx.ring(c, radius, 24, Particle.LAVA, null);
                OneFx.snd(at, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.4f);
                for (LivingEntity v : OneFx.near(p, at, radius + 0.5)) {
                    Damage.deal(p, v, dmg, DamageType.IN_FIRE);
                    v.setFireTicks(Math.max(v.getFireTicks(), ignite));
                    Damage.knock(v, at, 0.6, 0.3);
                }
                return false;
            }
            return true;
        }, null);
        p.sendActionBar(Component.text("You rise from your own ashes.", TextColor.color(0xFF8A2A)));
        return true;
    }

    // ------------------------------------------------------------------ hearthbound_return

    private static boolean hearthbound(AbilityContext ctx) {
        Player p = saving(ctx);
        if (p == null) return false;
        revive(p, (EntityDamageEvent) ctx.event(), ctx.num("health", 4));
        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, (int) ctx.num("resistance_ticks", 40), 3, false, true, true));
        consume(p, ItemModule.idOf(ctx.item()), Color.fromRGB(0xFFC46B));
        int delay = (int) ctx.num("delay", 20);
        OneFx.snd(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1f, 1.2f);
        OneFx.loop(0, 2, t -> {
            if (!p.isOnline() || p.isDead()) return false;
            Location l = p.getLocation();
            OneFx.ring(l.clone().add(0, 0.1 + t * 0.05, 0), 0.9 - t * 0.02, 14, Particle.PORTAL, null);
            OneFx.dust(OneFx.center(p), Color.fromRGB(0xFFC46B), 1.1f, 3, 0.5);
            if (t < delay) return true;
            Location home = p.getRespawnLocation();
            if (home == null) home = Bukkit.getWorlds().getFirst().getSpawnLocation();
            OneFx.fx(OneFx.center(p), Particle.PORTAL, 80, 0.4, 1.0);
            OneFx.snd(l, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.8f);
            p.teleport(home);
            p.setFallDistance(0);
            OneFx.fx(OneFx.center(p), Particle.REVERSE_PORTAL, 80, 0.4, 0.3);
            OneFx.snd(home, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.1f);
            OneFx.snd(home, Sound.BLOCK_BEACON_ACTIVATE, 0.6f, 1.6f);
            p.sendActionBar(Component.text("The hearth calls you home.", TextColor.color(0xFFC46B)));
            return false;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ last_fury

    private static boolean lastFury(AbilityContext ctx) {
        Player p = saving(ctx);
        if (p == null || FURY.containsKey(p.getUniqueId())) return false;
        EntityDamageEvent e = (EntityDamageEvent) ctx.event();
        LivingEntity killer = attacker(e);
        revive(p, e, ctx.num("health", 2));
        consume(p, ItemModule.idOf(ctx.item()), Color.fromRGB(0xC40E1E));
        int duration = (int) ctx.num("duration", 200);
        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, duration, 1, false, true, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, duration, 1, false, true, true));
        OneFx.snd(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 1.2f, 0.8f);
        OneFx.snd(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 2f, 0.7f);
        p.showTitle(net.kyori.adventure.title.Title.title(Component.text("LAST FURY", TextColor.color(0xE0202A)),
                Component.text("Kill, or fall.", NamedTextColor.GRAY)));
        long until = OneFx.now() + duration;
        UUID u = p.getUniqueId();
        BukkitTask task = OneFx.loop(0, 1, t -> {
            Fury f = FURY.get(u);
            if (f == null || f.until() != until) return false;
            if (!p.isOnline() || p.isDead()) {
                endFury(u);
                return false;
            }
            if (t % 10 == 0) vignette(p, t % 20 == 0 ? 0.85 : 0.55);
            if (t % 20 == 0) {
                p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.5f, 0.9f + 0.3f * t / duration);
                int left = (duration - t) / 20;
                p.sendActionBar(Component.text("LAST FURY · " + left + "s", TextColor.color(0xE0202A)));
            }
            if (t % 3 == 0) OneFx.dust(OneFx.center(p), Color.fromRGB(0xC40E1E), 1.2f, 2, 0.35);
            if (t >= duration) {
                failFury(p, f);
                return false;
            }
            return true;
        }, null);
        FURY.put(u, new Fury(until, killer == null ? null : killer.getUniqueId(), ctx.num("heal_percent", 0.5), task));
        vignette(p, 0.85);
        return true;
    }

    private static void vignette(Player p, double strength) {
        WorldBorder wb = Bukkit.createWorldBorder();
        wb.setCenter(p.getLocation().getX(), p.getLocation().getZ());
        wb.setSize(3000);
        wb.setWarningDistance((int) (1500 / Math.max(0.05, 1 - strength)));
        p.setWorldBorder(wb);
    }

    private static void endFury(UUID u) {
        Fury f = FURY.remove(u);
        if (f != null) OneFx.cancel(f.task());
        Player p = Bukkit.getPlayer(u);
        if (p != null) p.setWorldBorder(null);
    }

    private static void failFury(Player p, Fury f) {
        endFury(p.getUniqueId());
        OneFx.snd(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 2f, 0.4f);
        Entity killer = f.killer() == null ? null : Bukkit.getEntity(f.killer());
        DamageSource src = killer instanceof LivingEntity le && le.isValid()
                ? DamageSource.builder(DamageType.MAGIC).withCausingEntity(le).build()
                : DamageSource.builder(DamageType.MAGIC).build();
        p.setNoDamageTicks(0);
        p.damage(Math.max(1000, OneFx.maxHealth(p) * 10), src); // other totems may still save them
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFuryHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !FURY.containsKey(p.getUniqueId())) return;
        if (e.getFinalDamage() < p.getHealth() + p.getAbsorptionAmount() - 1) return;
        e.setCancelled(true);
        p.setHealth(1);
        p.playHurtAnimation(0);
        OneFx.snd(p.getLocation(), Sound.ENTITY_PLAYER_HURT, 1f, 0.7f);
    }

    @EventHandler
    public void onFuryKill(EntityDeathEvent e) {
        Player k = e.getEntity().getKiller();
        if (k == null || e.getEntity().equals(k)) return;
        Fury f = FURY.get(k.getUniqueId());
        if (f == null || !(e.getEntity() instanceof Enemy || e.getEntity() instanceof Player)) return;
        endFury(k.getUniqueId());
        OneFx.heal(k, OneFx.maxHealth(k) * f.healPercent());
        k.removePotionEffect(PotionEffectType.STRENGTH);
        k.removePotionEffect(PotionEffectType.SPEED);
        OneFx.fx(OneFx.center(k), Particle.HEART, 8, 0.5, 0);
        OneFx.snd(k.getLocation(), Sound.ITEM_TOTEM_USE, 0.7f, 1.4f);
        OneFx.snd(k.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 0.8f);
        k.sendActionBar(Component.text("The fury is sated. You live.", TextColor.color(0xFFD27A)));
    }

    // ------------------------------------------------------------------ kept_soul

    /**
     * LOW: keepInventory is decided before anything moves items into the drops (worn backpack at NORMAL, journal at
     * HIGH, corpse at HIGHEST). Colosseum deaths (LOWEST) already keep everything and do not use up the totem.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onDeath(PlayerDeathEvent e) {
        if (e.getKeepInventory()) return;
        Player p = e.getEntity();
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!KEPT_SOUL.equals(ItemModule.idOf(s))) continue;
            s.setAmount(s.getAmount() - 1);
            inv.setItem(i, s.getAmount() <= 0 ? null : s);
            e.setKeepInventory(true);
            e.setKeepLevel(true);
            e.getDrops().clear();
            e.setDroppedExp(0);
            p.playEffect(EntityEffect.PROTECTED_FROM_DEATH);
            Location c = OneFx.center(p);
            OneFx.fx(c, Particle.SOUL, 30, 0.4, 0.05);
            OneFx.dust(c, Color.fromRGB(0x6FE3E0), 1.4f, 30, 0.5);
            OneFx.snd(c, Sound.PARTICLE_SOUL_ESCAPE, 1.4f, 0.8f);
            p.sendMessage(Component.text("Your soul was kept.", TextColor.color(0x6FE3E0)));
            AdvancementModule.event(p, "totem_saved");
            AdvancementModule.addUnique(p, "unique_totems", KEPT_SOUL);
            return;
        }
    }

    // ------------------------------------------------------------------ kinbond

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeammateLethal(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player v) || !lethal(e, v) || anyTotem(v)) return;
        Player holder = null;
        double bestRadius = 0;
        for (Player h : v.getWorld().getPlayers()) {
            if (h.equals(v) || h.isDead() || !KINBOND.equals(ItemModule.idOf(h.getInventory().getItemInOffHand()))) continue;
            if (!Targets.teammates(h, v)) continue;
            double radius = OneFx.param("kinbond", "radius", 16);
            double d = h.getLocation().distanceSquared(v.getLocation());
            if (d <= radius * radius && (holder == null || d < bestRadius)) {
                holder = h;
                bestRadius = d;
            }
        }
        if (holder == null) return;
        revive(v, e, OneFx.param("kinbond", "revive_health", 8));
        v.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, (int) OneFx.param("kinbond", "regen_ticks", 100), 1, false, true, true));
        v.playEffect(EntityEffect.PROTECTED_FROM_DEATH);
        ItemStack s = holder.getInventory().getItemInOffHand();
        s.setAmount(s.getAmount() - 1);
        holder.getInventory().setItemInOffHand(s.getAmount() <= 0 ? null : s);
        double cost = OneFx.param("kinbond", "cost", 4);
        holder.setHealth(Math.max(1, holder.getHealth() - cost));
        holder.playHurtAnimation(0);
        Color gold = Color.fromRGB(0xF2C230);
        OneFx.line(holder.getEyeLocation().add(0, -0.3, 0), OneFx.center(v), 0.3, Particle.DUST, new Particle.DustOptions(gold, 1.2f));
        OneFx.dust(OneFx.center(v), gold, 1.6f, 30, 0.6);
        OneFx.fx(OneFx.center(v), Particle.TOTEM_OF_UNDYING, 25, 0.4, 0.4);
        OneFx.snd(v.getLocation(), Sound.ITEM_TOTEM_USE, 0.8f, 1.2f);
        OneFx.snd(holder.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 1f, 1.4f);
        v.sendActionBar(Component.text(holder.getName() + "'s kinbond holds you here.", TextColor.color(0xF2C230)));
        holder.sendActionBar(Component.text("Your kinbond saved " + v.getName() + ".", TextColor.color(0xF2C230)));
        AdvancementModule.event(v, "totem_saved");
        AdvancementModule.addUnique(holder, "unique_totems", KINBOND);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        endFury(e.getPlayer().getUniqueId());
    }
}
