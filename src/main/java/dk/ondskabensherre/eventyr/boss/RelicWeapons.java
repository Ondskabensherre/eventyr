package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mob.MobAbility;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import java.util.*;

/** Earned weapon signatures use the same short locked strike plans as the bosses; one sequence per wielder. */
public final class RelicWeapons implements Module {
    private static final class Cast {
        final Player owner; final String item; final EndCombat combat; int warning=24;
        Cast(Player p,String id,EndCombat c){owner=p;item=id;combat=c;}
    }
    private final Map<UUID,Cast> casts=new HashMap<>();
    private BukkitTask task;
    @Override public void enable() {
        for(String id:List.of("b76_vesper_crook","b76_last_passage","b76_margin_of_silence","b83_tideglass_lance","b83_cloudpiercer"))
            AbilityModule.get().registerSignature(id,this::cast);
        task=dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss.RelicWeapons").runTaskTimer(Eventyr.get(),this::tick,1,1);
    }
    private boolean cast(AbilityContext ctx) {
        Player p=ctx.player();
        if(p==null||casts.containsKey(p.getUniqueId())||casts.size()>=24||ctx.def()==null)return false;
        MobAbility a=new MobAbility();a.id=ctx.str("pattern","");a.params=ctx.ability().params;
        if(!EndPattern.B76_IDS.contains(a.id)&&!EndPattern.B83_IDS.contains(a.id))return false;
        var origin=p.getLocation();var dir=origin.getDirection().setY(0);
        if(dir.lengthSquared()<.001)dir.setZ(1);
        var aim=origin.clone().add(dir.normalize().multiply(8));
        EndCombat c=new EndCombat(p,ctx.def().id,a,aim,
            ()->Targets.near(p,origin,16),
            (target,amount)->{if(Targets.canHit(p,target))Damage.deal(p,target,target instanceof Player?Math.min(4,amount):amount);});
        casts.put(p.getUniqueId(),new Cast(p,ctx.def().id,c));return true;
    }
    private void tick() {
        for(var it=casts.values().iterator();it.hasNext();) {
            Cast c=it.next();
            if(!c.owner.isOnline()||!c.combat.valid()||!c.item.equals(ItemModule.idOf(c.owner.getInventory().getItemInMainHand()))) {it.remove();continue;}
            if(c.warning>0) {if(--c.warning%3==0)c.combat.warning();if(c.warning==0)c.combat.release();}
            else if(!c.combat.tick())it.remove();
        }
    }
    @Override public void disable(){if(task!=null)task.cancel();casts.clear();}
}
