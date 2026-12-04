package dk.ondskabensherre.eventyr.vehicle;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.*;

/** Thirty-second stem/cap volume: 72 lit display lobes, rolling cap, shock front and ash. */
final class NukeScene {
    private record Lobe(ItemDisplay display,int index,boolean cap) {}
    private record Sky(Player player,long time,boolean relative,WeatherType weather) {}
    private record Echo(UUID player,int arrival,boolean played) {}
    private final Location at;
    private final List<Lobe> cloud=new ArrayList<>();
    private final Map<ItemDisplay,String> skins=new IdentityHashMap<>();
    private final List<Sky> skies=new ArrayList<>();
    private final List<Echo> echoes=new ArrayList<>();
    private int age,spawned;
    NukeScene(Location at) {
        this.at=at.clone();
        try {
            for(Player p:at.getWorld().getPlayers()) {
                double distance=p.getLocation().distance(at);
                if(distance>250)continue;
                p.spawnParticle(Particle.FLASH,p.getEyeLocation().add(p.getEyeLocation().getDirection()),2,0,0,0,0,org.bukkit.Color.WHITE);
                Sky sky=new Sky(p,p.getPlayerTimeOffset(),p.isPlayerTimeRelative(),p.getPlayerWeather());
                skies.add(sky);p.setPlayerTime(18000,false);p.setPlayerWeather(WeatherType.DOWNFALL);
                echoes.add(new Echo(p.getUniqueId(),Math.max(1,(int)Math.round(distance/343*20)),false));
            }
        }catch(RuntimeException ex){close();throw ex;}
    }
    boolean tick() {
        age++;
        if(age>600||!NukeSafety.loaded(at))return false;
        // Four entities/tick at startup; no one-tick display spawn burst.
        for(int n=0;n<4&&spawned<72;n++,spawned++) {
            int i=spawned;boolean cap=i>=20;
            ItemDisplay display=VFx.itemDisplay(at,"rig_nuke96_cloud_fire_body","nuke");
            display.addScoreboardTag("eventyr_nuke");display.setViewRange(4f);
            display.setDisplayWidth(100);display.setDisplayHeight(120);display.setInterpolationDuration(4);display.setTeleportDuration(4);
            display.setBrightness(new Display.Brightness(15,15));
            cloud.add(new Lobe(display,i,cap));
        }
        for(int i=0;i<echoes.size();i++) {
            Echo e=echoes.get(i);Player p=Bukkit.getPlayer(e.player);
            if(p==null||!p.getWorld().equals(at.getWorld()))continue;
            if(!e.played&&age>=e.arrival) {
                float volume=(float)Math.clamp(1.6-p.getLocation().distance(at)/230,.35,1.6);
                // Listener-local playback ensures the far boom is audible after the acoustic delay.
                p.playSound(p.getLocation(),"eventyr:nuke.boom",SoundCategory.PLAYERS,volume,1);
                p.playSound(p.getLocation(),"eventyr:nuke.rumble",SoundCategory.PLAYERS,volume*.8f,.9f);
                p.sendHurtAnimation((float)Math.toDegrees(Math.atan2(at.getZ()-p.getZ(),at.getX()-p.getX())));
                echoes.set(i,new Echo(e.player,e.arrival,true));
            }
            if(e.played&&age>e.arrival&&age<e.arrival+45&&age%8==0)p.sendHurtAnimation((age%16==0)?12:-12);
        }
        if(age==80)restoreSkies();
        if(age%4==0) {
            float grow=(float)(1-Math.exp(-age/45d));
            for(Lobe l:cloud) {
                if(!l.display.isValid())continue;
                int i=l.cap?l.index-20:l.index;
                double angle=i*2.399963+age*(l.cap?.006:-.003),x,z,y,size;
                if(l.cap) {
                    // Outer torus rolls around its own cross-section, with a dense central crown.
                    double tube=i*.73+age*.026,rad=i<40?22+6*Math.cos(tube):11*Math.sqrt((i-39)/13d);
                    x=Math.cos(angle)*rad;z=Math.sin(angle)*rad;
                    y=53+(i<40?7*Math.sin(tube):8);size=i<40?12:15;
                }else {
                    y=3+i*2.55;x=Math.cos(angle)*(3+y*.045);z=Math.sin(angle)*(3+y*.045);size=8+(i%3)*1.4;
                }
                y=y*grow+Math.min(18,age*.025);x*=grow;z*=grow;
                float scale=(float)(size*grow*(age>480?1+(age-480)/600d:1));
                Location pos=at.clone().add(x,y,z);
                if(!NukeSafety.loaded(pos))continue;
                l.display.teleport(pos);l.display.setInterpolationDelay(0);
                l.display.setTransformation(new Transformation(new Vector3f(),
                        new Quaternionf().rotationXYZ((float)(angle*.3),(float)angle,(float)(angle*.2)),new Vector3f(scale),new Quaternionf()));
                boolean hot=age<100||age<240&&(i+age/12)%7<2;
                String skin=hot?(i%3==0?"fire":"ember"):"ash";
                if(!skin.equals(skins.get(l.display))){l.display.setItemStack(VFx.model("rig_nuke96_cloud_"+skin+"_body"));skins.put(l.display,skin);}
                l.display.setBrightness(new Display.Brightness(hot?15:Math.max(2,12-age/60),hot?15:7));
            }
            World w=at.getWorld();
            if(age<100) {
                double radius=age*1.65;
                for(int i=0;i<96;i++) {
                    double angle=i*Math.PI/48;
                    w.spawnParticle(Particle.CLOUD,at.clone().add(Math.cos(angle)*radius,1.2,Math.sin(angle)*radius),1,.3,.7,.3,.015,null,true);
                }
            }
            if(age<85)w.spawnParticle(Particle.FLAME,at.clone().add(0,age*.45,0),50,age*.13,5,age*.13,.12,null,true);
            w.spawnParticle(Particle.ASH,at.clone().add(0,28,0),75,55,16,55,0,null,true);
            w.spawnParticle(Particle.WHITE_ASH,at.clone().add(0,16,0),40,45,9,45,0,null,true);
        }
        return true;
    }
    private void restoreSkies() {
        for(Sky s:skies) {
            Player p=s.player;
            // Avoid overwriting a subsequent custom time/weather effect owned by another system.
            if(!p.isPlayerTimeRelative()&&p.getPlayerTimeOffset()==18000) {
                if(s.relative&&s.time==0)p.resetPlayerTime();else p.setPlayerTime(s.time,s.relative);
            }
            if(p.getPlayerWeather()==WeatherType.DOWNFALL) {
                if(s.weather==null)p.resetPlayerWeather();else p.setPlayerWeather(s.weather);
            }
        }
        skies.clear();
    }
    void close() {
        restoreSkies();
        for(Lobe l:cloud)VFx.kill(l.display);cloud.clear();skins.clear();
        for(Echo e:echoes) {
            Player p=Bukkit.getPlayer(e.player);
            if(p!=null){p.stopSound("eventyr:nuke.boom",SoundCategory.PLAYERS);p.stopSound("eventyr:nuke.rumble",SoundCategory.PLAYERS);}
        }
        echoes.clear();
    }
}
