package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.Commands;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/** The outer-End journey: provinces, safe new terrain, guardians and an explicit route back to the Hydra. */
public final class EndOverhaul implements Module,Listener {
    private final EndTerrain terrain=new EndTerrain();private final EndEncounters encounters=new EndEncounters();private final EndDragon dragon=new EndDragon();
    private BukkitTask task;private int age;
    public boolean protectsBlast(Location at,double margin){return terrain.protectsBlast(at,margin);}
    @Override public void enable(){
        terrain.load();Bukkit.getPluginManager().registerEvents(terrain,Eventyr.get());Bukkit.getPluginManager().registerEvents(encounters,Eventyr.get());Bukkit.getPluginManager().registerEvents(dragon,Eventyr.get());
        for(World w:Bukkit.getWorlds())for(Entity e:w.getEntities())if(e.getPersistentDataContainer().has(EndEncounters.OWNED)||e.getPersistentDataContainer().has(Keys.key("end63_crystal")))e.remove();
        task=dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.end.EndOverhaul").runTaskTimer(Eventyr.get(),()->{terrain.tick();if(++age%2==0){encounters.tick();dragon.tick();}if(age%100==0)explore();},1,1);
        var root=Commands.literal("endjourney").executes(ctx->{if(ctx.getSource().getSender() instanceof Player p)guide(p);return 1;});
        root.then(Commands.literal("hydra").executes(ctx->{if(ctx.getSource().getSender() instanceof Player p)challenge(p);return 1;}));
        root.then(Commands.literal("nearest").executes(ctx->{if(ctx.getSource().getSender() instanceof Player p)nearest(p);return 1;}));
        var test=Commands.literal("test").requires(s->s.getSender().hasPermission("eventyr.admin"));
        for(int i=0;i<EndEncounters.IDS.length;i++){int species=i;test.then(Commands.literal(EndEncounters.IDS[i]).executes(ctx->{if(ctx.getSource().getExecutor() instanceof Player p)encounters.spawn(species,p.getLocation().add(0,0,6),true,null);return 1;}));}
        // Owner 2026-11-06: landmarks only appear in fresh chunks; let the owner summon the REAL guardian (full drops,
        // sigils) where he stands. Owner UUID only.
        var summon=Commands.literal("summon").requires(src->src.getSender() instanceof Player sp&&dk.ondskabensherre.eventyr.admin.OwnerControl.owner(sp));
        for(int i=4;i<EndEncounters.IDS.length;i++){int species=i;summon.then(Commands.literal(EndEncounters.IDS[i]).executes(ctx->{
            if(ctx.getSource().getSender() instanceof Player p){
                if(p.getWorld().getEnvironment()!=World.Environment.THE_END){p.sendMessage(Component.text("Stand in the End."));return 0;}
                boolean ok=encounters.spawn(species,p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(8)),false,null);
                p.sendMessage(Component.text(ok?EndEncounters.NAMES[species]+" awakens.":"Cannot summon here right now.",NamedTextColor.LIGHT_PURPLE));
            }return 1;}));}
        root.then(summon);
        root.then(test);root.then(Commands.literal("clear").requires(s->s.getSender().hasPermission("eventyr.admin")).executes(ctx->{encounters.clear();return 1;}));
        CommandHub.register(root,"The End journey, discovered landmarks and no-loot guardian practice");
    }
    @Override public void disable(){if(task!=null)task.cancel();terrain.clear();encounters.clear();dragon.clear();HandlerList.unregisterAll(terrain);HandlerList.unregisterAll(encounters);HandlerList.unregisterAll(dragon);}
    static void discover(Player p,String id){
        var key=Keys.key("end63_seen_"+id);if(p.getPersistentDataContainer().has(key))return;
        p.getPersistentDataContainer().set(key,PersistentDataType.BYTE,(byte)1);AdvancementModule.addUnique(p,"unique_discoveries",id);
        p.sendMessage(Component.text("Journal: "+id.replace('_',' ')+" [read]",NamedTextColor.LIGHT_PURPLE).clickEvent(ClickEvent.runCommand("/wiki secret:"+id)));
    }
    private void explore(){
        for(Player p:Bukkit.getOnlinePlayers())if(p.getWorld().getEnvironment()==World.Environment.THE_END&&EndRegions.outer(p.getLocation().getBlockX(),p.getLocation().getBlockZ())){
            int r=EndRegions.region(p.getLocation().getBlockX(),p.getLocation().getBlockZ());discover(p,EndRegions.IDS[r]);
            EndAmbience ambience=Eventyr.get().module(EndAmbience.class);
            if(!MobModule.huntable(p)||encounters.bossNear(p.getLocation())||ambience!=null&&ambience.quiet(p))continue;
            if(encounters.active.size()<6&&encounters.displays()<15&&p.getNearbyEntities(40,15,40).stream().noneMatch(e->e.getPersistentDataContainer().has(EndEncounters.OWNED))){
                Location at=p.getLocation().add(14,0,12);int x=at.getBlockX(),z=at.getBlockZ();
                if(at.getWorld().isChunkLoaded(x>>4,z>>4)&&at.getChunk().getPersistentDataContainer().has(EndTerrain.HEIGHT))continue;
                if(!at.getWorld().isChunkLoaded(x>>4,z>>4))continue;
                int y=at.getWorld().getHighestBlockYAt(x,z);at.setY(y+1);
                if(y>=45&&y<=105&&at.clone().add(0,-1,0).getBlock().getType()==Material.END_STONE&&at.getBlock().isPassable()&&at.clone().add(0,1,0).getBlock().isPassable())encounters.spawn(r==0?(age%200==0?0:1):r+1,at,false,null);
            }
        }
    }
    static boolean has(Player p,String id){for(var s:p.getInventory().getStorageContents())if(id.equals(ItemModule.idOf(s)))return true;return false;}
    private static void consume(Player p,String id){for(var s:p.getInventory().getStorageContents())if(id.equals(ItemModule.idOf(s))){s.setAmount(s.getAmount()-1);return;}}
    /** A repeat dragon kill may flow directly into Hydra only after the landmark seals have been earned. */
    public static boolean ready(World world){return world.getPlayers().stream().anyMatch(p->MobModule.huntable(p)&&p.getLocation().toVector().setY(0).lengthSquared()<160*160&&has(p,"keel_sigil")&&has(p,"hush_sigil"));}
    private void challenge(Player p){
        World w=p.getWorld();HydraModule hydra=HydraModule.get();
        if(w.getEnvironment()!=World.Environment.THE_END||w.getEnderDragonBattle()==null||!w.getEnderDragonBattle().hasBeenPreviouslyKilled()||!has(p,"keel_sigil")||!has(p,"hush_sigil")){
            p.sendMessage(Component.text("Defeat the Dragon, then bring a Keel Sigil and Hush Sigil to the main island shore. /endjourney",NamedTextColor.LIGHT_PURPLE));return;
        }
        double radius=p.getLocation().toVector().setY(0).lengthSquared();
        if(hydra==null||hydra.fights.containsKey(w.getUID())||w.getEnderDragonBattle().getEnderDragon()!=null||!MobModule.huntable(p)||radius>112*112||radius<40*40||!HydraFight.floor(p.getLocation())){
            p.sendMessage(Component.text("Stand on a clear main-island shore, with no Dragon or Hydra active."));return;
        }
        try{Location at=p.getLocation();at.setYaw((float)Math.toDegrees(Math.atan2(at.getX(),-at.getZ())));hydra.start(at,null,false);consume(p,"keel_sigil");consume(p,"hush_sigil");p.saveData();}catch(RuntimeException ex){p.sendMessage(Component.text("The shore is not safe for emergence. Your seals remain yours."));Eventyr.get().getLogger().warning("End Hydra invocation failed: "+ex);}
    }
    @EventHandler(priority=EventPriority.LOWEST,ignoreCancelled=true) public void altar(PlayerInteractEvent e){
        if(e.getHand()!=EquipmentSlot.HAND||!e.getAction().isRightClick()||Input.skip(e.getPlayer())||e.getClickedBlock()==null||e.getPlayer().getWorld().getEnvironment()!=World.Environment.THE_END)return;
        var block=e.getClickedBlock();Chunk chunk=block.getChunk();
        Integer r=chunk.getPersistentDataContainer().get(EndTerrain.SITE,PersistentDataType.INTEGER);Integer y=chunk.getPersistentDataContainer().get(EndTerrain.HEIGHT,PersistentDataType.INTEGER);
        if(r==null||y==null||block.getType()!=Material.LODESTONE||block.getX()!=(chunk.getX()<<4)+8||block.getZ()!=(chunk.getZ()<<4)+8||block.getY()!=y+1)return;
        e.setCancelled(true);Input.claim(e.getPlayer());discover(e.getPlayer(),new String[]{"tuning_garden","fallen_observatory","silent_nave"}[r]);
        if(chunk.getPersistentDataContainer().getOrDefault(EndTerrain.COOLDOWN,PersistentDataType.LONG,0L)>System.currentTimeMillis()){e.getPlayer().sendMessage(Component.text("The landmark is gathering starlight. Return in twenty minutes."));return;}
        Location at=block.getLocation().add(.5,0,5.5);
        if(r==0){
            // A four-note memory puzzle. Sequence rotates by world seed; a wrong note resets the attempt.
            e.getPlayer().openInventory(EndPuzzle.open(e.getPlayer(),block.getLocation()));
        }else if(!encounters.bossNear(at)&&!encounters.spawn(r==1?4:5,at,false,chunk))e.getPlayer().sendMessage(Component.text("The guardian is already awake elsewhere, or nearby effects fill the sky. Try again shortly."));
    }
    private void nearest(Player p){
        Chunk best=null;double distance=Double.MAX_VALUE;
        for(Chunk c:p.getWorld().getLoadedChunks())if(c.getPersistentDataContainer().has(EndTerrain.SITE)){
            double d=Math.hypot(c.getX()*16+8-p.getX(),c.getZ()*16+8-p.getZ());if(d<distance){distance=d;best=c;}}
        if(best==null){p.sendMessage(Component.text("No discovered landmark nearby. Explore fresh outer islands; use F3 to follow the 512-block province bands."));return;}
        int r=best.getPersistentDataContainer().get(EndTerrain.SITE,PersistentDataType.INTEGER);p.sendMessage(Component.text(new String[]{"Tuning Garden","Fallen Observatory","Silent Nave"}[r]+" waypoint: "+(best.getX()*16+8)+", "+best.getPersistentDataContainer().get(EndTerrain.HEIGHT,PersistentDataType.INTEGER)+", "+(best.getZ()*16+8)+" | "+(int)distance+"m",NamedTextColor.AQUA));
    }
    static void guide(Player p){
        p.sendMessage(Component.text("THE LAST SKY",NamedTextColor.LIGHT_PURPLE));
        p.sendMessage(Component.text("1. Break the Dragon's three star anchors and win its Covenant Scales. The exit and gateways open."));
        p.sendMessage(Component.text("2. Explore Glasswake Reef, the Sunken Firmament and Hush Cathedral. /endjourney nearest locates nearby discovered landmarks."));
        p.sendMessage(Component.text("3. Touch the landmark lodestones: solve the Tuning Garden; defeat the Keelwarden and Cantor for their sigils."));
        p.sendMessage(Component.text("4. Bring both sigils to a clear main-island shore. /endjourney hydra wakes the final boss. Its star fragments finish Horizon gear; its Titan Seal Shard points to the Pantheon."));
        discover(p,"end_journey");
    }
}
