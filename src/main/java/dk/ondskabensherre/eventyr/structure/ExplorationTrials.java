package dk.ondskabensherre.eventyr.structure;

import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Keys;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Completed-site challenges. No world writes, spawned entities, chunk loads or private timers. */
final class ExplorationTrials {
    record Site(String id,UUID world,int x,int y,int z) {}
    record Gust(int x,int y,int z,int dx,int dz) {}
    private record Warning(Site site,Gust gust,int start) {}
    private final List<Gust> gusts=new ArrayList<>();
    private final Map<UUID,Warning> warnings=new HashMap<>();
    private final Map<UUID,Integer> cooldowns=new HashMap<>();
    ExplorationTrials() {
        try(var in=getClass().getClassLoader().getResourceAsStream("landmarks83.json")) {
            if(in==null)throw new IOException("Missing Task83 plans");
            for(var el:JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonArray()) {
                var p=el.getAsJsonObject();if(!p.has("gusts"))continue;
                for(var a:p.getAsJsonArray("gusts")) {
                    var g=a.getAsJsonArray();gusts.add(new Gust(g.get(0).getAsInt(),g.get(1).getAsInt(),g.get(2).getAsInt(),g.get(3).getAsInt(),g.get(4).getAsInt()));
                }
            }
        }catch(IOException ex){throw new IllegalStateException(ex);}
    }
    static boolean ocean(String biome){return biome.equals("ocean")||biome.endsWith("_ocean");}
    static boolean mountain(String biome){return Set.of("meadow","grove","snowy_slopes","stony_peaks","jagged_peaks","frozen_peaks","windswept_hills","windswept_gravelly_hills","windswept_forest").contains(biome);}
    static int nextBell(int progress,int bell){return progress>=3?3:bell==progress?progress+1:bell==0?1:0;}
    private static boolean air(Material m){return m==Material.AIR||m==Material.CAVE_AIR||m==Material.VOID_AIR;}
    private static NamespacedKey key(Site s){return Keys.key("b83_bells_"+s.world+"_"+s.x+"_"+s.z);}
    boolean allowed(Player p,Site s){return p.getPersistentDataContainer().getOrDefault(key(s),PersistentDataType.INTEGER,0)>=3;}
    boolean sealed(Block b,Site s) {
        return s.id.equals("drowned_colossus")&&b.getType()==Material.CHEST&&b.getY()==s.y+5&&b.getZ()==s.z+8&&Math.abs(b.getX()-s.x)==9;
    }
    void interact(PlayerInteractEvent e,Site s) {
        Player p=e.getPlayer();Block b=e.getClickedBlock();
        if(sealed(b,s)&&!allowed(p,s)) {
            e.setCancelled(true);p.sendActionBar(Component.text("Sealed: breathe in GOLD, LAPIS, then AMETHYST bells."));return;
        }
        if(!s.id.equals("drowned_colossus")||b.getY()!=s.y+10||b.getZ()!=s.z-18)return;
        int bell=b.getX()==s.x-20?0:b.getX()==s.x?1:b.getX()==s.x+20?2:-1;
        if(bell<0||b.getType()!=new Material[]{Material.GOLD_BLOCK,Material.LAPIS_BLOCK,Material.AMETHYST_BLOCK}[bell])return;
        // Each rune must actually be read from inside its own breathing pocket, never through a wall.
        Location eye=p.getEyeLocation();
        if(eye.distanceSquared(b.getLocation().add(.5,.5,.5))>16||!air(eye.getBlock().getType()))return;
        int progress=nextBell(p.getPersistentDataContainer().getOrDefault(key(s),PersistentDataType.INTEGER,0),bell);
        p.getPersistentDataContainer().set(key(s),PersistentDataType.INTEGER,progress);
        e.setCancelled(true);
        p.playSound(p.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.8f,.8f+progress*.2f);
        p.sendActionBar(Component.text(progress==3?"Three breaths remembered. The heart coffers welcome you.":"Breaths remembered: "+progress+"/3 — GOLD, LAPIS, AMETHYST"));
    }
    void tick(Player p,Site s,int age) {
        if(!s.id.equals("skyward_spire")||p.isDead()||p.getGameMode()!=GameMode.SURVIVAL&&p.getGameMode()!=GameMode.ADVENTURE){forget(p);return;}
        cooldowns.entrySet().removeIf(e->e.getValue()<age);
        Location l=p.getLocation();Gust at=null;
        for(Gust g:gusts)if(Math.abs(l.getX()-(s.x+g.x+.5))<=1.25&&Math.abs(l.getZ()-(s.z+g.z+.5))<=1.25&&l.getY()>=s.y+g.y+.9&&l.getY()<=s.y+g.y+1.6) {at=g;break;}
        if(at==null){warnings.remove(p.getUniqueId());return;}
        if(cooldowns.containsKey(p.getUniqueId()))return;
        Warning warning=warnings.get(p.getUniqueId());
        if(warning==null||!warning.site.equals(s)||!warning.gust.equals(at)) {
            warnings.put(p.getUniqueId(),new Warning(s,at,age));
            p.sendActionBar(Component.text("Wind gathers — hold here for two seconds; face the broken bridge."));return;
        }
        p.spawnParticle(Particle.CLOUD,new Location(p.getWorld(),s.x+at.x+.5,s.y+at.y+1,s.z+at.z+.5),6,.8,.25,.8,.01);
        if(age-warning.start<40)return;
        p.setVelocity(new Vector(at.dx*1.05,.8,at.dz*1.05));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING,80,0,false,false,true));
        p.playSound(l,Sound.ENTITY_BREEZE_WIND_BURST,.7f,1.2f);
        p.sendActionBar(Component.text("Ride the gust! Hold your Hang Glider to recover above the warm vents."));
        warnings.remove(p.getUniqueId());cooldowns.put(p.getUniqueId(),age+100);
    }
    void forget(Player p){warnings.remove(p.getUniqueId());cooldowns.remove(p.getUniqueId());}
    void clear(){warnings.clear();cooldowns.clear();}
}
