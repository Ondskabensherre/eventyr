package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.Keys;
import java.io.IOException;
import java.time.Duration;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** One tick owner, no delayed tasks. At most 15 extra displays, updated at 5 Hz; no world weather changes. */
final class HydraSpectacle {
    static final int DEATH_TICKS = 100;
    static final int MAX_DISPLAYS = 15;
    private final HydraFight f;
    private final Map<String, ItemDisplay> displays = new LinkedHashMap<>();
    private int heartAt = -1;
    private boolean fractured;
    private static final String[] ELEMENT = {"fire", "frost", "void"};
    HydraSpectacle(HydraFight fight) { f = fight; }

    boolean owns(Entity e) { return displays.containsValue(e); }
    static void sound(List<Player> audience, Location at, String cue, float volume) {
        for (Player p : audience) p.playSound(at, "eventyr:hydra93."+cue, SoundCategory.HOSTILE, volume, 1);
    }
    private void put(String slot, String model, Location at, float x, float y, float z, Quaternionf rotation) {
        ItemDisplay d = displays.get(slot);
        if (d == null) {
            if (displays.size() >= MAX_DISPLAYS || !at.isChunkLoaded()) return;
            ItemStack item = new ItemStack(Material.PAPER);
            item.editMeta(m -> m.setItemModel(Keys.key("hydra93_"+model)));
            d = at.getWorld().spawn(at, ItemDisplay.class, e -> {
                e.setItemStack(item); e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                e.setPersistent(false); e.setGravity(false); e.setInvulnerable(true);
                e.setBrightness(new Display.Brightness(15,15)); e.setShadowRadius(0);
                e.setViewRange(2.5f); e.setTeleportDuration(4); e.setInterpolationDuration(4);
                e.setDisplayWidth(64); e.setDisplayHeight(64);
                e.getPersistentDataContainer().set(HydraModule.PART, PersistentDataType.STRING, f.id.toString());
            });
            displays.put(slot,d);
        }
        d.teleport(at); d.setInterpolationDelay(0);
        d.setTransformation(new Transformation(new Vector3f(), rotation,
                new Vector3f(Math.max(.001f,x),Math.max(.001f,y),Math.max(.001f,z)),new Quaternionf()));
    }
    private void remove(String prefix) {
        displays.entrySet().removeIf(e -> { if (!e.getKey().startsWith(prefix)) return false; e.getValue().remove(); return true; });
    }
    void emergence(int tick, List<Player> players) {
        if (tick == 1) sound(players,f.home,"emerge",2);
        if (tick >= 32 && !fractured) { fractured = true; fracture(); }
        if (tick % 4 != 0) return;
        if (tick > 80) { remove("rise"); return; }
        double beat = Math.clamp(tick/80.0,0,1);
        float radius = (float)(4+beat*22);
        Location surge=f.body.getLocation(); surge.setY(f.home.getY());
        put("rise_wave","wave",surge.clone().add(0,.12,0),radius,.8f,radius,new Quaternionf().rotateY(tick*.012f));
        // Eight solid chunks describe a hollow crown, lift clear of the shore, then fall back into the fracture.
        for (int k=0;k<8;k++) {
            double a=k*Math.PI/4;
            double r=5+beat*5;
            Location at=surge.clone().add(Math.cos(a)*r,Math.sin(beat*Math.PI)*5-.4,Math.sin(a)*r);
            float scale=(float)(.6+Math.sin(beat*Math.PI)*.9);
            put("rise_rock"+k,"rubble",at,scale,scale,scale,new Quaternionf().rotateXYZ(tick*.018f,k,tick*.011f));
        }
        for(Player p:players) {
            for(int k=0;k<12;k++) {
                double a=k*Math.PI/6;
                p.spawnParticle(Particle.DUST,surge.clone().add(Math.cos(a)*radius*.5,.3,Math.sin(a)*radius*.5),
                        1,0,0,0,0,new Particle.DustOptions(Color.fromRGB(0x88DAE8),1.7f));
            }
            if(tick==32||tick==64) p.sendHurtAnimation(tick==32?60:-60);
        }
    }
    private void fracture() {
        if(f.practice || f.shadowOwner!=null) return;
        Map<Block,Material> changes=new LinkedHashMap<>();
        for(int k=0;k<48;k++) {
            double a=k*Math.PI/24;
            Location at=f.home.clone().add(Math.cos(a)*(5+k%3),0,Math.sin(a)*(5+k%3));
            Block b=ground(at);
            if(b!=null) changes.put(b,b.getType()==Material.WATER?Material.PACKED_ICE:Material.BLACKSTONE);
        }
        paint(changes);
    }
    private Block ground(Location at) {
        if(!at.isChunkLoaded())return null;
        for(int y=2;y>=-4;y--) {
            Block b=at.clone().add(0,y,0).getBlock();
            Block above=b.getRelative(0,1,0);
            if(HydraJournal.natural(b.getType()) && (b.getType()==Material.WATER
                    ? above.getType().isAir() : above.isPassable() && above.getType()!=Material.WATER)) return b;
        }
        return null;
    }
    private void paint(Map<Block,Material> changes) {
        try { f.module.journal.paint(changes); }
        catch(IOException ex) { throw new IllegalStateException("Hydra terrain write refused before mutation",ex); }
    }
    void scar(HydraBeam beam) {
        if(f.practice||f.shadowOwner!=null)return;
        Map<Block,Material> changes=new LinkedHashMap<>();
        // The same fixed 3.6-block warning lane bounds every scar; 72 cells max per breath.
        for(int j=1;j<=24;j++)for(int side=-1;side<=1;side++) {
            Location at=new Location(f.home.getWorld(),beam.lane.x()+beam.lane.dx()*j+beam.lane.dz()*side,
                    beam.lane.y(),beam.lane.z()+beam.lane.dz()*j-beam.lane.dx()*side);
            Block b=ground(at);
            if(b!=null) changes.put(b,beam.head==0?Material.BLACKSTONE:beam.head==1?Material.PACKED_ICE:Material.CRYING_OBSIDIAN);
        }
        paint(changes);
    }
    void heart(List<Player> players) {
        if(heartAt>=0)return;
        heartAt=f.age; remove("rise");
        sound(players,f.home,"heart",2);
        for(Player p:players)p.showTitle(Title.title(Component.text("THE THREEFOLD ECLIPSE"),
                Component.text("All heads sealed. Strike the heart beneath the broken sky."),
                Title.Times.times(Duration.ofMillis(250),Duration.ofSeconds(2),Duration.ofMillis(600))));
    }
    void tick(List<Player> players) {
        if(f.age>80)remove("rise");
        if(f.deathAt>=0){
            int elapsed=f.age-f.deathAt;
            if(elapsed%4==0)death(elapsed,players);
            return;
        }
        if(f.age%4!=0)return;
        for(int h=0;h<3;h++)if(f.hp.state[h]==HydraHealth.State.ALIVE) {
            Location mouth=f.headAt(h,false).add(0,.6,0);
            for(Player p:players) p.spawnParticle(h==0?Particle.SMALL_FLAME:h==1?Particle.SNOWFLAKE:Particle.REVERSE_PORTAL,
                    mouth,3,.6,.3,.6,.01);
        }
        if(heartAt<0)return;
        float beat=(float)(1+.09*Math.sin((f.age-heartAt)*.17));
        double yaw=Math.toRadians(f.body.getLocation().getYaw());
        Location chest=f.body.getLocation().add(-Math.sin(yaw)*2,2.8,Math.cos(yaw)*2);
        put("heart_core","heart",chest,2.3f*beat,2.3f*beat,2.3f*beat,new Quaternionf().rotateY(f.age*.025f));
        // A 38-block eclipse made of three independently inclined elemental orbits. Visible in the End sky.
        Location sky=f.home.clone().add(0,30,0);
        for(int h=0;h<3;h++) {
            put("heart_orbit"+h,"ring_"+ELEMENT[h],sky,38,38,38,
                    new Quaternionf().rotateY(h*2.094f+f.age*.008f).rotateX(.32f+h*.43f));
            double a=h*Math.PI*2/3+f.age*.006;
            put("heart_pillar"+h,"pillar_"+ELEMENT[h],sky.clone().add(Math.cos(a)*11,-12,Math.sin(a)*11),
                    .35f,24,.35f,new Quaternionf());
        }
    }
    void beginDeath(List<Player> players) {
        clear(); sound(players,f.home,"death",2.3f);
        for(Player p:players)p.showTitle(Title.title(Component.text("THE LAST TIDE"),Component.text("The mountain beyond the sky answers.")));
    }
    private void death(int elapsed,List<Player> players) {
        Location center=f.body.getLocation().add(0,3,0);
        float gather=1-Math.clamp(elapsed/64f,0,1);
        if(elapsed<64) {
            for(int h=0;h<3;h++) {
                double a=h*Math.PI*2/3+elapsed*.065;
                put("death_orbit"+h,"ring_"+ELEMENT[h],center,4+gather*18,4+gather*18,4+gather*18,
                        new Quaternionf().rotateY((float)a).rotateX(h*.75f));
                put("death_pillar"+h,"pillar_"+ELEMENT[h],center.clone().add(Math.cos(a)*gather*9,8,Math.sin(a)*gather*9),
                        .4f+gather,22*(1-gather)+2,.4f+gather,new Quaternionf());
            }
            put("death_heart","heart",center,1+gather*4,1+gather*4,1+gather*4,new Quaternionf().rotateY(elapsed*.12f));
        } else {
            remove("death_");
            float r=3+(elapsed-64)*1.3f;
            put("end_wave","wave",f.home.clone().add(0,.2,0),r,.5f,r,new Quaternionf());
            if(elapsed==64)for(Player p:players) {
                p.spawnParticle(Particle.FLASH,center,1,0,0,0,0,org.bukkit.Color.WHITE);
                p.spawnParticle(Particle.END_ROD,center,36,3,4,3,.1);
                p.sendHurtAnimation(45);
            }
        }
    }
    void clear() { displays.values().forEach(Entity::remove);displays.clear(); }
}
