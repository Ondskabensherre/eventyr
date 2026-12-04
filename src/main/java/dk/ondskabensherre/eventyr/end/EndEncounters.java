package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.audio.AudioModule;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.rig.*;
import dk.ondskabensherre.eventyr.util.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.boss.*;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import net.kyori.adventure.text.Component;

/** Small owned encounter set, unloaded with its arena; no tickets, persistent mobs or tick-wide world scans. */
final class EndEncounters implements Listener {
    static final String[] IDS={"prism_skipper","reef_clasp","cinder_orbit","hush_moth","keelwarden","cantor_of_absence"};
    static final String[] NAMES={"Prism Skipper","Reef Clasp","Cinder Orbit","Hush Moth","The Keelwarden","Cantor of Absence"};
    static final NamespacedKey OWNED=Keys.key("end63_entity");
    final Map<UUID,Fight> active=new LinkedHashMap<>();
    private int age;
    int displays(){int n=0;for(Fight f:active.values())n+=f.species>=4?9:3;return n;}
    boolean bossNear(Location l){return active.values().stream().anyMatch(f->f.species>=4&&f.home.getWorld()==l.getWorld()&&f.home.distanceSquared(l)<9216);}
    boolean spawn(int species,Location at,boolean practice,Chunk landmark) {
        if(active.size()>=8||displays()+(species>=4?9:3)>24||!at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))return false;
        if(species>=4&&active.values().stream().filter(f->f.species>=4).count()>=2)return false;
        if(species>=4&&active.values().stream().anyMatch(f->f.species==species&&f.home.getWorld()==at.getWorld()))return false;
        Fight f=new Fight(species,at,practice,landmark);
        try{f.spawn();active.put(f.body.getUniqueId(),f);return true;}catch(RuntimeException e){f.clear();Eventyr.get().getLogger().warning("End encounter spawn failed: "+e);return false;}
    }
    void tick(){age+=2;for(Fight f:List.copyOf(active.values()))try{if(!f.tick()){active.remove(f.body.getUniqueId());f.clear();}}catch(RuntimeException e){active.remove(f.body.getUniqueId());f.clear();Eventyr.get().getLogger().warning("End encounter ended safely: "+e);}}
    void clear(){for(Fight f:active.values())f.clear();active.clear();}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void damage(EntityDamageEvent e) {
        Fight f=active.get(e.getEntity().getUniqueId());if(f==null)return;
        double hit=e.getFinalDamage();e.setCancelled(true);
        if(f.hp<=0)return;
        Entity source=e.getDamageSource().getCausingEntity();Player p=HydraPower.owner(source);
        if(p==null||!MobModule.huntable(p)||!Targets.canHit(p,f.body)||p.getWorld()!=f.home.getWorld()||p.getLocation().distanceSquared(f.home)>48*48||hit<=0)return;
        f.measure(p);hit=f.species>=4?f.burst.take(p.getUniqueId(),0,f.tick,f.maximum,hit):Math.min(hit,f.maximum*.4);
        double actual=Math.min(hit,f.hp);
        if (!f.hit(p.getUniqueId(), hit)) {
            p.sendMessage(Component.text("The guardian holds while its rewards are saved. Try again shortly."));
            return;
        }
        if(!f.practice) {
            if(f.species>=4)dk.ondskabensherre.eventyr.mastery.WeaponMastery.bossDamage(p,e.getDamageSource().getDirectEntity(),actual);
            if(f.hp<=0)dk.ondskabensherre.eventyr.mastery.WeaponMastery.kill(p,e.getDamageSource().getDirectEntity());
        }
        f.body.setHealth(Math.max(1,1000*f.hp/f.maximum));
        if(f.rig!=null)f.rig.playOnce("hurt");
        f.body.getWorld().playSound(f.body.getLocation(),"eventyr:mob."+IDS[f.species]+".hurt",SoundCategory.HOSTILE,.7f,1);
    }
    @EventHandler public void split(SlimeSplitEvent e){if(e.getEntity().getPersistentDataContainer().has(OWNED))e.setCancelled(true);}
    @EventHandler public void death(EntityDeathEvent e){if(e.getEntity().getPersistentDataContainer().has(OWNED)){e.getDrops().clear();e.setDroppedExp(0);}}
    final class Fight {
        final int species;final Location home;final boolean practice;final Chunk landmark;
        final UUID receipt=UUID.randomUUID();final Set<UUID> contributors=new LinkedHashSet<>();final Map<UUID,Double> power=new HashMap<>();
        final HydraBurst burst=new HydraBurst();final EndPowerWindow estimates=new EndPowerWindow();
        Slime body;Rig rig;BossBar bar;double maximum,hp;int tick,absent,next=100,move,phase,death=-1;boolean paid;
        EndAttack cast;int castStart;
        Fight(int s,Location at,boolean p,Chunk c){species=s;home=at.clone();practice=p;landmark=c;maximum=s>=4?1000:new double[]{1600,2600,1900,2100}[s];hp=maximum;if(s<4)next=20;}
        void spawn() {
            boolean elite=species<4&&!practice&&Math.floorMod(age+home.getBlockX(),7)==0;
            if(elite){maximum*=1.75;hp=maximum;}
            body=home.getWorld().spawn(home,Slime.class,e->{e.setSize(species>=4?8:3);e.setAI(false);e.setGravity(false);e.setSilent(true);e.setPersistent(false);e.setCollidable(false);
                e.setRemoveWhenFarAway(false);e.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000);e.setHealth(1000);
                if(e.getAttribute(Attribute.ATTACK_DAMAGE)!=null)e.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(0);
                e.customName(Component.text((elite?"Resonant ":"")+NAMES[species]));e.setCustomNameVisible(true);
                e.getPersistentDataContainer().set(OWNED,PersistentDataType.BYTE,(byte)1);
                e.getPersistentDataContainer().set(Keys.MOB_ID,PersistentDataType.STRING,IDS[species]);
                if(elite)e.getPersistentDataContainer().set(Keys.key("elite"),PersistentDataType.BYTE,(byte)1);
                if(species>=4)e.getPersistentDataContainer().set(BossModule.BOSS,PersistentDataType.STRING,IDS[species]);
            });
            rig=RigModule.get().spawn(IDS[species],body);if(rig==null)throw new IllegalStateException("missing rig "+IDS[species]);
            if(species>=4){bar=Bukkit.createBossBar(NAMES[species]+" | I - Awakening",BarColor.PURPLE,BarStyle.SEGMENTED_10);AudioModule.bossMusic(home,IDS[species],true);}
            for(Player p:players()){measure(p);EndOverhaul.discover(p,IDS[species]);}
        }
        List<Player> players(){return home.getWorld().getNearbyPlayers(home,44).stream().filter(MobModule::huntable).toList();}
        void measure(Player p){
            if(species<4)return;
            double dps=estimates.measure(p,tick,()->home.getWorld().getNearbyLivingEntities(home,44).stream().filter(e->!(e instanceof Player)).toList());
            if(dps>power.getOrDefault(p.getUniqueId(),0d)){power.put(p.getUniqueId(),dps);double n=EndRegions.pool(power.values().stream().mapToDouble(Double::doubleValue).sum(),species==4?72:84); /* owner 2026-11-06 "end bosses too much hp", "60% less": 180/210 s -> 72/84 s */if(n>maximum){hp*=n/maximum;maximum=n;}}
        }
        boolean tick() {
            tick+=2;if(body==null||!body.isValid()||!home.getWorld().isChunkLoaded(home.getBlockX()>>4,home.getBlockZ()>>4))return false;
            if(hp<=0){
                if(death<0){death=tick;rig.playOnce("death");cast=null;home.getWorld().playSound(body.getLocation(),"eventyr:mob."+IDS[species]+".death",SoundCategory.HOSTILE,1,.6f);}
                if(!paid){paid=reward();if(!paid&&tick%100==0)Eventyr.get().getLogger().warning("End rewards waiting for durable crate storage: "+receipt);}
                return !paid||tick-death<60;
            }
            List<Player> nearby=players();if(nearby.isEmpty()){absent+=2;return absent<400;}absent=0;
            if(tick%40==0)for(Player p:nearby)measure(p);
            phase=Math.max(phase,hp/maximum<.33?2:hp/maximum<.66?1:0);
            if(bar!=null){bar.setProgress(Math.clamp(hp/maximum,0,1));bar.setTitle(NAMES[species]+" | "+new String[]{"I - Waking Relic","II - Fractured Oath","III - Last Resonance"}[phase]);for(Player p:List.copyOf(bar.getPlayers()))if(!nearby.contains(p))bar.removePlayer(p);nearby.forEach(bar::addPlayer);}
            Player target=nearby.get(0);
            if(cast==null&&tick>=next){Location at=body.getLocation(),aim=target.getLocation();double plane=Math.abs(aim.getY()-home.getY())>3.5?aim.getY():home.getY();cast=EndAttack.plan(species,move++,phase,at.getX(),plane,at.getZ(),aim.getX(),aim.getZ());castStart=tick;rig.playOnce("windup");for(Player p:nearby)p.sendActionBar(Component.text(cast.name()));home.getWorld().playSound(at,"eventyr:mob."+IDS[species]+".windup",SoundCategory.HOSTILE,1,.8f);}
            if(cast!=null) {
                int elapsed=tick-castStart;
                for(EndAttack.Pulse pulse:cast.pulses()) {
                    if(elapsed>=pulse.at()-40&&elapsed<pulse.at()&&tick%6==0)draw(pulse.shape());
                    if(elapsed==pulse.at()) {
                        rig.playOnce("attack");draw(pulse.shape());
                        home.getWorld().playSound(body.getLocation(),species==5?Sound.BLOCK_BELL_RESONATE:Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE,1,.7f);
                        double amount=(species>=4?26:new double[]{14,18,16,15}[species])*pulse.multiplier()*(1+.08*Math.max(0,power.size()-1))*(1+.1*(tick/3600));
                        for(LivingEntity victim:Targets.near(body,home,44))if(MobModule.huntable(victim)&&pulse.shape().contains(victim.getX(),victim.getY(),victim.getZ())&&body.hasLineOfSight(victim))Damage.deal(body,victim,amount,DamageType.MOB_ATTACK);
                    }
                }
                int end=cast.pulses().getLast().at()+12;if(elapsed>=end){cast=null;next=tick+(species>=4?70-phase*12:80);}
            } else if(species<4&&tick%4==0) {
                Vector dir=target.getLocation().toVector().subtract(body.getLocation().toVector()).setY(0);
                if(dir.lengthSquared()>16){dir.normalize().multiply(.13);Location step=body.getLocation().add(dir);if(step.distanceSquared(home)<24*24&&step.getWorld().isChunkLoaded(step.getBlockX()>>4,step.getBlockZ()>>4)&&step.getBlock().isPassable()&&step.clone().add(0,-1,0).getBlock().getType().isSolid())body.teleport(step);}
            }
            if(tick%160==0)home.getWorld().playSound(body.getLocation(),"eventyr:mob."+IDS[species]+".ambient",SoundCategory.HOSTILE,.45f,.8f);
            return true;
        }
        boolean hit(UUID contributor, double amount) {
            contributors.add(contributor);
            if (amount >= hp && !reward()) return false;
            hp=Math.max(0,hp-amount);
            return true;
        }
        boolean reward() {
            if(paid)return true;
            if(practice||contributors.isEmpty()){paid=true;return true;}
            Map<String,Integer> drops=new LinkedHashMap<>(EndLoot.rewards(IDS[species]));
            if(species<4&&body.getPersistentDataContainer().has(Keys.key("elite")))drops.replaceAll((k,v)->v*2);
            if(!CrateModule.awardEnd(contributors,"end63:"+receipt,drops))return false;
            paid=true;
            for (UUID contributor : contributors) {
                Player owner = Bukkit.getPlayer(contributor);
                if (owner != null) dk.ondskabensherre.eventyr.gang.PetModule.reward(owner, "end:" + IDS[species]);
            }
            if(species>=4)dk.ondskabensherre.eventyr.weekly.WeeklyModule.encounter("guardians",contributors,receipt.toString(),IDS[species]);
            if(landmark!=null&&landmark.isLoaded())landmark.getPersistentDataContainer().set(EndTerrain.COOLDOWN,PersistentDataType.LONG,System.currentTimeMillis()+20*60_000);
            return true;
        }
        void draw(HydraShape s){var dust=new Particle.DustOptions(Color.fromRGB(EndRegions.COLORS[species==0||species==1?0:species==2||species==4?1:2]),1.2f);for(int i=0;i<16;i++)for(int side=0;side<2;side++){double[] p=s.point(i/15d,side);home.getWorld().spawnParticle(Particle.DUST,new Location(home.getWorld(),p[0],p[1],p[2]),1,0,0,0,0,dust);}}
        void clear(){if(bar!=null)bar.removeAll();if(species>=4)AudioModule.bossMusic(home,IDS[species],false);if(rig!=null)rig.remove();if(body!=null)body.remove();}
    }
}
