package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.LootContext;
import org.bukkit.loot.LootTable;
import org.bukkit.loot.Lootable;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Close-quarters signatures: weapon procs on hit and kill (arc_weld, chorus_scatter, double_echo, feeding_frenzy,
 * gilded_greed, gore_toss, gravemark, headsmans_verdict, kings_tithe, funeral_pyre), empowered strikes
 * (blood_covenant, crushing_pull) and gap closers (boarding_action, folded_lash, constrict).
 */
final class OneMelee implements Listener {

    private static final Color BLOOD = Color.fromRGB(0x9E0B0B);
    private static final Color GOLD = Color.fromRGB(0xF2C230);
    private static final org.bukkit.NamespacedKey FRENZY = Keys.key("one_frenzy");
    private static final org.bukkit.NamespacedKey GRAVEMARK = Keys.key("gravemark");

    private record Covenant(int[] hits, long until, double bonus, double lifesteal) {}
    private record Scatter(int count, long last) {}
    private record Frenzy(UUID target, int stacks, long last) {}
    private record Greed(int stacks, long last) {}
    private record Mark(UUID owner, long until, double radius, double damage, int wither) {}
    private record Verdict(UUID owner, long created, long until, TextDisplay display) {}
    private record Field(long until, double radius, double damage, double launch, BukkitTask task) {}

    private static final Map<UUID, Covenant> COVENANTS = new HashMap<>();
    private static final Map<String, Scatter> SCATTERS = new HashMap<>();
    private static final Map<UUID, Frenzy> FRENZIES = new HashMap<>();
    private static final Map<UUID, Greed> GREED = new HashMap<>();
    private static final Map<UUID, Mark> MARKS = new HashMap<>();
    private static final Map<UUID, Verdict> VERDICTS = new HashMap<>();
    private static final Map<UUID, Long> CONFUSED = new HashMap<>();
    private static final Map<UUID, UUID> CONFUSED_BY = new HashMap<>();
    private static final Map<UUID, Field> FIELDS = new HashMap<>();
    private static final Map<UUID, Deque<BlockDisplay>> PYRES = new HashMap<>();

    private OneMelee() {}

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new OneMelee(), OneFx.pl());
        m.registerSignature("arc_weld", OneMelee::arcWeld);
        m.registerSignature("blood_covenant", OneMelee::bloodCovenant);
        m.registerSignature("chorus_scatter", OneMelee::chorusScatter);
        m.registerSignature("crushing_pull", OneMelee::crushingPull);
        m.registerSignature("double_echo", OneMelee::doubleEcho);
        m.registerSignature("feeding_frenzy", OneMelee::feedingFrenzy);
        m.registerSignature("gilded_greed", OneMelee::gildedGreed);
        m.registerSignature("gore_toss", OneMelee::goreToss);
        m.registerSignature("gravemark", OneMelee::gravemark);
        m.registerSignature("headsmans_verdict", OneMelee::headsmansVerdict);
        m.registerSignature("kings_tithe", OneMelee::kingsTithe);
        m.registerSignature("funeral_pyre", OneMelee::funeralPyre);
        m.registerSignature("boarding_action", OneMelee::boardingAction);
        m.registerSignature("folded_lash", OneMelee::foldedLash);
        m.registerSignature("constrict", OneMelee::constrict);
        OneFx.onDisable(() -> {
            for (Player p : Bukkit.getOnlinePlayers()) clearFrenzy(p);
            for (Entity e : allMarked()) e.getPersistentDataContainer().remove(GRAVEMARK);
            COVENANTS.clear(); SCATTERS.clear(); FRENZIES.clear(); GREED.clear(); MARKS.clear(); VERDICTS.clear();
            CONFUSED.clear(); CONFUSED_BY.clear(); FIELDS.clear(); PYRES.clear();
        });
    }

    private static boolean hitOk(AbilityContext ctx) {
        return ctx.target() != null && OneFx.foe(ctx.caster(), ctx.target());
    }

    // ------------------------------------------------------------------ arc_weld

    private static boolean arcWeld(AbilityContext ctx) {
        if (!hitOk(ctx)) return false;
        LivingEntity t = ctx.target();
        LivingEntity c = ctx.caster();
        int root = (int) ctx.num("root_ticks", 30);
        double burn = ctx.num("burn_damage", 4);
        int pulses = Math.max(1, root / 10);
        OneFx.root(t, root);
        OneFx.snd(t.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.6f, 2f);
        OneFx.snd(t.getLocation(), Sound.ENTITY_BLAZE_HURT, 0.5f, 1.8f);
        OneFx.line(c.getEyeLocation().add(0, -0.4, 0), OneFx.center(t), 0.3, Particle.ELECTRIC_SPARK, null);
        OneFx.loop(0, 2, tk -> {
            if (!t.isValid() || t.isDead() || tk > root) return false;
            Location feet = t.getLocation().add(0, 0.05, 0);
            OneFx.dustRing(feet, 0.6 + 0.1 * Math.sin(tk), 8, Color.fromRGB(0xFF8A1F), 0.9f);
            OneFx.fx(feet, Particle.ELECTRIC_SPARK, 3, 0.3, 0.05);
            if (tk > 0 && tk % 10 == 0) {
                Damage.deal(c, t, burn / pulses);
                OneFx.fx(feet.clone().add(0, 0.3, 0), Particle.LAVA, 1, 0.2, 0);
                OneFx.snd(feet, Sound.BLOCK_FIRE_EXTINGUISH, 0.3f, 1.8f);
            }
            return true;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ blood_covenant

    private static boolean bloodCovenant(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        double cost = ctx.num("cost", 6);
        if (p.getHealth() <= cost) {
            p.sendActionBar(Component.text("Your blood runs too thin.", NamedTextColor.DARK_RED));
            return false;
        }
        p.setHealth(Math.max(1, p.getHealth() - cost));
        p.playHurtAnimation(0);
        int hits = (int) ctx.num("hits", 5);
        long until = OneFx.now() + (long) ctx.num("window", 200);
        Covenant cv = new Covenant(new int[]{hits}, until, ctx.num("bonus", 8), ctx.num("lifesteal", 0.5));
        COVENANTS.put(p.getUniqueId(), cv);
        OneFx.snd(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.4f, 0.8f);
        OneFx.snd(p.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.6f, 0.5f);
        BlockData blood = Material.REDSTONE_BLOCK.createBlockData();
        OneFx.fx(OneFx.center(p), Particle.BLOCK, 40, 0.4, 0.1, blood);
        for (int i = 0; i < 3; i++) OneFx.dustRing(p.getLocation().add(0, 0.4 + i * 0.6, 0), 1.2 - i * 0.25, 18, BLOOD, 1.3f);
        OneFx.loop(0, 4, t -> {
            Covenant cur = COVENANTS.get(p.getUniqueId());
            if (cur != cv || !p.isOnline() || OneFx.now() > cv.until() || cv.hits()[0] <= 0) {
                if (COVENANTS.get(p.getUniqueId()) == cv) COVENANTS.remove(p.getUniqueId());
                return false;
            }
            double a = t * 0.35;
            Location l = p.getLocation().add(Math.cos(a) * 0.7, 0.2 + (t % 40) / 40.0 * 1.6, Math.sin(a) * 0.7);
            OneFx.dust(l, BLOOD, 1.1f, 2, 0.05);
            if (t % 20 == 0) OneFx.snd(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.5f, 1.1f);
            return true;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ chorus_scatter

    private static boolean chorusScatter(AbilityContext ctx) {
        if (!hitOk(ctx)) return false;
        LivingEntity t = ctx.target();
        String key = ctx.caster().getUniqueId() + ":" + t.getUniqueId();
        long now = OneFx.now();
        long window = (long) ctx.num("window", 100);
        int limit = (int) ctx.num("scatter_limit", 3);
        Scatter prev = SCATTERS.get(key);
        int count = prev == null || now - prev.last() > window ? 1 : prev.count() + 1;
        if (SCATTERS.size() > 256) SCATTERS.entrySet().removeIf(en -> now - en.getValue().last() > window);
        Location from = OneFx.center(t);
        if (count >= limit) {
            SCATTERS.remove(key);
            Damage.deal(ctx.caster(), t, ctx.num("bonus", 12));
            OneFx.fx(from, Particle.REVERSE_PORTAL, 80, 0.4, 0.6);
            OneFx.fx(from, Particle.DRAGON_BREATH, 30, 0.3, 0.05, 1f);
            OneFx.fx(from, Particle.BLOCK, 30, 0.3, 0.1, Material.PURPUR_BLOCK.createBlockData());
            OneFx.snd(from, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 1.2f, 0.6f);
            OneFx.snd(from, Sound.ENTITY_SHULKER_BULLET_HIT, 1f, 0.5f);
            if (ctx.caster() instanceof Player p) p.sendActionBar(Component.text("Shattered!", NamedTextColor.LIGHT_PURPLE));
            return true;
        }
        SCATTERS.put(key, new Scatter(count, now));
        if (!OneFx.isBoss(t)) {
            Location to = OneFx.randomSafe(t.getLocation(), ctx.num("distance", 8));
            if (to != null) {
                to.setYaw(t.getLocation().getYaw());
                to.setPitch(t.getLocation().getPitch());
                OneFx.fx(from, Particle.PORTAL, 50, 0.3, 0.6);
                OneFx.snd(from, Sound.ITEM_CHORUS_FRUIT_TELEPORT, 1f, 1.1f);
                OneFx.later(1, () -> {
                    if (!t.isValid()) return;
                    t.teleport(to);
                    OneFx.stopFall(t);
                    OneFx.fx(OneFx.center(t), Particle.REVERSE_PORTAL, 40, 0.3, 0.2);
                    OneFx.snd(to, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.4f);
                });
            }
        } else {
            OneFx.fx(from, Particle.PORTAL, 30, 0.4, 0.4);
        }
        for (int i = 0; i < count; i++) OneFx.fx(from.clone().add(0, t.getHeight() / 2 + 0.4 + i * 0.25, 0), Particle.WITCH, 3, 0.05, 0);
        return true;
    }

    // ------------------------------------------------------------------ crushing_pull

    private static boolean crushingPull(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 10);
        double pull = ctx.num("pull", 0.3);
        long ticks = (long) ctx.num("field_ticks", 80);
        Field old = FIELDS.remove(c.getUniqueId());
        if (old != null) OneFx.cancel(old.task());
        OneFx.snd(c.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 0.5f);
        OneFx.snd(c.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.8f, 0.6f);
        if (c instanceof Player p) p.sendActionBar(Component.text("Gravity field · left-click to SLAM", NamedTextColor.LIGHT_PURPLE));
        long until = OneFx.now() + ticks;
        BukkitTask task = OneFx.loop(0, 1, t -> {
            Field f = FIELDS.get(c.getUniqueId());
            if (f == null || f.until() != until || !c.isValid() || c.isDead()) return false;
            if (OneFx.now() > until) {
                FIELDS.remove(c.getUniqueId());
                return false;
            }
            Location cl = c.getLocation();
            if (t % 2 == 0) {
                double rr = radius * (1 - (t % 20) / 20.0);
                OneFx.ring(cl.clone().add(0, 0.15, 0), rr, 28, Particle.PORTAL, null);
                OneFx.ring(cl.clone().add(0, 0.15, 0), radius, 32, Particle.DUST, new Particle.DustOptions(Color.fromRGB(0x7A2BD6), 1.2f));
            }
            for (LivingEntity e : OneFx.near(c, cl, radius)) {
                if (OneFx.isBoss(e)) continue;
                Vector to = cl.toVector().subtract(e.getLocation().toVector());
                if (to.lengthSquared() < 2.5) continue;
                Vector v = to.normalize().multiply(pull);
                Vector cur = e.getVelocity();
                e.setVelocity(new Vector(cur.getX() * 0.6 + v.getX(), Math.max(cur.getY(), -0.4), cur.getZ() * 0.6 + v.getZ()));
            }
            if (t % 20 == 0) OneFx.snd(cl, Sound.BLOCK_RESPAWN_ANCHOR_AMBIENT, 0.8f, 0.6f);
            return true;
        }, null);
        FIELDS.put(c.getUniqueId(), new Field(until, radius, ctx.num("slam_damage", 16), ctx.num("launch", 1.8), task));
        if (!(c instanceof Player)) OneFx.later(Math.min(ticks, 40), () -> slam(c));
        return true;
    }

    private static void slam(LivingEntity c) {
        Field f = FIELDS.remove(c.getUniqueId());
        if (f == null) return;
        OneFx.cancel(f.task());
        Location cl = c.getLocation();
        c.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 20, 3, false, false, true));
        OneFx.fx(cl, Particle.EXPLOSION_EMITTER, 1, 0, 0);
        OneFx.fx(cl.clone().add(0, 0.2, 0), Particle.BLOCK, 80, 1.5, 0.1, cl.clone().add(0, -1, 0).getBlock().getBlockData());
        for (int i = 1; i <= 3; i++) OneFx.ring(cl.clone().add(0, 0.2, 0), f.radius() * i / 3, 30, Particle.REVERSE_PORTAL, null);
        OneFx.snd(cl, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.6f, 0.7f);
        OneFx.snd(cl, Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.6f);
        for (LivingEntity e : OneFx.near(c, cl, f.radius())) {
            Damage.deal(c, e, f.damage());
            if (OneFx.isBoss(e)) continue;
            Vector out = e.getLocation().toVector().subtract(cl.toVector()).setY(0);
            if (out.lengthSquared() < 1e-3) out = new Vector(1, 0, 0);
            out.normalize().rotateAroundY((OneFx.rnd().nextDouble() - 0.5) * Math.PI * 0.9);
            Vector v = out.multiply(f.launch() * 0.75).setY(f.launch() * 0.55);
            OneFx.later(1, () -> { if (e.isValid()) e.setVelocity(v); });
        }
    }

    @EventHandler
    public void onSlamClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.LEFT_CLICK_AIR && e.getAction() != Action.LEFT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND || !FIELDS.containsKey(e.getPlayer().getUniqueId())) return;
        if (!OneFx.wields(e.getPlayer(), "crushing_pull") || Input.skip(e.getPlayer())) return;
        slam(e.getPlayer());
    }

    // ------------------------------------------------------------------ double_echo

    private static boolean doubleEcho(AbilityContext ctx) {
        if (!hitOk(ctx)) return false;
        double dealt = ctx.event() instanceof EntityDamageByEntityEvent ev ? ev.getDamage() : 6;
        double amount = dealt * ctx.num("echo_percent", 0.6);
        double radius = ctx.num("radius", 2);
        int delay = (int) ctx.num("delay", 20);
        LivingEntity c = ctx.caster();
        Location at = OneFx.center(ctx.target());
        OneFx.snd(at, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.5f, 1.6f);
        OneFx.loop(0, 2, t -> {
            if (t >= delay) {
                OneFx.fx(at, Particle.SONIC_BOOM, 1, 0, 0);
                OneFx.ring(at.clone().add(0, -0.5, 0), radius, 20, Particle.SCULK_CHARGE_POP, null);
                OneFx.snd(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.6f, 1.5f);
                OneFx.snd(at, Sound.ITEM_TRIDENT_HIT, 1f, 0.6f);
                for (LivingEntity e : OneFx.near(c, at, radius + 0.5)) Damage.deal(c, e, amount);
                return false;
            }
            double r = radius * (1 - (double) t / delay) + 0.2;
            OneFx.ring(at, r, 10, Particle.SCULK_CHARGE_POP, null);
            return true;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ feeding_frenzy

    private static boolean feedingFrenzy(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || !hitOk(ctx) || ctx.projectile() != null) return false;
        long now = OneFx.now();
        int decay = (int) ctx.num("decay_ticks", 40);
        int max = (int) ctx.num("max_stacks", 5);
        Frenzy f = FRENZIES.get(p.getUniqueId());
        int stacks = f == null || !f.target().equals(ctx.target().getUniqueId()) || now - f.last() > decay ? 0 : f.stacks();
        stacks++;
        Location claw = p.getLocation().add(0, 1.1, 0).add(p.getLocation().getDirection().setY(0).normalize().multiply(0.5)
                .add(p.getLocation().getDirection().setY(0).normalize().crossProduct(new Vector(0, 1, 0)).multiply(-0.4)));
        if (stacks >= max) {
            double max_hp = p.getAttribute(Attribute.MAX_HEALTH) == null ? 20 : p.getAttribute(Attribute.MAX_HEALTH).getValue();
            p.setHealth(Math.min(max_hp, p.getHealth() + ctx.num("heal", 3)));
            OneFx.fx(OneFx.center(p), Particle.HEART, 3, 0.4, 0);
            OneFx.fx(OneFx.center(ctx.target()), Particle.BLOCK, 30, 0.3, 0.1, Material.REDSTONE_BLOCK.createBlockData());
            OneFx.snd(p.getLocation(), Sound.ENTITY_GENERIC_EAT, 1f, 0.7f);
            OneFx.snd(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.4f, 1.6f);
            FRENZIES.remove(p.getUniqueId());
            clearFrenzy(p);
            return true;
        }
        FRENZIES.put(p.getUniqueId(), new Frenzy(ctx.target().getUniqueId(), stacks, now));
        AttributeInstance as = p.getAttribute(Attribute.ATTACK_SPEED);
        if (as != null) {
            as.removeModifier(FRENZY);
            as.addTransientModifier(new AttributeModifier(FRENZY, stacks * ctx.num("stack_bonus", 0.08), AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
        OneFx.dust(claw, BLOOD, 0.8f + stacks * 0.15f, 3 * stacks, 0.12);
        OneFx.snd(p.getLocation(), Sound.ENTITY_HOGLIN_ATTACK, 0.4f, 1.2f + stacks * 0.15f);
        p.sendActionBar(Component.text("Frenzy " + "▮".repeat(stacks) + "▯".repeat(max - stacks), NamedTextColor.RED));
        long stamp = now;
        OneFx.later(decay + 1, () -> {
            Frenzy cur = FRENZIES.get(p.getUniqueId());
            if (cur != null && cur.last() == stamp) {
                FRENZIES.remove(p.getUniqueId());
                clearFrenzy(p);
            }
        });
        return true;
    }

    private static void clearFrenzy(Player p) {
        AttributeInstance as = p.getAttribute(Attribute.ATTACK_SPEED);
        if (as != null) as.removeModifier(FRENZY);
    }

    // ------------------------------------------------------------------ gilded_greed

    private static boolean gildedGreed(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || ctx.target() == null) return false;
        long now = OneFx.now();
        int max = (int) ctx.num("max_stacks", 10);
        Greed g = greed(p);
        int stacks = Math.min(max, (g == null ? 0 : g.stacks()) + 1);
        GREED.put(p.getUniqueId(), new Greed(stacks, now));
        Location at = OneFx.center(ctx.target());
        OneFx.dust(at, GOLD, 1.2f, 6 + stacks * 2, 0.4);
        OneFx.line(at, p.getEyeLocation().add(0, -0.5, 0), 0.4, Particle.DUST, new Particle.DustOptions(GOLD, 0.8f));
        OneFx.snd(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 0.6f + stacks * 0.1f);
        if (stacks >= max) {
            p.sendActionBar(Component.text("GREED ×" + stacks + " · your next blow pays out", GOLD_TEXT));
            OneFx.snd(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.4f);
        } else {
            p.sendActionBar(Component.text("Greed ×" + stacks, GOLD_TEXT));
        }
        return true;
    }

    private static final net.kyori.adventure.text.format.TextColor GOLD_TEXT = net.kyori.adventure.text.format.TextColor.color(0xF2C230);

    private static Greed greed(Player p) {
        Greed g = GREED.get(p.getUniqueId());
        if (g != null && OneFx.now() - g.last() > (long) OneFx.param("gilded_greed", "stack_ticks", 600)) {
            GREED.remove(p.getUniqueId());
            return null;
        }
        return g;
    }

    // ------------------------------------------------------------------ gore_toss

    private static boolean goreToss(AbilityContext ctx) {
        if (!hitOk(ctx) || !(ctx.event() instanceof EntityDamageByEntityEvent ev)) return false;
        LivingEntity t = ctx.target();
        LivingEntity c = ctx.caster();
        ev.setDamage(ev.getDamage() + ctx.num("damage", 4));
        OneFx.snd(t.getLocation(), Sound.ENTITY_HOGLIN_ATTACK, 1.2f, 0.8f);
        OneFx.fx(OneFx.center(t), Particle.BLOCK, 25, 0.3, 0.1, Material.REDSTONE_BLOCK.createBlockData());
        OneFx.bleed(c, t, ctx.num("bleed_damage", 2), (int) ctx.num("bleed_seconds", 4));
        if (OneFx.isBoss(t) || t.getHeight() > 4) return true;
        Vector back = c.getLocation().getDirection().setY(0);
        if (back.lengthSquared() < 1e-4) back = new Vector(1, 0, 0);
        Vector v = back.normalize().multiply(-ctx.num("back", 0.6)).setY(ctx.num("up", 0.9));
        OneFx.later(1, () -> {
            if (!t.isValid()) return;
            t.setVelocity(v);
            OneFx.loop(0, 2, tk -> {
                if (!t.isValid() || tk > 30 || (tk > 4 && t.isOnGround())) return false;
                OneFx.fx(OneFx.center(t), Particle.DAMAGE_INDICATOR, 1, 0.1, 0);
                return true;
            }, null);
        });
        return true;
    }

    // ------------------------------------------------------------------ gravemark

    private static boolean gravemark(AbilityContext ctx) {
        if (!hitOk(ctx) || ctx.projectile() != null) return false;
        LivingEntity t = ctx.target();
        long until = OneFx.now() + (long) ctx.num("mark_ticks", 200);
        boolean fresh = !MARKS.containsKey(t.getUniqueId());
        Mark m = new Mark(ctx.caster().getUniqueId(), until, ctx.num("radius", 12), ctx.num("damage", 6), (int) ctx.num("wither_ticks", 40));
        MARKS.put(t.getUniqueId(), m);
        t.getPersistentDataContainer().set(GRAVEMARK, PersistentDataType.STRING, m.owner().toString());
        OneFx.snd(t.getLocation(), Sound.PARTICLE_SOUL_ESCAPE, 1f, 0.7f);
        if (fresh) {
            OneFx.loop(0, 10, tk -> {
                Mark cur = MARKS.get(t.getUniqueId());
                if (cur == null || !t.isValid() || t.isDead() || OneFx.now() > cur.until()) {
                    if (cur != null && OneFx.now() > cur.until()) MARKS.remove(t.getUniqueId());
                    if (t.isValid() && !MARKS.containsKey(t.getUniqueId())) t.getPersistentDataContainer().remove(GRAVEMARK);
                    return false;
                }
                OneFx.ring(t.getLocation().add(0, t.getHeight() + 0.35, 0), Math.max(0.35, t.getWidth() * 0.6), 8, Particle.SOUL, null);
                return true;
            }, null);
        }
        return true;
    }

    private static List<Entity> allMarked() {
        List<Entity> out = new ArrayList<>();
        for (UUID u : MARKS.keySet()) {
            Entity e = Bukkit.getEntity(u);
            if (e != null) out.add(e);
        }
        return out;
    }

    // ------------------------------------------------------------------ headsmans_verdict

    private static boolean headsmansVerdict(AbilityContext ctx) {
        if (!hitOk(ctx)) return false;
        LivingEntity t = ctx.target();
        AttributeInstance mh = t.getAttribute(Attribute.MAX_HEALTH);
        double max = mh == null ? 20 : mh.getValue();
        double after = t.getHealth() - (ctx.event() instanceof EntityDamageByEntityEvent ev ? ev.getFinalDamage() : 0);
        if (after <= 0 || after > max * ctx.num("threshold", 0.25)) return false;
        Verdict old = VERDICTS.remove(t.getUniqueId());
        if (old != null) OneFx.kill(old.display());
        TextDisplay d = OneFx.text(t.getLocation().add(0, t.getHeight() + 0.6, 0),
                Component.text("⚒", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD));
        d.setTransformation(new org.bukkit.util.Transformation(new Vector3f(), new Quaternionf(), new Vector3f(2.2f), new Quaternionf()));
        long until = OneFx.now() + (long) ctx.num("mark_ticks", 40);
        Verdict v = new Verdict(ctx.caster().getUniqueId(), OneFx.now(), until, d);
        VERDICTS.put(t.getUniqueId(), v);
        OneFx.snd(t.getLocation(), Sound.BLOCK_BELL_USE, 0.8f, 0.5f);
        OneFx.loop(0, 1, tk -> {
            if (VERDICTS.get(t.getUniqueId()) != v || !t.isValid() || t.isDead() || OneFx.now() > until) {
                if (VERDICTS.get(t.getUniqueId()) == v) VERDICTS.remove(t.getUniqueId());
                OneFx.kill(d);
                return false;
            }
            d.teleport(t.getLocation().add(0, t.getHeight() + 0.6 + Math.sin(tk * 0.3) * 0.08, 0));
            if (tk % 5 == 0) OneFx.dust(t.getLocation().add(0, t.getHeight() + 0.3, 0), Color.fromRGB(0x5A0000), 1f, 2, 0.15);
            return true;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ kings_tithe

    private static boolean kingsTithe(AbilityContext ctx) {
        Player p = ctx.player();
        LivingEntity dead = ctx.target();
        if (p == null || dead == null || dead instanceof Player || OneFx.isBoss(dead)) return false;
        if (dead.fromMobSpawner() || OneFx.ownerOf(dead) != null || dead.getScoreboardTags().contains("eventyr_spawn_request")) return false;
        switch (dead.getEntitySpawnReason()) {
            case SPAWNER, SPAWNER_EGG, TRIAL_SPAWNER, BUILD_IRONGOLEM, BUILD_SNOWMAN, BUILD_WITHER -> { return false; }
            default -> { }
        }
        boolean submerged = p.getEyeLocation().getBlock().getType() == Material.WATER;
        if (!submerged && OneFx.rnd().nextDouble() >= ctx.num("chance", 0.25)) return false;
        if (!(dead instanceof Lootable lootable)) return false;
        LootTable table = lootable.getLootTable();
        Location at = dead.getLocation();
        if (table != null) {
            LootContext lc = new LootContext.Builder(at).lootedEntity(dead).killer(p).build();
            for (ItemStack s : table.populateLoot(new Random(), lc)) {
                if (s != null && !s.getType().isAir()) at.getWorld().dropItemNaturally(at, s);
            }
        }
        int xp = (int) ctx.num("xp", 10);
        if (xp > 0) at.getWorld().spawn(at, ExperienceOrb.class, o -> o.setExperience(xp));
        OneFx.fx(at.clone().add(0, 0.6, 0), Particle.ITEM, 25, 0.3, 0.15, ItemStack.of(Material.GOLD_NUGGET));
        OneFx.dust(at.clone().add(0, 0.8, 0), GOLD, 1.3f, 12, 0.4);
        if (submerged) OneFx.fx(at.clone().add(0, 0.6, 0), Particle.BUBBLE, 20, 0.4, 0.1);
        OneFx.snd(at, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.8f);
        OneFx.snd(at, Sound.BLOCK_CHAIN_PLACE, 0.8f, 1.6f);
        p.sendActionBar(Component.text("The Drowned King takes his tithe.", GOLD_TEXT));
        return true;
    }

    // ------------------------------------------------------------------ funeral_pyre

    private static boolean funeralPyre(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (ctx.target() == null) return false;
        Location at = OneFx.ground(ctx.target().getLocation(), 6);
        int ticks = (int) ctx.num("pyre_ticks", 100);
        int pulse = (int) Math.max(5, ctx.num("pulse", 20));
        double radius = ctx.num("radius", 3);
        double dmg = ctx.num("damage", 3);
        double heal = ctx.num("heal", 1);
        double healRange = ctx.num("heal_range", 4);
        int maxPyres = (int) ctx.num("max_pyres", 3);
        Deque<BlockDisplay> mine = PYRES.computeIfAbsent(c.getUniqueId(), u -> new ArrayDeque<>());
        mine.removeIf(d -> !d.isValid());
        while (mine.size() >= maxPyres) OneFx.kill(mine.pollFirst());
        Campfire fire = (Campfire) Material.CAMPFIRE.createBlockData();
        fire.setLit(true);
        fire.setSignalFire(false);
        BlockDisplay d = OneFx.block(at, fire, 0.1f, 0.1f, 0.1f);
        mine.addLast(d);
        OneFx.animate(d, new Vector3f(-0.45f, 0, -0.45f), new Quaternionf(), new Vector3f(0.9f), 6);
        OneFx.fx(at.clone().add(0, 0.5, 0), Particle.FLAME, 30, 0.3, 0.06);
        OneFx.snd(at, Sound.ITEM_FIRECHARGE_USE, 0.8f, 0.7f);
        OneFx.loop(0, 5, t -> {
            if (!d.isValid() || t >= ticks) {
                OneFx.kill(d);
                mine.remove(d);
                OneFx.fx(at.clone().add(0, 0.4, 0), Particle.LARGE_SMOKE, 8, 0.25, 0.02);
                return false;
            }
            OneFx.fx(at.clone().add(0, 0.7, 0), Particle.FLAME, 2, 0.2, 0.02);
            if (t % 15 == 0) OneFx.fx(at.clone().add(0, 1, 0), Particle.CAMPFIRE_COSY_SMOKE, 1, 0.1, 0.01);
            if (t > 0 && t % pulse == 0) {
                OneFx.ring(at.clone().add(0, 0.2, 0), radius, 20, Particle.FLAME, null);
                OneFx.snd(at, Sound.BLOCK_CAMPFIRE_CRACKLE, 1f, 0.8f);
                for (LivingEntity e : OneFx.near(c, at, radius)) {
                    Damage.deal(c, e, dmg);
                    e.setFireTicks(Math.max(e.getFireTicks(), 60));
                }
                if (c.isValid() && c.getWorld().equals(at.getWorld()) && c.getLocation().distanceSquared(at) <= healRange * healRange) {
                    AttributeInstance mh = c.getAttribute(Attribute.MAX_HEALTH);
                    c.setHealth(Math.min(mh == null ? 20 : mh.getValue(), c.getHealth() + heal));
                    OneFx.line(at.clone().add(0, 0.8, 0), OneFx.center(c), 0.5, Particle.SMALL_FLAME, null);
                }
            }
            return true;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ boarding_action

    private static boolean boardingAction(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = OneFx.aimed(c, ctx.target(), ctx.num("range", 12));
        if (t == null) return false;
        Vector facing = t.getLocation().getDirection().setY(0);
        if (facing.lengthSquared() < 1e-4) facing = t.getLocation().toVector().subtract(c.getLocation().toVector()).setY(0);
        facing.normalize();
        Location behind = t.getLocation().subtract(facing.clone().multiply(Math.max(1.2, t.getWidth() + 0.6)));
        Location spot = OneFx.safe(behind);
        if (spot == null) return false;
        Vector look = OneFx.center(t).toVector().subtract(spot.clone().add(0, c.getEyeHeight(), 0).toVector());
        spot.setDirection(look);
        Location from = c.getLocation();
        OneFx.fx(from.clone().add(0, 1, 0), Particle.SPLASH, 40, 0.4, 0.3);
        OneFx.fx(from.clone().add(0, 1, 0), Particle.CLOUD, 10, 0.3, 0.05);
        OneFx.line(from.clone().add(0, 1, 0), spot.clone().add(0, 1, 0), 0.5, Particle.SPLASH, null);
        OneFx.snd(from, Sound.ENTITY_BREEZE_JUMP, 1f, 1.2f);
        c.teleport(spot);
        OneFx.stopFall(c);
        Damage.deal(c, t, ctx.num("damage", 8));
        OneFx.fx(OneFx.center(t), Particle.SWEEP_ATTACK, 2, 0.3, 0);
        OneFx.fx(OneFx.center(t), Particle.SPLASH, 40, 0.5, 0.4);
        OneFx.snd(t.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 1.2f, 0.9f);
        OneFx.snd(t.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 0.6f, 1.4f);
        int confuse = (int) ctx.num("confuse_ticks", 40);
        if (t instanceof Player tp) {
            Location l = tp.getLocation();
            l.setYaw(l.getYaw() + 180);
            tp.teleport(l);
        } else if (t instanceof Mob mob) {
            mob.setTarget(null);
            CONFUSED.put(mob.getUniqueId(), OneFx.now() + confuse);
            CONFUSED_BY.put(mob.getUniqueId(), c.getUniqueId());
            OneFx.later(confuse + 1, () -> {
                Long u = CONFUSED.get(mob.getUniqueId());
                if (u != null && u <= OneFx.now()) { CONFUSED.remove(mob.getUniqueId()); CONFUSED_BY.remove(mob.getUniqueId()); }
            });
        }
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        Long until = CONFUSED.get(e.getEntity().getUniqueId());
        if (until == null) return;
        if (until < OneFx.now()) {
            CONFUSED.remove(e.getEntity().getUniqueId());
            CONFUSED_BY.remove(e.getEntity().getUniqueId());
            return;
        }
        if (e.getTarget() != null && e.getTarget().getUniqueId().equals(CONFUSED_BY.get(e.getEntity().getUniqueId()))) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ folded_lash

    private static boolean foldedLash(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = OneFx.aimed(c, ctx.target(), ctx.num("range", 16));
        if (t == null || OneFx.isBoss(t)) return false;
        Location a = c.getLocation();
        Location b = t.getLocation();
        OneFx.line(c.getEyeLocation().add(0, -0.3, 0), OneFx.center(t), 0.25, Particle.DUST, new Particle.DustOptions(Color.fromRGB(0x3B7A57), 0.7f));
        OneFx.snd(a, Sound.ENTITY_BREEZE_WIND_BURST, 0.8f, 1.6f);
        OneFx.snd(a, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1f, 0.6f);
        Location toC = b.clone();
        toC.setYaw(a.getYaw());
        toC.setPitch(a.getPitch());
        Location toT = a.clone();
        toT.setYaw(b.getYaw());
        toT.setPitch(b.getPitch());
        OneFx.later(2, () -> {
            if (!c.isValid() || !t.isValid() || t.isDead()) return;
            c.teleport(toC);
            t.teleport(toT);
            OneFx.stopFall(c);
            OneFx.stopFall(t);
            OneFx.fx(toC.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 50, 0.3, 0.3);
            OneFx.fx(toT.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 50, 0.3, 0.3);
            OneFx.snd(toC, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.8f);
            OneFx.snd(toT, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.2f);
            Damage.deal(c, t, ctx.num("damage", 6));
            t.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 40, 0, false, true, true));
        });
        return true;
    }

    // ------------------------------------------------------------------ constrict

    private static boolean constrict(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        double range = ctx.num("range", 12);
        LivingEntity t = OneFx.aimed(c, ctx.target(), range);
        if (t == null) return false;
        int hold = (int) ctx.num("hold_ticks", 60);
        int interval = (int) Math.max(1, ctx.num("interval", 10));
        double dmg = ctx.num("damage", 4);
        double lift = ctx.num("lift", 2);
        String itemId = ctx.def() == null ? null : ctx.def().id;
        boolean boss = OneFx.isBoss(t);
        Location ground = OneFx.ground(t.getLocation(), 8);
        Location holdAt = ground.clone().add(0, lift, 0);
        Color dark = Color.fromRGB(0x1E3B1E);
        OneFx.snd(c.getLocation(), Sound.ENTITY_FISHING_BOBBER_THROW, 1f, 0.6f);
        OneFx.snd(t.getLocation(), Sound.ENTITY_PHANTOM_BITE, 0.8f, 0.6f);
        OneFx.loop(0, 1, tk -> {
            if (!c.isValid() || c.isDead() || !t.isValid() || t.isDead() || tk > hold + 8) return false;
            if (itemId != null && c instanceof Player p && !itemId.equals(dk.ondskabensherre.eventyr.item.ItemModule.idOf(p.getInventory().getItemInMainHand()))) return false;
            if (!c.getWorld().equals(t.getWorld()) || c.getLocation().distanceSquared(t.getLocation()) > (range + 4) * (range + 4)) return false;
            Location tc = OneFx.center(t);
            OneFx.line(c.getEyeLocation().add(0, -0.4, 0), tc, 0.4, Particle.DUST, new Particle.DustOptions(Color.fromRGB(0xD9D3B8), 0.6f));
            if (tk < 8) {
                Vector to = t.getLocation().toVector().subtract(c.getLocation().toVector());
                if (to.length() > 2.0) c.setVelocity(to.normalize().multiply(Math.min(1.4, to.length() / 4 + 0.4)).setY(0.15));
                return true;
            }
            if (!boss) {
                Location l = holdAt.clone();
                l.setYaw(t.getLocation().getYaw());
                l.setPitch(t.getLocation().getPitch());
                if (t.getLocation().distanceSquared(l) > 0.04) t.teleport(l);
                t.setVelocity(new Vector());
                OneFx.stopFall(t);
            }
            double a = tk * 0.6;
            for (int i = 0; i < 2; i++) {
                double h = ((tk * 0.08 + i * 0.5) % 1.0) * t.getHeight();
                double r = Math.max(0.45, t.getWidth() * 0.7);
                OneFx.dust(t.getLocation().add(Math.cos(a + i * Math.PI) * r, h, Math.sin(a + i * Math.PI) * r), dark, 1.2f, 1, 0);
            }
            if ((tk - 8) % interval == 0 && tk > 8) {
                damageHit.accept(t, dmg);
                OneFx.snd(tc, Sound.BLOCK_BONE_BLOCK_BREAK, 1f, 0.6f);
                OneFx.fx(tc, Particle.BLOCK, 10, 0.25, 0.1, Material.BONE_BLOCK.createBlockData());
            }
            return true;
        }, () -> { if (t.isValid()) OneFx.stopFall(t); });
        return true;
    }

    // ------------------------------------------------------------------ listeners

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMelee(EntityDamageByEntityEvent e) {
        Player p = OneFx.melee(e);
        if (p == null || !(e.getEntity() instanceof LivingEntity victim) || !Targets.canHit(p, victim)) return;
        long now = OneFx.now();
        // blood_covenant: empowered strikes
        Covenant cv = COVENANTS.get(p.getUniqueId());
        if (cv != null && now <= cv.until() && cv.hits()[0] > 0) {
            cv.hits()[0]--;
            e.setDamage(e.getDamage() + cv.bonus());
            double heal = e.getFinalDamage() * cv.lifesteal();
            AttributeInstance mh = p.getAttribute(Attribute.MAX_HEALTH);
            p.setHealth(Math.min(mh == null ? 20 : mh.getValue(), p.getHealth() + heal));
            OneFx.fx(OneFx.center(victim), Particle.BLOCK, 20, 0.3, 0.1, Material.REDSTONE_BLOCK.createBlockData());
            OneFx.line(OneFx.center(victim), OneFx.center(p), 0.4, Particle.DUST, new Particle.DustOptions(BLOOD, 1f));
            OneFx.snd(victim.getLocation(), Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.8f, 1.2f);
            if (cv.hits()[0] <= 0) COVENANTS.remove(p.getUniqueId());
        }
        // arc_weld: machines take extra damage from the lance
        if (OneFx.isTech(victim) && OneFx.wields(p, "arc_weld")) {
            e.setDamage(e.getDamage() * (1 + OneFx.param("arc_weld", "machine_bonus", 0.5)));
            OneFx.fx(OneFx.center(victim), Particle.ELECTRIC_SPARK, 15, 0.3, 0.2);
        }
        // crushing_pull: heavy knockback on normal hits
        if (OneFx.wields(p, "crushing_pull") && !OneFx.isBoss(victim)) {
            Vector away = victim.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
            if (away.lengthSquared() > 1e-4) {
                Vector push = away.normalize().multiply(1.2);
                OneFx.later(1, () -> { if (victim.isValid()) victim.setVelocity(victim.getVelocity().add(push).setY(Math.max(0.35, victim.getVelocity().getY()))); });
            }
        }
        // gilded_greed: lifesteal and payout
        if (OneFx.wields(p, "gilded_greed")) {
            Greed g = greed(p);
            if (g != null && g.stacks() > 0) {
                int max = (int) OneFx.param("gilded_greed", "max_stacks", 10);
                if (g.stacks() >= max) {
                    e.setDamage(e.getDamage() + OneFx.param("gilded_greed", "payout_damage", 10));
                    GREED.remove(p.getUniqueId());
                    Location at = victim.getLocation().add(0, 0.5, 0);
                    int nuggets = 2 + OneFx.rnd().nextInt(4);
                    at.getWorld().dropItemNaturally(at, ItemStack.of(Material.GOLD_NUGGET, nuggets));
                    OneFx.fx(at.clone().add(0, 0.5, 0), Particle.ITEM, 30, 0.3, 0.2, ItemStack.of(Material.GOLD_INGOT));
                    OneFx.dust(at.clone().add(0, 0.5, 0), GOLD, 1.6f, 25, 0.6);
                    OneFx.snd(at, Sound.BLOCK_ANVIL_LAND, 0.6f, 1.6f);
                    OneFx.snd(at, Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
                    p.sendActionBar(Component.text("Payout!", GOLD_TEXT));
                } else {
                    double ls = g.stacks() * OneFx.param("gilded_greed", "lifesteal_per_stack", 0.02);
                    AttributeInstance mh = p.getAttribute(Attribute.MAX_HEALTH);
                    p.setHealth(Math.min(mh == null ? 20 : mh.getValue(), p.getHealth() + e.getFinalDamage() * ls));
                    OneFx.dust(OneFx.center(victim), GOLD, 0.9f, g.stacks(), 0.3);
                }
            }
        }
        // headsmans_verdict: the second swing on a marked foe
        Verdict v = VERDICTS.get(victim.getUniqueId());
        if (v != null && v.owner().equals(p.getUniqueId()) && v.created() < now && now <= v.until() && OneFx.wields(p, "headsmans_verdict")) {
            VERDICTS.remove(victim.getUniqueId());
            OneFx.kill(v.display());
            if (victim instanceof Player || OneFx.isBoss(victim)) {
                AttributeInstance mh = victim.getAttribute(Attribute.MAX_HEALTH);
                double max = mh == null ? 20 : mh.getValue();
                e.setDamage(e.getDamage() + Math.min(OneFx.param("headsmans_verdict", "cap", 30), max * OneFx.param("headsmans_verdict", "percent", 0.3)));
            } else {
                e.setDamage(victim.getHealth() + victim.getAbsorptionAmount() + 1000);
            }
            Location at = OneFx.center(victim);
            OneFx.snd(at, Sound.BLOCK_ANVIL_LAND, 1.4f, 0.5f);
            OneFx.snd(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.6f);
            OneFx.fx(at, Particle.BLOCK, 40, 0.4, 0.2, Material.REDSTONE_BLOCK.createBlockData());
            OneFx.fx(at, Particle.SWEEP_ATTACK, 3, 0.3, 0);
            OneFx.line(at.clone().add(0, 2.5, 0), at.clone().add(0, -0.8, 0), 0.15, Particle.DUST, new Particle.DustOptions(Color.fromRGB(0xE0E0E0), 1f));
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        Mark m = MARKS.remove(dead.getUniqueId());
        if (m == null) return;
        dead.getPersistentDataContainer().remove(GRAVEMARK);
        Player killer = dead.getKiller();
        if (killer == null || !killer.getUniqueId().equals(m.owner()) || OneFx.now() > m.until()) return;
        Location at = dead.getLocation();
        OneFx.fx(OneFx.center(dead), Particle.SCULK_SOUL, 20, 0.3, 0.05);
        Iterator<Map.Entry<UUID, Mark>> it = MARKS.entrySet().iterator();
        List<LivingEntity> burst = new ArrayList<>();
        while (it.hasNext()) {
            Map.Entry<UUID, Mark> en = it.next();
            if (!en.getValue().owner().equals(m.owner())) continue;
            Entity other = Bukkit.getEntity(en.getKey());
            if (!(other instanceof LivingEntity le) || !le.isValid() || le.isDead()) { it.remove(); continue; }
            if (!le.getWorld().equals(at.getWorld()) || le.getLocation().distanceSquared(at) > m.radius() * m.radius()) continue;
            it.remove();
            le.getPersistentDataContainer().remove(GRAVEMARK);
            burst.add(le);
        }
        for (LivingEntity le : burst) {
            Location c = OneFx.center(le);
            OneFx.line(OneFx.center(dead), c, 0.6, Particle.SOUL, null);
            OneFx.fx(c, Particle.SCULK_SOUL, 25, 0.3, 0.08);
            OneFx.snd(c, Sound.ENTITY_WITHER_SKELETON_HURT, 1f, 0.6f);
            Damage.deal(killer, le, m.damage());
            le.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, m.wither(), 0, false, true, true));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        MARKS.entrySet().removeIf(en -> {
            if (!en.getValue().owner().equals(u)) return false;
            Entity t = Bukkit.getEntity(en.getKey());
            if (t != null) t.getPersistentDataContainer().remove(GRAVEMARK);
            return true;
        });
        COVENANTS.remove(u);
        FRENZIES.remove(u);
        clearFrenzy(e.getPlayer());
        GREED.remove(u);
        Field f = FIELDS.remove(u);
        if (f != null) OneFx.cancel(f.task());
        Deque<BlockDisplay> pyres = PYRES.remove(u);
        if (pyres != null) OneFx.killAll(pyres);
    }
}
