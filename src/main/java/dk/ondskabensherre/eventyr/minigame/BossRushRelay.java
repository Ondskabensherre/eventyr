package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.boss.BossDef;
import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import java.util.*;

/** Two simultaneous relay lanes, one active runner per team. Equal boss health for odd-sized teams too. */
final class BossRushRelay extends SiegeCombat {
    static final int OX=2000,COUNT=100,LIMIT=20*240;
    static final String[] BOSSES={"skarnveil","hrimgald","vessaryn"};
    final List<List<UUID>> teams=List.of(new ArrayList<>(),new ArrayList<>());
    final int[] stage={0,0};
    final Map<UUID,Integer> team=new HashMap<>();
    final List<BossDef> definitions=new ArrayList<>();
    int winningTeam=-1;
    BossRushRelay(MinigameModule module,boolean ranked){super(module,Game.BOSS_RUSH,ranked);}
    static int laneX(int lane){return OX+lane*60;}
    @Override void setup(){for(String id:BOSSES)definitions.add(boss(id));for(int lane=0;lane<2;lane++)court(laneX(lane),0,18,lane==0?Material.BLUE_TERRACOTTA:Material.RED_TERRACOTTA);}
    @Override Location spawn(Player p,int index){return new Location(world,laneX(index%2)+.5,FLOOR+1,-12.5);}
    @Override void started() {
        int i=0;
        for(UUID id:names.keySet()){int lane=i++%2;team.put(id,lane);teams.get(lane).add(id);}
        for(Player p:players()){equip(p);Travel.teleport(p,recovery(p));}
        refresh();
    }
    UUID runner(int lane) {
        List<UUID> available=teams.get(lane).stream().filter(active::contains).toList();
        return available.isEmpty()?null:available.get(stage[lane]%available.size());
    }
    boolean runner(Player p){return p.getUniqueId().equals(runner(team.get(p.getUniqueId())));}
    @Override Location recovery(Player p){int lane=team.get(p.getUniqueId());return new Location(world,laneX(lane)+(runner(p)?0:14)+.5,FLOOR+1,-12.5);}
    @Override boolean playingNow(){return age>COUNT&&!ending();}
    @Override boolean mayHit(Player p,Enemy e){return team.get(p.getUniqueId())==e.lane&&runner(p);}
    @Override Player target(Enemy e){UUID id=runner(e.lane);return id==null?null:Bukkit.getPlayer(id);}
    private void next(int lane) {
        if(stage[lane]>=3)return;
        BossDef d=definitions.get(stage[lane]);
        echo(new Location(world,laneX(lane)+.5,FLOOR+1,5.5),d.base,"Mini "+d.displayName(),bossHealth(d),Math.max(1,Math.min(3,d.damage*.12)),Math.min(.16,d.speed*.4),lane,d);
        for(Player p:players())if(team.get(p.getUniqueId())==lane){hearts.put(p.getUniqueId(),10d);Travel.teleport(p,recovery(p));}
    }
    @Override void killed(Player p,Enemy e) {
        stage[e.lane]++;
        for(UUID id:teams.get(e.lane))score.put(id,stage[e.lane]);
        soundAll(Sound.BLOCK_BELL_USE,.8f,1.3f);
        if(stage[e.lane]>=3) {
            winningTeam=e.lane;clearEnemies();refresh();finish(byScore());
        }else {next(e.lane);refresh();}
    }
    @Override void tick() {
        if(age<=COUNT) {
            for(Player p:players())if(p.getLocation().distanceSquared(recovery(p))>1)Travel.teleport(p,recovery(p));
            bar.name(Component.text("Relay starts in "+Math.max(1,(COUNT-age+19)/20)+"s - one runner per team",game.color));
            bar.progress(Math.max(0,1-age/(float)COUNT));
            if(age==COUNT){for(int lane=0;lane<2;lane++)if(runner(lane)!=null)next(lane);titleAll("GO","Three bosses - pass the baton on each kill",game.color);}
            return;
        }
        for(Player p:players()) {
            Location l=p.getLocation();int lane=team.get(p.getUniqueId());
            if(!runner(p)||!ready(p)||l.getY()<FLOOR||Math.abs(l.getX()-laneX(lane))>17||Math.abs(l.getZ())>17) {
                if(l.distanceSquared(recovery(p))>1)Travel.teleport(p,recovery(p));
            }
            if(age%10==0)action(p,(runner(p)?"YOUR BATON":"Waiting for the baton")+" | bosses "+stage[lane]+"/3 | hearts "+(int)Math.ceil(hearts.getOrDefault(p.getUniqueId(),10d)),game.color);
        }
        enemiesTick();
        if(age%10==0)refresh();
        if(age>=COUNT+LIMIT){clearEnemies();finish(List.of());}
    }
    void refresh() {
        board(new Location(world,OX+30,FLOOR+10,0),"BOSS RUSH RELAY");
        Component text=Component.text("BOSS RUSH RELAY\n",game.color);
        for(int lane=0;lane<2;lane++)text=text.append(Component.text((lane==0?"Blue":"Red")+"  "+stage[lane]+"/3 | baton: "+name(runner(lane))+"\n",game.color));
        board.text(text);
        bar.name(Component.text("Relay | Blue "+stage[0]+"/3 - Red "+stage[1]+"/3 | "+Math.max(0,(COUNT+LIMIT-age)/20)+"s",game.color));
        bar.progress(Math.min(1,Math.max(stage[0],stage[1])/3f));
    }
    @Override List<UUID> byScore() {
        List<UUID> out=new ArrayList<>(active);
        out.sort(Comparator.comparingInt((UUID id)->team.getOrDefault(id,0)==winningTeam?100:stage[team.getOrDefault(id,0)]).reversed().thenComparing(names.keySet().stream().toList()::indexOf));
        return out;
    }
    @Override boolean won(UUID id,List<UUID> ranking){return winningTeam>=0&&team.get(id)==winningTeam;}
    @Override String winnerLabel(List<UUID> ranking){return winningTeam<0?super.winnerLabel(ranking):(winningTeam==0?"Blue":"Red")+" team";}
    @Override void removed(Player p) {
        super.removed(p);
        if(!ending()&&ranked&&!team.isEmpty()&&teams.stream().anyMatch(t->t.stream().noneMatch(active::contains)))finishForfeit(new ArrayList<>(active));
    }
}
