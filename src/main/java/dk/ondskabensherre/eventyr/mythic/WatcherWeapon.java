package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Input;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import java.util.*;

/** A full independent relic moveset. Shared Cine damage budgets keep every multi-hit cast bounded in PvP. */
final class WatcherWeapon implements Listener {
    private record Combo(int step,int at){}
    private final Map<UUID,Combo> combos=new HashMap<>();
    private final Map<UUID,Aura> auras=new HashMap<>();
    private record Hesitation(long until,long next){}
    private final Map<UUID,Hesitation> hesitation=new HashMap<>();
    private static final class Aura {
        final Player p; final boolean silent; final WatcherBody body; final Set<UUID> hidden=new HashSet<>();
        Aura(Player p){this.p=p;var key=Keys.key("watcher_silent_before");
            silent=p.getPersistentDataContainer().has(key)?p.getPersistentDataContainer().get(key,PersistentDataType.BYTE)==1:p.isSilent();
            p.getPersistentDataContainer().set(key,PersistentDataType.BYTE,(byte)(silent?1:0));
            body=new WatcherBody(p,p.getLocation(),.56f);body.show(p,false);p.setSilent(true);}
        void close(){for(UUID id:hidden){Player viewer=Bukkit.getPlayer(id);if(viewer!=null)viewer.showEntity(Eventyr.get(),p);}body.close();p.setSilent(silent);p.getPersistentDataContainer().remove(Keys.key("watcher_silent_before"));}
    }
    void enable(){
        AbilityModule a=AbilityModule.get();
        a.register("watcher_combo",this::combo);
        a.registerSignature("watcher_rake",c->cast(c,false));
        a.register("watcher_step",this::step);
        a.register("watcher_eclipse",c->cast(c,true));
    }
    void disable(){auras.values().forEach(Aura::close);auras.clear();combos.clear();hesitation.clear();}
    void depart(Player p){Aura aura=auras.remove(p.getUniqueId());if(aura!=null)aura.close();
        else {var key=Keys.key("watcher_silent_before");Byte old=p.getPersistentDataContainer().get(key,PersistentDataType.BYTE);
            if(old!=null){p.setSilent(old==1);p.getPersistentDataContainer().remove(key);}}
        combos.remove(p.getUniqueId());}
    private boolean permitted(AbilityContext c){return c.player()!=null && WatcherRewards.valid(c.player(),c.item())
            && WatcherRewards.BLADE.equals(ItemModule.idOf(c.player().getInventory().getItemInMainHand()))
            && !MythicControl.disabled(c.player());}
    private void charge(Player p,int n){var key=Keys.key("nightclaw_charge");int old=p.getPersistentDataContainer().getOrDefault(key,PersistentDataType.INTEGER,0);
        p.getPersistentDataContainer().set(key,PersistentDataType.INTEGER,Math.min(100,old+n));}
    private boolean combo(AbilityContext c){
        if(!permitted(c) || c.target()==null || !Targets.canHit(c.player(),c.target()))return false;
        Player p=c.player();Combo before=combos.get(p.getUniqueId());int now=Bukkit.getCurrentTick();
        int step=before==null || now-before.at>45?0:(before.step+1)%3;
        combos.put(p.getUniqueId(),new Combo(step,now));charge(p,4);
        Cine.Cast cast=new Cine.Cast(p,false);cast.hit(c.target(),step==2?18:7);
        Location at=c.target().getLocation().add(0,1,0);MFx.dust(at,0x252A36,1.4f,12,.4);
        MFx.sound(at,Sound.ENTITY_PLAYER_ATTACK_SWEEP,.35f,step==2?.6f:.8f);
        if(step==2)Cine.shock(cast,at,2,Material.BLACK_CONCRETE,0x8798AE,6);
        return true;
    }
    private boolean cast(AbilityContext ctx,boolean ultimate){
        if(!permitted(ctx))return false;Player p=ctx.player();
        var chargeKey=Keys.key("nightclaw_charge");var until=Keys.key("nightclaw_eclipse_until");
        if(ultimate && (p.getPersistentDataContainer().getOrDefault(chargeKey,PersistentDataType.INTEGER,0)<100
                || p.getPersistentDataContainer().getOrDefault(until,PersistentDataType.LONG,0L)>System.currentTimeMillis())){
            p.sendActionBar(Component.text("Night Without End needs 100 gaze and a rested blade.",NamedTextColor.GRAY));return false;
        }
        if(ultimate){p.getPersistentDataContainer().set(chargeKey,PersistentDataType.INTEGER,0);p.getPersistentDataContainer().set(until,PersistentDataType.LONG,System.currentTimeMillis()+120000);}
        else charge(p,8);
        Cine.Cast cast=new Cine.Cast(p,ultimate);Location origin=p.getLocation().clone();
        int windup=ultimate?40:18;double radius=ultimate?10:5;
        Runnable sky=ultimate?MythicSky.open(cast,origin,16,100,18000):()->{};
        MFx.start(p,new MFx.Effect(){
            @Override public boolean tick(int age){
                if(age<windup){if(age%3==0)MFx.ring(origin.clone().add(0,.2,0),radius*(age+1)/windup,28,l->MFx.dust(l,0x8093A8,.9f,1,0));
                    if(age%10==0)MFx.sound(origin,Sound.BLOCK_SCULK_SENSOR_CLICKING,.5f,.5f+age/(float)windup);return true;}
                int t=age-windup;
                if(t==0){Cine.impact(cast,origin.clone().add(0,.8,0),radius,0x65778F,org.bukkit.Particle.LARGE_SMOKE,Material.BLACK_CONCRETE,ultimate?10:4,
                        Sound.ENTITY_WARDEN_ATTACK_IMPACT,.5f,Sound.ENTITY_ENDERMAN_TELEPORT,.5f,Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE,.5f);}
                if(t%10==0 && (ultimate?t<=40:t==0)){
                    for(LivingEntity e:Targets.near(p,origin,radius))if(p.hasLineOfSight(e))cast.hit(e,ultimate?80:95);
                    MFx.ring(origin.clone().add(0,.5+t*.025,0),radius,40,l->MFx.dust(l,0x202633,1.8f,1,.1));
                }
                return t<(ultimate?45:12);
            }
            @Override public void end(){sky.run();}
        });return true;
    }
    private boolean step(AbilityContext c){
        if(!permitted(c))return false;Player p=c.player();LivingEntity target=Targets.looking(p,20);
        if(target==null || !p.hasLineOfSight(target))return false;
        return fogStep(p,target,false);
    }
    private boolean fogStep(Player p,LivingEntity target,boolean artifact){
        if(MythicControl.disabled(p) || DuelArena.owns(p.getLocation()) || dk.ondskabensherre.eventyr.colosseum.ColosseumModule.inRun(p))return false;
        Vector direction=target.getLocation().getDirection().setY(0);if(direction.lengthSquared()<.01)direction=new Vector(0,0,1);
        Location destination=WatcherModule.instance.floor(target.getLocation().subtract(direction.normalize().multiply(2.5)),2);
        if(destination==null || !Targets.canHit(p,target))return false;
        destination.setDirection(target.getLocation().toVector().subtract(destination.toVector()));
        Location from=p.getLocation();
        // Ordinary teleport hooks enforce ring/duel/region guards. A redirected teleport is never treated as an attack.
        if(!p.teleport(destination) || p.getWorld()!=destination.getWorld() || p.getLocation().distanceSquared(destination)>1)return false;
        MFx.dust(from,0x202633,1.8f,24,.6);MFx.dust(p.getLocation(),0x202633,1.8f,24,.6);
        MFx.sound(from,Sound.ENTITY_ENDERMAN_TELEPORT,.2f,.5f);
        if(!artifact)new Cine.Cast(p,false).hit(target,42);
        return true;
    }
    static boolean wearing(Player p){return ArtifactModule.worn(p).stream().anyMatch(s->WatcherRewards.VEIL.equals(ItemModule.idOf(s)) && WatcherRewards.valid(p,s));}
    void tick(){
        if(Bukkit.getCurrentTick()%100==0)hesitation.entrySet().removeIf(e->e.getValue().next<Bukkit.getCurrentTick());
        for(Player p:Bukkit.getOnlinePlayers()){
            var held=p.getInventory().getItemInMainHand();
            if(WatcherRewards.BLADE.equals(ItemModule.idOf(held)) && WatcherRewards.valid(p,held) && Bukkit.getCurrentTick()%20==0
                    && !WatcherModule.hidesHud(p))p.sendActionBar(Component.text("Nightclaw · gaze "+p.getPersistentDataContainer().getOrDefault(Keys.key("nightclaw_charge"),PersistentDataType.INTEGER,0)+"/100 · F: Night Without End",NamedTextColor.GRAY));
            if(p.isDead() || !wearing(p)){depart(p);continue;}
            Aura aura=auras.get(p.getUniqueId());
            if(aura==null){aura=new Aura(p);auras.put(p.getUniqueId(),aura);}
            aura.body.move(p.getLocation());
            Location at=p.getLocation();boolean night=WatcherRules.night(p.getWorld().getTime());
            p.getWorld().spawnParticle(Particle.DUST,at.clone().add(0,1,0),8,.3,.7,.3,0,MFx.dust(0x161B26,1.4f));
            if(night)MFx.ring(at.clone().add(0,.2,0),1.4,12,l->l.getWorld().spawnParticle(Particle.LARGE_SMOKE,l,1,0,.12,0,.005));
            for(Player viewer:Bukkit.getOnlinePlayers()){
                if(viewer.equals(p))continue;
                boolean far=viewer.getWorld().equals(p.getWorld()) && viewer.getLocation().distanceSquared(at)>24*24
                        && viewer.getLocation().distanceSquared(at)<80*80;
                if(far && (viewer.canSee(p) || aura.hidden.contains(viewer.getUniqueId()))){
                    viewer.hideEntity(Eventyr.get(),p);aura.hidden.add(viewer.getUniqueId());aura.body.show(viewer,true);
                }else{aura.body.show(viewer,false);if(aura.hidden.remove(viewer.getUniqueId()))viewer.showEntity(Eventyr.get(),p);}
            }
        }
    }
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true)
    public void active(PlayerSwapHandItemsEvent e){
        // Owner 2026-11-06: "not sneak f" - plain F (swap hands) while wearing the Veil, unless the held item or a vehicle
        // already uses F. Players can rebind "Swap Item With Offhand" to G in Minecraft's controls to use G.
        Player p=e.getPlayer();if(!wearing(p) || Input.skip(p) || p.isInsideVehicle())return;
        String held=ItemModule.idOf(p.getInventory().getItemInMainHand());
        var hd=held==null?null:Eventyr.get().content().items.get(held);
        if(hd!=null && (hd.isMythic() || "immortal".equals(hd.rarity)) && !p.isSneaking())return;
        e.setCancelled(true);Input.claim(p);var key=Keys.key("watcher_fog_step_until");
        long left=p.getPersistentDataContainer().getOrDefault(key,PersistentDataType.LONG,0L)-System.currentTimeMillis();
        if(left>0){p.sendActionBar(net.kyori.adventure.text.Component.text("Veil resting: "+(left/1000+1)+"s",net.kyori.adventure.text.format.NamedTextColor.GRAY));return;}
        LivingEntity target=Targets.looking(p,24);
        if(target==null || !p.hasLineOfSight(target)){p.sendActionBar(net.kyori.adventure.text.Component.text("Veil: look at a creature within 24 blocks",net.kyori.adventure.text.format.NamedTextColor.GRAY));return;}
        // Forty-five seconds, persisted across relogs; no damage, stun, invulnerability or forced movement of the target.
        if(!fogStep(p,target,true))return;
        p.getPersistentDataContainer().set(key,PersistentDataType.LONG,System.currentTimeMillis()+45000);
        World world=p.getWorld();
        MFx.start(p,age->{if(age>80 || p.getWorld()!=world)return false;
            if(age%10==0)for(Player near:world.getPlayers())if(!near.equals(p) && p.canSee(near) && near.getGameMode()!=GameMode.SPECTATOR
                    && near.getLocation().distanceSquared(p.getLocation())<24*24)
                p.spawnParticle(Particle.END_ROD,near.getLocation().add(0,1.7,0),2,.15,.2,.15,0);
            return true;});
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void hesitate(EntityTargetLivingEntityEvent e){
        if(!(e.getTarget() instanceof Player p) || !wearing(p) || !(e.getEntity() instanceof Mob mob)
                || mob.getScoreboardTags().contains(WatcherBody.TAG) || mob.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS)
                || mob.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY))return;
        if(mob.getLocation().distanceSquared(p.getLocation())>64)return;
        long now=Bukkit.getCurrentTick();Hesitation h=hesitation.get(mob.getUniqueId());
        if(h==null || h.next<now){h=new Hesitation(now+15,now+200);hesitation.put(mob.getUniqueId(),h);}
        if(now<h.until)e.setCancelled(true); // 0.75 s hesitation, followed by at least nine seconds of normal aggression
    }
}
