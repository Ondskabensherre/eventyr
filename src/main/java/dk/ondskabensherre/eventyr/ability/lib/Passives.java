package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * State-based passive abilities. Passive triggers fire every 10 ticks; each call refreshes a short-lived state on
 * the player, and one 2-tick timer (running only while someone has a state) drives the effect:
 * double_jump (allowFlight + toggle-flight), glide (slow fall while sneaking in the air), flight (energy bar),
 * thorns (damage reflection), effect (refreshed potion, removed when the item is taken off) and the passive item/xp
 * magnet. Also hosts fall-damage protection used by movement abilities.
 */
final class Passives implements Listener {

    private static final long KEEP = 25; // ticks a passive state survives without a refresh
    private static final TextColor CYAN = TextColor.color(0x5FE3FF);

    private static final class State {
        long jumpUntil, glideUntil, flightUntil, thornsUntil, magnetUntil;
        double jumpPower = 0.9, thorns, energy = -1, maxEnergy = 8, recharge = 12;
        double magnetRadius, magnetStrength;
        boolean magnetItems, magnetXp, jumped, granted, wasFlying, barShown;
        final Map<PotionEffectType, long[]> effects = new HashMap<>(); // {until, amplifier, duration given}
    }

    private static final Map<UUID, State> STATES = new HashMap<>();
    private static final Map<UUID, Long> SAFE_FALL = new HashMap<>();
    private static final Set<UUID> FLEW = new HashSet<>();
    private static final Set<UUID> PULLED = new HashSet<>();
    private static BukkitTask ticker;
    private static int tick;

    static void register(AbilityModule m) {
        m.register("double_jump", Passives::doubleJump);
        m.register("glide", Passives::glide);
        m.register("flight", Passives::flight);
        m.register("thorns", Passives::thorns);
        m.register("effect", Passives::effect);
    }

    private static long now() {
        return Bukkit.getCurrentTick();
    }

    private static State state(Player p) {
        State s = STATES.computeIfAbsent(p.getUniqueId(), u -> new State());
        if (ticker == null) ticker = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.lib.Passives").runTaskTimer(Eventyr.get(), Passives::tick, 1L, 2L);
        return s;
    }

    /** Cancels fall damage for {@code e} for the next {@code ticks}. */
    static void safeFall(LivingEntity e, int ticks) {
        SAFE_FALL.merge(e.getUniqueId(), now() + ticks, Math::max);
        e.setFallDistance(0);
        if (ticker == null) ticker = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.lib.Passives").runTaskTimer(Eventyr.get(), Passives::tick, 1L, 2L);
    }

    // ------------------------------------------------------------------ handlers

    private static boolean doubleJump(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        if (!"passive".equals(ctx.trigger())) {
            jump(p, ctx.num("power", 0.9));
            return true;
        }
        State s = state(p);
        s.jumpUntil = now() + KEEP;
        s.jumpPower = ctx.num("power", 0.9);
        return true;
    }

    private static boolean glide(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        state(p).glideUntil = now() + KEEP;
        return true;
    }

    private static boolean flight(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        State s = state(p);
        s.maxEnergy = Math.max(1, ctx.num("energy_seconds", 8));
        s.recharge = Math.max(1, ctx.num("recharge_seconds", 12));
        if (s.energy < 0) s.energy = s.maxEnergy;
        s.energy = Math.min(s.energy, s.maxEnergy);
        s.flightUntil = now() + KEEP;
        return true;
    }

    private static boolean thorns(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double pct = ctx.num("percent", 0.25);
        if ("on_hurt".equals(ctx.trigger())) {
            if (ctx.target() == null || !(ctx.event() instanceof EntityDamageEvent e)) return false;
            reflect(c, ctx.target(), e.getDamage() * pct);
            return true;
        }
        if (!(c instanceof Player p)) return false;
        State s = state(p);
        s.thorns = pct;
        s.thornsUntil = now() + KEEP;
        return true;
    }

    private static boolean effect(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        PotionEffectType type = Fx.potion(ctx.str("effect", "SPEED"));
        if (type == null) return false;
        int amp = (int) ctx.num("amplifier", 0);
        if (!"passive".equals(ctx.trigger())) {
            int dur = (int) ctx.num("duration", 200);
            if (type.equals(PotionEffectType.ABSORPTION)) c.removePotionEffect(type);
            c.addPotionEffect(new PotionEffect(type, dur, amp, false, true, true));
            Fx.p(Fx.center(c), Particle.HAPPY_VILLAGER, 8, 0.4, 0);
            Fx.sound(c.getLocation(), Sound.BLOCK_BREWING_STAND_BREW, 0.7f, 1.4f);
            return true;
        }
        if (!(c instanceof Player p)) return false;
        State s = state(p);
        // Regeneration heals on fixed duration steps: a short effect re-applied every few seconds kept skipping them
        // (owner 2026-11-04: Heart of the Mountain "doesn't constant regen"), so it gets a long, refreshed duration.
        int dur = type.equals(PotionEffectType.NIGHT_VISION) ? 400 : type.equals(PotionEffectType.REGENERATION) ? 2000 : 120;
        PotionEffect cur = p.getPotionEffect(type);
        if (cur == null || (cur.getAmplifier() <= amp && cur.getDuration() < dur / 2 && !cur.isInfinite())) {
            p.addPotionEffect(new PotionEffect(type, dur, amp, true, false, true));
        }
        s.effects.put(type, new long[]{now() + KEEP, amp, dur});
        return true;
    }

    /** Passive magnet for items/xp (called by {@link MagnetAbilities}). */
    static void magnet(Player p, double radius, double strength, boolean items, boolean xp) {
        State s = state(p);
        s.magnetUntil = now() + KEEP;
        s.magnetRadius = radius;
        s.magnetStrength = strength;
        if (items) s.magnetItems = true;
        if (xp) s.magnetXp = true;
    }

    /** Marks the first magnet pull for the advancement. */
    static void pulled(Player p) {
        if (PULLED.add(p.getUniqueId())) AdvancementModule.event(p, "magnet_pull");
    }

    // ------------------------------------------------------------------ ticker

    private static void tick() {
        tick++;
        long now = now();
        SAFE_FALL.values().removeIf(until -> until < now);
        for (Iterator<Map.Entry<UUID, State>> it = STATES.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, State> en = it.next();
            Player p = Bukkit.getPlayer(en.getKey());
            State s = en.getValue();
            if (p == null || !p.isValid()) {
                it.remove();
                continue;
            }
            boolean flightOn = s.flightUntil > now;
            boolean jumpOn = s.jumpUntil > now;
            boolean special = p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR
                    || dk.ondskabensherre.eventyr.mythic.MythicModule.travelling(p);   // Shadow Travel owns the flight state meanwhile
            if (!special) {
                if (flightOn) flightTick(p, s);
                else if (s.energy >= 0) endFlight(p, s);
                if (jumpOn && !flightOn) jumpTick(p, s);
                if (!flightOn && !jumpOn && s.granted) revoke(p, s);
            }
            if (s.glideUntil > now) glideTick(p);
            if (s.magnetUntil > now) magnetTick(p, s);
            else { s.magnetItems = false; s.magnetXp = false; }
            for (Iterator<Map.Entry<PotionEffectType, long[]>> ei = s.effects.entrySet().iterator(); ei.hasNext(); ) {
                Map.Entry<PotionEffectType, long[]> pe = ei.next();
                if (pe.getValue()[0] > now) continue;
                PotionEffect cur = p.getPotionEffect(pe.getKey());
                if (cur != null && cur.getAmplifier() == pe.getValue()[1] && cur.getDuration() <= pe.getValue()[2]) p.removePotionEffect(pe.getKey());
                ei.remove();
            }
            boolean idle = s.flightUntil <= now && s.jumpUntil <= now && s.glideUntil <= now && s.thornsUntil <= now
                    && s.magnetUntil <= now && s.effects.isEmpty() && !s.granted && s.energy < 0;
            if (idle) it.remove();
        }
        if (STATES.isEmpty() && SAFE_FALL.isEmpty() && ticker != null) {
            ticker.cancel();
            ticker = null;
        }
    }

    private static void flightTick(Player p, State s) {
        boolean ground = p.isOnGround();
        if (p.isFlying()) {
            if (!s.wasFlying) {
                Fx.sound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 0.8f, 1.4f);
                if (FLEW.add(p.getUniqueId())) AdvancementModule.event(p, "flight");
            }
            s.wasFlying = true;
            s.energy -= 0.1;
            Location feet = p.getLocation().add(0, -0.1, 0);
            Fx.dust(feet, Color.fromRGB(0x5FE3FF), 1.1f, 2, 0.18);
            if (tick % 2 == 0) Fx.p(feet, Particle.CLOUD, 1, 0.12, 0.01);
            if (s.energy <= 0) {
                s.energy = 0;
                p.setFlying(false);
                p.setAllowFlight(false);
                s.granted = false;
                Fx.effect(p, PotionEffectType.SLOW_FALLING, 40, 0);
                Fx.sound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.8f, 1.6f);
            }
        } else {
            s.wasFlying = false;
            if (ground && s.energy < s.maxEnergy) s.energy = Math.min(s.maxEnergy, s.energy + 0.1 * s.maxEnergy / s.recharge);
        }
        boolean allow = s.energy > 0.05;
        if (allow && !p.getAllowFlight()) { p.setAllowFlight(true); s.granted = true; }
        else if (!allow && s.granted && !p.isFlying()) {
            if (s.jumpUntil <= now() || s.jumped) { p.setAllowFlight(false); s.granted = false; }
        }
        boolean full = s.energy >= s.maxEnergy - 1e-6;
        if (!full || p.isFlying()) {
            s.barShown = true;
            if (tick % 2 == 0) ActionBar.hud(p, bar(s.energy / s.maxEnergy));
        } else if (s.barShown) {
            s.barShown = false;
            ActionBar.hud(p, bar(1));
        }
    }

    private static Component bar(double frac) {
        int seg = 20, on = (int) Math.round(Math.max(0, Math.min(1, frac)) * seg);
        return Component.text("Flight ", CYAN)
                .append(Component.text("|".repeat(on), CYAN))
                .append(Component.text("|".repeat(seg - on), TextColor.color(0x335560)));
    }

    private static void endFlight(Player p, State s) {
        if (p.isFlying()) {
            p.setFlying(false);
            Fx.effect(p, PotionEffectType.SLOW_FALLING, 60, 0);
        }
        if (s.granted && s.jumpUntil <= now()) { p.setAllowFlight(false); s.granted = false; }
        s.energy = -1;
        s.wasFlying = false;
    }

    private static void jumpTick(Player p, State s) {
        if (p.isOnGround()) s.jumped = false;
        if (!s.jumped && !p.getAllowFlight()) { p.setAllowFlight(true); s.granted = true; }
    }

    private static void revoke(Player p, State s) {
        if (p.isFlying()) p.setFlying(false);
        p.setAllowFlight(false);
        s.granted = false;
    }

    private static void glideTick(Player p) {
        if (!p.isSneaking() || p.isOnGround() || p.isFlying() || p.isGliding() || p.isInWater()) return;
        Vector v = p.getVelocity();
        if (v.getY() > -0.12) return;
        Vector look = p.getLocation().getDirection().setY(0);
        if (look.lengthSquared() > 1e-4) look.normalize().multiply(0.04);
        Vector nv = v.setY(Math.max(v.getY() * 0.6, -0.16)).add(look);
        double h = Math.hypot(nv.getX(), nv.getZ());
        if (h > 0.7) { nv.setX(nv.getX() * 0.7 / h); nv.setZ(nv.getZ() * 0.7 / h); }
        p.setVelocity(nv);
        p.setFallDistance(0);
        if (tick % 2 == 0) Fx.p(p.getLocation().add(0, 1.6, 0), Particle.CLOUD, 1, 0.3, 0);
    }

    private static void magnetTick(Player p, State s) {
        if (!s.magnetItems && !s.magnetXp) return;
        double r = s.magnetRadius;
        Location to = p.getLocation().add(0, 0.6, 0);
        int fx = 0;
        boolean any = false;
        for (Entity e : p.getWorld().getNearbyEntities(to, r, r, r, en -> (s.magnetItems && en instanceof Item) || (s.magnetXp && en instanceof ExperienceOrb))) {
            if (e instanceof Item i && (i.getPickupDelay() > 0 || !i.canPlayerPickup()
                    || (i.getOwner() != null && !i.getOwner().equals(p.getUniqueId())))) continue;
            Vector d = to.toVector().subtract(e.getLocation().toVector());
            double len = d.length();
            if (len < 0.8 || len > r) continue;
            e.setVelocity(d.multiply(Math.min(1, s.magnetStrength * 1.4) / len).add(new Vector(0, 0.04, 0)));
            any = true;
            if (fx++ < 8 && tick % 2 == 0) Fx.dust(e.getLocation().add(0, 0.25, 0), Color.fromRGB(0xD24A4A), 0.7f, 1, 0.02);
        }
        if (any) pulled(p);
    }

    /** The double-jump launch (also the active version of the ability). */
    private static void jump(Player p, double power) {
        Vector look = p.getLocation().getDirection().setY(0);
        if (look.lengthSquared() > 1e-4) look.normalize().multiply(0.35);
        p.setVelocity(p.getVelocity().setY(0).multiply(0.5).add(look).setY(power));
        safeFall(p, 60);
        Location l = p.getLocation();
        Fx.ring(l.clone().add(0, 0.1, 0), 0.8, 14, x -> Fx.p(x, Particle.CLOUD, 1, 0.02, 0.01));
        Fx.sound(l, Sound.ENTITY_BREEZE_JUMP, 0.8f, 1.3f);
    }

    /** Thorns damage back to the attacker. */
    private static void reflect(LivingEntity victim, LivingEntity attacker, double amount) {
        if (amount <= 0 || !Fx.foe(victim, attacker)) return;
        Damage.deal(victim, attacker, amount);
        Fx.p(Fx.center(attacker), Particle.CRIT, 8, 0.3, 0.1);
        Fx.sound(attacker.getLocation(), Sound.ENCHANT_THORNS_HIT, 0.8f, 1f);
    }

    static void shutdown() {
        for (Map.Entry<UUID, State> en : STATES.entrySet()) {
            Player p = Bukkit.getPlayer(en.getKey());
            if (p == null) continue;
            State s = en.getValue();
            if (s.granted && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                p.setFlying(false);
                p.setAllowFlight(false);
            }
            for (Map.Entry<PotionEffectType, long[]> pe : s.effects.entrySet()) {
                PotionEffect cur = p.getPotionEffect(pe.getKey());
                if (cur != null && cur.getAmplifier() == pe.getValue()[1] && cur.getDuration() <= pe.getValue()[2]) p.removePotionEffect(pe.getKey());
            }
        }
        STATES.clear();
        SAFE_FALL.clear();
        if (ticker != null) ticker.cancel();
        ticker = null;
    }

    // ------------------------------------------------------------------ listeners

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onToggleFlight(PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        if (!e.isFlying() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        State s = STATES.get(p.getUniqueId());
        if (s == null) return;
        long now = now();
        if (s.flightUntil > now && s.energy > 0.05) return; // real flight
        if (s.jumpUntil > now && !s.jumped) {
            e.setCancelled(true);
            s.jumped = true;
            p.setAllowFlight(false);
            s.granted = false;
            jump(p, s.jumpPower);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        Long until = SAFE_FALL.get(e.getEntity().getUniqueId());
        if (until != null && until >= now()) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || !(e.getEntity() instanceof Player p)) return;
        State s = STATES.get(p.getUniqueId());
        if (s == null || s.thornsUntil <= now()) return;
        LivingEntity attacker = e.getDamager() instanceof LivingEntity le ? le
                : e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof LivingEntity sh ? sh : null;
        if (attacker != null) reflect(p, attacker, e.getFinalDamage() * s.thorns);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        clear(e.getPlayer());
        FLEW.remove(e.getPlayer().getUniqueId());
        PULLED.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        State s = STATES.get(e.getPlayer().getUniqueId());
        if (s != null && s.granted) revoke(e.getPlayer(), s);
    }

    @EventHandler
    public void onGameMode(PlayerGameModeChangeEvent e) {
        State s = STATES.get(e.getPlayer().getUniqueId());
        if (s != null) s.granted = false; // the new game mode decides flight itself
    }

    private static void clear(Player p) {
        State s = STATES.remove(p.getUniqueId());
        if (s != null && s.granted && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
        SAFE_FALL.remove(p.getUniqueId());
    }
}
