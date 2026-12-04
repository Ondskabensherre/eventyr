package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.mob.MobDef;
import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import java.util.*;

/** FFA hill control under capped waves of existing regional mobs. */
final class MobSiege extends SiegeCombat {
    static final int OX=-2000,COUNT=100,LIMIT=20*180,TARGET=60;
    static final String[] MOBS={"briarling","sandscour_mummy","bandit_cutthroat"};
    final List<MobDef> definitions=new ArrayList<>();
    int wave;
    MobSiege(MinigameModule module,boolean ranked){super(module,Game.MOB_SIEGE,ranked);}
    @Override void setup() {
        for(String id:MOBS)definitions.add(mobDef(id));
        court(OX,0,20,Material.MOSSY_STONE_BRICKS);
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)put(OX+x,FLOOR,z,Math.max(Math.abs(x),Math.abs(z))==3?Material.GOLD_BLOCK:Material.GREEN_TERRACOTTA);
        for(int x:new int[]{-11,11})for(int z:new int[]{-11,11})for(int y=1;y<=4;y++)put(OX+x,FLOOR+y,z,y==4?Material.SEA_LANTERN:Material.CHISELED_STONE_BRICKS);
    }
    @Override Location spawn(Player p,int index){double a=2*Math.PI*index/5;return new Location(world,OX+.5+Math.cos(a)*15,FLOOR+1,.5+Math.sin(a)*15);}
    @Override Location recovery(Player p){return spawn(p,new ArrayList<>(names.keySet()).indexOf(p.getUniqueId()));}
    @Override void started(){for(Player p:players())equip(p);refresh();}
    @Override boolean playingNow(){return age>COUNT&&!ending();}
    @Override boolean mayHit(Player p,Enemy e){return true;}
    @Override Player target(Enemy e){return players().stream().filter(this::ready).min(Comparator.comparingDouble(p->p.getLocation().distanceSquared(e.body.getLocation()))).orElse(null);}
    static boolean hill(double x,double y,double z){return Math.abs(x-(OX+.5))<=3&&Math.abs(z-.5)<=3&&y>=FLOOR+1&&y<FLOOR+2.5;}
    void wave() {
        wave++;
        int count=Math.min(2+active.size(),12-enemies.size());
        for(int i=0;i<count;i++) {
            double a=(wave*1.7+i*2.4);
            mob(new Location(world,OX+.5+Math.cos(a)*17,FLOOR+1,.5+Math.sin(a)*17),definitions.get((wave+i)%definitions.size()),wave);
        }
        titleAll("Wave "+wave,"Clear the hill, then hold it alone",game.color);
    }
    @Override void tick() {
        if(age<=COUNT) {
            for(Player p:players())if(p.getLocation().distanceSquared(recovery(p))>1)Travel.teleport(p,recovery(p));
            bar.name(Component.text("Mob Siege starts in "+Math.max(1,(COUNT-age+19)/20)+"s",game.color));bar.progress(Math.max(0,1-age/(float)COUNT));
            if(age==COUNT)wave();return;
        }
        if((age-COUNT)%400==0)wave();
        for(Player p:players()) {
            Location l=p.getLocation();
            if(l.getY()<FLOOR||Math.abs(l.getX()-OX)>19||Math.abs(l.getZ())>19||!ready(p)) {
                if(l.distanceSquared(recovery(p))>1)Travel.teleport(p,recovery(p));
            }
        }
        enemiesTick();
        if((age-COUNT)%20==0) {
            List<Player> holders=players().stream().filter(this::ready).filter(p->{Location l=p.getLocation();return hill(l.getX(),l.getY(),l.getZ());}).toList();
            boolean besieged=enemies.values().stream().anyMatch(e->{Location l=e.body.getLocation();return hill(l.getX(),l.getY(),l.getZ());});
            if(holders.size()==1&&!besieged)add(holders.get(0).getUniqueId(),1);
            refresh();
            for(Player p:players())action(p,"Hill "+score.get(p.getUniqueId())+"/60 | hearts "+(int)Math.ceil(hearts.get(p.getUniqueId()))+(besieged?" | CLEAR THE MOBS":holders.size()>1?" | CONTESTED":" | Hold alone to score"),game.color);
            List<UUID> r=byScore();
            if(!r.isEmpty()&&(score.get(r.get(0))>=TARGET||age>=COUNT+LIMIT)) {
                clearEnemies();
                boolean tie=score.get(r.get(0))==0||r.size()>1&&score.get(r.get(0)).equals(score.get(r.get(1)));
                finish(tie?List.of():r);
            }
        }
    }
    void refresh(){board(new Location(world,OX+.5,FLOOR+10,.5),"KING OF THE HILL - MOB SIEGE");bar.name(Component.text("Wave "+wave+" | "+enemies.size()+" mobs | "+Math.max(0,(COUNT+LIMIT-age)/20)+"s",game.color));bar.progress(Math.min(1,score.values().stream().mapToInt(Integer::intValue).max().orElse(0)/(float)TARGET));}
    @Override void attack(Player p,Player victim) {
        if(!playingNow()||!ready(p)||!ready(victim)||age-swing.getOrDefault(p.getUniqueId(),-100)<10||p.getLocation().distanceSquared(victim.getLocation())>20.25)return;
        swing.put(p.getUniqueId(),age);Vector d=victim.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
        if(d.lengthSquared()>.01)victim.setVelocity(d.normalize().multiply(.9).setY(.33));
    }
}
