package dk.ondskabensherre.eventyr.reforge;

import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import dk.ondskabensherre.eventyr.worldboss.WorldBossModule;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The upgrade stats that are not attributes: crit, life steal, slayer, ignite, projectile and ability damage on the
 * attacker's weapon; fire guard and healing on worn armor. Every bonus is capped so stacking stays small, procs only
 * hit valid targets ({@link Targets#canHit}) and ability damage ({@link Damage}) never triggers weapon procs.
 */
final class Combat implements Listener {

    static final double CRIT_MULT = 1.5;
    static final double CRIT_CAP = 0.15;
    static final double DAMAGE_CAP = 0.20;          // projectile / ability damage bonus, prefix + gems together
    static final double LIFESTEAL_CAP = 0.06;
    static final double LIFESTEAL_PER_SECOND = 2.0;  // health points (1 heart) per second at most
    static final double HEALING_CAP = 0.20;
    static final double FIRE_GUARD_CAP = 0.40;

    /** Per player: {window start tick, healed in that window}. */
    private final Map<UUID, double[]> leech = new HashMap<>();
    /** The weapon proc of the event being handled (set at HIGH, used at MONITOR; events run one at a time). */
    private Proc pending;

    private record Proc(EntityDamageByEntityEvent event, Player attacker, ItemStack weapon, boolean crit) {}

    void clear() {
        leech.clear();
        pending = null;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        leech.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ dealing damage

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        pending = null;
        if (!(e.getEntity() instanceof LivingEntity victim)) return;
        Entity damager = e.getDamager();
        if (dk.ondskabensherre.eventyr.mythic.Cine.damageItem() != null
                && dk.ondskabensherre.eventyr.Eventyr.get().content().mythics.containsKey(dk.ondskabensherre.eventyr.mythic.Cine.damageItem())) return;
        // Cine snapshots and applies the complete mythic offensive allowance before its PvP budget.
        if (damager instanceof Player owner && ItemModule.defOf(owner.getInventory().getItemInMainHand()) != null
                && ItemModule.defOf(owner.getInventory().getItemInMainHand()).isMythic()) return;
        if (damager instanceof Player p) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (!upgraded(hand)) return;
            Category c = Category.of(ItemModule.defOf(hand));
            if (Damage.isAbilityDamage()) {                      // ability hit while holding the item
                double bonus = Upgrades.stat(hand, Stat.ABILITY) + (c == Category.MAGIC ? Upgrades.stat(hand, Stat.DAMAGE) : 0);
                double mult = 1 + Math.min(DAMAGE_CAP, bonus) + slayer(hand, victim);
                if (mult > 1) e.setDamage(e.getDamage() * mult);
                return;
            }
            if (e.getCause() != DamageCause.ENTITY_ATTACK || c != Category.MELEE) return;
            hit(e, p, hand, victim, 0);
        } else if (damager instanceof AbstractArrow a && a.getShooter() instanceof Player p) {
            ItemStack weapon = a instanceof Trident t ? t.getItemStack() : a.getWeapon();
            if (!upgraded(weapon)) return;
            Category c = Category.of(ItemModule.defOf(weapon));
            double dmg = c == Category.RANGED ? Math.min(DAMAGE_CAP, Upgrades.stat(weapon, Stat.DAMAGE)) : 0;
            hit(e, p, weapon, victim, dmg);
        }
    }

    private void hit(EntityDamageByEntityEvent e, Player p, ItemStack weapon, LivingEntity victim, double dmgBonus) {
        if (!Targets.canHit(p, victim)) return;
        double mult = 1 + dmgBonus + slayer(weapon, victim);
        double crit = Math.min(CRIT_CAP, Upgrades.stat(weapon, Stat.CRIT));
        boolean isCrit = crit > 0 && ThreadLocalRandom.current().nextDouble() < crit;
        if (isCrit) mult *= CRIT_MULT;
        if (mult != 1) e.setDamage(e.getDamage() * mult);
        pending = new Proc(e, p, weapon, isCrit);
    }

    /** Side effects only once the hit really lands (nothing later cancelled it). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLanded(EntityDamageByEntityEvent e) {
        Proc pr = pending;
        pending = null;
        if (pr == null || pr.event != e || !(e.getEntity() instanceof LivingEntity victim)) return;
        Player p = pr.attacker;
        Location at = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
        if (pr.crit) {
            victim.getWorld().spawnParticle(Particle.ENCHANTED_HIT, at, 14, 0.3, 0.35, 0.3, 0.25);
            victim.getWorld().spawnParticle(Particle.CRIT, at, 8, 0.25, 0.3, 0.25, 0.3);
            victim.getWorld().playSound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.9f, 1.35f);
        }
        double ignite = Upgrades.stat(pr.weapon, Stat.IGNITE);
        if (ignite > 0 && ThreadLocalRandom.current().nextDouble() < ignite) {
            victim.setFireTicks(Math.max(victim.getFireTicks(), 60));
            victim.getWorld().spawnParticle(Particle.FLAME, at, 10, 0.25, 0.3, 0.25, 0.03);
            victim.getWorld().playSound(at, Sound.ITEM_FIRECHARGE_USE, 0.5f, 1.4f);
        }
        double ls = Math.min(LIFESTEAL_CAP, Upgrades.stat(pr.weapon, Stat.LIFESTEAL));
        if (ls > 0 && !p.isDead()) leech(p, e.getFinalDamage() * ls);
    }

    private void leech(Player p, double amount) {
        long now = Bukkit.getCurrentTick();
        double[] w = leech.computeIfAbsent(p.getUniqueId(), k -> new double[]{now, 0});
        if (now - w[0] >= 20) { w[0] = now; w[1] = 0; }
        double heal = Math.min(amount, LIFESTEAL_PER_SECOND - w[1]);
        if (heal <= 0.05) return;
        w[1] += heal;
        p.heal(heal, EntityRegainHealthEvent.RegainReason.CUSTOM);
        if (heal >= 0.5) p.getWorld().spawnParticle(Particle.HEART, p.getLocation().add(0, 2.1, 0), 1, 0.2, 0.1, 0.2, 0);
    }

    private static double slayer(ItemStack weapon, LivingEntity victim) {
        double s = Upgrades.stat(weapon, Stat.SLAYER);
        if (s <= 0) return 0;
        var pdc = victim.getPersistentDataContainer();
        boolean big = pdc.has(BossModule.BOSS) || pdc.has(WorldBossModule.BOSS_KEY) || pdc.has(MobModule.ELITE);
        return big ? Math.min(DAMAGE_CAP, s) : 0;
    }

    private static boolean upgraded(ItemStack s) {
        if (s == null || s.isEmpty() || !s.hasItemMeta()) return false;
        var pdc = s.getPersistentDataContainer();
        return pdc.has(Upgrades.PREFIX) || pdc.has(Upgrades.GEMS);
    }

    // ------------------------------------------------------------------ worn armor

    private static double armorSum(Player p, Stat st, double cap) {
        double sum = 0;
        for (ItemStack s : p.getInventory().getArmorContents()) if (upgraded(s)) sum += Upgrades.stat(s, st);
        return Math.min(cap, sum);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBurn(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        DamageCause c = e.getCause();
        if (c != DamageCause.FIRE && c != DamageCause.FIRE_TICK && c != DamageCause.LAVA && c != DamageCause.HOT_FLOOR
                && c != DamageCause.CAMPFIRE) return;
        double g = armorSum(p, Stat.FIRE_GUARD, FIRE_GUARD_CAP);
        if (g > 0) Damage.reduce(e, g);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRegain(EntityRegainHealthEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        double h = armorSum(p, Stat.HEALING, HEALING_CAP);
        if (h > 0) e.setAmount(e.getAmount() * (1 + h));
    }
}
