package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.rig.*;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.damage.DamageType;

/** Bounded district actors with unique hoplite/harpy rigs, loaded footing and locked strike circles. */
final class OlympusGuard {
    final int slot;final Location home;final boolean flying;final Slime base;final Rig rig;
    int age,windup=-1;Location mark;
    OlympusGuard(int slot,Location at,boolean flying) {
        this.slot=slot;home=at.clone();this.flying=flying;
        base=ThorFight.proxy(at.clone().add(0,flying?3:0,0),flying?1:2);
        try{rig=RigModule.get().spawn(flying?"harpy":"corrupted_hoplite",base);}catch(RuntimeException ex){base.remove();throw ex;}
        if(rig==null){base.remove();throw new IllegalStateException("Olympus guard rig unavailable");}
        base.customName(net.kyori.adventure.text.Component.text(flying?"Ashwing Harpy":"Corrupted Hoplite"));
    }
    void tick() {
        age++;Player target=base.getWorld().getPlayers().stream().filter(PantheonModule::allowed)
            .filter(p->!p.isDead()&&(p.getGameMode()==GameMode.SURVIVAL||p.getGameMode()==GameMode.ADVENTURE))
            .filter(p->p.getLocation().distanceSquared(home)<24*24).findFirst().orElse(null);
        if(target==null||dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(base)){windup=-1;rig.setWalking(false);return;}
        if(windup>=0) {
            if(age-windup<36) {
                if(age%4==0)for(int j=0;j<20;j++)PantheonAtmosphere.dust(target,mark.clone().add(Math.cos(j*Math.PI/10)*2.5,.1,Math.sin(j*Math.PI/10)*2.5),0xDCC389,1);
                return;
            }
            if(target.getLocation().distanceSquared(mark)<=6.25&&base.hasLineOfSight(target))Damage.deal(base,target,flying?20:25,DamageType.MOB_ATTACK);
            rig.playOnce("attack");windup=-1;return;
        }
        if(age%110==0&&target.getLocation().distanceSquared(base.getLocation())<9*9){mark=target.getLocation().clone();windup=age;rig.playSpan("windup",36);return;}
        var d=target.getLocation().toVector().subtract(base.getLocation().toVector()).setY(0);
        if(d.lengthSquared()<9){rig.setWalking(false);return;}
        Location next=base.getLocation().add(d.normalize().multiply(flying?.085:.04));World w=home.getWorld();
        int x=next.getBlockX(),z=next.getBlockZ();if(!w.isChunkLoaded(x>>4,z>>4)||next.distanceSquared(home)>23*23)return;
        if(flying) {
            next.setY(home.getY()+3+Math.sin(age*.05));
            if(!w.getBlockAt(x,next.getBlockY(),z).isPassable()||!w.getBlockAt(x,next.getBlockY()+1,z).isPassable())return;
        }else {
            boolean found=false;int y0=base.getLocation().getBlockY();
            for(int y=y0+1;y>=y0-1;y--)if(w.getBlockAt(x,y-1,z).isSolid()&&w.getBlockAt(x,y,z).isPassable()&&w.getBlockAt(x,y+1,z).isPassable()){next.setY(y);found=true;break;}
            if(!found)return;
        }
        next.setDirection(d);base.teleport(next);base.setBodyYaw(next.getYaw());rig.setWalking(true);
    }
    void close(){rig.remove();base.remove();windup=-1;}
}
