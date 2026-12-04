package dk.ondskabensherre.eventyr.vehicle;

import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.admin.OwnerControl;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.*;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;
import org.joml.Quaternionf;
import java.util.*;

/** One server-wide ordnance slot bounds displays, terrain work and listener effects. */
final class TacticalNuke {
    static final String ITEM="tactical_nuke";
    private NukeTerrain terrain;
    private Falling falling;
    private NukeScene scene;
    private org.bukkit.scheduler.BukkitTask task;
    private record Falling(Player pilot,Location from,Location target,ItemDisplay model,int age) {}
    void enable() {
        terrain=new NukeTerrain();
        for(World w:Bukkit.getWorlds())for(Entity e:w.getEntities())if(e.getScoreboardTags().contains("eventyr_nuke"))e.remove();
        CommandHub.register(Commands.literal("nuke").requires(s->OwnerControl.owner(s.getSender()))
            .then(Commands.literal("give").executes(c->{
                Player p=(Player)c.getSource().getSender();
                var item=ItemModule.get().create(ITEM,1);
                if(item!=null) {
                    if(p.getInventory().firstEmpty()<0){VFx.tell(p,"Free an inventory slot first",0xFFAA77);return 0;}
                    p.getInventory().addItem(item);p.saveData();
                }
                return 1;
            }))
            .then(Commands.literal("list").executes(c->{
                var sender=c.getSource().getSender();
                for(var j:terrain.journal.history())sender.sendMessage(net.kyori.adventure.text.Component.text(j.id+" | "+terrain.journal.status(j)+" | "+j.cells.size()+" blocks | "+j.meta));
                if(terrain.journal.history().isEmpty())sender.sendMessage("No nuke crater journals.");
                return 1;
            }))
            .then(Commands.literal("undo").then(Commands.argument("id",StringArgumentType.word()).executes(c->{
                String id=StringArgumentType.getString(c,"id");
                c.getSource().getSender().sendMessage(terrain.journal.undo(id)?"Undo queued; loaded chunks restore in batches.":"Unknown / already undone journal, or storage unavailable.");return 1;
            }))),"Owner nuke recovery controls");
        task=Perf.scheduler("dk.ondskabensherre.eventyr.vehicle.TacticalNuke").runTaskTimer(Eventyr.get(),()->{
            try {
                terrain.tick();
                if(falling!=null)fallTick();
                if(scene!=null&&!scene.tick()){scene.close();scene=null;}
            }catch(RuntimeException ex){
                Eventyr.get().getLogger().log(java.util.logging.Level.SEVERE,"Nuke effects stopped; journal retained",ex);
                clearVisuals();
            }
        },1,1);
    }
    void disable(){if(task!=null)task.cancel();clearVisuals();}
    private void clearVisuals(){if(falling!=null){VFx.kill(falling.model);falling=null;}if(scene!=null){scene.close();scene=null;}}
    boolean available(){return falling==null&&scene==null&&!terrain.busy();}
    String armRefusal(Location at){return NukeSafety.refusal(at,90);}
    /** Predicts a vertical ballistic landing using loaded cells only. Bombs never drill through a roof. */
    Location landing(Location at) {
        if(!NukeSafety.loaded(at))return null;
        World w=at.getWorld();
        for(int y=Math.min(at.getBlockY(),w.getMaxHeight()-1);y>w.getMinHeight();y--) {
            var b=w.getBlockAt(at.getBlockX(),y,at.getBlockZ());
            if(!b.isPassable()||b.isLiquid())return new Location(w,at.getX(),y+1,at.getZ());
        }
        return null;
    }
    boolean drop(Player pilot,Location from) {
        Location target=landing(from);
        if(target==null){VFx.tell(pilot,"No loaded landing surface: release refused",0xFFAA77);return false;}
        // Admission is checked again by StormFlights before spending its persisted loaded round.
        ItemDisplay model=VFx.itemDisplay(from,"tactical_nuke","nuke");
        model.addScoreboardTag("eventyr_nuke");model.setTeleportDuration(1);
        model.setTransformation(new Transformation(new Vector3f(),new Quaternionf().rotateX((float)Math.PI/2),new Vector3f(1.6f),VFx.flip()));
        falling=new Falling(pilot,from.clone(),target,model,0);
        from.getWorld().playSound(from,"eventyr:nuke.whistle",SoundCategory.PLAYERS,5,1);
        VFx.tell(pilot,"NUKE AWAY - five-second ground warning. Clear 90 blocks!",0xFF5544);
        return true;
    }
    private void fizzle(String why) {
        Falling f=falling;falling=null;VFx.kill(f.model);
        if(f.pilot.isOnline())VFx.tell(f.pilot,"Nuke fizzled harmlessly: "+why,0xFFAA77);
    }
    private void fallTick() {
        Falling f=falling;
        if(!f.model.isValid()||!NukeSafety.loaded(f.target)){fizzle("landing chunk unavailable");return;}
        String refusal=NukeSafety.refusal(f.target,90);
        if(refusal!=null){fizzle(refusal);return;}
        int age=f.age+1;
        // Recheck for roofs/terrain built under the falling bomb during the countdown.
        double t=Math.min(1,age/100d),y=f.from.getY()+(f.target.getY()-f.from.getY())*t*t;
        Location pos=new Location(f.from.getWorld(),f.from.getX(),y,f.from.getZ());
        f.model.teleport(pos);
        f.from.getWorld().spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE,pos,3,.13,.3,.13,.01);
        if(age%4==0) {
            double radius=45+Math.sin(age*.22)*1.5;
            for(int i=0;i<96;i++) {
                double a=i*Math.PI/48;
                Location p=f.target.clone().add(Math.cos(a)*radius,.2,Math.sin(a)*radius);
                if(!NukeSafety.loaded(p))continue;
                if(p.getWorld().getEnvironment()!=World.Environment.NETHER)p.setY(p.getWorld().getHighestBlockYAt(p.getBlockX(),p.getBlockZ())+.15);
                f.target.getWorld().spawnParticle(Particle.DUST,p,1,0,0,0,0,new Particle.DustOptions(Color.fromRGB(age%12<6?0xFF2211:0x8A0505),2.8f),true);
            }
            if(age%20==0)f.target.getWorld().playSound(f.target,"eventyr:nuke.warning",SoundCategory.PLAYERS,6,1+age*.002f);
        }
        if(age<100){falling=new Falling(f.pilot,f.from,f.target,f.model,age);return;}
        Location impact=landing(f.from);
        if(impact==null||(refusal=NukeSafety.refusal(impact,90))!=null){fizzle(refusal==null?"no landing surface":refusal);return;}
        falling=null;VFx.kill(f.model);
        scene=new NukeScene(impact);
        damage(f.pilot,impact);
        terrain.start(impact,f.pilot.getUniqueId());
    }
    static void damage(Player pilot,Location at) {
        for(Entity entity:at.getWorld().getNearbyEntities(at,90,90,90)) {
            if(!(entity instanceof LivingEntity e)||e.isDead()||!e.isValid()||e instanceof ArmorStand||e instanceof Mannequin)continue;
            if(e instanceof Player p&&(p.getGameMode()==GameMode.CREATIVE||p.getGameMode()==GameMode.SPECTATOR))continue;
            double d=e.getLocation().distance(at);if(d>90)continue;
            // Protected footprints take precedence, even if someone enters one during the countdown.
            if(NukeSafety.refusal(e.getLocation(),0)!=null)continue;
            boolean boss=NukeSafety.boss(e);
            double max=e.getAttribute(Attribute.MAX_HEALTH)==null?e.getHealth():e.getAttribute(Attribute.MAX_HEALTH).getValue();
            if(boss) {
                double amount=NukeRules.bossDamage(max,e.getHealth());
                if(amount>0)hit(pilot,e,amount,DamageType.MAGIC);
            }else if(d<=45) {
                // GENERIC_KILL bypasses vanilla totems/armor. setHealth still uses normal EntityDeath/PlayerDeath.
                hit(pilot,e,Math.max(10000,max*100),DamageType.GENERIC_KILL);
                if(!e.isDead()&&e.isValid())e.setHealth(0);
            }else {
                hit(pilot,e,24+(90-d)*1.4,DamageType.EXPLOSION);
                if(!e.isDead()) {Damage.knock(e,at,Math.min(3,(90-d)/18+.5),.8);e.setFireTicks(Math.max(e.getFireTicks(),160));}
            }
        }
    }
    private static void hit(Player pilot,LivingEntity target,double amount,DamageType type) {
        if(pilot.isOnline()&&pilot.getWorld().equals(target.getWorld()))Damage.deal(pilot,target,amount,type);
        else {target.setNoDamageTicks(0);target.damage(amount,DamageSource.builder(type).build());}
    }
}
