package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Shared silence/prison gate and full-damage reflection. Locks survive switching items and reconnecting. */
public final class MythicLocks implements Listener {
    private static final NamespacedKey LOCK = Keys.key("sentence_lock_until");
    private record Reflection(long until, Cine.Cast cast, CastBudget damage, double maximum) {}
    private static final Map<UUID, Reflection> REFLECT = new HashMap<>();
    private static final Map<Cine.Cast, CastBudget> RETURNS = new java.util.WeakHashMap<>();
    private static boolean returning;
    private record Exact(UUID target, double amount) {}
    private static Exact exact;

    public static boolean locked(LivingEntity e) {
        if(WatcherModule.isProxy(e))return false;
        return e.getPersistentDataContainer().getOrDefault(LOCK, PersistentDataType.LONG, 0L) > System.currentTimeMillis();
    }

    static long remainingMillis(LivingEntity e) {
        return Math.max(0,e.getPersistentDataContainer().getOrDefault(LOCK,PersistentDataType.LONG,0L)-System.currentTimeMillis());
    }

    static void lock(LivingEntity e, int ticks) {
        if(WatcherModule.isProxy(e))return;
        long until = Math.max(e.getPersistentDataContainer().getOrDefault(LOCK, PersistentDataType.LONG, 0L),
                System.currentTimeMillis() + ticks * 50L);
        e.getPersistentDataContainer().set(LOCK, PersistentDataType.LONG, until);
    }

    static void reflect(Player p, int ticks) {
        reflect(p, ticks, new Cine.Cast(p, false));
    }

    static boolean reflecting(Player player) {
        Reflection r = REFLECT.get(player.getUniqueId());
        return r != null && r.until > Bukkit.getCurrentTick();
    }

    static void reflect(Player p, int ticks, Cine.Cast cast) {
        REFLECT.put(p.getUniqueId(), new Reflection((long) Bukkit.getCurrentTick() + ticks, cast,
                RETURNS.computeIfAbsent(cast, key -> new CastBudget()), 120 * Power.of(mythic(p))));
    }

    static LivingEntity source(EntityDamageEvent e) {
        return e.getDamageSource().getCausingEntity() instanceof LivingEntity le ? le : null;
    }

    public static void exactHit(Player caster, LivingEntity target, double amount) {
        var worldBoss = dk.ondskabensherre.eventyr.worldboss.WorldBossModule.get();
        if (worldBoss != null) amount = worldBoss.mythicRawDamage(target, amount);
        Exact before = exact;
        exact = new Exact(target.getUniqueId(), amount);
        try { Damage.deal(caster, target, amount, DamageType.GENERIC_KILL); }
        finally { exact = before; }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExact(EntityDamageEvent e) {
        if (exact != null && exact.target.equals(e.getEntity().getUniqueId())) {
            // Final Verdict and returned hits retain their exact health damage after item bonuses and reductions.
            e.setDamage(exact.amount);
            for (EntityDamageEvent.DamageModifier modifier : EntityDamageEvent.DamageModifier.values()) {
                if (modifier != EntityDamageEvent.DamageModifier.BASE && e.isApplicable(modifier)) e.setDamage(modifier, 0);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Reflection reflection = REFLECT.get(p.getUniqueId());
        if (reflection == null || reflection.until <= Bukkit.getCurrentTick()) return;
        double damage = e.getFinalDamage();
        e.setCancelled(true);
        p.sendActionBar(net.kyori.adventure.text.Component.text("OBJECTION blocked "
                + String.format(java.util.Locale.ROOT, "%.1f", damage) + " dmg", NamedTextColor.GOLD));
        MythicModule.pauseHud(p, 40);
        MFx.flash(MFx.hand(p), 0xE5DDFF);
        MFx.sound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.7f, 1.7f);
        MFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_BREAK, 0.6f, 1.4f);
        MFx.quake(p.getLocation(), 6, 1);
        LivingEntity attacker = source(e);
        if (returning || attacker == null || !Targets.canHit(p, attacker)) return;
        MFx.line(MFx.hand(p), MFx.center(attacker), 0.6, l -> MFx.fx(Particle.CRIT, l, 1, 0.03, 0));
        returning = true;
        try {
            // Full returned damage against monsters; a single shared aura allowance keeps PvP survivable.
            reflection.cast.trueHit(attacker, reflection.damage.take(attacker.getUniqueId(), reflection.maximum, damage));
        } finally {
            returning = false;
        }
    }

    static void tick(long now) {
        REFLECT.values().removeIf(r -> r.until <= now);
        if (now % 10 != 0) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            long left = p.getPersistentDataContainer().getOrDefault(LOCK, PersistentDataType.LONG, 0L) - System.currentTimeMillis();
            if (left <= 0) continue;
            p.sendActionBar(Component.text("▥ Abilities locked · " + (left + 999) / 1000 + "s", NamedTextColor.GRAY));
            MythicModule.pauseHud(p, 12);
        }
    }

    private static String mythic(Player p) {
        String id = MythicModule.mythicId(p.getInventory().getItemInMainHand());
        return id == null ? "" : id;
    }

    static void clear() {
        REFLECT.clear();
        RETURNS.clear();
        returning = false;
        exact = null;
    }
}
