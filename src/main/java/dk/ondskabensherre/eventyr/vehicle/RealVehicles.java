package dk.ondskabensherre.eventyr.vehicle;

import com.google.gson.*;
import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.minigame.MinigameModule;
import dk.ondskabensherre.eventyr.util.Travel;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.entity.TeleportFlag;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.*;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Five recallable machines. Only ownership is durable: no occupied entities survive quit, unload or reload. */
final class RealVehicles implements Listener {
    private static final Set<String> KINDS=Set.of("helicopter","speedboat","submarine","balloon","motorbike");
    private static final NamespacedKey EXCLUSIVE=Keys.key("eshop_exclusive"),BOUND=Keys.key("machine95_owner");
    private static final String TAG="eventyr_machine95";
    private final Map<UUID,Set<String>> owners=new HashMap<>();
    private final Map<UUID,Machine> active=new HashMap<>();
    private final Map<UUID,Long> cooldown=new HashMap<>(),combat=new HashMap<>();
    private Path file;private boolean writable=true;
    private org.bukkit.scheduler.BukkitTask task;
    private record Part(String model,float x,float y,float z,String motion){}
    void enable(){
        file=Eventyr.get().getDataPath().resolve("machine95-ownership.json");
        try{if(Files.exists(file))for(var e:JsonParser.parseString(Files.readString(file)).getAsJsonObject().entrySet()){
            Set<String> kinds=new HashSet<>();for(var k:e.getValue().getAsJsonArray()){if(!KINDS.contains(k.getAsString()))throw new IllegalArgumentException("kind");kinds.add(k.getAsString());}owners.put(UUID.fromString(e.getKey()),kinds);
        }}catch(Exception e){writable=false;Eventyr.get().getLogger().severe("Vehicle ownership unavailable: "+e);}
        for(World w:Bukkit.getWorlds())for(Entity e:w.getEntities())if(e.getScoreboardTags().contains(TAG))e.remove();
        Bukkit.getPluginManager().registerEvents(this,Eventyr.get());
        for(String k:KINDS)CommandHub.register(Commands.literal(k)
            .then(Commands.literal("recall").executes(c->{if(c.getSource().getSender() instanceof Player p)recall(p,k,false);return 1;}))
            .then(Commands.literal("dismiss").executes(c->{if(c.getSource().getSender() instanceof Player p)dismiss(p);return 1;})),"Recall/store your "+k);
        task=Perf.scheduler("dk.ondskabensherre.eventyr.vehicle.RealVehicles").runTaskTimer(Eventyr.get(),()->{
            for(Machine m:new ArrayList<>(active.values()))try{if(!m.tick())remove(m);}catch(RuntimeException e){Eventyr.get().getLogger().warning("Machine safely stopped: "+e);remove(m);}
        },1,1);
    }
    void disable(){if(task!=null)task.cancel();for(Machine m:new ArrayList<>(active.values()))remove(m);HandlerList.unregisterAll(this);owners.clear();combat.clear();cooldown.clear();}
    private boolean save(){
        if(!writable)return false;
        try{Files.createDirectories(file.getParent());Path tmp=file.resolveSibling(file.getFileName()+".tmp");byte[] bytes=new Gson().toJson(owners).getBytes(StandardCharsets.UTF_8);
            try(var channel=FileChannel.open(tmp,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE)){ByteBuffer data=ByteBuffer.wrap(bytes);while(data.hasRemaining())channel.write(data);channel.force(true);}
            try{Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}catch(AtomicMoveNotSupportedException e){Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);}return true;
        }catch(Exception e){writable=false;Eventyr.get().getLogger().severe("Vehicle ownership save failed: "+e);return false;}
    }
    private static boolean banned(Location at){return at==null||at.getWorld()==null||at.getWorld().getName().equals("eventyr_duels")
            ||dk.ondskabensherre.eventyr.testing.PracticeRules.owns(at)||ColosseumModule.protects(at);}
    private boolean fighting(Player p){return combat.getOrDefault(p.getUniqueId(),0L)>System.currentTimeMillis();}
    private static String kind(ItemStack s){return s==null?null:s.getPersistentDataContainer().get(EXCLUSIVE,PersistentDataType.STRING);}
    @EventHandler(priority=EventPriority.LOWEST)
    public void key(PlayerInteractEvent e){
        if(e.getHand()!=EquipmentSlot.HAND||!e.getAction().isRightClick())return;
        String k=kind(e.getItem());if(!KINDS.contains(k==null?"":k))return;e.setCancelled(true);
        Player p=e.getPlayer();if(dk.ondskabensherre.eventyr.util.Input.skip(p))return;dk.ondskabensherre.eventyr.util.Input.claim(p);
        ItemStack key=e.getItem();String bound=key.getPersistentDataContainer().get(BOUND,PersistentDataType.STRING);
        if(bound!=null&&!bound.equals(p.getUniqueId().toString())){VFx.tell(p,"This key belongs to another owner.",0xFFAA66);return;}
        if(p.isSneaking()){dismiss(p);return;}
        recall(p,k,true);
        if(owners.getOrDefault(p.getUniqueId(),Set.of()).contains(k)){
            key.editPersistentDataContainer(c->c.set(BOUND,PersistentDataType.STRING,p.getUniqueId().toString()));
            p.getInventory().setItemInMainHand(key);p.saveData();
        }
    }
    private boolean recall(Player p,String k,boolean unlock){
        if(!writable||!p.isOnline()||p.isDead()||p.isInsideVehicle()||MinigameModule.inventoryProtected(p)||banned(p.getLocation())||fighting(p)){
            VFx.tell(p,"Recall needs an open, unrestricted area, no combat for 10 seconds and no current vehicle.",0xFFAA66);return false;}
        if(cooldown.getOrDefault(p.getUniqueId(),0L)>System.currentTimeMillis()){VFx.bar(p,"Recall cooldown: 5 seconds",0xFFAA66);return false;}
        if(!unlock&&!owners.getOrDefault(p.getUniqueId(),Set.of()).contains(k)&&p.getPersistentDataContainer().getOrDefault(Keys.key("machine95_owned_"+k),PersistentDataType.BYTE,(byte)0)!=1){VFx.tell(p,"Claim your /eshop key first.",0xFFAA66);return false;}
        Machine old=active.get(p.getUniqueId());if(old!=null&&!old.riders().isEmpty()){VFx.tell(p,"All riders must leave before recall.",0xFFAA66);return false;}
        Location spot=findSpawn(p,k);if(spot==null){VFx.tell(p,k.equals("submarine")?"Find a deep, open pool of water.":k.equals("speedboat")?"Find open water with clear space above it.":"Find an open area with room for the entire machine.",0xFFAA66);return false;}
        boolean added=owners.computeIfAbsent(p.getUniqueId(),u->new HashSet<>()).add(k);
        if(added&&!save()){owners.get(p.getUniqueId()).remove(k);return false;}
        if(old!=null)remove(old);
        Machine machine=new Machine(p,k,spot);
        try{machine.spawn();active.put(p.getUniqueId(),machine);}catch(RuntimeException e){machine.remove();VFx.tell(p,"Could not summon the model; ownership is saved.",0xFFAA66);return false;}
        cooldown.put(p.getUniqueId(),System.currentTimeMillis()+5000);
        VFx.tell(p,"Right-click to board. W/S throttle, look to steer. "+switch(k){case "helicopter"->"Jump climbs, S descends; hover with no input.";case "submarine"->"Look down/up + W to dive/surface; jump rises. Sprint: sonar (5s).";case "balloon"->"Jump: burner; S: vent. Four seats, owner pilots.";case "motorbike"->"Sprint: drift; jump: wheelie; S: brake.";default->"Sprint: hard turns; W: plane; S: brake.";}+" Sneak exits; /"+k+" dismiss stores it.",0x92DEFF);
        return true;
    }
    private void dismiss(Player p){Machine m=active.get(p.getUniqueId());if(m==null)return;if(fighting(p)||!m.riders().isEmpty()){VFx.tell(p,"Leave combat and have every rider dismount first.",0xFFAA66);return;}remove(m);}
    private Location findSpawn(Player p,String k){
        World w=p.getWorld();
        for(int radius=4;radius<=10;radius+=2)for(int angle=0;angle<8;angle++){
            Location at=p.getLocation().add(Math.sin(angle*Math.PI/4)*radius,0,Math.cos(angle*Math.PI/4)*radius);
            if(!w.isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))continue;
            at.setYaw(p.getYaw());at.setPitch(0);
            for(int dy=4;dy>=-6;dy--){Location c=at.clone().add(0,dy,0);c.setY(Math.floor(c.getY())+.05);
                if(k.equals("speedboat")){
                    if(!water(c.clone().add(0,-.2,0))||water(c))continue;
                }else if(k.equals("submarine")){if(!water(c)||!water(c.clone().add(0,2,0)))continue;}
                else if(k.equals("motorbike")&&!support(c))continue;
                if(clear(c,k,c.getYaw()))return c;
            }
        }return null;
    }
    private static boolean loaded(Location at){World w=at.getWorld();return at.getY()>w.getMinHeight()+1&&at.getY()<w.getMaxHeight()-1&&w.isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4)&&w.getWorldBorder().isInside(at);}
    private static boolean water(Location at){return loaded(at)&&at.getBlock().getType()==Material.WATER;}
    private static boolean support(Location at){Location below=at.clone().add(0,-.12,0);return loaded(below)&&below.getBlock().isSolid();}
    private static double width(String k){return switch(k){case "helicopter"->1.25;case "speedboat"->1.25;case "submarine"->1.35;case "balloon"->2.65;default->.55;};}
    private static double length(String k){return switch(k){case "helicopter"->4;case "speedboat"->2.7;case "submarine"->3.25;case "balloon"->2.65;default->1.45;};}
    private static double height(String k){return switch(k){case "helicopter"->3.2;case "submarine"->3.6;case "balloon"->8.1;default->2.65;};}
    /** Every swept hull sample is in a loaded chunk and within the border. Air craft never enter liquids. */
    static boolean clear(Location at,String k,float yaw){
        if(banned(at)||!loaded(at))return false;double wx=width(k),lz=length(k),hy=height(k);
        int nx=(int)Math.ceil(wx*2/.7),nz=(int)Math.ceil(lz*2/.7),ny=(int)Math.ceil(hy/.7);
        for(int ix=0;ix<=nx;ix++)for(int iz=0;iz<=nz;iz++)for(int iy=0;iy<=ny;iy++){
            double y=.12+hy*iy/ny;double x=-wx+2*wx*ix/nx,z=-lz+2*lz*iz/nz;
            // Basket clearance is narrower than the high balloon envelope.
            if(k.equals("balloon")&&y<3&&(Math.abs(x)>1.1||Math.abs(z)>1.1))continue;
            Location sample=offset(at,yaw,x,y,z);if(!loaded(sample)||banned(sample))return false;
            var b=sample.getBlock();if(!b.isPassable())return false;
            if(k.equals("submarine")){if(y<1.8&&b.getType()!=Material.WATER)return false;}
            else if(b.isLiquid())return false;
        }
        if(k.equals("helicopter"))for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            Location rotor=offset(at,yaw,x,3.35,z);if(!loaded(rotor)||!rotor.getBlock().isPassable()||rotor.getBlock().isLiquid()||banned(rotor))return false;
        }
        if(k.equals("speedboat"))for(double x:new double[]{-1,0,1})for(double z:new double[]{-2,0,2})if(!water(offset(at,yaw,x,-.25,z)))return false;
        return true;
    }
    private static Location offset(Location at,float yaw,double x,double y,double z){return at.clone().add(new Vector(x,y,z).rotateAroundY(Math.toRadians(-yaw)));}
    private Machine of(Entity e){if(e==null)return null;for(Machine m:active.values())if(m.entities.contains(e))return m;return null;}
    @EventHandler(priority=EventPriority.LOWEST,ignoreCancelled=true)
    public void board(PlayerInteractEntityEvent e){Machine m=of(e.getRightClicked());if(m==null||e.getHand()!=EquipmentSlot.HAND)return;e.setCancelled(true);Player p=e.getPlayer();
        if(p.isInsideVehicle()||p.isDead()||banned(p.getLocation())||fighting(p)||MinigameModule.inventoryProtected(p)||p.getLocation().distanceSquared(m.at)>64)return;
        if(p.equals(m.owner)){m.seats[0].addPassenger(p);return;}
        // The balloon is a four-person sightseeing craft: three guest seats, never guest control.
        if(!m.kind.equals("balloon")&&!dk.ondskabensherre.eventyr.util.Targets.teammates(p,m.owner)){VFx.bar(p,"Only the owner's teammates may ride this machine.",0xFFAA66);return;}
        for(int i=1;i<m.seats.length;i++)if(m.seats[i].getPassengers().isEmpty()){m.seats[i].addPassenger(p);return;}
        VFx.bar(p,"All seats occupied.",0xFFAA66);
    }
    @EventHandler(priority=EventPriority.LOWEST)public void attack(PrePlayerAttackEntityEvent e){if(of(e.getAttacked())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)public void damage(EntityDamageEvent e){if(of(e.getEntity())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void combat(EntityDamageEvent e){if(e.getEntity() instanceof Player p)combat.put(p.getUniqueId(),System.currentTimeMillis()+10000);if(e.getDamageSource().getCausingEntity() instanceof Player p)combat.put(p.getUniqueId(),System.currentTimeMillis()+10000);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void dismount(EntityDismountEvent e){Machine m=of(e.getDismounted());if(m!=null&&e.getEntity() instanceof Player p){Travel.guardFall(p);VFx.later(1,()->m.exit(p));}}
    @EventHandler public void quit(PlayerQuitEvent e){leave(e.getPlayer());combat.remove(e.getPlayer().getUniqueId());cooldown.remove(e.getPlayer().getUniqueId());}
    @EventHandler public void death(PlayerDeathEvent e){leave(e.getEntity());}
    private void leave(Player p){Machine own=active.get(p.getUniqueId());if(own!=null)remove(own);else {Machine riding=of(p.getVehicle());if(riding!=null){p.leaveVehicle();riding.exit(p);}}}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void teleport(PlayerTeleportEvent e){
        if(e.getFrom().getWorld().equals(e.getTo().getWorld())&&e.getFrom().distanceSquared(e.getTo())<=16)return;
        Machine m=active.get(e.getPlayer().getUniqueId());if(m!=null)remove(m);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void chunk(ChunkUnloadEvent e){for(Machine m:new ArrayList<>(active.values()))if(m.entities.stream().anyMatch(x->x.getWorld().equals(e.getWorld())&&(x.getLocation().getBlockX()>>4)==e.getChunk().getX()&&(x.getLocation().getBlockZ()>>4)==e.getChunk().getZ()))remove(m);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)public void world(WorldUnloadEvent e){for(Machine m:new ArrayList<>(active.values()))if(m.at.getWorld().equals(e.getWorld()))remove(m);}
    @EventHandler public void loaded(EntitiesLoadEvent e){for(Entity entity:e.getEntities())if(entity.getScoreboardTags().contains(TAG)&&of(entity)==null)entity.remove();}
    private void remove(Machine m){active.remove(m.owner.getUniqueId(),m);m.remove();}

    private final class Machine {
        final Player owner;final String kind;final List<Entity> entities=new ArrayList<>();final List<Part> rig=new ArrayList<>();final List<ItemDisplay> displays=new ArrayList<>();
        ItemDisplay[] seats;Interaction box;Location at;float yaw,roll,pitch;double throttle,speed,vy,angle,rpm=.2,heat=.48;int age,empty,sonar;boolean removing;
        Vector velocity=new Vector();final Map<UUID,Vector> observerPositions=new HashMap<>();boolean rotorBlur;
        Machine(Player p,String k,Location a){owner=p;kind=k;at=a;yaw=p.getYaw();}
        void part(String model,float x,float y,float z,String motion){rig.add(new Part(model,x,y,z,motion));}
        void spawn(){
            part(kind+"_body",0,0,0,"");
            switch(kind){
                case "helicopter"->{part("helicopter_rotor",0,3.4f,0,"rotor");part("helicopter_tail",.18f,1.9f,-3.6f,"tail");}
                case "speedboat"->{part("speedboat_prop",0,.05f,-2.55f,"prop");part("speedboat_rudder",0,.15f,-2.3f,"rudder");}
                case "submarine"->{part("submarine_prop",0,1.2f,-3.25f,"prop");part("submarine_fins",0,1.2f,-2.5f,"fins");}
                case "balloon"->part("balloon_envelope",0,5.2f,0,"sway");
                case "motorbike"->{part("motorbike_wheel",0,.47f,1.02f,"frontwheel");part("motorbike_wheel",0,.47f,-1.03f,"wheel");part("motorbike_fork",0,0,0,"fork");}
            }
            for(Part p:rig){ItemDisplay d=VFx.itemDisplay(at,"machine95_"+p.model,"machine95:"+owner.getUniqueId());mark(d);d.setTeleportDuration(1);d.setInterpolationDuration(2);d.setViewRange(2.5f);displays.add(d);}
            seats=new ItemDisplay[kind.equals("balloon")?4:kind.equals("motorbike")?1:2];
            for(int i=0;i<seats.length;i++){seats[i]=mark(VFx.itemDisplay(at,null,"machine95:"+owner.getUniqueId()));seats[i].setTeleportDuration(1);}
            box=mark(VFx.temp(at.getWorld().spawn(at,Interaction.class,e->{e.setInteractionWidth(kind.equals("motorbike")?1.5f:2.6f);e.setInteractionHeight(2.5f);e.setResponsive(true);e.setPersistent(false);}),"machine95:"+owner.getUniqueId()));place();
        }
        <T extends Entity>T mark(T e){e.addScoreboardTag(TAG);entities.add(e);return e;}
        List<Player> riders(){List<Player> out=new ArrayList<>();if(seats!=null)for(var seat:seats)if(seat!=null)for(Entity e:seat.getPassengers())if(e instanceof Player p)out.add(p);return out;}
        boolean tick(){
            age++;if(!owner.isOnline()||owner.isDead()||!owner.getWorld().equals(at.getWorld())||banned(owner.getLocation())||entities.stream().anyMatch(e->!e.isValid()))return false;
            for(Player p:riders())if(!p.isOnline()||p.isDead()||banned(p.getLocation())||MinigameModule.inventoryProtected(p))return false;
            boolean pilot=seats[0].getPassengers().contains(owner);if(riders().isEmpty()){if(++empty>600)return false;}else empty=0;
            var in=owner.getCurrentInput();double turn=pilot?VFx.wrap(owner.getYaw()-yaw):0;
            double maxTurn=kind.equals("submarine")?.65:kind.equals("balloon")?.6:kind.equals("motorbike")?4:2.6;
            double turning=pilot?Math.clamp(turn*.06,-maxTurn,maxTurn):0;
            float nextYaw=yaw+(float)turning;if(clear(at,kind,nextYaw))yaw=nextYaw;
            throttle=Math.clamp(throttle+(pilot&&in.isForward()?.018:0)-(pilot&&in.isBackward()?.04:0),0,1);
            if(!pilot)throttle*=.93;
            double top=switch(kind){case "helicopter"->.5;case "speedboat"->.85;case "submarine"->.19;case "balloon"->.09;default->.8;};
            if(kind.equals("motorbike")&&pilot&&!in.isForward())throttle*=.94;
            speed+=(throttle*top-speed)*(kind.equals("submarine")?.025:.065);
            float targetRoll=(float)(-turning*Math.min(1,speed/.2)*(kind.equals("motorbike")?8:kind.equals("speedboat")?5:7));
            roll+=(targetRoll-roll)*.13f;
            double y=0;
            if(kind.equals("helicopter")){
                double lift=pilot?(in.isJump()?.18:in.isBackward()?-.15:0):-.035;
                vy+=(lift-vy)*.09;y=vy;pitch+=(throttle*8-pitch)*.08;
            }else if(kind.equals("submarine")){
                double dive=pilot?(in.isJump()?.1:-Math.sin(Math.toRadians(owner.getPitch()))*throttle*.1):0;
                vy+=(dive-vy)*.035;y=vy;pitch+=((pilot?owner.getPitch()*.18:0)-pitch)*.035;
                for(Player p:riders()){p.setRemainingAir(p.getMaximumAir());p.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING,60,0,true,false,false));}
                if(pilot&&in.isSprint()&&age>=sonar){sonar=age+100;ping();}
            }else if(kind.equals("balloon")){
                heat=Math.clamp(heat+(pilot&&in.isJump()?.004:-.00065)-(pilot&&in.isBackward()?.004:0),0,1);
                vy+=((heat-.48)*.24-vy)*.025;y=vy;pitch=(float)Math.sin(age*.012)*1.2f;
                if(pilot&&in.isJump()&&age%4==0)at.getWorld().spawnParticle(Particle.FLAME,offset(at,yaw,0,2.15,0),5,.12,.28,.12,.025);
            }else if(kind.equals("speedboat"))pitch+=(Math.max(0,speed-.18)*-8-pitch)*.1;
            else {pitch+=((pilot&&in.isJump()&&speed>.22?-24:0)-pitch)*.1;}
            Vector forward=new Location(at.getWorld(),0,0,0,yaw,0).getDirection().multiply(speed);
            double grip=kind.equals("motorbike")&&pilot&&in.isSprint()?.09:kind.equals("submarine")?.04:.27;
            velocity.add(forward.clone().subtract(velocity).multiply(grip));velocity.setY(y);
            Location next=at.clone().add(velocity);
            if(kind.equals("motorbike")){
                // Step up only when a solid step exists; otherwise settle down onto support under the wheels.
                if(!clear(next,kind,yaw)&&support(offset(next,yaw,0,1,1.3))&&clear(next.clone().add(0,1,0),kind,yaw)){
                    boolean rise=true;for(int n=1;n<=5;n++)if(!clear(at.clone().add(0,n*.2,0),kind,yaw)){rise=false;break;}
                    if(rise){at.add(0,1,0);next.add(0,1,0);}
                }
                if(!support(next)){Location down=next.clone().add(0,-Math.min(.25,Math.max(.05,Math.abs(vy)+.04)),0);vy-=.04;if(clear(down,kind,yaw))next=down;else vy=0;}else vy=0;
            }
            Vector step=next.toVector().subtract(at.toVector());boolean move=true;int samples=Math.max(1,(int)Math.ceil(step.length()/.2));
            for(int n=1;n<=samples;n++)if(!clear(at.clone().add(step.clone().multiply(n/(double)samples)),kind,yaw)){move=false;break;}
            if(move)at=next;else {velocity.multiply(.2);speed*=.4;throttle*=.7;vy=0;}
            if(kind.equals("motorbike")&&!support(at))roll*=.9;
            rpm+=((kind.equals("balloon")?(pilot&&in.isJump()?1:.05):.22+throttle*.78)-rpm)*.08;
            angle+=kind.equals("motorbike")?speed/.47:(.18+rpm*.8);
            place();effects(pilot,in.isJump());if(age%8==0)sound(pilot,pilot&&in.isJump());
            if(pilot&&age%5==0)VFx.bar(owner,kind.toUpperCase(Locale.ROOT)+" | "+Math.round(speed*72)+" km/h | "+Math.round(throttle*100)+"%"+(kind.equals("submarine")?" | Sonar "+Math.max(0,(sonar-age+19)/20)+"s":kind.equals("balloon")?" | Heat "+Math.round(heat*100)+"%":"")+" | Sneak: safe exit",0x8EE0FF);
            return true;
        }
        void place(){
            Location base=at.clone();base.setYaw(yaw);base.setPitch(0);
            Quaternionf bank=new Quaternionf().rotationX((float)Math.toRadians(pitch)).rotateZ((float)Math.toRadians(roll));
            // Wheelies rotate about the rear axle, keeping the rear tire planted.
            Vector3f origin=kind.equals("motorbike")?new Vector3f(0,.47f,-1.03f):new Vector3f();
            Vector3f shift=new Vector3f(origin).sub(bank.transform(new Vector3f(origin)));
            for(int i=0;i<rig.size();i++){
                Part p=rig.get(i);Quaternionf q=new Quaternionf(bank);Vector3f pivot=bank.transform(new Vector3f(p.x,p.y,p.z)).add(shift);
                switch(p.motion){case "rotor"->q.rotateY((float)angle);case "tail"->q.rotateX((float)(-angle*1.5));case "prop"->q.rotateZ((float)angle);case "wheel","frontwheel"->q.rotateX((float)angle);case "rudder","fork"->q.rotateY((float)Math.toRadians(Math.clamp(VFx.wrap(owner.getYaw()-yaw)*.3,-20,20)));case "fins"->q.rotateX((float)Math.toRadians(pitch*1.5));case "sway"->q.rotateZ((float)Math.sin(age*.025)*.015f);default->{}}
                ItemDisplay d=displays.get(i);
                if(p.motion.equals("rotor")){
                    // Hysteresis avoids model flicker while spooling. Reuse this display and its exact pivot.
                    boolean blur=rotorBlur?rpm>.54:rpm>.66;
                    if(blur!=rotorBlur){
                        ItemStack item=d.getItemStack();
                        item.editMeta(meta->meta.setItemModel(Keys.key(blur?"machine95_helicopter_rotor_blur":"machine95_helicopter_rotor")));
                        d.setItemStack(item);rotorBlur=blur;
                    }
                }
                d.setInterpolationDelay(0);d.setTransformation(new Transformation(pivot,q,new Vector3f(4),VFx.flip()));d.teleport(base);
            }
            for(int i=0;i<seats.length;i++){
                double x=kind.equals("balloon")?(i%2==0?-.42:.42):kind.equals("speedboat")?(i==0?-.5:.5):0;
                double z=kind.equals("balloon")?(i<2?.45:-.45):kind.equals("motorbike")?-.2:kind.equals("speedboat")?-.7:i==0?.8:-.7;
                double sy=kind.equals("submarine")?1.05:kind.equals("helicopter")?.85:kind.equals("motorbike")?.9:kind.equals("speedboat")?1.1:.55;
                Vector3f seat=bank.transform(new Vector3f((float)x,(float)sy,(float)z)).add(shift);Location pos=offset(at,yaw,seat.x,seat.y,seat.z);pos.setYaw(yaw);
                if(seats[i].getPassengers().isEmpty())seats[i].teleport(pos);else seats[i].teleport(pos,TeleportFlag.EntityState.RETAIN_PASSENGERS);
            }
            box.teleport(base);
        }
        void effects(boolean piloted,boolean burner){
            if(age%4!=0)return;World w=at.getWorld();
            if(kind.equals("speedboat")&&speed>.12){for(int side:new int[]{-1,1})w.spawnParticle(Particle.SPLASH,offset(at,yaw,side*.95,.05,-1.7),5,.2,.12,.35,.06);w.spawnParticle(Particle.BUBBLE_POP,offset(at,yaw,0,0,-2.5),4,.5,.05,.5,0);}
            if(kind.equals("submarine")){w.spawnParticle(Particle.BUBBLE,offset(at,yaw,0,1,-3.1),3,.2,.2,.3,.02);headlight(offset(at,yaw,0,1.5,2.7),false);}
            if(kind.equals("helicopter")){if(piloted){w.spawnParticle(Particle.CLOUD,at.clone().add(0,.15,0),8,2,.08,2,.025);if(w.getTime()>12500&&w.getTime()<23500)headlight(offset(at,yaw,0,1,2.1),true);}}
            if(kind.equals("motorbike")&&piloted)w.spawnParticle(Particle.SMOKE,offset(at,yaw,.4,.55,-1.3),2,.06,.06,.1,.01);
        }
        /** Particle shafts stop at actual walls; no temporary LIGHT blocks or terrain writes. */
        void headlight(Location source,boolean down){
            Vector direction=new Location(at.getWorld(),0,0,0,yaw,down?55:10).getDirection();
            for(int n=1;n<=10;n++){Location point=source.clone().add(direction.clone().multiply(n*.65));if(!loaded(point)||!point.getBlock().isPassable())break;
                at.getWorld().spawnParticle(Particle.DUST,point,1,.025,.025,.025,0,new Particle.DustOptions(Color.fromRGB(255,244,184),.55f));}
        }
        void ping(){
            owner.playSound(at,"eventyr:machine95.sonar",SoundCategory.PLAYERS,1,1);
            int marked=0;
            var contacts=at.getWorld().getNearbyEntities(at,40,40,40,x->x instanceof Fish||x.getScoreboardTags().contains("eventyr_fish_giant")).stream()
                    .filter(e->e.getLocation().distanceSquared(at)<=1600).sorted(Comparator.comparingDouble(e->e.getLocation().distanceSquared(at))).limit(12).toList();
            for(Entity e:contacts){
                marked++;Location pos=e.getLocation();
                owner.spawnParticle(Particle.GLOW,pos.clone().add(0,1,0),6,.2,.4,.2,0);
                if(e.getScoreboardTags().contains("eventyr_fish_giant"))VFx.tell(owner,"GIANT fishing contact · "+Math.round(at.distance(pos))+"m · "+pos.getBlockX()+", "+pos.getBlockY()+", "+pos.getBlockZ(),0x77FFE0);
            }
            for(int i=0;i<40;i++){double a=i*Math.PI/20;owner.spawnParticle(Particle.GLOW,at.clone().add(Math.cos(a)*8,1,Math.sin(a)*8),1,0,0,0,0);}
            VFx.bar(owner,"SONAR | "+Math.min(12,marked)+" fish / fishing giant contacts within 40m",0x77FFE0);
        }
        /** Listener-relative radial velocity changes pitch; engine layers track RPM independently of speed. */
        void sound(boolean piloted,boolean burner){
            if(kind.equals("balloon")&&!burner)return;
            Set<UUID> present=new HashSet<>();
            for(Player listener:at.getNearbyPlayers(56)){
                present.add(listener.getUniqueId());Vector previous=observerPositions.put(listener.getUniqueId(),listener.getLocation().toVector());
                Vector listenerVelocity=previous==null?new Vector():listener.getLocation().toVector().subtract(previous).multiply(2.5);
                Vector radial=listener.getEyeLocation().toVector().subtract(at.toVector());double distance=Math.max(1,radial.length());radial.multiply(1/distance);
                double towardSource=listenerVelocity.dot(radial),towardListener=velocity.clone().multiply(20).dot(radial);
                double doppler=Math.clamp((343-towardSource)/(343-towardListener),.75,1.3);
                float volume=(float)(Math.max(0,1-distance/60)*(.25+rpm*.55));float tone=(float)Math.clamp((.65+rpm*.7)*doppler,.5,2);
                // Source position is updated every 0.4s; short clips overlap with 20ms fades.
                listener.playSound(at,"eventyr:machine95."+kind+".engine",SoundCategory.NEUTRAL,volume,tone);
                listener.playSound(at,"eventyr:machine95."+kind+".detail",SoundCategory.NEUTRAL,volume*(float)(.25+rpm*.55),tone*1.08f);
            }
            observerPositions.keySet().retainAll(present);
        }
        void exit(Player p){
            if(!p.isOnline()||p.isDead()||p.isInsideVehicle()||!p.getWorld().equals(at.getWorld())||p.getLocation().distanceSquared(at)>100)return;
            Travel.guardFall(p);if(kind.equals("submarine"))p.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING,2400,0,true,false,true));
            if(kind.equals("submarine")){
                // Prefer the surface of a loaded clear water column, so deep dismounts do not strand swimmers.
                for(int dy=1;dy<=192;dy++){
                    Location surface=at.clone().add(0,dy,0);if(!loaded(surface))break;
                    if(surface.getBlock().getType()==Material.WATER)continue;
                    if(!surface.getBlock().isPassable())break;
                    if(safeExit(surface)){surface.setYaw(p.getYaw());p.teleport(surface);return;}
                }
            }
            for(int radius=2;radius<=5;radius++)for(int dy=1;dy>=-1;dy--)for(int n=0;n<8;n++){
                Location candidate=at.clone().add(Math.cos(n*Math.PI/4)*radius,dy,Math.sin(n*Math.PI/4)*radius);
                if(!safeExit(candidate))continue;
                candidate.setYaw(p.getYaw());candidate.setPitch(p.getPitch());p.teleport(candidate);return;
            }
            // The hull's current position was checked before every move and is our final safe fallback.
            Location fallback=at.clone().add(0,1,0);if(safeExit(fallback))p.teleport(fallback);
        }
        boolean safeExit(Location spot){
            Location head=spot.clone().add(0,1,0);if(!loaded(spot)||!loaded(head)||banned(spot)||!spot.getBlock().isPassable()||!head.getBlock().isPassable())return false;
            for(Location sample:List.of(spot,head,spot.clone().add(0,-.1,0)))if(Set.of(Material.LAVA,Material.FIRE,Material.SOUL_FIRE,Material.CACTUS,Material.MAGMA_BLOCK,Material.CAMPFIRE,Material.SOUL_CAMPFIRE,Material.POWDER_SNOW).contains(sample.getBlock().getType()))return false;
            return true;
        }
        void remove(){if(removing)return;removing=true;for(Player p:riders()){p.leaveVehicle();exit(p);}for(Entity e:new ArrayList<>(entities))VFx.kill(e);entities.clear();observerPositions.clear();}
    }
}
