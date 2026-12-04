package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.end.HydraShape;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.*;
import java.util.*;

/** Boss-tier Triune Fang, sharing the existing owner timeline and PvP damage allowance. */
public final class HydraFang {
    private HydraFang(){}
    public static void register(AbilityModule module) {
        module.registerSignature("triune_rebuttal",ctx->{
            var p=ctx.player();if(p==null||MythicControl.disabled(p))return false;
            Location at=p.getLocation();var d=at.getDirection().setY(0);
            if(d.lengthSquared()<.001)return false;d.normalize();
            var shape=new HydraShape(HydraShape.Kind.CONE,at.getX(),at.getY(),at.getZ(),d.getX(),d.getZ(),7);
            var cast=new Cine.Cast(p,false);Set<UUID> hit=new HashSet<>();
            MFx.start(p,new MFx.Effect(){
                public boolean tick(int age){
                    if(MythicControl.disabled(p))return false;
                    int[] colors={0xFF894D,0x7FE9FF,0xB57DFF};
                    if(age%4==0){
                        int color=colors[Math.min(2,age/16)];
                        for(int side=0;side<2;side++)for(int k=0;k<8;k++) {
                            double[] q=shape.point(k/7.0,side);
                            MFx.dust(new Location(at.getWorld(),q[0],q[1],q[2]),color,1,1,0);
                        }
                    }
                    if(age==20||age==36||age==52)for(var target:Targets.near(p,at,9)) {
                        Location loc=target.getLocation();
                        if(!shape.contains(loc.getX(),loc.getY(),loc.getZ())||!p.hasLineOfSight(target))continue;
                        if(!hit.contains(target.getUniqueId())&&hit.size()>=2)continue;
                        hit.add(target.getUniqueId());cast.hit(target,Math.min(12,ctx.num("damage",10)));
                    }
                    return age<54;
                }
            });return true;
        });
    }
}
