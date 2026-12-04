package dk.ondskabensherre.eventyr.mole;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.key.Key;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.*;
import java.util.*;

/** Riveted boiler siege engine: enclosed glazed cockpit, helical cutter, linked tracks and pulsing vents. */
final class MoleModel {
    static final String TAG="eventyr_magma_mole";
    private final List<Entity> entities=new ArrayList<>();
    private final ItemDisplay body,drill,vents,left,right,seat;
    private final Interaction door;
    private int age;
    MoleModel(Location at) {
        try {
            body=part(at,"mole_body",false); drill=part(at,"mole_drill",false); vents=part(at,"mole_vents",true);
            left=part(at,"mole_tread",false); right=part(at,"mole_tread",false);
            seat=at.getWorld().spawn(at,ItemDisplay.class,e->{ e.setPersistent(false); e.addScoreboardTag(TAG); e.setTeleportDuration(2); }); entities.add(seat);
            door=at.getWorld().spawn(at,Interaction.class,e->{e.setPersistent(false);e.addScoreboardTag(TAG);e.setInteractionWidth(2.7f);e.setInteractionHeight(2.8f);}); entities.add(door);
            pose(at,0);
        } catch(RuntimeException error) { remove(); throw error; }
    }
    private ItemDisplay part(Location at,String model,boolean light) {
        ItemStack item=new ItemStack(Material.PAPER); item.setData(DataComponentTypes.ITEM_MODEL,Key.key("eventyr",model));
        ItemDisplay d=at.getWorld().spawn(at,ItemDisplay.class,e->{
            e.setPersistent(false);e.addScoreboardTag(TAG);e.setTeleportDuration(2);e.setViewRange(1.5f);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);e.setItemStack(item);
            e.setTransformation(transform(0)); if(light)e.setBrightness(new Display.Brightness(15,15));
        }); entities.add(d); return d;
    }
    private static Transformation transform(float spin) {
        return new Transformation(new Vector3f(),new Quaternionf().rotationZ(spin),new Vector3f(2.4f),new Quaternionf());
    }
    void pose(Location feet,double speed) {
        age++; Location at=feet.clone().add(0,1.2,0); at.setPitch(0);
        body.teleport(at);vents.teleport(at);
        org.bukkit.util.Vector forward=feet.getDirection().setY(0).normalize();
        org.bukkit.util.Vector side=new org.bukkit.util.Vector(forward.getZ(),0,-forward.getX());
        Location nose=at.clone().add(forward.clone().multiply(2.2)).add(0,.3,0); drill.teleport(nose);
        if(age%2==0) { drill.setInterpolationDelay(0);drill.setInterpolationDuration(2);drill.setTransformation(transform(age*(speed>0?.42f:.06f))); }
        if(age%4==0){
            float pulse=1+.035f*(float)java.lang.Math.sin(age*.18);
            vents.setInterpolationDelay(0);vents.setInterpolationDuration(4);
            vents.setTransformation(new Transformation(new Vector3f(),new Quaternionf(),new Vector3f(2.4f*pulse,2.4f,2.4f),new Quaternionf()));
            vents.setBrightness(new Display.Brightness(12+(int)(3*(.5+.5*java.lang.Math.sin(age*.18))),15));
        }
        left.teleport(at.clone().add(side.clone().multiply(1.05)).add(0,-.65,0));
        right.teleport(at.clone().subtract(side.clone().multiply(1.05)).add(0,-.65,0));
        seat.teleport(feet.clone().add(0,.65,0),TeleportFlag.EntityState.RETAIN_PASSENGERS);
        door.teleport(feet);
        if(speed>0 && age%5==0) {
            Location tip=nose.clone().add(forward.clone().multiply(1.8));
            World w=feet.getWorld();w.spawnParticle(Particle.SMALL_FLAME,tip,3,.3,.3,.3,.01);
            w.spawnParticle(Particle.ELECTRIC_SPARK,tip,5,.4,.4,.4,.05);
            w.spawnParticle(Particle.SMOKE,at.clone().subtract(forward),2,.4,.2,.4,.02);
            for(int sign:new int[]{-1,1}){
                Location jet=at.clone().add(side.clone().multiply(sign*1.35)).subtract(forward.clone().multiply(.5));
                w.spawnParticle(Particle.SMALL_FLAME,jet,2,.1,.1,.2,.025);
                w.spawnParticle(Particle.SMOKE,at.clone().add(side.clone().multiply(sign*.85)).subtract(forward.clone().multiply(1.5)).add(0,2,0),1,.1,.1,.1,.02);
            }
            if(age%20==0) {w.playSound(at,Sound.BLOCK_GRINDSTONE_USE,.55f,.6f);w.playSound(at,Sound.BLOCK_PISTON_EXTEND,.35f,.5f);}
        }
    }
    ItemDisplay seat() {return seat;}
    boolean owns(Entity e) {return entities.contains(e);}
    boolean valid() {return body.isValid()&&seat.isValid();}
    void remove() {for(Entity e:entities){e.eject();e.remove();}entities.clear();}
}
