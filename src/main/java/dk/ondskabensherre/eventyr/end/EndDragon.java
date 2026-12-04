package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.audio.AudioModule;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.util.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.persistence.PersistentDataType;
import net.kyori.adventure.text.Component;

/** Virtual gear-sized dragon pools; final lethal hit still passes through HydraModule's durable handoff. */
final class EndDragon implements Listener {
    private static final NamespacedKey CRYSTAL=Keys.key("end63_crystal"), SPENT=Keys.key("end63_dragon_spent"), MAX=Keys.key("end63_dragon_max");
    private final Map<UUID,Fight> fights=new HashMap<>();
    private static boolean real(EnderDragon d){return d.getWorld().getEnvironment()==World.Environment.THE_END&&d.getWorld().getEnderDragonBattle()!=null&&d.equals(d.getWorld().getEnderDragonBattle().getEnderDragon());}
    private Fight of(EnderDragon d){return fights.computeIfAbsent(d.getUniqueId(),id->new Fight(d));}
    private long lastWhy;
    private void why(String reason, EntityDamageEvent e){long now=System.currentTimeMillis();if(now-lastWhy<5000)return;lastWhy=now;
        org.bukkit.Bukkit.getLogger().info("[Eventyr] dragon hit ignored: "+reason+" cause="+e.getCause()+" final="+e.getFinalDamage()+" causing="+e.getDamageSource().getCausingEntity());}
    // 2026-11-06: players reported the dragon taking no damage (spent stayed 0). The covenant pool now counts every
    // player hit on the real dragon even if another listener cancelled the vanilla event first, and logs why a hit
    // is ignored (rate-limited) so the cause is visible in the server log.
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=false) public void hit(EntityDamageEvent e) {
        if(e.isCancelled()&&!(e.getEntity() instanceof EnderDragon)&&!(e.getEntity() instanceof EnderCrystal))return;
        if(e.getEntity() instanceof EnderDragon dc&&e.isCancelled()&&real(dc)&&!dc.getPersistentDataContainer().has(HydraModule.HELD))why("arrived already cancelled by another listener",e);
        if(e.getEntity() instanceof EnderCrystal crystal&&crystal.getPersistentDataContainer().has(CRYSTAL)) {
            e.setCancelled(true);Player p=HydraPower.owner(e.getDamageSource().getCausingEntity());if(p==null||!MobModule.huntable(p))return;
            for(Fight f:fights.values())if(f.crystals.remove(crystal)){f.contributors.add(p.getUniqueId());f.save();crystal.remove();p.playSound(p.getLocation(),Sound.BLOCK_AMETHYST_CLUSTER_BREAK,1,.7f);break;}
            return;
        }
        if(!(e.getEntity() instanceof EnderDragon d)||!real(d)||d.getPersistentDataContainer().has(HydraModule.HELD)||d.getPhase()==EnderDragon.Phase.DYING)return;
        Fight f=of(d);Player p=HydraPower.owner(e.getDamageSource().getCausingEntity());
        if(p==null||!MobModule.huntable(p)||p.getWorld()!=d.getWorld()||p.getLocation().toVector().setY(0).lengthSquared()>160*160){
            why(p==null?"no player owner":!MobModule.huntable(p)?"player not survival":"player outside the 160 block island",e);e.setCancelled(true);return;}
        double raw=Math.max(e.getDamage(),e.getFinalDamage()); /* 2026-11-06: count the raw hit; vanilla divides body hits by ~4 */
        if(raw<=0){why("zero damage",e);e.setCancelled(true);return;}
        f.measure(p);f.contributors.add(p.getUniqueId());
        double hit=f.burst.take(p.getUniqueId(),0,f.age,f.maximum,raw)*(f.crystals.isEmpty()?1:.2);
        double actual=Math.min(hit,f.remaining());
        if(f.firstHit<0)f.firstHit=f.age;f.dealt+=Math.max(0,hit);
        if(f.remaining()-hit<=0) {
            // Persist all material rewards before allowing either Hydra or the vanilla death to consume the dragon.
            if(!f.reward()){e.setCancelled(true);p.sendMessage(Component.text("The covenant holds while its rewards are saved. Try again shortly."));return;}
            f.spent=f.maximum;f.save();f.clear();
            e.setCancelled(false);e.setDamage(Math.max(e.getDamage(),d.getHealth()*100+1000));
        }else{e.setCancelled(true);f.spent+=hit;f.save();}
        dk.ondskabensherre.eventyr.mastery.WeaponMastery.bossDamage(p,e.getDamageSource().getDirectEntity(),actual);
    }
    void tick(){
        for(World w:Bukkit.getWorlds())if(w.getEnvironment()==World.Environment.THE_END&&w.getEnderDragonBattle()!=null){EnderDragon d=w.getEnderDragonBattle().getEnderDragon();if(d!=null&&d.isValid()&&!d.isDead()&&!d.getPersistentDataContainer().has(HydraModule.HELD)&&d.getPhase()!=EnderDragon.Phase.DYING)of(d);}
        for(var it=fights.values().iterator();it.hasNext();) {
            Fight f=it.next();if(!f.dragon.isValid()||f.dragon.isDead()||f.dragon.getPersistentDataContainer().has(HydraModule.HELD)||f.dragon.getPhase()==EnderDragon.Phase.DYING){f.clear();it.remove();continue;}
            f.tick();
        }
    }
    void clear(){fights.values().forEach(Fight::clear);fights.clear();}
    final class Fight {
        final EnderDragon dragon;final Map<UUID,Double> power=new HashMap<>();final Set<UUID> contributors=new LinkedHashSet<>();final List<EnderCrystal> crystals=new ArrayList<>();
        final HydraBurst burst=new HydraBurst();final EndPowerWindow estimates=new EndPowerWindow();double dealt;int firstHit=-1;
        double maximum,spent;int age,next=120,phase;boolean shield;EndAttack cast;int start;
        Fight(EnderDragon d){dragon=d;maximum=d.getPersistentDataContainer().getOrDefault(MAX,PersistentDataType.DOUBLE,2400d);spent=d.getPersistentDataContainer().getOrDefault(SPENT,PersistentDataType.DOUBLE,0d);
            for(String id:d.getPersistentDataContainer().getOrDefault(Keys.key("end63_dragon_contributors"),PersistentDataType.STRING,"").split(","))if(!id.isBlank())try{contributors.add(UUID.fromString(id));}catch(IllegalArgumentException ignored){}
        }
        double remaining(){return Math.max(0,maximum-spent);}
        void save(){dragon.getPersistentDataContainer().set(MAX,PersistentDataType.DOUBLE,maximum);dragon.getPersistentDataContainer().set(SPENT,PersistentDataType.DOUBLE,spent);dragon.getPersistentDataContainer().set(Keys.key("end63_dragon_contributors"),PersistentDataType.STRING,String.join(",",contributors.stream().map(UUID::toString).toList()));}
        void measure(Player p){double dps=estimates.measure(p,age,()->dragon.getWorld().getNearbyLivingEntities(dragon.getLocation(),96).stream().filter(e->!(e instanceof Player)).toList());if(dps>power.getOrDefault(p.getUniqueId(),0d)){power.put(p.getUniqueId(),dps);double n=0; /* pool now sized in tick() like world bosses */ /* owner 2026-11-06 "end bosses too much hp", "60% less": 300 s -> 120 s */if(n>maximum){spent*=n/maximum;maximum=n;save();}}}
        void tick(){
            age+=2;List<Player> players=dragon.getWorld().getPlayers().stream().filter(MobModule::huntable).filter(p->p.getLocation().toVector().setY(0).lengthSquared()<160*160).toList();
            if(players.isEmpty())return;
            if(age==2||age%40==0)for(Player p:players)measure(p);
            // Owner 2026-11-06: "ender dragon like worldboss" (about 6 minutes). Gear estimates over-rate damage on a flying
            // dragon by ~10x, so after 20 s of fighting the pool is sized from the damage this party really deals:
            // observed rate x 360 s (floor 1500). Resized every 2 s, keeping the progress fraction.
            if(age%40==0&&firstHit>=0&&age-firstHit>=400){
                double rate=dealt/((age-firstHit)/20.0);
                double target=Math.max(1500,rate*Eventyr.get().getConfig().getDouble("end.dragon_seconds",360)*dk.ondskabensherre.eventyr.boss.BossHealth.mult());
                if(Math.abs(target-maximum)>maximum*.02){spent*=target/maximum;maximum=target;save();}
            }
            phase=Math.max(phase,remaining()/maximum<.33?2:remaining()/maximum<.66?1:0);
            if(phase>=1&&!shield){if(crystals())shield=true;}
            crystals.removeIf(e->!e.isValid());
            // 2026-11-06: the vanilla boss bar follows the dragon's real health and overwrites custom progress, so the
            // real health mirrors the pool and the bar drops with every counted hit (never below 1 until the final hit).
            {var mh=dragon.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);double top=mh==null?200:mh.getValue();
             double want=Math.max(1,top*remaining()/maximum);if(Math.abs(dragon.getHealth()-want)>.5)dragon.setHealth(Math.min(top,want));}
            var bar=dragon.getWorld().getEnderDragonBattle().getBossBar();bar.setProgress(Math.clamp(remaining()/maximum,0,1));bar.setTitle("Ender Dragon | "+new String[]{"I - Covenant of Wings","II - Three Star Anchors","III - The Fallen Sky"}[phase]+(crystals.isEmpty()?"":" | break "+crystals.size()+" anchors"));
            if(age%100==0)AudioModule.bossMusic(new Location(dragon.getWorld(),0,70,0),"ender_dragon",true);
            if(cast==null&&age>=next){Player target=players.get(age/120%players.size());Location aim=target.getLocation();double y=aim.getY();
                HydraShape lane=new HydraShape(HydraShape.Kind.LANE,aim.getX()-16,y,aim.getZ(),1,0,32);
                cast=phase==0?new EndAttack("Violet Wake - leave the locked breath rail",List.of(new EndAttack.Pulse(lane,40,1)))
                    :phase==1?new EndAttack("Star Descent - leave the cyan circle",List.of(new EndAttack.Pulse(new HydraShape(HydraShape.Kind.DISC,aim.getX(),y,aim.getZ(),0,1,5),44,1.3)))
                    :new EndAttack("Sky Fracture - leave the cross, then its echo",List.of(new EndAttack.Pulse(lane,40,1.2),new EndAttack.Pulse(new HydraShape(HydraShape.Kind.LANE,aim.getX(),y,aim.getZ()-16,0,1,32),84,1.3)));
                start=age;players.forEach(p->p.sendActionBar(Component.text(cast.name())));dragon.getWorld().playSound(aim,Sound.ENTITY_ENDER_DRAGON_GROWL,1,.65f);
            }
            if(cast!=null){int elapsed=age-start;for(var pulse:cast.pulses()){
                if(elapsed>=pulse.at()-40&&elapsed<pulse.at()&&age%6==0)draw(pulse.shape());
                if(elapsed==pulse.at()){draw(pulse.shape());for(LivingEntity v:Targets.near(dragon,new Location(dragon.getWorld(),0,70,0),150))if(MobModule.huntable(v)&&pulse.shape().contains(v.getX(),v.getY(),v.getZ()))Damage.deal(dragon,v,26*pulse.multiplier()*(1+.08*Math.max(0,power.size()-1)),DamageType.MOB_ATTACK);}
            }if(elapsed>cast.pulses().getLast().at()+10){cast=null;next=age+100-phase*20;}}
        }
        boolean crystals(){
            World w=dragon.getWorld();List<Location> positions=new ArrayList<>();
            for(int i=0;i<3;i++){int x=(int)(Math.cos(i*Math.PI*2/3)*18),z=(int)(Math.sin(i*Math.PI*2/3)*18);if(!w.isChunkLoaded(x>>4,z>>4))return false;int y=w.getHighestBlockYAt(x,z)+1;positions.add(new Location(w,x+.5,y,z+.5));}
            try{for(Location at:positions)crystals.add(w.spawn(at,EnderCrystal.class,c->{c.setShowingBottom(false);c.setPersistent(false);c.getPersistentDataContainer().set(CRYSTAL,PersistentDataType.BYTE,(byte)1);c.setBeamTarget(new Location(w,0,78,0));}));return true;}catch(RuntimeException e){crystals.forEach(Entity::remove);crystals.clear();return false;}
        }
        boolean reward(){for(UUID id:contributors)if(!CrateModule.awardEnd(id,"dragon63:"+dragon.getUniqueId()+":"+id,EndLoot.rewards("ender_dragon")))return false;return true;}
        void draw(HydraShape shape){for(int i=0;i<20;i++)for(int s=0;s<2;s++){double[] p=shape.point(i/19d,s);dragon.getWorld().spawnParticle(Particle.DUST,new Location(dragon.getWorld(),p[0],p[1],p[2]),1,0,0,0,0,new Particle.DustOptions(Color.fromRGB(phase==1?0x80DAFF:0xBA7AF0),1.3f));}}
        void clear(){crystals.forEach(Entity::remove);crystals.clear();AudioModule.bossMusic(new Location(dragon.getWorld(),0,70,0),"ender_dragon",false);}
    }
}
