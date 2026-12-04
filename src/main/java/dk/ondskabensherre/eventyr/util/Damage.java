package dk.ondskabensherre.eventyr.util;

import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Ability damage. Damage dealt through here is credited to the caster but does not fire on-hit abilities again
 * (see {@link #isAbilityDamage()}), so chains and procs cannot loop.
 */
public final class Damage {
    private Damage() {}

    private static int depth;
    private static final java.util.Map<org.bukkit.event.entity.EntityDamageEvent,Double> REDUCTIONS = new java.util.WeakHashMap<>();

    /** Share the Ward budget across plugin reductions without changing the source's configured strength. */
    public static void reduce(org.bukkit.event.entity.EntityDamageEvent event,double fraction) {
        double old=REDUCTIONS.getOrDefault(event,1d), wanted=old*(1-Math.clamp(fraction,0,1));
        if(event.getEntity() instanceof org.bukkit.entity.Player p && dk.ondskabensherre.eventyr.forge.ArmorStats.ward(p)>0
                && dk.ondskabensherre.eventyr.forge.ArmorDefense.magical(event))wanted=Math.max(1-dk.ondskabensherre.eventyr.forge.ArmorStats.wardBudget(p),wanted);
        event.setDamage(event.getDamage()*(old<=0?1:wanted/old));
        REDUCTIONS.put(event,wanted);
    }
    public static void clearReductions(){REDUCTIONS.clear();}

    /** Resistance and Protection share Ward's budget (40%, rising to 42% at full T9). */
    @SuppressWarnings("deprecation")
    public static void capWardReductions(org.bukkit.event.entity.EntityDamageEvent e) {
        if(!(e.getEntity() instanceof org.bukkit.entity.Player p)||dk.ondskabensherre.eventyr.forge.ArmorStats.ward(p)<=0)return;
        double factor=REDUCTIONS.getOrDefault(e,1d), defended=e.getDamage();
        for(var modifier:java.util.List.of(org.bukkit.event.entity.EntityDamageEvent.DamageModifier.ARMOR,
                org.bukkit.event.entity.EntityDamageEvent.DamageModifier.BLOCKING,org.bukkit.event.entity.EntityDamageEvent.DamageModifier.HARD_HAT))
            if(e.isApplicable(modifier))defended+=e.getDamage(modifier);
        var resistance=org.bukkit.event.entity.EntityDamageEvent.DamageModifier.RESISTANCE;
        var magic=org.bukkit.event.entity.EntityDamageEvent.DamageModifier.MAGIC;
        double reduced=(e.isApplicable(resistance)?e.getDamage(resistance):0)+(e.isApplicable(magic)?e.getDamage(magic):0);
        double excess=defended/Math.max(.000001,factor)*(1-dk.ondskabensherre.eventyr.forge.ArmorStats.wardBudget(p))-(defended+reduced);
        if(excess>0 && e.isApplicable(magic))e.setDamage(magic,e.getDamage(magic)+excess);
        else if(excess>0 && e.isApplicable(resistance))e.setDamage(resistance,e.getDamage(resistance)+excess);
    }

    /** True while ability damage is being applied (on-hit listeners should ignore the event). */
    public static boolean isAbilityDamage() {
        return depth > 0;
    }

    public static void deal(LivingEntity caster, LivingEntity target, double amount) {
        // Structure patterns used generic MAGIC, which bypassed the armor ladder entirely.
        // Only real boss-origin defaults use armor-aware damage; player spells and shadow copies retain their type.
        boolean boss = caster.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS)
                && !dk.ondskabensherre.eventyr.mythic.ShadowArmy.isShadow(caster);
        deal(caster, target, amount, boss ? DamageType.MOB_ATTACK : DamageType.MAGIC);
    }

    public static void deal(LivingEntity caster, LivingEntity target, double amount, DamageType type) {
        if (amount <= 0 || target.isDead()) return;
        // Owner 2026-11-06: "they dont damage" - hostile damage to players inside the Pantheon world is multiplied
        // (config pantheon.damage_mult, default 4); player, shadow and pet sources are untouched.
        if (target instanceof org.bukkit.entity.Player && !(caster instanceof org.bukkit.entity.Player)
                && "eventyr_pantheon".equals(caster.getWorld().getName())
                && dk.ondskabensherre.eventyr.end.HydraPower.owner(caster) == null)
            amount *= dk.ondskabensherre.eventyr.Eventyr.get().getConfig().getDouble("pantheon.damage_mult", 4.0);
        if (dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(caster)) return;
        DamageSource src = DamageSource.builder(type).withCausingEntity(caster).withDirectEntity(caster).build();
        depth++;
        try {
            target.setNoDamageTicks(0); // ability hits are not swallowed by melee invulnerability frames
            target.damage(amount, src);
        } finally {
            depth--;
        }
    }

    /** Pushes an entity away from a point. */
    public static void knock(LivingEntity target, org.bukkit.Location from, double strength, double up) {
        Vector v = target.getLocation().toVector().subtract(from.toVector());
        v.setY(0);
        if (v.lengthSquared() < 1e-4) v = new Vector(Math.random() - 0.5, 0, Math.random() - 0.5);
        v.normalize().multiply(strength).setY(up);
        target.setVelocity(target.getVelocity().add(v));
    }
}
