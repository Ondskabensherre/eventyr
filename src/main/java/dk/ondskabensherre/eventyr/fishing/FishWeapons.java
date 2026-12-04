package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The exotic catches you can hit people with (The Old Slapper, Gillotine). Fully charged melee hits launch the target
 * with a wet SLAP and leave it soaked (slowed, sprint broken); right-click "Tidal Slap" sends a short wave cone.
 * Victims always go through {@link Targets}; ability damage through {@link Damage}.
 */
final class FishWeapons {
    static final Key COOLDOWN = Key.key("eventyr", "fishing_tidal_slap");

    private final FishingModule module;
    private final Map<UUID, Integer> wet = new HashMap<>();

    FishWeapons(FishingModule module) {
        this.module = module;
    }

    /** The weapon definition of a held stack, or null. */
    FishingData.Species weaponOf(ItemStack s) {
        String id = FishItems.id(s);
        if (id == null || !id.startsWith("weapon_")) return null;
        FishingData.Species sp = module.data().species(id.substring(7));
        return sp != null && sp.weapon != null ? sp : null;
    }

    void onHit(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity target)) return;
        FishingData.Species sp = weaponOf(p.getInventory().getItemInMainHand());
        if (sp == null || !Targets.canHit(p, target)) return;
        FishingData.Weapon w = sp.weapon;
        FishItems.longReach(p.getInventory().getItemInMainHand(), w);
        boolean full = p.getAttackCooldown() >= 0.9f;
        Location at = target.getLocation().add(0, target.getHeight() * 0.6, 0);
        World world = at.getWorld();
        if (full) {
            boolean boss = target instanceof org.bukkit.entity.Boss || target.getScoreboardTags().contains("eventyr_boss")
                || target.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY)
                || target.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS);
            // The Old Slapper is a troll weapon (owner 2026-11-06): launches people into orbit, then lets them float
            // down slowly so the joke never kills. Bosses only take a small nudge.
            Damage.knock(target, p.getLocation(), boss ? Math.min(0.6, w.knockback) : w.knockback, boss ? 0.1 : w.lift);
            if (!boss && w.knockback >= 4) {
                target.setFallDistance(0f);
                target.addPotionEffect(new org.bukkit.potion.PotionEffect(PotionEffectType.SLOW_FALLING, w.knockback >= 10 ? 260 : 70, 0, false, false, true));
                world.playSound(at, Sound.ENTITY_GOAT_SCREAMING_RAM_IMPACT, 1.4f, 0.7f);
                world.playSound(at, Sound.ENTITY_VILLAGER_NO, 1f, 0.6f);
            }
            soak(target, w.wet_seconds);
            world.playSound(at, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.2f, 0.55f);
            world.playSound(at, Sound.ENTITY_SLIME_SQUISH, 1.3f, 0.6f);
            world.playSound(at, Sound.ENTITY_GENERIC_SPLASH, 1f, 1.1f);
            world.spawnParticle(Particle.SPLASH, at, 50, 0.4, 0.4, 0.4, 0.4);
            world.spawnParticle(Particle.FALLING_WATER, at, 14, 0.4, 0.3, 0.4, 0);
            world.spawnParticle(Particle.BUBBLE_POP, at, 10, 0.3, 0.3, 0.3, 0.08);
        } else {
            Damage.knock(target, p.getLocation(), w.knockback * 0.3, 0.1);
            world.playSound(at, Sound.ENTITY_SLIME_SQUISH_SMALL, 1f, 0.9f);
            world.spawnParticle(Particle.SPLASH, at, 12, 0.3, 0.3, 0.3, 0.2);
        }
        if (target instanceof Player victim && full) slapped(victim, sp);
    }

    /** Right-click: Tidal Slap, a 6-7 block wave cone in front of the wielder. */
    void slap(Player p, ItemStack item) {
        FishingData.Species sp = weaponOf(item);
        if (sp == null) return;
        if (p.getCooldown(COOLDOWN) > 0) return;
        FishingData.Weapon w = sp.weapon;
        FishItems.longReach(item, w);
        p.setCooldown(COOLDOWN, (int) (w.slap_cooldown * 20));
        Location eye = p.getEyeLocation();
        World world = p.getWorld();
        world.playSound(eye, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1f, 0.8f);
        world.playSound(eye, Sound.ENTITY_GENERIC_SPLASH, 1f, 0.6f);
        world.playSound(eye, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.6f);
        p.swingMainHand();
        Vector flat = eye.getDirection().setY(0);
        Vector fwd = flat.lengthSquared() < 1e-4 ? new Vector(0, 0, 1) : flat.normalize();
        Vector side = new Vector(-fwd.getZ(), 0, fwd.getX());
        Location base = p.getLocation().add(0, 0.4, 0);
        double range = w.slap_range;
        // the wave rolls outward over 6 ticks: an arc of spray that grows and drops
        new dk.ondskabensherre.eventyr.util.TimedRunnable("dk.ondskabensherre.eventyr.fishing.FishWeapons") {
            int t;

            @Override
            public void runTimed() {
                if (t++ >= 6 || !p.isOnline()) { cancel(); return; }
                double dist = range * t / 6.0;
                double half = 0.6 + dist * 0.65;
                for (int i = -4; i <= 4; i++) {
                    Location pt = base.clone().add(fwd.clone().multiply(dist)).add(side.clone().multiply(half * i / 4.0));
                    world.spawnParticle(Particle.SPLASH, pt, 4, 0.15, 0.2, 0.15, 0.25);
                    if ((i + t) % 2 == 0) world.spawnParticle(Particle.FALLING_WATER, pt.clone().add(0, 0.9, 0), 1, 0.1, 0.1, 0.1, 0);
                }
                if (t == 3) world.spawnParticle(Particle.BUBBLE_POP, base.clone().add(fwd.clone().multiply(dist)), 12, half / 2, 0.3, half / 2, 0.05);
            }
        }.runTaskTimer(Eventyr.get(), 0, 1);
        int hit = 0;
        for (LivingEntity t : Targets.cone(p, range, 80)) {
            Damage.deal(p, t, w.slap_damage, DamageType.PLAYER_ATTACK);
            boolean boss = t instanceof org.bukkit.entity.Boss || t.getScoreboardTags().contains("eventyr_boss")
                || t.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY)
                || t.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS);
            Damage.knock(t, p.getLocation(), boss ? Math.min(0.6, w.knockback) : w.knockback * 0.9, boss ? 0.1 : w.lift * 0.8);
            if (!boss && w.knockback >= 10) {
                t.setFallDistance(0f);
                t.addPotionEffect(new org.bukkit.potion.PotionEffect(PotionEffectType.SLOW_FALLING, 260, 0, false, false, true));
            }
            soak(t, w.wet_seconds);
            if (t instanceof Player victim) slapped(victim, sp);
            hit++;
        }
        if (hit > 0) {
            world.playSound(eye, Sound.ENTITY_SLIME_SQUISH, 1.2f, 0.5f);
            if (item.equals(p.getInventory().getItemInMainHand())) p.getInventory().setItemInMainHand(item.damage(1, p));
        }
    }

    /** Soaked: slowed, dripping and (players) unable to sprint for a few seconds. */
    private void soak(LivingEntity t, double seconds) {
        int ticks = (int) (seconds * 20);
        t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 1, false, true, true));
        if (t instanceof Player pl) {
            pl.setSprinting(false);
            wet.put(pl.getUniqueId(), ticks);
        }
    }

    /** Per tick, only for soaked players: no sprinting, a few drips. */
    void tick() {
        if (wet.isEmpty()) return;
        var it = wet.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            Player pl = module.plugin().getServer().getPlayer(e.getKey());
            int left = e.getValue() - 1;
            if (pl == null || left <= 0) { it.remove(); continue; }
            e.setValue(left);
            if (pl.isSprinting()) pl.setSprinting(false);
            if (left % 5 == 0) pl.getWorld().spawnParticle(Particle.FALLING_WATER, pl.getLocation().add(0, 1.6, 0), 2, 0.25, 0.2, 0.25, 0);
        }
    }

    void clear() {
        wet.clear();
    }

    private static void slapped(Player victim, FishingData.Species sp) {
        victim.sendActionBar(Component.text("You got slapped by a fish! (" + sp.name + ")", TextColor.color(0x7FD4FF)));
    }
}
