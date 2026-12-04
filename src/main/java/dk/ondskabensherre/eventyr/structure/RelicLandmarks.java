package dk.ondskabensherre.eventyr.structure;

import com.google.gson.*;
import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.boss.*;
import dk.ondskabensherre.eventyr.loot.LootModule;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.world.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Fresh-only admission with durable, chunk-load-driven placement recovery. Never loads chunks. */
public final class RelicLandmarks implements Module, Listener {
    static final int BLOCKS_PER_TICK=192, MAX_JOBS=2, WINDOW=160;
    private static final Set<Material> NETHER_NATURAL=Set.of(Material.NETHERRACK,Material.BASALT,Material.BLACKSTONE,
            Material.SOUL_SAND,Material.SOUL_SOIL,Material.GRAVEL,Material.NETHER_QUARTZ_ORE,Material.NETHER_GOLD_ORE);
    private static final Set<Material> DEEP_NATURAL=Set.of(Material.STONE,Material.DEEPSLATE,Material.TUFF,Material.GRAVEL,
            Material.SCULK,Material.DEEPSLATE_IRON_ORE,Material.DEEPSLATE_REDSTONE_ORE,Material.DEEPSLATE_COAL_ORE,
            Material.DEEPSLATE_COPPER_ORE,Material.DEEPSLATE_GOLD_ORE,Material.DEEPSLATE_LAPIS_ORE,Material.DEEPSLATE_DIAMOND_ORE);
    private static final Set<Material> SURFACE_NATURAL=Set.of(Material.STONE,Material.DIRT,Material.GRASS_BLOCK,Material.ROOTED_DIRT,Material.COARSE_DIRT,
            Material.ANDESITE,Material.DIORITE,Material.GRANITE,Material.GRAVEL,Material.SHORT_GRASS,
            Material.TALL_GRASS,Material.FERN,Material.LARGE_FERN,Material.DANDELION,Material.POPPY);
    private static final Set<Material> OCEAN_NATURAL=Set.of(Material.WATER,Material.SAND,Material.GRAVEL,Material.CLAY,
            Material.SEAGRASS,Material.TALL_SEAGRASS,Material.KELP,Material.KELP_PLANT,Material.ICE,Material.PACKED_ICE,Material.BLUE_ICE,
            Material.STONE,Material.DIRT,Material.GRANITE,Material.DIORITE,Material.ANDESITE);
    private static final Set<Material> PEAK_NATURAL=Set.of(Material.SNOW,Material.SNOW_BLOCK,Material.POWDER_SNOW,
            Material.ICE,Material.PACKED_ICE,Material.BLUE_ICE,Material.CALCITE,Material.TUFF,Material.COAL_ORE,Material.IRON_ORE,
            Material.COPPER_ORE,Material.EMERALD_ORE,Material.INFESTED_STONE);
    private static final NamespacedKey SITE=Keys.key("bosses76_site"), HEIGHT=Keys.key("bosses76_y");
    private record Key(UUID world,int x,int z) {}
    private record Voxel(int x,int y,int z,Material material) {}
    private record Plan(String id,String boss,int altar,List<Voxel> blocks) {}
    private final List<Plan> plans=new ArrayList<>();
    private final Map<Key,Integer> fresh=new HashMap<>();
    private PlacementJournal journal;
    private final LandmarkAccess receipts=new LandmarkAccess();
    private final Map<String,StructureDef> defs=new HashMap<>();
    private final Map<String,Boolean> defaults=new HashMap<>();
    private BukkitTask task; private int age;
    // Validation touches Bukkit blocks only on the main thread, in small batches.
    private PendingPlan pendingPlan;
    private static final long PLAN_BUDGET_NS=1_000_000L;
    private static final int PLAN_CELLS_PER_TICK=128;
    private static final class PendingPlan {
        final Key centre; final List<Key> keys; final Plan plan; final int region,x,y,z;
        final List<PlacementJournal.Cell> writes=new ArrayList<>(); int cursor;
        PendingPlan(Key centre,List<Key> keys,Plan plan,int region,int x,int y,int z) {
            this.centre=centre;this.keys=keys;this.plan=plan;this.region=region;this.x=x;this.y=y;this.z=z;
        }
    }
    private final ExplorationTrials trials=new ExplorationTrials();
    @Override public void enable() {
        for(String resource:List.of("bosses76_landmarks.json","landmarks83.json"))try(var in=getClass().getClassLoader().getResourceAsStream(resource)) {
            if(in==null)throw new IOException("missing "+resource);
            for(var el:JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonArray()) {
                var obj=el.getAsJsonObject();List<Voxel> blocks=new ArrayList<>();
                for(var v:obj.getAsJsonArray("blocks")) {
                    var a=v.getAsJsonArray();int x=a.get(0).getAsInt(),y=a.get(1).getAsInt(),z=a.get(2).getAsInt();
                    if(!RelicRules.inFootprint(x,z)||y < (resource.equals("landmarks83.json")?-48:-8)||y>(resource.equals("landmarks83.json")?132:50))throw new IOException("landmark exceeds checked envelope");
                    blocks.add(new Voxel(x,y,z,Material.valueOf(a.get(3).getAsString())));
                }
                plans.add(new Plan(obj.get("id").getAsString(),obj.get("boss").getAsString(),obj.has("altar")?obj.get("altar").getAsInt():0,List.copyOf(blocks)));
            }
        }catch(IOException ex){throw new IllegalStateException(ex);}
        journal=new PlacementJournal(Eventyr.get().getDataFolder().toPath().resolve("placement_journal/relic"),
                e->Eventyr.get().getLogger().log(java.util.logging.Level.SEVERE,"Relic placement journal",e));
        reload();
        task=dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.RelicLandmarks").runTaskTimer(Eventyr.get(),this::tick,1,1);
        // Read completed PDC markers only. This never places a block in an existing chunk.
        for(World w:Bukkit.getWorlds())for(Chunk c:w.getLoadedChunks())register(c);
    }
    @Override public void reload() {
        defs.clear();defaults.clear();
        for(var d:Eventyr.get().content().parse("structures",StructureDef.class))if("fresh76".equals(d.placement))defs.put(d.id,d);
        for(var b:Eventyr.get().content().parse("bosses",BossDef.class))defaults.put(b.id,b.enabled);
        fresh.clear();pendingPlan=null;
    }
    @Override public void disable(){if(task!=null)task.cancel();fresh.clear();pendingPlan=null;plans.clear();trials.clear();}
    private Plan blueprint(String id){return plans.stream().filter(p->p.id.equals(id)).findFirst().orElse(null);}
    private int altarOffset(String id){Plan p=blueprint(id);return p==null?0:p.altar;}
    private static Key key(Chunk c){return new Key(c.getWorld().getUID(),c.getX(),c.getZ());}
    @EventHandler(priority=EventPriority.MONITOR) public void populated(ChunkPopulateEvent e) {
        if(e.getWorld().getEnvironment()!=World.Environment.THE_END)fresh.put(key(e.getChunk()),age+WINDOW);
    }
    @EventHandler public void loaded(ChunkLoadEvent e){register(e.getChunk());}
    private void register(Chunk c) {
        String id=c.getPersistentDataContainer().get(SITE,PersistentDataType.STRING);
        Integer y=c.getPersistentDataContainer().get(HEIGHT,PersistentDataType.INTEGER);
        StructureDef d=defs.get(id);
        if(d==null||y==null)return;
        Block altar=c.getBlock(8,y+altarOffset(id),8);
        if(altar.getType()==Material.LODESTONE)BossModule.get().registerAltar(altar.getLocation(),d.boss);
    }
    private void tick() {
        age++;
        if(age%5==0)for(Player player:Bukkit.getOnlinePlayers()) {
            ExplorationTrials.Site site=trialSite(player.getLocation().getBlock());
            if(site!=null)trials.tick(player,site,age);else trials.forget(player);
        }
        if(age%20==0) {
            fresh.entrySet().removeIf(e->e.getValue()<age&&(pendingPlan==null||!pendingPlan.keys.contains(e.getKey())));
            for(Key k:List.copyOf(fresh.keySet()))if(pendingPlan==null&&RelicRules.centre(k.x,k.z))plan(k);
            discover();
        }
        advancePlan();
        for(var j:journal.jobs())if(!defs.containsKey(j.meta.get("plan")))journal.cancel(j.world,num(j,"cx"),num(j,"cz"));
        journal.tick(BLOCKS_PER_TICK,new LandmarkAccess() {
            @Override public int finishCost(PlacementJournal.Job j,PlacementJournal.ChunkPos c) {
                int cost=0;
                for(var v:j.cells)if(v.x()>>4==c.x()&&v.z()>>4==c.z()&&v.after().startsWith("minecraft:chest"))cost++;
                if(c.x()==num(j,"cx")&&c.z()==num(j,"cz"))cost++;
                return cost;
            }
            @Override public void finish(PlacementJournal.Job j,PlacementJournal.ChunkPos c){complete(j,c);}
            @Override public void rolledBack(PlacementJournal.Job j,PlacementJournal.ChunkPos c) {
                if(c.x()!=num(j,"cx")||c.z()!=num(j,"cz"))return;
                World w=world(j);var data=w.getChunkAt(c.x(),c.z()).getPersistentDataContainer();
                String id=j.meta.get("plan");
                if(id.equals(data.get(SITE,PersistentDataType.STRING))&&Objects.equals(data.get(HEIGHT,PersistentDataType.INTEGER),num(j,"y"))) {
                    data.remove(SITE);data.remove(HEIGHT);
                    Set<String> sites=completed(w,id);sites.remove(c.x()+":"+c.z());
                    w.getPersistentDataContainer().set(Keys.key("b76_sites_"+id),PersistentDataType.STRING,String.join(",",sites));
                    StructureDef d=defs.get(id);
                    if(d!=null)BossModule.get().unregisterAltar(new Location(w,c.x()*16+8,num(j,"y")+altarOffset(id),c.z()*16+8),d.boss);
                }
            }
        });
    }
    private static int num(PlacementJournal.Job j,String key){return Integer.parseInt(j.meta.get(key));}
    private void plan(Key centre) {
        if(journal.jobs().size()>=MAX_JOBS)return;
        World w=Bukkit.getWorld(centre.world);if(w==null)return;
        List<Key> keys=new ArrayList<>();
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++) {
            Key k=new Key(centre.world,centre.x+dx,centre.z+dz);
            if(!fresh.containsKey(k)||fresh.get(k)<age||!w.isChunkLoaded(k.x,k.z))return;
            Chunk c=w.getChunkAt(k.x,k.z);
            if(c.getInhabitedTime()>200||c.getTileEntities().length>0){keys.forEach(fresh::remove);fresh.remove(centre);return;}
            keys.add(k);
        }
        int x=centre.x*16+8,z=centre.z*16+8;
        double radius=w.getWorldBorder().getSize()/2;Location bc=w.getWorldBorder().getCenter();
        if(Math.abs(x-bc.getX())+32>radius||Math.abs(z-bc.getZ())+32>radius){keys.forEach(fresh::remove);return;}
        int index=w.getEnvironment()==World.Environment.NETHER?1:
                w.getMinHeight()<=-48&&w.getBiome(x,-42,z)==org.bukkit.block.Biome.DEEP_DARK?2:0;
        if(w.getEnvironment()==World.Environment.NORMAL) {
            String biome=w.getBiome(x,w.getSeaLevel(),z).getKey().getKey();
            String surface=w.getBiome(x,w.getHighestBlockYAt(x,z),z).getKey().getKey();
            if(ExplorationTrials.ocean(biome))index=3;
            else if(ExplorationTrials.mountain(surface))index=4;
        }
        Plan p=plans.get(index);StructureDef def=defs.get(p.id);
        if(def==null||!BossReserve.enabled(p.boss,defaults.getOrDefault(p.boss,false),false)){keys.forEach(fresh::remove);return;}
        Set<String> completed=completed(w,p.id);
        long queued=journal.jobs().stream().filter(j->j.world.equals(w.getUID())&&p.id.equals(j.meta.get("plan"))).count();
        if(completed.contains(centre.x+":"+centre.z)||def.max_per_world!=null&&completed.size()+queued>=def.max_per_world) {
            keys.forEach(fresh::remove);return;
        }
        int y;
        if(index==3) {
            y=w.getSeaLevel()-18;
            for(Key k:keys)if(!ExplorationTrials.ocean(w.getBiome(k.x*16+8,w.getSeaLevel(),k.z*16+8).getKey().getKey())) {keys.forEach(fresh::remove);return;}
            if(w.getBlockAt(x,w.getSeaLevel()-1,z).getType()!=Material.WATER){keys.forEach(fresh::remove);return;}
        } else if(index==4) {
            int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
            for(int dx=-24;dx<=24;dx+=8)for(int dz=-24;dz<=24;dz+=8) {
                int h=w.getHighestBlockYAt(x+dx,z+dz);low=Math.min(low,h);high=Math.max(high,h);
            }
            if(high-low>46||low<90||high+133>=w.getMaxHeight()){keys.forEach(fresh::remove);return;}
            y=high+1;
        } else if(index==0) {
            int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
            for(int dx=-28;dx<=28;dx+=7)for(int dz=-28;dz<=28;dz+=7) {
                int h=w.getHighestBlockYAt(x+dx,z+dz);low=Math.min(low,h);high=Math.max(high,h);
            }
            if(high-low>4||high<62||high>125){keys.forEach(fresh::remove);return;}
            y=high+1;
        } else if(index==1) {
            // Find a solid ledge below the roof, rather than anchoring atop Nether bedrock.
            y=-1;
            for(int test=36;test<=75;test++)if(w.getBlockAt(x,test-1,z).getType().isSolid()&&w.getBlockAt(x,test,z).isPassable()) {y=test;break;}
            if(y<0){keys.forEach(fresh::remove);return;}
        } else y=-48;
        pendingPlan=new PendingPlan(centre,keys,p,index,x,y,z);
    }
    private void advancePlan() {
        PendingPlan p=pendingPlan;if(p==null)return;
        World w=Bukkit.getWorld(p.centre.world);
        if(w==null){pendingPlan=null;return;}
        // Any edit or unload invalidates the entire admission, including earlier reads.
        for(Key k:p.keys)if(!fresh.containsKey(k)||!w.isChunkLoaded(k.x,k.z)) {
            pendingPlan=null;return;
        }
        long deadline=System.nanoTime()+PLAN_BUDGET_NS;int count=0;
        while(p.cursor<p.plan.blocks.size()&&count++<PLAN_CELLS_PER_TICK&&System.nanoTime()<deadline) {
            Voxel v=p.plan.blocks.get(p.cursor++);int yy=p.y+v.y;
            if(yy<=w.getMinHeight()||yy>=w.getMaxHeight()) {p.keys.forEach(fresh::remove);pendingPlan=null;return;}
            Block b=w.getBlockAt(p.x+v.x,yy,p.z+v.z);
            if(dk.ondskabensherre.eventyr.colosseum.ColosseumModule.protects(b.getLocation())||!natural(b.getType(),p.region)) {
                p.keys.forEach(fresh::remove);pendingPlan=null;return;
            }
            p.writes.add(new PlacementJournal.Cell(b.getX(),b.getY(),b.getZ(),b.getBlockData().getAsString(),v.material.createBlockData().getAsString()));
        }
        if(p.cursor<p.plan.blocks.size())return;
        p.keys.forEach(fresh::remove);
        List<PlacementJournal.ChunkPos> footprint=new ArrayList<>();
        for(Key k:p.keys)if(!k.equals(p.centre))footprint.add(new PlacementJournal.ChunkPos(k.x,k.z));
        footprint.add(new PlacementJournal.ChunkPos(p.centre.x,p.centre.z));
        pendingPlan=null;
        journal.submit(new PlacementJournal.Job(w.getUID(),Map.of("plan",p.plan.id,"cx",""+p.centre.x,"cz",""+p.centre.z,"y",""+p.y),p.writes,footprint));
    }

    static boolean natural(Material m,int region) {
        if(m==Material.AIR||m==Material.CAVE_AIR||m==Material.VOID_AIR)return true;
        if(region==3)return OCEAN_NATURAL.contains(m);
        if(region==4)return SURFACE_NATURAL.contains(m)||PEAK_NATURAL.contains(m);
        return (region==1?NETHER_NATURAL:region==2?DEEP_NATURAL:SURFACE_NATURAL).contains(m);
    }
    private void complete(PlacementJournal.Job j,PlacementJournal.ChunkPos chunk) {
        StructureDef d=defs.get(j.meta.get("plan"));if(d==null)throw new IllegalStateException("Missing landmark definition: "+j.meta);
        World w=Bukkit.getWorld(j.world);int x=num(j,"cx")*16+8,z=num(j,"cz")*16+8,y=num(j,"y");
        for(var v:j.cells)if(v.x()>>4==chunk.x()&&v.z()>>4==chunk.z()&&v.after().startsWith("minecraft:chest")) {
            if(w.getBlockAt(v.x(),v.y(),v.z()).getState() instanceof Chest c) {
                LootModule.get().fill(c.getBlockInventory(),d.loot_table,new Random(w.getSeed()^x*31L^z*17L^(v.x()-x)^(v.z()-z)));
            }
        }
        if(chunk.x()!=num(j,"cx")||chunk.z()!=num(j,"cz"))return;
        Plan plan=plans.stream().filter(p->p.id.equals(d.id)).findFirst().orElseThrow();
        if(plans.indexOf(plan)<3&&w.getBlockAt(x,y+1,z+4).getState() instanceof Sign sign) {
            var side=sign.getSide(Side.FRONT);
            side.line(0,net.kyori.adventure.text.Component.text(new String[]{"Hollow Bough Abbey","Furnace Drydock","Unwritten Reliquary"}[plans.indexOf(plan)]));
            side.line(1,net.kyori.adventure.text.Component.text("Offer at lodestone"));
            side.line(2,net.kyori.adventure.text.Component.text("Treasures: four chapels"));
            side.line(3,net.kyori.adventure.text.Component.text("/wiki boss:"+plan.boss));sign.setWaxed(true);sign.update(false,false);
        }
        Chunk c=w.getChunkAt(chunk.x(),chunk.z());
        c.getPersistentDataContainer().set(SITE,PersistentDataType.STRING,plan.id);
        c.getPersistentDataContainer().set(HEIGHT,PersistentDataType.INTEGER,y);
        Set<String> sites=completed(w,plan.id);sites.add(chunk.x()+":"+chunk.z());
        w.getPersistentDataContainer().set(Keys.key("b76_sites_"+plan.id),PersistentDataType.STRING,String.join(",",sites));
        register(c);
    }
    private static Set<String> completed(World w,String id) {
        String data=w.getPersistentDataContainer().getOrDefault(Keys.key("b76_sites_"+id),PersistentDataType.STRING,"");
        Set<String> sites=new TreeSet<>();if(!data.isEmpty())sites.addAll(Arrays.asList(data.split(",")));return sites;
    }
    private void discover() {
        for(Player p:Bukkit.getOnlinePlayers()) {
            Location l=p.getLocation();int cx=l.getBlockX()>>4,cz=l.getBlockZ()>>4;
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++) {
                if(!l.getWorld().isChunkLoaded(cx+dx,cz+dz))continue;
                Chunk c=l.getWorld().getChunkAt(cx+dx,cz+dz);
                String id=c.getPersistentDataContainer().get(SITE,PersistentDataType.STRING);if(id==null)continue;
                Integer y=c.getPersistentDataContainer().get(HEIGHT,PersistentDataType.INTEGER);StructureDef d=defs.get(id);
                boolean tall="skyward_spire".equals(id);
                if(d!=null&&y!=null&&(tall?l.getY()>=y-48&&l.getY()<=y+136:Math.abs(l.getY()-y)<("drowned_colossus".equals(id)?60:25))&&Math.abs(l.getX()-(c.getX()*16+8))<=32&&Math.abs(l.getZ()-(c.getZ()*16+8))<=32) {
                    String seen="b76_"+d.boss+"_found";
                    if(!p.getPersistentDataContainer().has(Keys.key(seen))) {
                        p.getPersistentDataContainer().set(Keys.key(seen),PersistentDataType.BYTE,(byte)1);
                        AdvancementModule.discover(p,seen);
                        p.sendMessage(net.kyori.adventure.text.Component.text(d.name+" - /wiki boss:"+d.boss));
                    }
                }
            }
        }
    }
    public boolean protectsBlast(Location at,double margin) {
        World w=at.getWorld();
        // PDC site markers live in the centre chunk; inspect the complete 5x5 footprint conservatively.
        int minX=(int)Math.floor((at.getX()-margin-40)/16),maxX=(int)Math.floor((at.getX()+margin+40)/16);
        int minZ=(int)Math.floor((at.getZ()-margin-40)/16),maxZ=(int)Math.floor((at.getZ()+margin+40)/16);
        for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++) {
            if(!w.isChunkLoaded(x,z))continue;
            if(w.getChunkAt(x,z).getPersistentDataContainer().has(SITE)||journal.busy(w.getUID(),x,z,receipts))return true;
        }
        return false;
    }
    private ExplorationTrials.Site trialSite(Block b) {
        int cx=Math.floorDiv(b.getX()>>4,24)*24+12,cz=Math.floorDiv(b.getZ()>>4,24)*24+12;
        World w=b.getWorld();
        if(!w.isChunkLoaded(cx,cz)||Math.abs(b.getX()-(cx*16+8))>31||Math.abs(b.getZ()-(cz*16+8))>31||journal.busy(w.getUID(),cx,cz,receipts))return null;
        var data=w.getChunkAt(cx,cz).getPersistentDataContainer();String id=data.get(SITE,PersistentDataType.STRING);
        Integer y=data.get(HEIGHT,PersistentDataType.INTEGER);
        return y==null||!("drowned_colossus".equals(id)||"skyward_spire".equals(id))?null:new ExplorationTrials.Site(id,w.getUID(),cx*16+8,y,cz*16+8);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void trialInteract(PlayerInteractEvent e) {
        if(e.getClickedBlock()==null||e.getAction()!=org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK||e.getHand()!=org.bukkit.inventory.EquipmentSlot.HAND)return;
        var site=trialSite(e.getClickedBlock());if(site!=null)trials.interact(e,site);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void trialBreak(BlockBreakEvent e) {
        var site=trialSite(e.getBlock());if(site!=null&&trials.sealed(e.getBlock(),site)) {
            e.setCancelled(true);e.getPlayer().sendActionBar(net.kyori.adventure.text.Component.text("The diving bells seal this coffer. Open it after solving their sequence."));
        }
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void trialJoinChest(BlockPlaceEvent e) {
        if(e.getBlock().getType()!=Material.CHEST)return;
        for(var face:List.of(org.bukkit.block.BlockFace.NORTH,org.bukkit.block.BlockFace.SOUTH,org.bukkit.block.BlockFace.EAST,org.bukkit.block.BlockFace.WEST)) {
            Block b=e.getBlock().getRelative(face);
            if(!b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4))continue;
            var s=trialSite(b);if(s!=null&&trials.sealed(b,s)){e.setCancelled(true);return;}
        }
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void trialTransfer(org.bukkit.event.inventory.InventoryMoveItemEvent e) {
        Location l=e.getSource().getLocation();if(l==null)return;
        var site=trialSite(l.getBlock());if(site!=null&&trials.sealed(l.getBlock(),site))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void trialOpen(org.bukkit.event.inventory.InventoryOpenEvent e) {
        Location l=e.getInventory().getLocation();if(l==null||!(e.getPlayer() instanceof Player p))return;
        var site=trialSite(l.getBlock());if(site!=null&&trials.sealed(l.getBlock(),site)&&!trials.allowed(p,site))e.setCancelled(true);
    }
    @EventHandler public void trialQuit(PlayerQuitEvent e){trials.forget(e.getPlayer());}
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void trialExplosion(EntityExplodeEvent e) {
        e.blockList().removeIf(b->{var s=trialSite(b);return s!=null&&trials.sealed(b,s);});
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void trialExplosionBlock(BlockExplodeEvent e) {
        e.blockList().removeIf(b->{var s=trialSite(b);return s!=null&&trials.sealed(b,s);});
    }
    private void touched(Block b){Key k=new Key(b.getWorld().getUID(),b.getX()>>4,b.getZ()>>4);fresh.remove(k);journal.cancel(k.world,k.x,k.z,receipts);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void place(BlockPlaceEvent e){touched(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void breakBlock(BlockBreakEvent e){touched(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void explode(EntityExplodeEvent e){e.blockList().forEach(this::touched);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void explodeBlock(BlockExplodeEvent e){e.blockList().forEach(this::touched);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void piston(BlockPistonExtendEvent e){touched(e.getBlock());e.getBlocks().forEach(b->{touched(b);touched(b.getRelative(e.getDirection()));});}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void retract(BlockPistonRetractEvent e){touched(e.getBlock());e.getBlocks().forEach(b->{touched(b);touched(b.getRelative(e.getDirection()));});}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void bucket(PlayerBucketEmptyEvent e){touched(e.getBlock());touched(e.getBlockClicked());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void flow(BlockFromToEvent e){touched(e.getBlock());touched(e.getToBlock());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void preparing(PlayerInteractEvent e){
        if(e.getClickedBlock()==null)return;
        Block clicked=e.getClickedBlock();
        Key k=new Key(clicked.getWorld().getUID(),clicked.getX()>>4,clicked.getZ()>>4);
        if(journal.busy(k.world,k.x,k.z,receipts))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void change(org.bukkit.event.entity.EntityChangeBlockEvent e){touched(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void bucketFill(PlayerBucketFillEvent e){touched(e.getBlock());touched(e.getBlockClicked());}
    @EventHandler public void unload(ChunkUnloadEvent e){Key k=key(e.getChunk());fresh.remove(k);}
}
