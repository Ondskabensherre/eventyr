package dk.ondskabensherre.eventyr.pantheon;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;
import org.joml.Quaternionf;
import java.util.*;

/** Local, viewer-bounded ambience. No chunk requests, persistent entities or terrain changes. */
final class PantheonAtmosphere {
    record Fragment(BlockDisplay display,Location anchor,int index) {}
    final List<Fragment> fragments=new ArrayList<>();
    void tick(World world,int age) {
        if(age%4!=0)return;
        fragments.removeIf(f->!f.display().isValid());
        List<Player> viewers=world.getPlayers().stream().filter(PantheonModule::allowed).toList();
        boolean hub=viewers.stream().anyMatch(p->Math.hypot(p.getLocation().getX(),p.getLocation().getZ())<100);
        if(!hub){close();}else {
            // Twelve chunks of the dome drift as a loose broken arch; loaded chunks only.
            for(int i=0;i<12;i++) {
                final int index=i;
                if(fragments.stream().anyMatch(f->f.index()==index))continue;
                Location at=fragment(world,i);
                if(!world.isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))continue;
                BlockDisplay display=world.spawn(at,BlockDisplay.class,d->{
                    d.setBlock((index%3==0?Material.GOLD_BLOCK:index%3==1?Material.QUARTZ_BRICKS:Material.POLISHED_BLACKSTONE_BRICKS).createBlockData());
                    d.setPersistent(false);d.setGravity(false);d.setInvulnerable(true);d.addScoreboardTag(PantheonModule.PROP);
                    d.setViewRange(1.5f);d.setTeleportDuration(4);d.setInterpolationDuration(4);
                    d.setTransformation(new Transformation(new Vector3f(),new Quaternionf().rotateXYZ(.12f,index*.47f,.18f),new Vector3f(4+index%3,2,4),new Quaternionf()));
                });
                fragments.add(new Fragment(display,at,index));
            }
            for(var f:fragments)f.display().teleport(f.anchor().clone().add(Math.sin(age*.002+f.index())*.5,Math.sin(age*.006+f.index())*.9,Math.cos(age*.002+f.index())*.5));
        }
        for(Player p:viewers) {
            Location at=p.getLocation();
            if(Math.hypot(at.getX(),at.getZ())<100) {
                if(age%12==0) {
                    double a=age*.025;
                    for(int k=0;k<16;k++)dust(p,new Location(world,Math.cos(a+k*Math.PI/8)*18,98.12,Math.sin(a+k*Math.PI/8)*18),0xD1BCFF,.8f);
                    for(int gate=0;gate<5;gate++) {
                        double angle=-Math.PI/2+gate*Math.PI*2/5;
                        int[] colors={0x9CEAFF,0x4979FF,0xF7B43B,0xF25762,0x55DB89};
                        for(int j=0;j<6;j++) {
                            double side=Math.sin(age*.04+j)*6;
                            dust(p,new Location(world,76*Math.cos(angle)-Math.sin(angle)*side,101+j*3.5,76*Math.sin(angle)+Math.cos(angle)*side),colors[gate],1.5f);
                        }
                    }
                }
            }
            if(Math.hypot(at.getX(),at.getZ()-PantheonPlan.THOR_Z)<85) {
                // Three rotating spiral arms and a descending funnel remain overhead outside combat casts.
                for(int arm=0;arm<3;arm++)for(int j=0;j<20;j++) {
                    double a=arm*Math.PI*2/3+j*.3+age*.012,r=9+j*1.5;
                    Location cloud=new Location(world,Math.cos(a)*r,172+j*1.1,PantheonPlan.THOR_Z+Math.sin(a)*r);
                    dust(p,cloud,j%4==0?0xB8ACD9:0x211D32,j%4==0?1.5f:4f);
                }
                if(age%12==0)for(int side:new int[]{-1,1})for(int z:new int[]{-38,0,38})
                    p.spawnParticle(Particle.SOUL_FIRE_FLAME,new Location(world,side*41,108,PantheonPlan.THOR_Z+z),2,.8,.3,.8,.01);
            }
            if(Math.hypot(at.getX()-342,at.getZ()+111)<115) {
                // Storm-cloud strata below the temples: 36 local samples per eight ticks, no entities.
                if(age%8==0)for(int j=0;j<36;j++) {
                    double a=j*Math.PI/18+age*.0015,r=44+(j%4)*11;
                    dust(p,new Location(world,342+Math.cos(a)*r,82+(j%3)*5,-111+Math.sin(a)*r),j%6==0?0x7A7D9C:0x222431,4);
                }
            }
        }
    }
    static Location fragment(World world,int i) {
        double a=.47+i*.17;
        return new Location(world,Math.cos(a)*51,151+(i%4)*5,Math.sin(a)*51);
    }
    // The roof is 73+ blocks above the floor: the long-distance packet flag is required to see it.
    static void dust(Player p,Location at,int color,float size){p.spawnParticle(Particle.DUST,at,1,0,0,0,0,new Particle.DustOptions(Color.fromRGB(color),size),true);}
    void close(){for(var f:fragments)f.display().remove();fragments.clear();}
}
