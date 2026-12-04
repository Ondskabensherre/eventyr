package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.rig.*;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.damage.DamageType;

/** Six review-only custom bodies; fixed home leash and no natural loot or capture. */
final class PantheonGuard {
    final int slot;final Slime base;final Rig rig;final Location home;final boolean raven;
    int age,windup=-1;Location mark;
    PantheonGuard(int slot,Location at,boolean raven) {
        this.slot=slot;this.home=at.clone();this.raven=raven;
        base=ThorFight.proxy(at.clone().add(0,raven?3:0,0),raven?1:2);
        try {rig=RigModule.get().spawn(raven?"frost_raven":"corrupted_einherjar",base);}
        catch(RuntimeException ex){base.remove();throw ex;}
        if(rig==null){base.remove();throw new IllegalStateException("Guard rig unavailable");}
        base.customName(net.kyori.adventure.text.Component.text(raven?"Frost Raven":"Corrupted Einherjar"));
    }
    void tick() {
        age++;Player target=base.getWorld().getPlayers().stream().filter(PantheonModule::allowed)
                .filter(p->!p.isDead()&&(p.getGameMode()==GameMode.SURVIVAL||p.getGameMode()==GameMode.ADVENTURE))
                .filter(p->p.getLocation().distanceSquared(home)<25*25).findFirst().orElse(null);
        if(target==null){windup=-1;return;}
        if(windup>=0) {
            if(age-windup<32){if(age%4==0)target.spawnParticle(Particle.SNOWFLAKE,mark.clone().add(0,.2,0),8,1.5,0,1.5,.01);return;}
            if(target.getLocation().distanceSquared(mark)<3*3&&base.hasLineOfSight(target))Damage.deal(base,target,raven?18:24,DamageType.MOB_ATTACK);
            rig.playOnce("attack");windup=-1;return;
        }
        if(age%100==0&&target.getLocation().distanceSquared(base.getLocation())<8*8) {
            mark=target.getLocation().clone();windup=age;rig.playSpan("windup",32);return;
        }
        var delta=target.getLocation().toVector().subtract(base.getLocation().toVector()).setY(0);
        if(delta.lengthSquared()>9) {
            Location next=base.getLocation().add(delta.normalize().multiply(raven?.10:.045));next.setY(home.getY()+(raven?3+Math.sin(age*.05):0));next.setDirection(delta);
            World w=next.getWorld();int x=next.getBlockX(),z=next.getBlockZ();
            if(!w.isChunkLoaded(x>>4,z>>4))return;
            if(raven) {if(!w.getBlockAt(x,next.getBlockY(),z).isPassable())return;}
            else {
                boolean found=false;
                for(int y=102;y>=97;y--)if(w.getBlockAt(x,y-1,z).isSolid()&&w.getBlockAt(x,y,z).isPassable()&&w.getBlockAt(x,y+1,z).isPassable()) {next.setY(y);found=true;break;}
                if(!found||Math.abs(next.getY()-base.getLocation().getY())>1.01)return;
            }
            if(next.distanceSquared(home)<24*24){base.teleport(next);base.setBodyYaw(next.getYaw());rig.setWalking(true);}
        }else rig.setWalking(false);
    }
    void close(){if(rig!=null)rig.remove();base.remove();}
}
