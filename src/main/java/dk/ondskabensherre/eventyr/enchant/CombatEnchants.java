package dk.ondskabensherre.eventyr.enchant;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent.RegainReason;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Weapon enchantments: Echo, Stormcaller, Frostbite (frost look; the slowness is vanilla JSON), Ricochet, Lifebloom,
 * Overcharge, Soul Siphon and Swiftcast. Every victim goes through {@link Targets}; bonus damage goes through
 * {@link Damage} so it never re-triggers on-hit effects.
 */
final class CombatEnchants {

    private static final NamespacedKey BOUNCES = Keys.key("ricochet");
    private static final NamespacedKey BOUNCE_HITS = Keys.key("ricochet_hits");
    private static final NamespacedKey BOUNCE_CHILD = Keys.key("ricochet_child");
    private static final TextColor SPARK = TextColor.color(0x9FD8FF);

    private final EnchantModule mod;
    private final Later later;
    /** Per player: tick until which Echo / Stormcaller cannot proc again. */
    private final Map<UUID, Long> echoReady = new HashMap<>();
    private final Map<UUID, Long> stormReady = new HashMap<>();
    /** Per player: Soul Siphon window start tick and health already healed in it. */
    private final Map<UUID, double[]> siphon = new HashMap<>();

    CombatEnchants(EnchantModule mod, Later later) {
        this.mod = mod;
        this.later = later;
    }

    void clear() {
        echoReady.clear();
        stormReady.clear();
        siphon.clear();
    }

    void forget(UUID id) {
        echoReady.remove(id);
        stormReady.remove(id);
        siphon.remove(id);
    }

    private static long now() {
        return org.bukkit.Bukkit.getCurrentTick();
    }

    private static Location mid(LivingEntity e) {
        return e.getLocation().add(0, e.getHeight() / 2, 0);
    }

    // ------------------------------------------------------------------ damage

    void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity victim)) return;
        if (Damage.isAbilityDamage()) {
            if (e.getDamager() instanceof Player p) soulSiphon(p, victim, e.getFinalDamage());
            return;
        }
        if (e.getDamager() instanceof AbstractArrow arrow) {
            ricochet(arrow, victim);
            return;
        }
        if (!(e.getDamager() instanceof LivingEntity attacker) || e.getCause() != DamageCause.ENTITY_ATTACK) return;
        int frost = mod.held(attacker, Ench.FROSTBITE);
        if (frost > 0) frostbite(victim, frost);
        if (!(attacker instanceof Player p) || !Targets.canHit(p, victim)) return;
        int echo = mod.held(p, Ench.ECHO);
        if (echo > 0) echo(p, victim, echo, e.getDamage());
        int storm = mod.held(p, Ench.STORMCALLER);
        if (storm > 0 && e.isCritical()) stormcaller(p, victim, storm);
    }

    private void frostbite(LivingEntity victim, int level) {
        // the frost overlay stays below the fully-frozen threshold, so it never deals freeze damage
        victim.setFreezeTicks(Math.min(victim.getMaxFreezeTicks() - 1, Math.max(victim.getFreezeTicks(), 60 + 40 * level)));
        victim.getWorld().spawnParticle(Particle.SNOWFLAKE, mid(victim), 8, 0.3, 0.4, 0.3, 0.02);
    }

    private void echo(Player p, LivingEntity victim, int level, double rawDamage) {
        long t = now();
        if (echoReady.getOrDefault(p.getUniqueId(), 0L) > t) return;
        if (ThreadLocalRandom.current().nextDouble() >= 0.10 + 0.07 * (level - 1)) return;
        echoReady.put(p.getUniqueId(), t + 10);
        double dmg = rawDamage * (0.4 + 0.1 * (level - 1));
        if (dmg < 0.5) return;
        World w = victim.getWorld();
        w.spawnParticle(Particle.ENCHANT, mid(victim), 12, 0.3, 0.4, 0.3, 0.6);
        w.playSound(victim.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.6f, 1.8f);
        later.after(8, () -> {
            if (!p.isOnline() || !victim.isValid() || victim.isDead() || victim.getWorld() != p.getWorld()) return;
            if (victim.getLocation().distanceSquared(p.getLocation()) > 100 || !Targets.canHit(p, victim)) return;
            Location at = mid(victim);
            w.spawnParticle(Particle.SWEEP_ATTACK, at, 1, 0, 0, 0, 0);
            w.spawnParticle(Particle.ENCHANTED_HIT, at, 10, 0.3, 0.4, 0.3, 0.15);
            w.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f, 0.7f);
            w.playSound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, 1.5f);
            Damage.deal(p, victim, dmg, DamageType.PLAYER_ATTACK);
        });
    }

    private void stormcaller(Player p, LivingEntity victim, int level) {
        long t = now();
        if (stormReady.getOrDefault(p.getUniqueId(), 0L) > t) return;
        if (ThreadLocalRandom.current().nextDouble() >= 0.15 + 0.10 * (level - 1)) return;
        stormReady.put(p.getUniqueId(), t + 60);
        double dmg = 5 + 2 * (level - 1);
        World w = victim.getWorld();
        w.spawnParticle(Particle.ELECTRIC_SPARK, mid(victim), 16, 0.4, 0.6, 0.4, 0.1);
        w.playSound(victim.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.7f, 2f);
        later.after(4, () -> {
            if (!p.isOnline() || !victim.isValid() || victim.isDead() || victim.getWorld() != p.getWorld()) return;
            Location at = victim.getLocation();
            w.strikeLightningEffect(at); // visual + thunder only: no fire, no world damage
            if (Targets.canHit(p, victim)) Damage.deal(p, victim, dmg, DamageType.LIGHTNING_BOLT);
            int arcs = 0;
            for (LivingEntity other : Targets.near(p, at, 4.5)) {
                if (other.equals(victim) || arcs >= 2) continue;
                arcs++;
                arc(mid(victim), mid(other));
                Damage.deal(p, other, dmg / 2, DamageType.LIGHTNING_BOLT);
            }
        });
    }

    private static void arc(Location from, Location to) {
        Vector step = to.toVector().subtract(from.toVector());
        int n = (int) Math.min(14, Math.max(4, step.length() * 3));
        step.multiply(1.0 / n);
        Location at = from.clone();
        for (int i = 0; i <= n; i++) {
            from.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 1, 0.05, 0.05, 0.05, 0);
            at.add(step);
        }
    }

    // ------------------------------------------------------------------ ricochet

    void onShoot(EntityShootBowEvent e) {
        if (!(e.getProjectile() instanceof AbstractArrow arrow)) return;
        int level = mod.level(e.getBow(), Ench.RICOCHET);
        if (level > 0) arrow.getPersistentDataContainer().set(BOUNCES, PersistentDataType.INTEGER, level);
    }

    /** Bounced arrows only ever hurt valid targets (never teammates, pets or villagers they fly past). */
    void filterRicochet(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof AbstractArrow a) || !a.getPersistentDataContainer().has(BOUNCE_CHILD)) return;
        if (!(a.getShooter() instanceof LivingEntity shooter) || !Targets.canHit(shooter, e.getEntity())) {
            e.setCancelled(true);
            a.remove();
        }
    }

    private void ricochet(AbstractArrow arrow, LivingEntity victim) {
        PersistentDataContainer pdc = arrow.getPersistentDataContainer();
        Integer left = pdc.get(BOUNCES, PersistentDataType.INTEGER);
        if (left == null || left <= 0 || !(arrow.getShooter() instanceof LivingEntity shooter)) return;
        List<String> hits = new ArrayList<>(List.of(pdc.getOrDefault(BOUNCE_HITS, PersistentDataType.STRING, "").split(",")));
        hits.add(victim.getUniqueId().toString());
        double damage = arrow.getDamage() * 0.7;
        Double custom = pdc.get(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE);
        later.after(1, () -> bounce(shooter, victim, left - 1, hits, damage, custom == null ? null : custom * 0.7));
    }

    private void bounce(LivingEntity shooter, LivingEntity from, int left, List<String> hits, double damage, Double custom) {
        if (!from.isValid() || !shooter.isValid() || from.getWorld() != shooter.getWorld()) return;
        Location start = mid(from);
        LivingEntity next = null;
        for (LivingEntity c : Targets.near(shooter, start, 10)) {
            if (hits.contains(c.getUniqueId().toString()) || !from.hasLineOfSight(c)) continue;
            next = c;
            break;
        }
        if (next == null) return;
        Vector dir = mid(next).toVector().subtract(start.toVector()).normalize();
        Location spawn = start.clone().add(dir.clone().multiply(from.getWidth() / 2 + 0.5));
        World w = from.getWorld();
        Arrow child = w.spawnArrow(spawn, dir, 3.0f, 0f);
        child.setShooter(shooter);
        child.setGravity(false);
        child.setPersistent(false);
        child.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        child.setDamage(damage);
        PersistentDataContainer pdc = child.getPersistentDataContainer();
        pdc.set(BOUNCE_CHILD, PersistentDataType.BYTE, (byte) 1);
        pdc.set(BOUNCES, PersistentDataType.INTEGER, left);
        pdc.set(BOUNCE_HITS, PersistentDataType.STRING, String.join(",", hits));
        if (custom != null) pdc.set(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE, custom);
        later.own(child, 30);
        w.spawnParticle(Particle.CRIT, spawn, 10, 0.15, 0.15, 0.15, 0.3);
        w.playSound(spawn, Sound.ENTITY_BREEZE_DEFLECT, 0.8f, 1.6f);
        Location to = mid(next);
        Vector step = to.toVector().subtract(spawn.toVector()).multiply(1.0 / 8);
        Location at = spawn.clone();
        for (int i = 0; i < 8; i++) w.spawnParticle(Particle.CRIT, at.add(step), 1, 0, 0, 0, 0);
    }

    // ------------------------------------------------------------------ kills

    void onKill(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        Player p = dead.getKiller();
        if (p == null || dead instanceof ArmorStand || dead.equals(p)) return;
        int bloom = mod.held(p, Ench.LIFEBLOOM);
        if (bloom > 0) lifebloom(p, dead, bloom);
        int over = mod.held(p, Ench.OVERCHARGE);
        if (over > 0) overcharge(p, over);
    }

    private static void lifebloom(Player p, LivingEntity dead, int level) {
        double heal = 1 + level;
        if (p.getHealth() < p.getMaxHealth()) p.heal(heal, RegainReason.MAGIC);
        World w = p.getWorld();
        w.spawnParticle(Particle.HAPPY_VILLAGER, mid(dead), 10, 0.4, 0.5, 0.4, 0);
        w.spawnParticle(Particle.HEART, p.getEyeLocation().add(0, 0.5, 0), 2, 0.3, 0.1, 0.3, 0);
        w.playSound(p.getLocation(), Sound.ENTITY_ALLAY_ITEM_TAKEN, 0.6f, 1.4f);
    }

    private static void overcharge(Player p, int level) {
        AbilityModule am = AbilityModule.get();
        ItemDef def = ItemModule.defOf(p.getInventory().getItemInMainHand());
        if (am == null || def == null) return;
        int cut = 20 * level;
        boolean any = false;
        for (AbilityRef a : def.abilities) {
            String key = def.id + ":" + a.id; // AbilityModule's cooldown key
            long left = am.cooldownLeft(p, key);
            if (left <= 0) continue;
            am.setCooldown(p, key, (int) Math.max(1, left - cut));
            any = true;
        }
        if (!any) return;
        p.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, p.getLocation().add(0, 1, 0), 14, 0.4, 0.6, 0.4, 0.15);
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.5f, 1.8f);
        p.sendActionBar(Component.text("Overcharge  -" + level + "s cooldowns", SPARK));
    }

    // ------------------------------------------------------------------ abilities

    private void soulSiphon(Player p, LivingEntity victim, double dealt) {
        int level = mod.held(p, Ench.SOUL_SIPHON);
        if (level <= 0 || dealt <= 0 || victim.equals(p)) return;
        long t = now();
        double[] win = siphon.computeIfAbsent(p.getUniqueId(), u -> new double[]{t, 0});
        if (t - win[0] >= 20) { win[0] = t; win[1] = 0; }
        double heal = Math.min(dealt * (0.08 + 0.06 * (level - 1)), 3 - win[1]);
        if (heal < 0.05 || p.getHealth() >= p.getMaxHealth()) return;
        boolean first = win[1] == 0;
        win[1] += heal;
        p.heal(heal, RegainReason.MAGIC);
        if (first) {
            victim.getWorld().spawnParticle(Particle.SCULK_SOUL, mid(victim), 2, 0.2, 0.3, 0.2, 0.02);
            p.getWorld().spawnParticle(Particle.SOUL, p.getLocation().add(0, 1, 0), 3, 0.3, 0.4, 0.3, 0.01);
            p.playSound(p.getLocation(), Sound.PARTICLE_SOUL_ESCAPE, 0.7f, 1.2f);
        }
    }

    /** Swiftcast: shortens the cooldown AbilityModule just started for an ability fired from an enchanted item. */
    void afterAbility(AbilityContext ctx) {
        ItemDef def = ctx.def();
        if (def == null || ctx.item() == null || ctx.ability().cooldown <= 0) return;
        int level = mod.level(ctx.item(), Ench.SWIFTCAST);
        if (level <= 0) return;
        AbilityModule am = AbilityModule.get();
        if (am == null) return;
        double cut = switch (level) {
            case 1 -> 0.10;
            case 2 -> 0.18;
            default -> 0.25;
        };
        am.setCooldown(ctx.caster(), def.id + ":" + ctx.ability().id,
                (int) Math.max(1, Math.round(ctx.ability().cooldown * (1 - cut))));
    }
}
