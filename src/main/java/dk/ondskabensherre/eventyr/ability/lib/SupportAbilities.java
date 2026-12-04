package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Vex;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityCombustByBlockEvent;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Buffs and support: heal, heal_pulse, shield, berserk, invisibility, summon, timestop, time_rewind.
 * Summoned allies carry PDC {@link Fx#OWNER}; this listener keeps them loyal (they never target or hurt their owner,
 * teammates or fellow allies, fight what their owner fights, do not burn in daylight and drop nothing). Invisible
 * players are hidden from non-teammates and shed mob aggro until they attack.
 */
final class SupportAbilities implements Listener {

    private static final Color HEAL = Color.fromRGB(0x6BE36B);
    private static final Color SHIELD = Color.fromRGB(0xFFE7A0);
    private static final Color TIME = Color.fromRGB(0xCFE3FF);
    private static final NamespacedKey SHIELD_MOD = Keys.key("lib_shield");
    /** On mob-summoned helpers: uuid of the mob that summoned them. */
    static final NamespacedKey SUMMONER = Keys.key("lib_summoner");
    private static final int REWIND_KEEP = 41; // 10 s of snapshots, one every 5 ticks

    private static final class Shell { long until, lastHit; double amount; }

    private record Snapshot(Location at, double health, int fire) {}

    private static final Map<UUID, Shell> SHELLS = new HashMap<>();
    /** Entities frozen by a timestop: the damage they took while time stood still, dealt when it resumes. */
    private static final Map<UUID, double[]> STORED = new HashMap<>();
    private static final Map<UUID, Long> VEILED = new HashMap<>();
    private static final Map<UUID, List<LivingEntity>> SUMMONS = new HashMap<>();
    /** Summons still in their spawn telegraph, per summoner (they count towards the cap before they exist). */
    private static final Map<UUID, Integer> PENDING = new HashMap<>();
    private static final Map<UUID, UUID> FOUGHT = new HashMap<>();
    private static final Map<UUID, Deque<Snapshot>> HISTORY = new HashMap<>();
    private static final Map<UUID, LivingEntity> WATCHED = new LinkedHashMap<>();
    private static Map<String, EntityType> mobBases = Map.of();
    private static Content basesFrom;

    static void register(AbilityModule m) {
        m.register("heal", SupportAbilities::heal);
        m.register("heal_pulse", SupportAbilities::healPulse);
        m.register("shield", SupportAbilities::shield);
        m.register("berserk", SupportAbilities::berserk);
        m.register("invisibility", SupportAbilities::invisibility);
        m.register("summon", SupportAbilities::summon);
        m.register("timestop", SupportAbilities::timestop);
        m.register("time_rewind", SupportAbilities::timeRewind);
        Fx.loop(5, 5, t -> { record(); return true; }, null);
    }

    static void shutdown() {
        for (UUID id : new ArrayList<>(VEILED.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) reveal(p, false);
        }
        VEILED.clear();
        SHELLS.clear();
        STORED.clear();
        SUMMONS.clear();
        PENDING.clear();
        FOUGHT.clear();
        HISTORY.clear();
        WATCHED.clear();
    }

    private static long now() {
        return Bukkit.getCurrentTick();
    }

    private static String hearts(double halfHearts) {
        double h = Math.round(halfHearts * 5) / 10.0;
        return h == Math.floor(h) ? String.valueOf((long) h) : String.format(Locale.ROOT, "%.1f", h);
    }

    // ------------------------------------------------------------------ allies

    /** Who support abilities affect: the caster, its teammates and their pets/summons; for mobs, fellow monsters. */
    static boolean ally(LivingEntity c, LivingEntity e) {
        if (e.equals(c)) return true;
        if (e instanceof ArmorStand || e instanceof Mannequin || e.isDead()) return false;
        UUID owner = c instanceof Player p ? p.getUniqueId() : Fx.ownerOf(c);
        if (owner == null) return e instanceof Enemy && Fx.ownerOf(e) == null && !(e instanceof Tameable t && t.isTamed());
        Player op = Bukkit.getPlayer(owner);
        if (op == null) return false;
        if (e instanceof Player tp) return tp.getGameMode() != GameMode.SPECTATOR && Targets.teammates(op, tp);
        UUID eo = Fx.ownerOf(e);
        if (eo == null && e instanceof Tameable t && t.isTamed()) eo = t.getOwnerUniqueId();
        if (eo == null) return false;
        if (eo.equals(owner)) return true;
        Player ep = Bukkit.getPlayer(eo);
        return ep != null && Targets.teammates(op, ep);
    }

    // ------------------------------------------------------------------ heal

    private static boolean heal(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double missing = Fx.maxHealth(c) - c.getHealth();
        if (c.isDead() || missing < 0.05) return false;
        double amount = Math.min(missing, Math.max(0.5, ctx.num("amount", 8)));
        Fx.heal(c, amount);
        healFx(c, amount);
        Fx.sound(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.5f);
        Fx.sound(c.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.3f, 1.9f);
        return true;
    }

    /** Green motes spiralling up the body, hearts and a "+N❤" over the head. */
    static void healFx(LivingEntity e, double amount) {
        double h = e.getHeight(), r = e.getWidth() * 0.6 + 0.25;
        Fx.loop(0, 1, t -> {
            if (!e.isValid()) return false;
            Location b = e.getLocation();
            for (int k = 0; k < 2; k++) {
                double a = t * 0.9 + k * Math.PI;
                Fx.dust(b.clone().add(Math.cos(a) * r, h * t / 8.0, Math.sin(a) * r), HEAL, 1.0f, 1, 0);
            }
            return t < 8;
        }, null);
        Fx.p(e.getLocation().add(0, h + 0.2, 0), Particle.HEART, Math.min(5, 1 + (int) (amount / 4)), 0.35, 0);
        OnHitAbilities.popup(e, "+" + hearts(amount) + "❤", 0x6BE36B);
    }

    /** Ticks heal_pulse gathers light before the pulse lands. */
    private static final int PULSE_WINDUP = 6;

    private static boolean healPulse(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double amount = Math.max(0.5, ctx.num("amount", 6));
        double radius = Math.max(1, ctx.num("radius", 8));
        if (pulseTargets(c, c.getLocation(), radius).isEmpty()) return false;
        Fx.sound(c.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.5f, 1.9f);
        Fx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead()) return false;
            Location at = c.getLocation();
            Location chest = at.clone().add(0, c.getHeight() * 0.55, 0);
            if (t < PULSE_WINDUP) {
                // windup: two strands of light spiral up into the caster while a ground ring draws in, chime rising
                double f = t / (double) PULSE_WINDUP;
                for (int k = 0; k < 2; k++) {
                    double ang = t * 0.9 + k * Math.PI;
                    double rr = 0.5 + 1.6 * (1 - f);
                    Fx.dust(at.clone().add(Math.cos(ang) * rr, 0.2 + f * 1.6, Math.sin(ang) * rr), HEAL, 1.5f, 1, 0);
                }
                Fx.ring(at.clone().add(0, 0.15, 0), 0.6 + radius * 0.6 * (1 - f), 20, l -> Fx.dust(l, HEAL, 1.1f, 1, 0));
                pulseGather(chest, 1.6, 4);
                if (t % 2 == 0) Fx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 0.9f + (float) f * 1.1f);
                return true;
            }
            // impact: flash, light column, beams to everyone healed
            int healed = 0;
            for (LivingEntity le : pulseTargets(c, at, radius)) {
                double h = Math.min(Fx.maxHealth(le) - le.getHealth(), amount);
                Fx.heal(le, h);
                healFx(le, h);
                if (!le.equals(c)) Fx.line(chest, le.getLocation().add(0, le.getHeight() * 0.55, 0), 0.5, l -> Fx.dust(l, HEAL, 1.0f, 1, 0.02));
                if (++healed >= 24) break;
            }
            chest.getWorld().spawnParticle(Particle.FLASH, chest, 1, 0, 0, 0, 0, Color.fromARGB(170, 0xB8, 0xFF, 0xB0), true);
            Fx.p(chest, Particle.TOTEM_OF_UNDYING, 24, 0.4, 0.35);
            Fx.line(at, at.clone().add(0, 4, 0), 0.4, l -> Fx.p(l, Particle.END_ROD, 1, 0.05, 0.02));
            Fx.sound(at, Sound.BLOCK_BEACON_POWER_SELECT, 1f, 1.7f);
            Fx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.3f);
            Fx.sound(at, Sound.BLOCK_BELL_RESONATE, 0.6f, 1.8f);
            Fx.sound(at, Sound.ENTITY_PLAYER_LEVELUP, 0.35f, 1.6f);
            Location base = at.clone().add(0, 0.2, 0);
            Fx.loop(0, 1, k -> {
                if (k <= 6) {
                    double rr = radius * (k + 1) / 7.0;
                    Fx.ring(base, rr, Math.min(60, Math.max(12, (int) (rr * 6))), l -> Fx.dust(l, HEAL, 1.3f, 1, 0));
                    if (k % 2 == 0) Fx.ring(base, rr, 8, l -> Fx.p(l, Particle.HAPPY_VILLAGER, 1, 0.1, 0));
                }
                // aftermath: a few motes of light drift down over the area
                for (int i = 0; i < 3; i++) {
                    double ang = Fx.rnd().nextDouble() * Math.PI * 2, rr = Math.sqrt(Fx.rnd().nextDouble()) * radius;
                    Fx.dust(base.clone().add(Math.cos(ang) * rr, 1.5 + Fx.rnd().nextDouble(), Math.sin(ang) * rr), HEAL, 0.8f, 1, 0.05);
                }
                return k < 14;
            }, null);
            return false;
        }, null);
        return true;
    }

    /** Hurt allies of {@code c} within {@code radius} of {@code at} (at most 24). */
    private static List<LivingEntity> pulseTargets(LivingEntity c, Location at, double radius) {
        List<LivingEntity> out = new ArrayList<>();
        for (Entity en : c.getWorld().getNearbyEntities(at, radius, radius, radius, x -> x instanceof LivingEntity)) {
            LivingEntity le = (LivingEntity) en;
            if (le.getLocation().distanceSquared(at) > radius * radius || !ally(c, le)) continue;
            if (Fx.maxHealth(le) - le.getHealth() < 0.05) continue;
            out.add(le);
            if (out.size() >= 24) break;
        }
        return out;
    }

    /** {@code n} END_ROD motes rushing inward to {@code c} from radius {@code r}. */
    private static void pulseGather(Location c, double r, int n) {
        for (int i = 0; i < n; i++) {
            Vector o = new Vector(Fx.rnd().nextGaussian(), Fx.rnd().nextGaussian() * 0.6, Fx.rnd().nextGaussian());
            if (o.lengthSquared() < 1e-4) continue;
            o.normalize().multiply(r);
            Fx.p(c.clone().add(o), Particle.END_ROD, 0, -o.getX(), -o.getY(), -o.getZ(), 0.12);
        }
    }

    // ------------------------------------------------------------------ shield

    private static boolean shield(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double amount = Math.max(1, ctx.num("absorption", 8));
        int dur = Math.max(20, (int) ctx.num("duration", 200));
        AttributeInstance max = c.getAttribute(Attribute.MAX_ABSORPTION);
        if (max == null || c.isDead()) return false;
        UUID id = c.getUniqueId();
        Shell s = SHELLS.get(id);
        if (s != null && c.getAbsorptionAmount() >= amount - 0.01) return false;
        boolean fresh = s == null;
        if (fresh) {
            s = new Shell();
            SHELLS.put(id, s);
        }
        s.until = Math.max(s.until, now() + dur);
        s.amount = Math.max(s.amount, amount);
        max.removeModifier(SHIELD_MOD);
        max.addTransientModifier(new AttributeModifier(SHIELD_MOD, s.amount, AttributeModifier.Operation.ADD_NUMBER));
        c.setAbsorptionAmount(Math.max(c.getAbsorptionAmount(), amount));
        shieldFx(c);
        if (!fresh) return true;
        Shell shell = s;
        Fx.loop(2, 2, t -> {
            if (!c.isValid() || c.isDead() || SHELLS.get(id) != shell) return false;
            if (c.getAbsorptionAmount() <= 0.01) {
                Location at = Fx.center(c);
                Fx.dust(at, SHIELD, 1.6f, 14, c.getWidth() * 0.6 + 0.3);
                Fx.p(at, Particle.WAX_OFF, 8, 0.5, 0.4);
                Fx.sound(at, Sound.BLOCK_GLASS_BREAK, 1f, 1.3f);
                Fx.sound(at, Sound.ITEM_SHIELD_BREAK, 0.8f, 1.2f);
                return false;
            }
            if (t % 5 == 0) {
                Location ring = c.getLocation().add(0, c.getHeight() * (0.3 + 0.4 * ((t / 5) % 2)), 0);
                Fx.ring(ring, c.getWidth() * 0.6 + 0.45, 10, l -> Fx.dust(l, SHIELD, 0.7f, 1, 0));
            }
            return now() < shell.until;
        }, () -> {
            if (SHELLS.get(id) == shell) SHELLS.remove(id);
            AttributeInstance mx = c.getAttribute(Attribute.MAX_ABSORPTION);
            if (mx == null) return;
            mx.removeModifier(SHIELD_MOD);
            if (c.isValid()) c.setAbsorptionAmount(Math.min(c.getAbsorptionAmount(), mx.getValue()));
        });
        return true;
    }

    /** A golden shell drawn around the body: three rings closing in and a chime. */
    private static void shieldFx(LivingEntity c) {
        Location base = c.getLocation();
        double r = c.getWidth() * 0.6 + 0.5, h = c.getHeight();
        Fx.loop(0, 1, t -> {
            if (!c.isValid()) return false;
            Location b = c.getLocation();
            double rr = r * (1.6 - t * 0.15);
            for (int k = 0; k < 3; k++) Fx.ring(b.clone().add(0, h * (0.15 + k * 0.35), 0), rr, 14, l -> Fx.dust(l, SHIELD, 1.0f, 1, 0));
            return t < 4;
        }, null);
        Fx.p(base.clone().add(0, h * 0.5, 0), Particle.END_ROD, 10, r * 0.5, 0.04);
        Fx.sound(base, Sound.ITEM_ARMOR_EQUIP_NETHERITE, 1f, 1.2f);
        Fx.sound(base, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.9f, 1.6f);
    }

    // ------------------------------------------------------------------ berserk

    private static boolean berserk(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int dur = Math.max(20, (int) ctx.num("duration", 160));
        int str = Math.max(0, (int) ctx.num("strength", 1));
        int spd = Math.max(0, (int) ctx.num("speed", 1));
        Fx.effect(c, PotionEffectType.STRENGTH, dur, str);
        Fx.effect(c, PotionEffectType.SPEED, dur, spd);
        Location at = Fx.center(c);
        Fx.dust(at, Color.fromRGB(0xC0141E), 1.8f, 24, 0.5);
        Fx.p(c.getEyeLocation().add(0, 0.4, 0), Particle.ANGRY_VILLAGER, 3, 0.35, 0);
        Fx.sound(at, Sound.ENTITY_RAVAGER_ROAR, 0.7f, 1.5f);
        Fx.sound(at, Sound.ENTITY_WARDEN_HEARTBEAT, 1f, 1.3f);
        if (c instanceof Player p) p.sendActionBar(Component.text("Berserk!", TextColor.color(0xFF4A4A)));
        long end = now() + dur;
        Fx.loop(10, 10, t -> {
            if (!c.isValid() || c.isDead()) return false;
            Fx.ring(c.getLocation().add(0, 0.1, 0), 0.6, 6, l -> Fx.dust(l, Color.fromRGB(0xC0141E), 1.1f, 1, 0.02));
            if (t % 2 == 1) Fx.sound(c.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.5f, 1.4f);
            return now() < end;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ invisibility

    private static boolean invisibility(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int dur = Math.max(10, (int) ctx.num("duration", 120));
        Location at = Fx.center(c);
        Fx.p(at, Particle.LARGE_SMOKE, 22, 0.35, 0.03);
        Fx.p(at, Particle.SQUID_INK, 10, 0.3, 0.05);
        Fx.sound(at, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1f, 1.2f);
        Fx.sound(at, Sound.ENTITY_PHANTOM_FLAP, 0.6f, 0.6f);
        c.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, dur, 0, false, false, true));
        if (!(c instanceof Player p)) return true;
        UUID id = p.getUniqueId();
        boolean fresh = !VEILED.containsKey(id);
        VEILED.merge(id, now() + dur, Math::max);
        for (Player o : Bukkit.getOnlinePlayers()) if (!Targets.teammates(p, o)) o.hideEntity(Eventyr.get(), p);
        for (Entity e : p.getNearbyEntities(24, 12, 24)) {
            if (e instanceof Mob m && p.equals(m.getTarget())) m.setTarget(null);
        }
        p.sendActionBar(Component.text("Hidden", TextColor.color(0x9A8CB8)));
        if (fresh) Fx.loop(5, 5, t -> {
            Long until = VEILED.get(id);
            if (until == null || !p.isOnline() || p.isDead() || now() >= until) return false;
            if (t % 2 == 0) Fx.p(p.getLocation().add(0, 0.2, 0), Particle.SMOKE, 1, 0.15, 0.005);
            return true;
        }, () -> reveal(p, true));
        return true;
    }

    /** Ends a player's invisibility (shows them again, removes the ability's potion). */
    private static void reveal(Player p, boolean fx) {
        if (VEILED.remove(p.getUniqueId()) == null) return;
        for (Player o : Bukkit.getOnlinePlayers()) o.showEntity(Eventyr.get(), p);
        PotionEffect cur = p.getPotionEffect(PotionEffectType.INVISIBILITY);
        if (cur != null && !cur.isInfinite() && !cur.hasParticles()) p.removePotionEffect(PotionEffectType.INVISIBILITY);
        if (fx && p.isOnline()) {
            Fx.p(Fx.center(p), Particle.LARGE_SMOKE, 10, 0.3, 0.02);
            Fx.sound(p.getLocation(), Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 0.7f, 0.8f);
        }
    }

    // ------------------------------------------------------------------ summon

    /** Vanilla entity type for a summon spec: an EntityType name or an Eventyr mob id (its base type). */
    static EntityType summonType(String what) {
        if (what == null) return null;
        Content content = Eventyr.get().content();
        if (content != basesFrom) {
            Map<String, EntityType> m = new HashMap<>();
            for (MobBase b : content.parse("mobs", MobBase.class)) {
                EntityType t = entityType(b.base);
                if (b.id != null && t != null) m.put(b.id, t);
            }
            mobBases = m;
            basesFrom = content;
        }
        String id = what.startsWith("eventyr:") ? what.substring(8) : what;
        EntityType t = mobBases.get(id);
        return t != null ? t : entityType(what);
    }

    private static EntityType entityType(String name) {
        if (name == null) return null;
        try {
            EntityType t = EntityType.valueOf(name.toUpperCase(Locale.ROOT).replace("MINECRAFT:", ""));
            return t.isSpawnable() && t.isAlive() ? t : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** True if {@code what} names an Eventyr mob (the mob module finishes those). */
    static boolean isEventyrMob(String what) {
        summonType(what);
        return what != null && mobBases.containsKey(what.startsWith("eventyr:") ? what.substring(8) : what);
    }

    /**
     * Spawns a summon of {@code what} at {@code at}. Eventyr mob ids spawn their vanilla base with PDC
     * {@link Keys#MOB_ID} and the "eventyr_spawn_request" tag, so the mob module finishes them.
     */
    static LivingEntity spawn(Location at, String what, Consumer<LivingEntity> setup) {
        EntityType type = summonType(what);
        if (type == null) return null;
        boolean custom = isEventyrMob(what);
        String id = what.startsWith("eventyr:") ? what.substring(8) : what;
        Entity e = at.getWorld().spawnEntity(at, type, CreatureSpawnEvent.SpawnReason.CUSTOM, en -> {
            if (!(en instanceof LivingEntity le)) return;
            if (custom) {
                le.getPersistentDataContainer().set(Keys.MOB_ID, PersistentDataType.STRING, id);
                le.addScoreboardTag("eventyr_spawn_request");
            }
            le.setCanPickupItems(false);
            setup.accept(le);
        });
        if (e instanceof LivingEntity le) return le;
        if (e != null) e.remove();
        return null;
    }

    /** Spots on the ground in a ring around {@code c}. */
    static List<Location> ringSpots(LivingEntity c, int n, double r) {
        List<Location> out = new ArrayList<>(n);
        double off = Fx.rnd().nextDouble() * Math.PI * 2;
        for (int i = 0; i < n; i++) {
            double a = off + Math.PI * 2 * i / n;
            Location l = Fx.ground(c.getLocation().add(Math.cos(a) * r, 0.5, Math.sin(a) * r));
            if (!l.getBlock().isPassable() || !l.clone().add(0, 1, 0).getBlock().isPassable()) l = c.getLocation();
            l.setYaw((float) Math.toDegrees(a) + 90);
            out.add(l.add(0.0, 0.05, 0.0));
        }
        return out;
    }

    /** Summon telegraph: soul flames rising from each spot for {@code ticks}, then {@code done}. */
    static void summonCircle(List<Location> spots, Color color, int ticks, Runnable done) {
        Fx.sound(spots.getFirst(), Sound.ENTITY_EVOKER_PREPARE_SUMMON, 1f, 1.1f);
        Fx.loop(0, 2, t -> {
            for (Location l : spots) {
                Fx.ringDust(l.clone().add(0, 0.05, 0), 0.7, color, 0.9f);
                Fx.p(l.clone().add(0, 0.2 + t * 0.12, 0), Particle.SOUL_FIRE_FLAME, 2, 0.2, 0.01);
            }
            if (t * 2 + 2 < ticks) return true;
            done.run();
            return false;
        }, null);
    }

    private static boolean summon(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        String what = ctx.str("entity", "WOLF");
        if (summonType(what) == null) return false;
        int count = Math.max(1, Math.min(8, (int) ctx.num("count", 2)));
        int dur = Math.max(40, (int) ctx.num("duration", 400));
        List<LivingEntity> mine = SUMMONS.computeIfAbsent(c.getUniqueId(), u -> new ArrayList<>());
        mine.removeIf(e -> !e.isValid() || e.isDead());
        int n = Math.min(count, count * 2 - mine.size() - pending(c));
        if (n <= 0) return false;
        Player owner = c instanceof Player p ? p : null;
        List<Location> spots = ringSpots(c, n, 2.2);
        reserve(c, n);
        summonCircle(spots, Color.fromRGB(0x56E0E0), 12, () -> {
            reserve(c, -n);
            if (!c.isValid() || c.isDead()) return;
            for (Location l : spots) {
                LivingEntity s = spawn(l, what, e -> setupSummon(e, c, owner, dur));
                if (s == null) continue;
                Fx.temp(s);
                mine.add(s);
                Fx.p(Fx.center(s), Particle.SOUL_FIRE_FLAME, 14, 0.3, 0.04);
                Fx.p(Fx.center(s), Particle.LARGE_SMOKE, 6, 0.3, 0.02);
                guard(s, c, owner, now() + dur);
            }
            Fx.sound(c.getLocation(), Sound.ENTITY_EVOKER_CAST_SPELL, 1f, 0.9f);
            Fx.sound(c.getLocation(), Sound.BLOCK_SCULK_CATALYST_BLOOM, 1f, 1.2f);
        });
        return true;
    }

    private static void setupSummon(LivingEntity e, LivingEntity caster, Player owner, int dur) {
        e.setPersistent(false);
        if (owner != null) {
            e.getPersistentDataContainer().set(Fx.OWNER, PersistentDataType.STRING, owner.getUniqueId().toString());
            String kind = e.getType().getKey().getKey().replace('_', ' ');
            e.customName(Component.text(owner.getName() + "'s " + Character.toUpperCase(kind.charAt(0)) + kind.substring(1),
                    TextColor.color(0x9FD8D8)));
            e.setCustomNameVisible(false);
            if (e instanceof Tameable t) {
                t.setTamed(true);
                t.setOwner(owner);
            }
        } else {
            e.getPersistentDataContainer().set(SUMMONER, PersistentDataType.STRING, caster.getUniqueId().toString());
            if (e instanceof Wolf w) w.setAngry(true);
        }
        if (e instanceof Vex v) {
            v.setLimitedLifetime(true);
            v.setLimitedLifetimeTicks(dur + 20);
        }
        if (e instanceof Mob m && caster instanceof Mob cm && cm.getTarget() != null) m.setTarget(cm.getTarget());
    }

    /** Summons of {@code c} that are still being telegraphed. */
    static int pending(LivingEntity c) {
        return PENDING.getOrDefault(c.getUniqueId(), 0);
    }

    /** Adds {@code n} (negative: removes) summons of {@code c} to the ones being telegraphed. */
    static void reserve(LivingEntity c, int n) {
        PENDING.merge(c.getUniqueId(), n, (a, b) -> a + b <= 0 ? null : a + b);
    }

    /**
     * Keeps one summon near its master and fighting, and dismisses it when its time is up or its master (the
     * summoning player or mob) died, logged off, was removed or left the summon's world.
     */
    static void guard(LivingEntity s, LivingEntity caster, Player owner, long until) {
        LivingEntity master = owner != null ? owner : caster;
        Fx.loop(10, 10, t -> {
            if (!s.isValid() || s.isDead()) return false;
            if (now() >= until || !master.isValid() || master.isDead() || !master.getWorld().equals(s.getWorld())) {
                Fx.p(Fx.center(s), Particle.POOF, 12, 0.3, 0.03);
                Fx.p(Fx.center(s), Particle.SOUL, 4, 0.3, 0.02);
                Fx.sound(s.getLocation(), Sound.ENTITY_ALLAY_DEATH, 0.6f, 0.8f);
                Fx.kill(s);
                return false;
            }
            if (until - now() <= 60) { // fading: about to be dismissed
                Fx.p(Fx.center(s), Particle.SOUL, 2, s.getWidth() * 0.4, 0.01);
                if (until - now() <= 20) Fx.sound(s.getLocation(), Sound.BLOCK_SOUL_SAND_STEP, 0.5f, 1.4f);
            }
            if (!(s instanceof Mob m)) return true;
            double d2 = master.getLocation().distanceSquared(s.getLocation());
            if (owner != null && d2 > 28 * 28) {
                s.teleport(ringSpots(owner, 1, 1.8).getFirst());
                return true;
            }
            LivingEntity tgt = m.getTarget();
            if (tgt != null && tgt.isValid() && !tgt.isDead() && Fx.foe(s, tgt)) return true;
            m.setTarget(null);
            if (owner == null) {
                if (caster instanceof Mob cm && cm.getTarget() != null && cm.getTarget().isValid()) m.setTarget(cm.getTarget());
                return true;
            }
            LivingEntity pick = null;
            UUID fought = FOUGHT.get(owner.getUniqueId());
            Entity f = fought == null ? null : Bukkit.getEntity(fought);
            if (f instanceof LivingEntity fl && fl.isValid() && !fl.isDead() && fl.getWorld().equals(s.getWorld())
                    && fl.getLocation().distanceSquared(s.getLocation()) < 20 * 20 && Fx.foe(s, fl)) pick = fl;
            if (pick == null) {
                for (LivingEntity e : Fx.near(owner, s.getLocation(), 10)) {
                    if (e instanceof Enemy) { pick = e; break; }
                }
            }
            if (pick != null) m.setTarget(pick);
            else if (d2 > 6 * 6) m.getPathfinder().moveTo(owner, 1.25);
            return true;
        }, null);
    }

    private static UUID summoner(Entity e) {
        String s = e.getPersistentDataContainer().get(SUMMONER, PersistentDataType.STRING);
        if (s == null) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException ex) { return null; }
    }

    // ------------------------------------------------------------------ timestop

    /** Everything in the radius but the caster's side stops; see {@link TimeStop}. Saved-up hits land at the end. */
    private static boolean timestop(AbilityContext ctx) {
        return TimeStop.cast(ctx, STORED, SupportAbilities::hearts);
    }

    // ------------------------------------------------------------------ time rewind

    private static void record() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead()) continue;
            snap(p);
        }
        for (Iterator<LivingEntity> it = WATCHED.values().iterator(); it.hasNext(); ) {
            LivingEntity e = it.next();
            if (!e.isValid() || e.isDead()) {
                it.remove();
                HISTORY.remove(e.getUniqueId());
            } else snap(e);
        }
    }

    private static void snap(LivingEntity e) {
        Deque<Snapshot> h = HISTORY.computeIfAbsent(e.getUniqueId(), u -> new ArrayDeque<>());
        h.addLast(new Snapshot(e.getLocation(), e.getHealth(), e.getFireTicks()));
        while (h.size() > REWIND_KEEP) h.removeFirst();
    }

    private static boolean timeRewind(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (!(c instanceof Player) && WATCHED.put(c.getUniqueId(), c) == null) return false; // mobs start recording now
        Deque<Snapshot> h = HISTORY.get(c.getUniqueId());
        if (h == null || h.size() < 3) return false;
        int back = (int) Math.round(Math.max(0.5, Math.min(10, ctx.num("seconds", 3))) * 4);
        List<Snapshot> path = new ArrayList<>();
        Iterator<Snapshot> it = h.descendingIterator();
        while (it.hasNext() && path.size() <= back) {
            Snapshot s = it.next();
            if (!s.at().getWorld().equals(c.getWorld())) break;
            path.add(s);
        }
        if (path.size() < 2) return false;
        Snapshot target = path.getLast();
        Fx.sound(c.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1f, 1.8f);
        Fx.sound(c.getLocation(), Sound.BLOCK_BELL_RESONATE, 0.8f, 1.6f);
        for (int i = 1; i < path.size(); i++) {
            Location a = path.get(i - 1).at().clone().add(0, 1, 0), b = path.get(i).at().clone().add(0, 1, 0);
            if (a.distanceSquared(b) < 400) Fx.line(a, b, 0.6, l -> Fx.dust(l, TIME, 0.9f, 1, 0.03));
        }
        Fx.p(target.at().clone().add(0, 1, 0), Particle.END_ROD, 12, 0.3, 0.05);
        int steps = Math.min(8, path.size() - 1);
        Passives.safeFall(c, 60);
        Fx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || !c.getWorld().equals(target.at().getWorld())) return false;
            int idx = Math.min(path.size() - 1, (int) Math.round((t + 1) * (path.size() - 1) / (double) steps));
            Location at = path.get(idx).at().clone();
            Location cur = c.getLocation();
            at.setYaw(cur.getYaw());
            at.setPitch(cur.getPitch());
            Fx.dust(Fx.center(c), TIME, 1.3f, 4, 0.3);
            Fx.p(Fx.center(c), Particle.REVERSE_PORTAL, 6, 0.3, 0.02);
            c.teleport(at);
            c.setVelocity(new Vector());
            if (t + 1 < steps) return true;
            double max = Fx.maxHealth(c);
            if (target.health() > c.getHealth()) c.setHealth(Math.min(max, target.health()));
            c.setFireTicks(Math.min(c.getFireTicks(), target.fire()));
            c.setFallDistance(0);
            Fx.p(Fx.center(c), Particle.END_ROD, 16, 0.4, 0.06);
            Fx.ringDust(c.getLocation().add(0, 0.1, 0), 1.2, TIME, 1.2f);
            Fx.sound(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.7f);
            h.clear();
            return false;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ listeners

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        if (!(e.getTarget() instanceof LivingEntity target) || !(e.getEntity() instanceof LivingEntity self)) return;
        if (target instanceof Player tp && VEILED.containsKey(tp.getUniqueId())) {
            e.setCancelled(true);
            return;
        }
        UUID owner = Fx.ownerOf(self);
        if (owner != null) {
            boolean fought = target.getUniqueId().equals(FOUGHT.get(owner));
            if (!Fx.foe(self, target) || (!(target instanceof Enemy) && !fought)) e.setCancelled(true);
            return;
        }
        UUID by = summoner(self);
        if (by != null && (target.getUniqueId().equals(by) || by.equals(summoner(target)))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenHit(EntityDamageEvent e) {
        double[] stored = STORED.get(e.getEntity().getUniqueId());
        if (stored == null || e.getCause() == EntityDamageEvent.DamageCause.VOID || e.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        if (!Freeze.held(e.getEntity())) return;
        stored[0] += e.getFinalDamage();
        e.setCancelled(true);
        Location at = Fx.center(e.getEntity());
        Fx.p(at, Particle.CRIT, 4, 0.25, 0.1);
        Fx.sound(at, Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 1.8f);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShieldHit(EntityDamageEvent e) {
        Shell s = SHELLS.get(e.getEntity().getUniqueId());
        if (s == null || !(e.getEntity() instanceof LivingEntity le) || le.getAbsorptionAmount() <= 0.01) return;
        long t = now();
        if (t - s.lastHit < 5) return;
        s.lastHit = t;
        Location at = Fx.center(le);
        Fx.dust(at, SHIELD, 1.2f, 6, le.getWidth() * 0.5 + 0.2);
        Fx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_HIT, 1f, 1.4f);
    }

    private static LivingEntity attacker(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof LivingEntity le) return le;
        if (e.getDamager() instanceof Projectile p && p.getShooter() instanceof LivingEntity s) return s;
        return null;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAllyDamage(EntityDamageByEntityEvent e) {
        LivingEntity a = attacker(e);
        if (a == null || !(e.getEntity() instanceof LivingEntity v)) return;
        if (Fx.ownerOf(a) != null && !Fx.foe(a, v)) e.setCancelled(true);
        else if (Fx.ownerOf(v) != null && a instanceof Player ap && !Fx.foe(ap, v)) e.setCancelled(true);
        else if (summoner(a) != null && (v.getUniqueId().equals(summoner(a)) || summoner(a).equals(summoner(v)))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFight(EntityDamageByEntityEvent e) {
        LivingEntity a = attacker(e);
        if (a == null || !(e.getEntity() instanceof LivingEntity v)) return;
        if (a instanceof Player p && VEILED.containsKey(p.getUniqueId())) {
            reveal(p, true);
            Fx.p(Fx.center(v), Particle.SQUID_INK, 8, 0.3, 0.05);
        }
        if (a instanceof Player p && Fx.foe(p, v)) rally(p, v);
        else if (v instanceof Player p && Fx.foe(p, a)) rally(p, a);
    }

    /** The owner's summons turn on {@code foe}. */
    private static void rally(Player owner, LivingEntity foe) {
        List<LivingEntity> mine = SUMMONS.get(owner.getUniqueId());
        if (mine == null || Fx.ownerOf(foe) != null && Fx.ownerOf(foe).equals(owner.getUniqueId())) return;
        FOUGHT.put(owner.getUniqueId(), foe.getUniqueId());
        for (LivingEntity s : mine) {
            if (s instanceof Mob m && s.isValid() && Fx.foe(s, foe)) m.setTarget(foe);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(EntityCombustEvent e) {
        if (e instanceof EntityCombustByEntityEvent || e instanceof EntityCombustByBlockEvent) return;
        if (Fx.ownerOf(e.getEntity()) != null || summoner(e.getEntity()) != null) e.setCancelled(true);
    }

    /** A summon never converts (drowned, stray, zombified piglin...): the new mob would outlive its guard. It is dismissed. */
    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent e) {
        Entity s = e.getEntity();
        UUID owner = Fx.ownerOf(s);
        if (summoner(s) == null && (owner == null || !SUMMONS.getOrDefault(owner, List.of()).contains(s))) return;
        e.setCancelled(true);
        Fx.p(Fx.center(s), Particle.POOF, 12, 0.3, 0.03);
        Fx.kill(s);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        boolean helper = summoner(dead) != null && !dead.getPersistentDataContainer().has(Keys.MOB_ID); // minions keep their drops
        if (Fx.ownerOf(dead) != null || helper) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
        Shell s = SHELLS.remove(dead.getUniqueId());
        if (s != null) {
            AttributeInstance mx = dead.getAttribute(Attribute.MAX_ABSORPTION);
            if (mx != null) mx.removeModifier(SHIELD_MOD);
        }
        WATCHED.remove(dead.getUniqueId());
        HISTORY.remove(dead.getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player j = e.getPlayer();
        for (UUID id : VEILED.keySet()) {
            Player v = Bukkit.getPlayer(id);
            if (v != null && !Targets.teammates(v, j)) j.hideEntity(Eventyr.get(), v);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        reveal(p, false);
        HISTORY.remove(p.getUniqueId());
        FOUGHT.remove(p.getUniqueId());
        List<LivingEntity> mine = SUMMONS.remove(p.getUniqueId());
        if (mine != null) for (LivingEntity s : mine) Fx.kill(s);
    }

    /** The two fields of a mobs.json entry that summons need. */
    static final class MobBase {
        String id;
        String base;
    }
}
