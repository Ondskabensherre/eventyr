package dk.ondskabensherre.eventyr.pantheon;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;
import org.joml.Quaternionf;
import java.util.*;

/** Twelve outer marble plates fall in three warned groups. Central collision is permanent and safe. */
final class ZeusTerrace {
    static final int WARNING=80;
    record Plate(BlockDisplay display,Location anchor,int index){}
    final Location home;final List<Plate> plates=new ArrayList<>();
    int warned=-1,target,fallen;boolean closed;
    ZeusTerrace(Location home){this.home=home.clone();}
    void tick(int age,int phase,List<Player> viewers) {
        if(closed)return;
        for(int i=0;i<12;i++) {
            final int index=i;
            if(plates.stream().anyMatch(p->p.index()==index)||i<fallen*4)continue;
            double a=i*Math.PI/6;
            Location at=home.clone().add(Math.cos(a)*38-2,-1,Math.sin(a)*38-2);
            if(!home.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))continue;
            BlockDisplay d=home.getWorld().spawn(at,BlockDisplay.class,e->{
                e.setBlock((index%3==0?Material.CHISELED_QUARTZ_BLOCK:Material.QUARTZ_BRICKS).createBlockData());
                e.setPersistent(false);e.setGravity(false);e.setInvulnerable(true);e.addScoreboardTag(PantheonModule.PROP);
                e.setTeleportDuration(4);e.setViewRange(1.5f);
                e.setTransformation(new Transformation(new Vector3f(),new Quaternionf().rotateY((float)a),new Vector3f(6,3,5),new Quaternionf()));
            });plates.add(new Plate(d,at,i));
        }
        if(warned<0&&phase>fallen) {
            target=fallen+1;warned=age;
            for(Player p:viewers)p.sendMessage(net.kyori.adventure.text.Component.text("The terrace fractures · outer marble falls in 4 seconds. The gold-ringed center holds."));
        }
        if(warned<0)return;
        int t=age-warned;
        for(var p:plates)if(p.index()/4==target-1) {
            if(t<WARNING) {
                if(age%8==0)for(Player v:viewers)PantheonAtmosphere.dust(v,p.anchor().clone().add(2,3.2,2),0xFFD880,2);
            }else p.display().teleport(p.anchor().clone().add(Math.sin(t*.2)*.5,-Math.pow((t-WARNING)/12.0,2),0));
        }
        if(t>=WARNING+48){plates.removeIf(p->{if(p.index()/4==target-1){p.display().remove();return true;}return false;});fallen=target;warned=-1;}
    }
    void cancelWarning(){warned=-1;}
    void close(){closed=true;for(var p:plates)p.display().remove();plates.clear();warned=-1;}
}
