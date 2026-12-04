package dk.ondskabensherre.eventyr.enchant;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Second Wind (chestplate, treasure): once every two minutes a lethal hit leaves the player at 2 hearts with a short
 * Regeneration and a gust that pushes enemies back. Weaker than a totem, which always takes priority. The recharge
 * time is stored in the player's PDC so it survives relogs and reloads.
 */
final class SecondWind {

    private static final NamespacedKey READY_AT = Keys.key("second_wind_ready");
    private static final long COOLDOWN_MS = 120_000;
    private static final TextColor WIND = TextColor.color(0xCFF4FF);

    private final EnchantModule mod;
    private final Later later;

    SecondWind(EnchantModule mod, Later later) {
        this.mod = mod;
        this.later = later;
    }

    void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getFinalDamage() < p.getHealth()) return;
        if (e.getCause() == DamageCause.VOID || e.getCause() == DamageCause.KILL || e.getCause() == DamageCause.WORLD_BORDER) return;
        var eq = p.getEquipment();
        if (mod.level(eq.getChestplate(), Ench.SECOND_WIND) <= 0) return;
        if (totem(eq.getItemInMainHand()) || totem(eq.getItemInOffHand())) return;
        long now = System.currentTimeMillis();
        Long ready = p.getPersistentDataContainer().get(READY_AT, PersistentDataType.LONG);
        if (ready != null && ready > now) return;
        p.getPersistentDataContainer().set(READY_AT, PersistentDataType.LONG, now + COOLDOWN_MS);

        e.setCancelled(true);
        p.setHealth(Math.min(4.0, p.getMaxHealth()));
        p.setNoDamageTicks(20);
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 80, 0));
        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 30, 1));

        Location at = p.getLocation().add(0, 1, 0);
        World w = p.getWorld();
        w.spawnParticle(Particle.CLOUD, at, 24, 0.6, 0.5, 0.6, 0.12);
        w.spawnParticle(Particle.END_ROD, at, 16, 0.4, 0.6, 0.4, 0.08);
        w.playSound(at, Sound.ENTITY_BREEZE_WIND_BURST, 1f, 0.9f);
        w.playSound(at, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8f, 1.4f);
        for (LivingEntity near : Targets.near(p, p.getLocation(), 3.5)) Damage.knock(near, p.getLocation(), 0.9, 0.35);
        p.showTitle(net.kyori.adventure.title.Title.title(Component.empty(), Component.text("Second Wind", WIND)));

        later.after((int) (COOLDOWN_MS / 50), () -> {
            if (p.isOnline() && mod.level(p.getEquipment().getChestplate(), Ench.SECOND_WIND) > 0) {
                p.sendActionBar(Component.text("Second Wind is ready", WIND));
                p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f, 1.6f);
            }
        });
    }

    private static boolean totem(ItemStack s) {
        return s != null && !s.isEmpty() && s.hasData(DataComponentTypes.DEATH_PROTECTION);
    }
}
