package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.pantheon.*;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.*;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import java.util.*;

/** Private boss signature; uses the same owner timeline and shared PvP allowance as the other boss weapons. */
public final class ThorHammer implements Listener {
    final Map<UUID,Long> cooldown=new HashMap<>();boolean active=true;
    public void close(){active=false;cooldown.clear();}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void use(PlayerSwapHandItemsEvent e) {
        var p=e.getPlayer();if(!ThorRewards.HAMMER.equals(ItemModule.idOf(p.getInventory().getItemInMainHand())))return;
        e.setCancelled(true);
        if(!active||!PantheonModule.enabled()||!PantheonModule.enabled()||MythicControl.disabled(p))return;
        long now=Bukkit.getCurrentTick();if(now<cooldown.getOrDefault(p.getUniqueId(),0L))return;
        Location from=p.getLocation();var direction=from.getDirection().setY(0);if(direction.lengthSquared()<.001)return;
        Location mark=from.clone().add(direction.normalize().multiply(6));
        cooldown.put(p.getUniqueId(),now+360);Cine.Cast cast=new Cine.Cast(p,false);
        MFx.start(p,new MFx.Effect(){
            public boolean tick(int age) {
                if(!active||!PantheonModule.enabled()||!p.isOnline()||p.isDead()||p.getWorld()!=from.getWorld()||MythicControl.disabled(p))return false;
                if(age%4==0)for(int k=0;k<32;k++){double a=k*Math.PI/16;MFx.dust(mark.clone().add(Math.cos(a)*3,.1,Math.sin(a)*3),0xA9DBFF,1,1,0);}
                if(age==32) {
                    int hits=0;for(var target:Targets.near(p,mark,3)) {
                        if(!p.hasLineOfSight(target))continue;cast.hitType(target,24,org.bukkit.damage.DamageType.MOB_ATTACK);if(++hits==2)break;
                    }
                    MFx.sound(mark,Sound.ITEM_TRIDENT_THUNDER,1,.8f);
                }
                return age<36;
            }
        });
    }
}
