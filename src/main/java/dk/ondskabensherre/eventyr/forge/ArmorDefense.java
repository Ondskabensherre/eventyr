package dk.ondskabensherre.eventyr.forge;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Ward is identical in PvE, PvP and duels. Voidscale stores a finite eight-HP shield, never a teleport. */
public final class ArmorDefense implements Module, Listener {
    private final Map<UUID,Double> shields = new HashMap<>();
    @Override public void disable(){shields.clear();Damage.clearReductions();}
    public static boolean magical(EntityDamageEvent e) {
        return Damage.isAbilityDamage() || e.getCause()==EntityDamageEvent.DamageCause.MAGIC
                || e.getCause()==EntityDamageEvent.DamageCause.POISON
                || e.getDamageSource().getDamageType()==org.bukkit.damage.DamageType.MAGIC
                || e.getDamageSource().getDamageType()==org.bukkit.damage.DamageType.INDIRECT_MAGIC;
    }
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true) public void wardEarly(EntityDamageEvent e) {
        if(e.getEntity() instanceof Player p && magical(e)) {
            Damage.reduce(e,ArmorStats.ward(p));
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void ward(EntityDamageEvent e) {
        if(e.getEntity() instanceof Player && magical(e)) Damage.capWardReductions(e);
        if(!(e.getEntity() instanceof Player p))return;
        if(!voidscale(p)){shields.remove(p.getUniqueId());return;}
        double shield=shields.getOrDefault(p.getUniqueId(),0d);
        if(shield<=0||e.getFinalDamage()<=0)return;
        double absorbed=Math.min(shield,e.getFinalDamage());
        // A separate finite shield, applied after vanilla armor/Ward. Never overwrites the player's absorption hearts.
        if(e.isApplicable(EntityDamageEvent.DamageModifier.MAGIC)) {
            e.setDamage(EntityDamageEvent.DamageModifier.MAGIC,e.getDamage(EntityDamageEvent.DamageModifier.MAGIC)-absorbed);
        } else e.setDamage(Math.max(0,e.getDamage()-absorbed));
        shields.put(p.getUniqueId(),shield-absorbed);
        p.getWorld().spawnParticle(Particle.END_ROD,p.getLocation().add(0,1,0),12,.6,.8,.6,.02);
        p.sendActionBar(Component.text(String.format(java.util.Locale.ROOT,"Serpent's Aegis: %.1f HP",shield-absorbed),NamedTextColor.AQUA));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void arm(EntityDamageEvent e) {
        if(!(e.getEntity() instanceof Player p)||!voidscale(p)||e.getFinalDamage()<=0)return;
        double after=p.getHealth()-e.getFinalDamage();
        long now=System.currentTimeMillis();
        if(after<=0||after>=p.getAttribute(Attribute.MAX_HEALTH).getValue()*.5
                ||p.getPersistentDataContainer().getOrDefault(Keys.key("voidscale_ready"),PersistentDataType.LONG,0L)>now)return;
        shields.put(p.getUniqueId(),8d);
        p.getPersistentDataContainer().set(Keys.key("voidscale_ready"),PersistentDataType.LONG,now+20_000);
        p.getWorld().spawnParticle(Particle.REVERSE_PORTAL,p.getLocation().add(0,1,0),40,.65,.9,.65,.03);
        p.playSound(p.getLocation(),Sound.BLOCK_BEACON_ACTIVATE,.8f,1.7f);
        p.sendActionBar(Component.text("Serpent's Aegis: next 8 HP absorbed",NamedTextColor.AQUA));
    }
    private static boolean voidscale(Player p) {
        for(var s:p.getInventory().getArmorContents()) {
            var d=ItemModule.defOf(s);if(d==null||!"voidscale".equals(d.set))return false;
        }
        return true;
    }
    @EventHandler public void quit(PlayerQuitEvent e){shields.remove(e.getPlayer().getUniqueId());}
    @EventHandler public void death(PlayerDeathEvent e){shields.remove(e.getEntity().getUniqueId());}
    @EventHandler public void armor(com.destroystokyo.paper.event.player.PlayerArmorChangeEvent e){shields.remove(e.getPlayer().getUniqueId());}
}
