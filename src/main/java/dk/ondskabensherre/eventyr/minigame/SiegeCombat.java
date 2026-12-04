package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.boss.BossDef;
import dk.ondskabensherre.eventyr.mob.MobDef;
import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.util.Vector;
import java.util.*;

/** Arena-local echoes of content definitions. No global boss/mob registration, drops, XP or survival abilities.
 * Vanilla damage stays cancelled; deterministic health, telegraphs and knockback belong to this match. */
abstract class SiegeCombat extends Match {
    static final int FLOOR=120;
    static final class Enemy {
        final Mob body; final double max,damage,speed; final String name; final BossDef boss;
        final int lane; double hp; int nextHit,nextCast,castAt=-1; Location warning; String castName="surge";
        Enemy(Mob body,String name,double hp,double damage,double speed,int lane,BossDef boss) {
            this.body=body;this.name=name;this.hp=this.max=hp;this.damage=damage;this.speed=speed;this.lane=lane;this.boss=boss;
        }
    }
    final Map<UUID,Enemy> enemies=new LinkedHashMap<>();
    final Map<UUID,Integer> swing=new HashMap<>(),stunned=new HashMap<>();
    final Map<UUID,Double> hearts=new HashMap<>();
    final Set<Block> placed=new HashSet<>();
    private static dk.ondskabensherre.eventyr.content.Content definitionsFrom;
    private static final Map<String,BossDef> bossDefinitions = new HashMap<>();
    private static final Map<String,MobDef> mobDefinitions = new HashMap<>();
    private static void definitions() {
        var content = Eventyr.get().content();
        if (content == definitionsFrom) return;
        bossDefinitions.clear(); mobDefinitions.clear();
        for (BossDef d : content.parse("bosses", BossDef.class)) if (d.enabled) bossDefinitions.putIfAbsent(d.id, d);
        for (MobDef d : content.parse("mobs", MobDef.class)) mobDefinitions.putIfAbsent(d.id, d);
        definitionsFrom = content;
    }
    SiegeCombat(MinigameModule module,Game game,boolean ranked){super(module,game,ranked);}
    void put(int x,int y,int z,Material m){Block b=world.getBlockAt(x,y,z);b.setType(m,false);placed.add(b);}
    void court(int ox,int oz,int radius,Material accent) {
        MiniWorld.hold(world,ox-radius-2,oz-radius-2,ox+radius+2,oz+radius+2);
        for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++) {
            int edge=Math.max(Math.abs(x),Math.abs(z));
            put(ox+x,FLOOR,oz+z,(x==0||z==0)?accent:Material.DEEPSLATE_TILES);
            if(edge==radius)for(int y=1;y<=7;y++)put(ox+x,FLOOR+y,oz+z,y<=2?Material.POLISHED_BLACKSTONE_BRICKS:Material.TINTED_GLASS);
        }
    }
    @Override void teardown(){clearEnemies();for(Block b:placed)b.setType(Material.AIR,false);placed.clear();}
    void clearEnemies(){for(Enemy e:enemies.values()){e.body.remove();spawned.remove(e.body);}enemies.clear();}
    void equip(Player p) {
        hearts.put(p.getUniqueId(),10d);
        p.getInventory().setItem(0,kit(Material.IRON_SWORD,1,"Arena Blade",game.color,"Hit an enemy every half second.","Your arena hearts reset after a knockout."));
        p.getInventory().setHeldItemSlot(0);
    }
    Enemy echo(Location at,String base,String name,double hp,double damage,double speed,int lane,BossDef boss) {
        EntityType type=EntityType.valueOf(base);
        Class<? extends Entity> entityClass=type.getEntityClass();
        if(entityClass==null||!Mob.class.isAssignableFrom(entityClass))throw new IllegalArgumentException("Unsupported arena echo: "+base);
        @SuppressWarnings("unchecked") Class<? extends Mob> mobClass=(Class<? extends Mob>)entityClass;
        Mob body=world.spawn(at,mobClass,SpawnReason.CUSTOM,false,m->{
            m.setPersistent(false);m.setAI(false);m.setAware(false);m.setGravity(false);m.setInvulnerable(true);
            m.setSilent(true);m.setRemoveWhenFarAway(false);m.setCanPickupItems(false);
            m.setCollidable(false);m.setCustomNameVisible(true);
            var size=m.getAttribute(org.bukkit.attribute.Attribute.SCALE);
            if(size!=null)size.setBaseValue(boss==null?.9:Math.max(.65,Math.min(1.5,boss.scale*.4)));
            // Kept separate from Keys.MOB_ID / BossModule.BOSS: global reward and ability systems never adopt it.
            m.addScoreboardTag("eventyr_minigame_echo");
        });
        spawned.add(body);
        Enemy e=new Enemy(body,name,hp,damage,speed,lane,boss);enemies.put(body.getUniqueId(),e);label(e);return e;
    }
    Enemy mob(Location at,MobDef d,int wave) {
        return echo(at,d.base,d.name,Math.min(32,Math.max(12,d.health*.45)+wave),Math.min(3,Math.max(1,d.damage*.3)),Math.min(.17,d.speed*.5),0,null);
    }
    static double bossHealth(BossDef d){return Math.max(70,Math.min(140,d.health*.008));}
    static BossDef boss(String id) {
        definitions();
        BossDef d = bossDefinitions.get(id);
        if (d == null || !d.enabled) throw new IllegalStateException("Missing/enabled boss: " + id);
        return d;
    }
    static MobDef mobDef(String id) {
        definitions();
        MobDef d = mobDefinitions.get(id);
        if (d == null) throw new IllegalStateException("Missing mob: " + id);
        return d;
    }
    void label(Enemy e){e.body.customName(Component.text(e.name+"  "+(int)Math.ceil(e.hp)+"/"+(int)e.max,game.color));}
    boolean ready(Player p){return age>=stunned.getOrDefault(p.getUniqueId(),0);}
    abstract boolean playingNow();
    abstract boolean mayHit(Player p,Enemy e);
    abstract Player target(Enemy e);
    abstract Location recovery(Player p);
    void killed(Player p,Enemy e){}
    @Override void attackEntity(Player p,Entity entity) {
        Enemy e=enemies.get(entity.getUniqueId());
        if(e==null||!playingNow()||!ready(p)||!mayHit(p,e)||!isKit(p.getInventory().getItemInMainHand(),Material.IRON_SWORD)
                ||p.getLocation().distanceSquared(e.body.getLocation())>20.25||age-swing.getOrDefault(p.getUniqueId(),-100)<10)return;
        swing.put(p.getUniqueId(),age);e.hp=Math.max(0,e.hp-7);
        world.spawnParticle(Particle.SWEEP_ATTACK,e.body.getLocation().add(0,1,0),1);
        world.playSound(e.body.getLocation(),Sound.ENTITY_PLAYER_ATTACK_STRONG,.6f,1.2f);label(e);
        if(e.hp<=0){enemies.remove(entity.getUniqueId());e.body.remove();spawned.remove(e.body);killed(p,e);}
    }
    void hurt(Player p,double amount,Location from) {
        if(!ready(p))return;
        double left=hearts.getOrDefault(p.getUniqueId(),10d)-amount;hearts.put(p.getUniqueId(),left);
        Vector knock=p.getLocation().toVector().subtract(from.toVector()).setY(0);
        if(knock.lengthSquared()>.01)p.setVelocity(knock.normalize().multiply(.75).setY(.32));
        p.playSound(p.getLocation(),Sound.ENTITY_PLAYER_HURT,.6f,1f);
        if(left<=0) {
            hearts.put(p.getUniqueId(),10d);stunned.put(p.getUniqueId(),age+60);
            Travel.teleport(p,recovery(p));title(p,"Knocked out","Recover for 3 seconds",game.color);
        }
    }
    void enemiesTick() {
        for(Enemy e:List.copyOf(enemies.values())) {
            if(!e.body.isValid())throw new IllegalStateException("Arena enemy removed unexpectedly");
            Player p=target(e);if(p==null)continue;
            Location at=e.body.getLocation(),to=p.getLocation();
            Vector delta=to.toVector().subtract(at.toVector()).setY(0);
            if(delta.lengthSquared()>3) {
                Vector step=delta.clone().normalize().multiply(e.speed);
                Location next=at.clone().add(step);next.setY(FLOOR+1);next.setDirection(delta);
                e.body.teleport(next);
            }
            if(delta.lengthSquared()<5&&age>=e.nextHit){e.nextHit=age+25;hurt(p,e.damage,at);}
            if(e.boss!=null) {
                if(e.castAt<0&&age>=e.nextCast) {
                    BossDef.Phase phase=e.boss.phases.stream().filter(ph->e.hp/e.max<=ph.hp_below)
                            .min(Comparator.comparingDouble(ph->ph.hp_below)).orElse(null);
                    var ability=phase==null||phase.abilities==null?null:phase.abilities.stream().filter(a->!"summon_minions".equals(a.id)).findFirst().orElse(null);
                    int windup=ability==null?24:Math.max(20,Math.min(40,ability.telegraph_ticks));
                    e.castName=ability==null?"surge":ability.id.replace('_',' ');
                    e.warning=to.clone();e.warning.setY(FLOOR+1.05);e.castAt=age+windup;
                    e.nextCast=age+(ability==null?100:Math.max(80,Math.min(160,ability.cooldown)));
                    e.body.customName(Component.text(e.name+" - "+(phase==null?"Echo":phase.name)+" - "+e.castName,game.color));
                }
                if(e.castAt>=0) {
                    if(age%4==0)ring(world,e.warning,3,new Particle.DustOptions(Color.ORANGE,1.1f),24);
                    if(age>=e.castAt) {
                        world.spawnParticle(Particle.EXPLOSION,e.warning,1);
                        if(ready(p)&&p.getLocation().distanceSquared(e.warning)<9)hurt(p,e.damage*1.5,e.warning.clone().add(-1,0,0));
                        e.castAt=-1;
                    }
                }
            }
        }
    }
}
