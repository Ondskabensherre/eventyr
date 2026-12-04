package dk.ondskabensherre.eventyr.vehicle;

import com.google.gson.*;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Targets;
import dk.ondskabensherre.eventyr.util.Travel;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Recallable storm vehicles. Ownership/fuel are durable; displays and seats are disposable runtime state. */
final class StormFlights implements Listener {
    private static final NamespacedKey KEY_OWNER = dk.ondskabensherre.eventyr.Keys.key("storm_key_owner");
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final double COAL_SECONDS = 3600d / 64;
    private static final Map<Material, Double> FUEL = Map.of(Material.COAL, COAL_SECONDS, Material.CHARCOAL, COAL_SECONDS,
            Material.BLAZE_POWDER, COAL_SECONDS*1.5, Material.BLAZE_ROD, COAL_SECONDS*3, Material.COAL_BLOCK, COAL_SECONDS*9);
    private final TacticalNuke nukes = new TacticalNuke();
    private final Map<String, Record> records = new LinkedHashMap<>();
    private final Map<UUID, Flight> live = new HashMap<>();
    private final Map<UUID, Long> combat = new HashMap<>(), cooldown = new HashMap<>();
    private Path file;
    private boolean writable = true;
    private org.bukkit.scheduler.BukkitTask task;
    private static final class Record { String owner, kind; double fuel; boolean nuke; }
    private record Part(String model, Vector3f pivot, float size) {}

    void enable() {
        file = Eventyr.get().getDataPath().resolve("storm-flights.json");
        try {
            if (Files.exists(file)) {
                var data = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                for (var row : data.entrySet()) {
                    Record r = JSON.fromJson(row.getValue(), Record.class);
                    UUID.fromString(r.owner);
                    if (!Set.of("plane", "mount", "starray", "seaskiff", "jet").contains(r.kind) || !Double.isFinite(r.fuel) || r.fuel < 0) throw new IllegalArgumentException("invalid vehicle record");
                    records.put(row.getKey(), r);
                }
            }
        } catch (Exception e) { writable = false; Eventyr.get().getLogger().warning("Storm flight store unreadable; recalls disabled: " + e); }
        // Recover no-loss ownership from records, never resurrect an old occupied seat after a crash.
        for (World world : Bukkit.getWorlds()) for (Entity e : world.getEntities())
            if (e.getScoreboardTags().contains("eventyr_storm_flight")) e.remove();
        Bukkit.getPluginManager().registerEvents(this, Eventyr.get());
        for (String kind : List.of("plane", "mount", "starray", "seaskiff", "jet")) CommandHub.register(Commands.literal(kind)
                .then(Commands.literal("recall").executes(ctx -> { if (ctx.getSource().getSender() instanceof Player p) recall(p, kind, false); return 1; }))
                .then(Commands.literal("dismiss").executes(ctx -> { if (ctx.getSource().getSender() instanceof Player p) dismiss(p); return 1; })),
                "Recall or safely store your storm " + kind);
        nukes.enable();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.vehicle.StormFlights").runTaskTimer(Eventyr.get(), () -> {
            for (Flight flight : new ArrayList<>(live.values())) {
                try { if (!flight.tick()) store(flight); }
                catch (RuntimeException e) { Eventyr.get().getLogger().warning("Storm flight stopped safely: " + e); store(flight); }
            }
        }, 1, 1);
    }
    void disable() {
        nukes.disable();
        if (task != null) task.cancel();
        for (Flight f : new ArrayList<>(live.values())) store(f);
        save(); records.clear(); combat.clear(); cooldown.clear();
        HandlerList.unregisterAll(this);
    }
    private boolean save() {
        if (!writable) return false;
        try {
            Files.createDirectories(file.getParent());Path tmp = file.resolveSibling(file.getFileName()+".tmp");
            try(var channel=java.nio.channels.FileChannel.open(tmp,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE)) {
                var buffer=StandardCharsets.UTF_8.encode(JSON.toJson(records));while(buffer.hasRemaining())channel.write(buffer);channel.force(true);
            }
            try { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
            return true;
        } catch (Exception e) { Eventyr.get().getLogger().warning("Storm flight save failed: " + e); writable = false; return false; }
    }
    private static boolean banned(Location at) {
        return at == null || at.getWorld() == null || at.getWorld().getName().equals("eventyr_duels")
                || dk.ondskabensherre.eventyr.testing.PracticeRules.owns(at);
    }
    private boolean fighting(Player p) { return combat.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis(); }
    private void recall(Player p, String kind, boolean unlock) {
        if (!writable) { VFx.bar(p, "Vehicle storage unavailable - your saved flight is safe", 0xFFAA66); return; }
        if (banned(p.getLocation())) { VFx.bar(p, "Storm flights are blocked in duel/practice arenas", 0xFFAA66); return; }
        if (fighting(p)) { VFx.bar(p, "Leave combat for 10 seconds before recalling", 0xFFAA66); return; }
        if (cooldown.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis()) { VFx.bar(p, "Recall is cooling down (5 seconds)", 0xFFAA66); return; }
        String id = p.getUniqueId()+":"+kind;Record r = records.get(id);
        if (r == null && !unlock) { VFx.bar(p, "You have not claimed this storm vehicle's key", 0xFFAA66); return; }
        Location at = null;
        for (int radius = 4; radius <= 9 && at == null; radius++) for (int step = 0; step < 8 && at == null; step++) {
            Location candidate = p.getLocation().add(Math.cos(step*Math.PI/4)*radius, 1, Math.sin(step*Math.PI/4)*radius);
            if (kind.equals("seaskiff")) {
                if (!candidate.getWorld().isChunkLoaded(candidate.getBlockX()>>4,candidate.getBlockZ()>>4)) continue;
                for(int dy=5;dy>=-7;dy--) {
                    Location water=candidate.clone().add(0,dy,0);
                    if(water.getY()<water.getWorld().getMinHeight() || water.getY()>=water.getWorld().getMaxHeight()-4)continue;
                    if(water.getBlock().getType()!=Material.WATER)continue;
                    water.setY(water.getBlockY()+1);
                    if(seaClear(water,p,p.getLocation().getYaw())) {at=water;break;}
                }
             } else if (kind.equals("jet")) {
                if (JetSystems.clear(candidate,p.getYaw(),0,0)) at=candidate;
            } else if (clear(candidate, p, 3.4, p.getLocation().getYaw(), 0, 0)) at = candidate;
        }
        if (at == null) { VFx.bar(p, "Find an open space to recall safely", 0xFFAA66); return; }
        if (r == null) {
            r = new Record();r.owner = p.getUniqueId().toString();r.kind = kind;r.fuel=kind.equals("jet")?600:kind.equals("starray")?180:0;records.put(id, r);
            if (!save()) { records.remove(id); return; }
        }
        Flight old = live.get(p.getUniqueId());
        if (old != null && old.passengers().stream().anyMatch(q -> !q.equals(p))) { VFx.bar(p, "Let your passenger dismount first", 0xFFAA66); return; }
        if (old != null) store(old);
        Flight flight = new Flight(r, at, p);live.put(p.getUniqueId(), flight);
        cooldown.put(p.getUniqueId(), System.currentTimeMillis()+5000);
        VFx.tell(p, kind.equals("jet") ? "EMERALD FIGHTER | Right-click to board/refuel (coal). W/S throttle; look to steer; sprint afterburner; double-tap A/D barrel roll; left-click key fires; F (swap hand, rebind to K if wanted) releases a loaded nuke; sneak ejects. /jet recall or /jet dismiss." : kind.equals("seaskiff") ? "Right-click to board. W/S throttle, look to steer. Coal/charcoal/blaze powers the screw; empty tanks row. /seaskiff dismiss stores it." : "Right-click to board; coal/charcoal/blaze refuels. W/S throttle, look to steer, sprint boost. Sneak to dismount safely.", 0x8EDCFF);
    }
    private void dismiss(Player p) {
        if (fighting(p)) { VFx.bar(p, "Leave combat for 10 seconds before storing", 0xFFAA66); return; }
        Flight f = live.get(p.getUniqueId());
        if (f == null) return;
        if (f.passengers().stream().anyMatch(q -> !q.equals(p))) { VFx.bar(p, "Let your passenger dismount first", 0xFFAA66); return; }
        store(f);
    }
    private void store(Flight f) {
        live.remove(f.owner.getUniqueId(), f); f.remove();save();
    }
    private Flight of(Entity e) { for (Flight f : live.values()) if (f.owns(e)) return f; return null; }

    @EventHandler(priority = EventPriority.LOW)
    public void key(PlayerInteractEvent e) {
        if (e.getHand()!=EquipmentSlot.HAND) return;
        if (e.getAction().isLeftClick() && VFx.is(e.getItem(),"emerald_fighter_jet_key")) {
            Flight flight=live.get(e.getPlayer().getUniqueId());
            if(flight!=null && flight.jet!=null && flight.seats[0].getPassengers().contains(e.getPlayer())) {
                e.setCancelled(true);flight.systems.fire(e.getPlayer(),flight.at,flight.jet);
            }
            return;
        }
        if (!e.getAction().isRightClick()) return;
        if(dk.ondskabensherre.eventyr.util.Input.skip(e.getPlayer()))return;
        String id = ItemModule.idOf(e.getItem());String kind = "emerald_fighter_jet_key".equals(id) ? "jet" : "storm_kestrel_key".equals(id) ? "plane" : "storm_raptor_key".equals(id) ? "mount" : "glasswake_ray_key".equals(id)?"starray":"tidewake_skiff_key".equals(id)?"seaskiff":null;
        if (kind == null) return;
        if (dk.ondskabensherre.eventyr.util.Input.blockFirst(e)) return;
        if (e.getAction()==org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK && e.useInteractedBlock()==Event.Result.DENY) return;
        e.setCancelled(true);dk.ondskabensherre.eventyr.util.Input.claim(e.getPlayer());
        Player player=e.getPlayer();ItemStack key=e.getItem();
        String owner=key.getPersistentDataContainer().get(KEY_OWNER,org.bukkit.persistence.PersistentDataType.STRING);
        if(owner!=null&&!owner.equals(player.getUniqueId().toString())) { VFx.bar(player,"This storm key belongs to another pilot",0xFFAA66);return; }
        boolean claimed=records.containsKey(player.getUniqueId()+":"+kind);
        if (player.isSneaking()) dismiss(player);else recall(player, kind, true);
        if(!claimed&&records.containsKey(player.getUniqueId()+":"+kind)) {
            key.editPersistentDataContainer(pdc->pdc.set(KEY_OWNER,org.bukkit.persistence.PersistentDataType.STRING,player.getUniqueId().toString()));
            player.getInventory().setItemInMainHand(key);
        }
    }
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void board(PlayerInteractEntityEvent e) {
        Flight f = of(e.getRightClicked()); if (f == null || e.getHand()!=EquipmentSlot.HAND) return;e.setCancelled(true);
        Player p = e.getPlayer();
        if (banned(p.getLocation()) || fighting(p) || p.getLocation().distanceSquared(f.at)>36) return;
        ItemStack hand = p.getInventory().getItemInMainHand();Double seconds = ItemModule.isCustom(hand) ? null : FUEL.get(hand.getType());
        if (VFx.is(hand,TacticalNuke.ITEM)) {
            if(f.jet==null||!p.getUniqueId().toString().equals(f.record.owner)) {VFx.tell(p,"Load ordnance into YOUR fighter jet",0xFFAA77);return;}
            if(!writable||f.record.nuke){VFx.tell(p,"One nuke per jet; storage must be available",0xFFAA77);return;}
            String refusal=nukes.armRefusal(f.at);
            if(refusal!=null){VFx.tell(p,"Cannot arm: "+refusal,0xFFAA77);return;}
            // Save the inventory removal first: a hard crash in this narrow cross-store window cannot duplicate ordnance.
            ItemStack consumed=hand.clone();consumed.setAmount(1);
            hand.setAmount(hand.getAmount()-1);p.saveData();
            f.record.nuke=true;
            if(!save()) {f.record.nuke=false;p.getInventory().addItem(consumed);p.saveData();return;}
            f.place();VFx.tell(p,"TACTICAL NUKE LOADED | Swap-hand F to release while airborne. You may rebind that action to K.",0xFF6655);
            return;
        }
        if (seconds != null && p.getUniqueId().toString().equals(f.record.owner)) {
            double before=f.record.fuel;f.record.fuel=Math.min(7200, before+seconds);
            if (f.record.fuel > before && save()) { hand.setAmount(hand.getAmount()-1);p.saveData(); }
            else f.record.fuel=before;
            return;
        }
        boolean own = p.getUniqueId().toString().equals(f.record.owner);
        if (!own && !Targets.teammates(p, f.owner)) { VFx.bar(p, "Only the pilot's teammates may ride", 0xFFAA66); return; }
        if(f.jet!=null && !own) {VFx.bar(p,"Single-seat fighter: pilot only",0xFFAA66);return;}
        int slot = own ? 0 : 1;
        if (f.seats[slot].getPassengers().isEmpty()) f.seats[slot].addPassenger(p);
    }
    @EventHandler(priority=EventPriority.LOWEST,ignoreCancelled=true)
    public void nukeSwap(PlayerSwapHandItemsEvent e) {
        Player p=e.getPlayer();Flight f=live.get(p.getUniqueId());
        if(f==null||f.jet==null||!f.seats[0].getPassengers().contains(p))return;
        // F drops the nuke only when one is loaded and the jet is airborne; otherwise F dismounts (swapDismount).
        if(!f.record.nuke||JetSystems.ground(f.at))return;
        e.setCancelled(true);
        if(dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(p)||dk.ondskabensherre.eventyr.ability.lib.Freeze.locked(p))return;
        if(!f.record.nuke){VFx.bar(p,"NUKE EMPTY - right-click your jet with Tactical Nuke to load",0xFFAA77);return;}
        if(!writable||!nukes.available()){VFx.tell(p,"Ordnance busy / storage unavailable; round retained",0xFFAA77);return;}
        if(JetSystems.ground(f.at)){VFx.tell(p,"Nuke release requires airborne flight",0xFFAA77);return;}
        String refusal=nukes.armRefusal(f.at);
        Location release=JetSystems.local(f.at,f.jet,0,-.5,0);
        Location target=nukes.landing(release);
        if(refusal==null)refusal=target==null?"No loaded landing surface":nukes.armRefusal(target);
        if(refusal!=null){VFx.tell(p,"Release refused: "+refusal,0xFFAA77);return;}
        f.record.nuke=false;
        if(!save()){f.record.nuke=true;return;}
        try {
            if(!nukes.drop(p,release)){f.record.nuke=true;save();}
        }finally {f.place();}
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void combat(EntityDamageEvent e) {
        if(e.getEntity() instanceof Player p)combat.put(p.getUniqueId(),System.currentTimeMillis()+10000);
        if(e.getDamageSource().getCausingEntity() instanceof Player p)combat.put(p.getUniqueId(),System.currentTimeMillis()+10000);
    }
    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true)
    public void protect(EntityDamageEvent e) { if(of(e.getEntity())!=null)e.setCancelled(true); }
    @EventHandler public void quit(PlayerQuitEvent e) { Flight f=live.get(e.getPlayer().getUniqueId());if(f!=null)store(f); }
    @EventHandler public void death(PlayerDeathEvent e) { Flight f=live.get(e.getPlayer().getUniqueId());if(f!=null)store(f); }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void teleport(PlayerTeleportEvent e) {
        Flight f=live.get(e.getPlayer().getUniqueId());
        if(f!=null&&(!e.getFrom().getWorld().equals(e.getTo().getWorld())||e.getFrom().distanceSquared(e.getTo())>25))store(f);
    }
    /** Owner 2026-11-06: "press f to dismount". F (swap hands) leaves any flight/vehicle seat safely. */
    @EventHandler(priority=EventPriority.NORMAL,ignoreCancelled=true)
    public void swapDismount(org.bukkit.event.player.PlayerSwapHandItemsEvent e) {
        Player p=e.getPlayer();Entity v=p.getVehicle();
        if(v==null||of(v)==null)return;
        e.setCancelled(true);p.leaveVehicle();Travel.guardFall(p);p.setFallDistance(0);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void dismount(EntityDismountEvent e) { if(e.getEntity() instanceof Player p&&of(e.getDismounted())!=null)Travel.guardFall(p); }

    @EventHandler(priority=EventPriority.LOW,ignoreCancelled=true)
    public void missile(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        Flight f=live.get(e.getPlayer().getUniqueId());
        if(f!=null && f.jet!=null && f.seats[0].getPassengers().contains(e.getPlayer())
                && VFx.is(e.getPlayer().getInventory().getItemInMainHand(),"emerald_fighter_jet_key")) {
            e.setCancelled(true);f.systems.fire(e.getPlayer(),f.at,f.jet);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void unload(org.bukkit.event.world.ChunkUnloadEvent e) {
        for(Flight f:new ArrayList<>(live.values()))if(f.jet!=null && f.at.getWorld().equals(e.getWorld()) &&
                (f.at.getBlockX()>>4)==e.getChunk().getX() && (f.at.getBlockZ()>>4)==e.getChunk().getZ())store(f);
    }

    /** Sample the occupied hull and the swept step, never load a chunk or tunnel through a wall. */
    static boolean clear(Location at, Player owner, double radius, double yaw, double pitch, double roll) {
        World w=at.getWorld();
        if(banned(at)||!w.getWorldBorder().isInside(at)||at.getY()<w.getMinHeight()+2||at.getY()>w.getMaxHeight()-4)return false;
        Quaternionf q=new Quaternionf().rotationYXZ((float)Math.toRadians(-yaw),(float)Math.toRadians(pitch),(float)Math.toRadians(roll));
        for(int ix=0;ix<=9;ix++)for(int iz=0;iz<=9;iz++)for(int iy=0;iy<=5;iy++) {
            double x=-radius+ix*radius*2/9,z=-3.4+iz*6.8/9,y=.1+iy*3.6/5;
            Vector3f p=q.transform(new Vector3f((float)x,(float)y,(float)z));Location pos=at.clone().add(p.x,p.y,p.z);
            if(!w.isChunkLoaded(pos.getBlockX()>>4,pos.getBlockZ()>>4)||!w.getWorldBorder().isInside(pos)||!pos.getBlock().isPassable()||pos.getBlock().isLiquid())return false;
        }
        return true;
    }

    /** Loaded water under the entire hull, clear headroom and border checks; no terrain writes or chunk loads. */
    static boolean seaClear(Location at,Player owner,float yaw) {
        World w=at.getWorld();
        if(banned(at)||at.getY()<w.getMinHeight()+1||at.getY()>w.getMaxHeight()-4)return false;
        for(int x=-2;x<=2;x++)for(int z=-3;z<=3;z++) {
            Vector offset=new Vector(x*.65,0,z*.8).rotateAroundY(Math.toRadians(-yaw));
            Location sample=at.clone().add(offset);
            if(!w.isChunkLoaded(sample.getBlockX()>>4,sample.getBlockZ()>>4)||!w.getWorldBorder().isInside(sample))return false;
            if(sample.clone().add(0,-.2,0).getBlock().getType()!=Material.WATER)return false;
            for(double y:new double[]{.1,1.2,2.3}) {
                var block=sample.clone().add(0,y,0).getBlock();
                if(!block.isPassable()||block.isLiquid())return false;
            }
        }
        return true;
    }

    private final class Flight {
        final Record record;final Player owner;Location at;
        final List<ItemDisplay> parts=new ArrayList<>();final List<Part> models=new ArrayList<>();
        final ItemDisplay[] seats=new ItemDisplay[2];Interaction box;
        float yaw,pitch,roll,scale=1;double speed,throttle;int ticks,empty;
        ItemDisplay nukeModel;
        JetPhysics jet;JetSystems systems;Vector inertia=new Vector();boolean wasPiloted;
        Flight(Record r,Location at,Player owner) {
            record=r;this.at=at;this.owner=owner;yaw=owner.getLocation().getYaw();
            if(r.kind.equals("jet")){jet=new JetPhysics();jet.yaw=yaw;systems=new JetSystems();}
            String rig="jet".equals(r.kind)?"emerald_fighter":"seaskiff".equals(r.kind)?"tidewake_skiff":"starray".equals(r.kind)?"glasswake_ray":"plane".equals(r.kind)?"storm_kestrel":"storm_raptor_mount";
            try(var in=Eventyr.get().getResource("rigs/"+rig+".json")) {
                if(in==null)throw new IllegalStateException("missing flight rig "+rig);
                JsonObject d=JsonParser.parseString(new String(in.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();scale=d.get("scale").getAsFloat();
                for(JsonElement element:d.getAsJsonArray("bones")) {
                    JsonObject b=element.getAsJsonObject();if(!b.has("model") || b.get("model").isJsonNull())continue;
                    var p=b.getAsJsonArray("pivot");models.add(new Part(b.get("model").getAsString().replace("eventyr:",""),new Vector3f(p.get(0).getAsFloat(),p.get(1).getAsFloat(),p.get(2).getAsFloat()),b.has("size")?b.get("size").getAsFloat():1));
                }
                for(Part model:models)parts.add(mark(VFx.itemDisplay(at,model.model,"storm:"+r.owner)));
                for(int i=0;i<2;i++)seats[i]=mark(VFx.itemDisplay(at,null,"storm:"+r.owner));
                box=mark(VFx.temp(at.getWorld().spawn(at,Interaction.class,e->{e.setPersistent(false);e.setInteractionWidth(4);e.setInteractionHeight(3);e.setResponsive(true);}),"storm:"+r.owner));
                place();
            } catch(Exception e) {remove();throw new IllegalStateException(e);}
        }
        <T extends Entity>T mark(T entity){entity.addScoreboardTag("eventyr_storm_flight");return entity;}
        boolean owns(Entity e){return e!=null&&(e.equals(box)||e.equals(nukeModel)||parts.contains(e)||Arrays.asList(seats).contains(e));}
        List<Player> passengers(){List<Player> out=new ArrayList<>();for(var s:seats)if(s!=null)for(Entity e:s.getPassengers())if(e instanceof Player p)out.add(p);return out;}
        boolean tick() {
            if(jet!=null)return jetTick();
            if(record.kind.equals("seaskiff"))return seaTick();
            ticks++;
            if(!owner.isOnline()||owner.isDead()||banned(owner.getLocation())||!owner.getWorld().equals(at.getWorld())||box==null||!box.isValid()
                    ||parts.stream().anyMatch(p->!p.isValid())||Arrays.stream(seats).anyMatch(s->s==null||!s.isValid()))return false;
            List<Player> riders=passengers();for(Player p:riders)if(banned(p.getLocation()))return false;
            boolean piloted=seats[0].getPassengers().contains(owner);
            if(riders.isEmpty()){if(++empty>200)return false;}else empty=0;
            var input=owner.getCurrentInput();
            if(piloted) {
                throttle=Math.clamp(throttle+(input.isForward()?.012:0)-(input.isBackward()?.018:0),0,1);
                double delta=VFx.wrap(owner.getLocation().getYaw()-yaw);yaw+=(float)Math.clamp(delta*.08,-3,3);
                pitch+=(Math.clamp(owner.getLocation().getPitch(),-35,40)-pitch)*.08f;
                roll+=(Math.clamp(-delta*.45,-28,28)-roll)*.1f;
            } else {throttle*=.96;roll*=.95;}
            boolean powered=record.fuel>0&&piloted;
            double target=powered?(.08+throttle*.47)*(input.isSprint()?1.28:1):Math.max(.16,speed*.996);
            speed+=(target-speed)*.055;
            Vector motion=new Location(at.getWorld(),0,0,0,yaw,pitch).getDirection().multiply(speed);
            if(!powered)motion.setY(-Math.max(.055,Math.min(.16,.16-speed*.14))); // stable forward glide, bounded descent
            if(powered&&speed<.16&&pitch<0)motion.setY(-.04); // low-speed stall instead of vertical hovering
            boolean moved=true;
            for(int i=1;i<=3;i++)if(!clear(at.clone().add(motion.clone().multiply(i/3d)),owner,3.4,yaw,pitch,roll)){moved=false;break;}
            if(moved)at.add(motion);else {speed=0;throttle=0;pitch*=.7f;}
            if(powered&&moved)record.fuel=Math.max(0,record.fuel-.05); // 64 coal = exactly one powered flight hour, including boost
            place();
            if(ticks%5==0&&piloted)VFx.bar(owner,(record.kind.equals("starray")?"GLASSWAKE RAY":record.kind.equals("plane")?"STORM KESTREL":"GALEWING")+" | Fuel "+(int)(record.fuel/60)+"m "
                    +(int)(record.fuel%60)+"s | Throttle "+Math.round(throttle*100)+"% | "+(record.fuel<=0?"GLIDING":speed<.16?"STALL":"FLIGHT"),0x88DEFF);
            if(ticks%100==0&&!save())return false;
            return true;
        }
        /** Inertial jet flight. Every orientation and half-block swept step must fit before committing it. */
        boolean jetTick() {
            ticks++;
            if(!owner.isOnline()||owner.isDead()||!owner.getWorld().equals(at.getWorld())||!JetSystems.allowed(at)
                    ||box==null||!box.isValid()||parts.stream().anyMatch(p->!p.isValid())
                    ||Arrays.stream(seats).anyMatch(s->s==null||!s.isValid()))return false;
            boolean piloted=seats[0].getPassengers().contains(owner);
            if(wasPiloted&&!piloted) {jet.throttle=0;jet.boost=false;systems.close(at);}
            wasPiloted=piloted;
            if(!piloted){if(++empty>200)return false;}else empty=0;
            var input=owner.getCurrentInput();boolean ground=JetSystems.ground(at);
            var clearance=new JetSystems.Clearance();
            float oldYaw=yaw,oldPitch=pitch,oldRoll=roll;
            jet.step(piloted,record.fuel>0,input.isForward(),input.isBackward(),input.isSprint(),
                    input.isLeft(),input.isRight(),owner.getYaw(),owner.getPitch(),ground);
            yaw=jet.yaw;pitch=ground?0:jet.pitch;roll=ground?0:jet.roll();
            // The extended gear sits flat while taxiing; rotation cannot sweep a wing through a wall.
            if(!clearance.clear(at,yaw,pitch,roll)) {
                // Near the runway hold the last clear attitude until there is room to pitch or bank.
                yaw=oldYaw;pitch=oldPitch;roll=oldRoll;jet.yaw=yaw;jet.bank=0;jet.rollTick=-1;
            }
            // Lift builds during rotation even while the long tail still needs a level runway attitude.
            Vector desired=new Location(at.getWorld(),0,0,0,yaw,jet.pitch).getDirection().multiply(jet.speed);
            if(ground) {
                desired.setY(jet.speed>.55&&piloted&&jet.pitch < -4 ? .045 : 0);
                pitch=0;roll=0;
            } else if(jet.stalled())desired.setY(-.08-(JetPhysics.STALL-jet.speed)*.45);
            inertia.multiply(.94).add(desired.multiply(.06));
            if(ground&&input.isBackward())inertia.multiply(.85);
            if(ground)inertia.setY(Math.max(0,inertia.getY()));
            boolean moved=true;
            int steps=Math.max(1,(int)Math.ceil(inertia.length()/.25));
            for(int i=1;i<=steps;i++) {
                Location next=at.clone().add(inertia.clone().multiply(i/(double)steps));
                if(!clearance.clear(next,yaw,pitch,roll)) {moved=false;break;}
            }
            if(moved)at.add(inertia);
            else {
                // Gentle approach settles the gear onto the block top, only if the whole level hull fits.
                Location landing=at.clone().add(inertia.getX(),0,inertia.getZ());
                landing.setY(Math.floor(at.getY())+.02);
                if(inertia.getY()<=0 && inertia.getY()>-.22 && jet.speed<.85 && Math.abs(pitch)<14
                        && Math.abs(JetPhysics.wrap(roll))<12 && JetSystems.ground(landing)
                        && clearance.clear(landing,yaw,0,0) && Math.abs(landing.getY()-at.getY())<1.1) {
                    at=landing;jet.pitch=0;pitch=0;roll=0;inertia.setY(0);jet.speed*=.94;
                } else {
                    // Owner 2026-11-06 "airframe bug, really unstable": any hull contact used to eject the pilot. Now the jet
                    // first slides along the obstacle (horizontal only, then vertical only); if neither fits it simply stops
                    // and loses speed. The pilot stays seated.
                    Location slideH=at.clone().add(inertia.getX(),0,inertia.getZ()), slideV=at.clone().add(0,inertia.getY(),0);
                    if(clearance.clear(slideH,yaw,pitch,roll)) {at=slideH;inertia.setY(0);jet.speed*=.9;}
                    else if(clearance.clear(slideV,yaw,pitch,roll)) {at=slideV;inertia.setX(0).setZ(0);jet.speed*=.8;}
                    else {inertia.multiply(-.1);jet.speed*=.5;jet.throttle*=.7;
                        if(ticks%20==0&&piloted)VFx.bar(owner,"Blocked - turn away or climb",0xFFE3A0);}
                }
            }
            speed=jet.speed;throttle=jet.throttle;
            if(piloted && record.fuel>0)record.fuel=Math.max(0,record.fuel-.05*(.4+jet.rpm*.6)*(jet.boost?2.5:1));
            place();systems.tick(owner,at,jet,inertia,piloted);
            if(ticks%5==0&&piloted)VFx.bar(owner,"EMERALD FIGHTER | "+Math.round(jet.speed*72)+" km/h | RPM "+Math.round(jet.rpm*100)
                    +"% | Fuel "+(int)(record.fuel/60)+"m | HEAT ["+"|".repeat((int)(jet.heat*10))+".".repeat(10-(int)(jet.heat*10))+"] "
                    +" | NUKE "+(record.nuke?"LOADED [F / SWAP]":"EMPTY")+" | "+(jet.overheated?"COOLING":jet.boost?"AFTERBURNER":ground?"TAXI / LOOK UP TO LIFT":jet.stalled()?"STALL - NOSE DOWN":"FLIGHT"),0x68E4BC);
            return ticks%100!=0||save();
        }
        void crash() {
            jet.bounce();inertia.multiply(-.18).setY(.045);
            for(Player p:passengers()){p.leaveVehicle();Travel.guardFall(p);p.setFallDistance(0);}
            systems.close(at);wasPiloted=false;
            VFx.bar(owner,"Airframe bounced - safety ejection. Your jet can be recalled.",0xFFE3A0);
        }

        /** A surface craft: no vertical input, stall or flight path; unloaded water and shore stop the swept hull. */
        boolean seaTick() {
            ticks++;
            if(!owner.isOnline()||owner.isDead()||banned(owner.getLocation())||!owner.getWorld().equals(at.getWorld())
                    ||box==null||!box.isValid()||parts.stream().anyMatch(p->!p.isValid())
                    ||Arrays.stream(seats).anyMatch(s->s==null||!s.isValid()))return false;
            List<Player> riders=passengers();for(Player p:riders)if(banned(p.getLocation()))return false;
            if(riders.isEmpty()){if(++empty>200)return false;}else empty=0;
            boolean piloted=seats[0].getPassengers().contains(owner);var input=owner.getCurrentInput();
            float nextYaw=yaw;
            if(piloted) {
                throttle=Math.clamp(throttle+(input.isForward()?.016:0)-(input.isBackward()?.025:0),0,1);
                nextYaw+=(float)Math.clamp(VFx.wrap(owner.getYaw()-yaw)*.08,-3,3);
            }else throttle*=.94;
            if(seaClear(at,owner,nextYaw))yaw=nextYaw;
            boolean powered=record.fuel>0&&piloted;
            speed+=((piloted?throttle*(powered?.48:.14):0)-speed)*.08;
            Vector motion=new Location(at.getWorld(),0,0,0,yaw,0).getDirection().multiply(speed);
            boolean moved=true;
            for(int i=1;i<=3;i++)if(!seaClear(at.clone().add(motion.clone().multiply(i/3d)),owner,yaw)){moved=false;break;}
            if(moved)at.add(motion);else {speed=0;throttle=0;}
            if(powered&&moved)record.fuel=Math.max(0,record.fuel-.05);
            pitch=0;roll=0;place();
            if(ticks%5==0&&piloted)VFx.bar(owner,"TIDEWAKE SKIFF | Fuel "+(int)(record.fuel/60)+"m | "+(powered?"SAILING":"ROWING")+" | W/S throttle",0x78E4D7);
            return ticks%100!=0||save();
        }
        void place() {
            Location base=at.clone();base.setYaw(yaw);base.setPitch(0);
            Quaternionf bank=new Quaternionf().rotationX((float)Math.toRadians(pitch)).rotateZ((float)Math.toRadians(roll));
            for(int i=0;i<parts.size();i++) {
                Part part=models.get(i);Vector3f pivot=new Vector3f(part.pivot).mul(scale);bank.transform(pivot);
                Quaternionf q=new Quaternionf(bank);
                if(jet!=null) {
                    if(part.model.contains("aileron_l"))q.rotateX((float)Math.toRadians(-jet.turn*7));
                    if(part.model.contains("aileron_r"))q.rotateX((float)Math.toRadians(jet.turn*7));
                    if(part.model.contains("elevator"))q.rotateX((float)Math.toRadians(-jet.pitch*.45));
                    if(part.model.contains("rudder"))q.rotateY((float)Math.toRadians(-jet.turn*5));
                }
                if((record.kind.equals("mount")||record.kind.equals("starray"))&&part.model.contains("wing_"))q.rotateZ((float)(Math.sin(ticks*.22)*.28*(part.model.endsWith("_l")?1:-1)));
                ItemDisplay display=parts.get(i);display.setTeleportDuration(1);display.setInterpolationDuration(2);display.setInterpolationDelay(0);
                display.setBrightness(new Display.Brightness(jet!=null&&part.model.contains("glow")?15:11,12));
                float dynamicSize=1;
                if(jet!=null&&part.model.contains("glow"))dynamicSize=(float)(.2+jet.rpm*.8+(jet.boost?.25:0)+Math.sin(ticks*2.1)*.035);
                display.setTransformation(new Transformation(pivot,q,new Vector3f(scale*part.size*dynamicSize),VFx.flip()));display.teleport(base);
            }
            if(jet!=null) {
                if(record.nuke) {
                    if(nukeModel==null||!nukeModel.isValid())nukeModel=mark(VFx.itemDisplay(at,"tactical_nuke","storm:"+record.owner));
                    nukeModel.setTeleportDuration(1);nukeModel.setInterpolationDuration(2);nukeModel.setInterpolationDelay(0);
                    nukeModel.setTransformation(new Transformation(bank.transform(new Vector3f(0,-.42f,0)),new Quaternionf(bank),new Vector3f(1.6f),VFx.flip()));
                    nukeModel.teleport(base);
                }else if(nukeModel!=null){VFx.kill(nukeModel);nukeModel=null;}
            }
            double seatHeight=jet!=null?.9:record.kind.equals("seaskiff")?.85:record.kind.equals("plane")?1.1:2.25;
            for(int i=0;i<2;i++) {
                Vector3f local=bank.transform(new Vector3f(0,(float)seatHeight,i==0?(jet!=null?2.15f:.4f):-.75f));
                Vector offset=new Vector(local.x,local.y,local.z).rotateAroundY(Math.toRadians(-yaw));
                Location pos=base.clone().add(offset);
                seats[i].setTeleportDuration(1);
                if(seats[i].getPassengers().isEmpty())seats[i].teleport(pos);else seats[i].teleport(pos,TeleportFlag.EntityState.RETAIN_PASSENGERS);
            }
            box.teleport(base);
        }
        void remove(){VFx.kill(nukeModel);nukeModel=null;if(systems!=null)systems.close(at);for(Player p:passengers()){p.leaveVehicle();Travel.guardFall(p);}for(var part:parts)VFx.kill(part);for(var s:seats)VFx.kill(s);VFx.kill(box);}
    }
}
