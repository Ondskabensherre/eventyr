package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.persistence.PersistentDataType;
import net.kyori.adventure.text.Component;

/** A visible, finite brace rather than more uncapped mitigation; the duel shield is capped at four health. */
public final class HorizonDefense implements dk.ondskabensherre.eventyr.Module,Listener {
    private static boolean worn(Player p){for(var item:p.getInventory().getArmorContents()){var d=ItemModule.defOf(item);if(d==null||!"horizon_anchor".equals(d.set))return false;}return true;}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void brace(EntityDamageEvent e){
        if(!(e.getEntity() instanceof Player p)||!worn(p)||e.getFinalDamage()<=0||e.getCause()==EntityDamageEvent.DamageCause.VOID||e.getCause()==EntityDamageEvent.DamageCause.SUICIDE)return;
        long now=System.currentTimeMillis();var data=p.getPersistentDataContainer();var ready=Keys.key("horizon_brace_ready");
        if(data.getOrDefault(ready,PersistentDataType.LONG,0L)>now||!p.isSneaking())return;
        double limit=p.getWorld().getName().equals("eventyr_duels")||dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)?4:12;
        double blocked=Math.min(limit,e.getFinalDamage());
        if(e.isApplicable(EntityDamageEvent.DamageModifier.MAGIC))e.setDamage(EntityDamageEvent.DamageModifier.MAGIC,e.getDamage(EntityDamageEvent.DamageModifier.MAGIC)-blocked);
        else e.setDamage(Math.max(0,e.getDamage()-blocked));
        data.set(ready,PersistentDataType.LONG,now+16000);
        p.spawnParticle(Particle.END_ROD,p.getLocation().add(0,1,0),16,.7,.6,.7,.015);
        p.playSound(p.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_RESONATE,1,.6f);p.sendActionBar(Component.text("Horizon Brace: "+(int)blocked+" damage caught | 16s recharge"));
    }
}
