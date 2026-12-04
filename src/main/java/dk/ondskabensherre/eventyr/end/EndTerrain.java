package dk.ondskabensherre.eventyr.end;

import com.google.gson.*;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.structure.PlacementJournal;
import dk.ondskabensherre.eventyr.structure.LandmarkAccess;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.world.*;
import org.bukkit.persistence.PersistentDataType;

/** Only newly populated, still loaded chunks enter the short-lived placement window. Never loads a neighbour. */
final class EndTerrain implements Listener {
    static final NamespacedKey SITE=Keys.key("end63_site"), HEIGHT=Keys.key("end63_height"), COOLDOWN=Keys.key("end63_cooldown");
    private record Key(UUID world,int x,int z) {}
    private record Voxel(int x,int y,int z,Material material) {}
    private final Map<Key,Integer> fresh=new HashMap<>();
    private final List<List<Voxel>> plans=new ArrayList<>();
    private PlacementJournal journal;
    private final LandmarkAccess receipts=new LandmarkAccess();
    private int age;
    boolean protectsBlast(Location at,double margin) {
        if(journal==null)return true;
        World w=at.getWorld();
        int minX=(int)Math.floor((at.getX()-margin-32)/16),maxX=(int)Math.floor((at.getX()+margin+32)/16);
        int minZ=(int)Math.floor((at.getZ()-margin-32)/16),maxZ=(int)Math.floor((at.getZ()+margin+32)/16);
        for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++) {
            if(!w.isChunkLoaded(x,z))continue;
            if(w.getChunkAt(x,z).getPersistentDataContainer().has(SITE)||journal.busy(w.getUID(),x,z,receipts))return true;
        }
        return false;
    }
    void load() {
        plans.clear();
        journal=new PlacementJournal(Eventyr.get().getDataFolder().toPath().resolve("placement_journal/end"),
                e->Eventyr.get().getLogger().log(java.util.logging.Level.SEVERE,"End placement journal",e));
        try(var in=EndTerrain.class.getClassLoader().getResourceAsStream("end63_landmarks.json")) {
            if(in==null)throw new IOException("missing landmark plans");
            for(JsonElement plan:JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonArray()) {
                List<Voxel> voxels=new ArrayList<>();
                for(JsonElement el:plan.getAsJsonArray()) {var a=el.getAsJsonArray();voxels.add(new Voxel(a.get(0).getAsInt(),a.get(1).getAsInt(),a.get(2).getAsInt(),Material.valueOf(a.get(3).getAsString())));}
                plans.add(List.copyOf(voxels));
            }
        }catch(IOException e){throw new IllegalStateException("End landmark plans unavailable",e);}
    }
    @EventHandler(priority=EventPriority.MONITOR) public void populated(ChunkPopulateEvent e) {
        Chunk c=e.getChunk();
        if(c.getWorld().getEnvironment()!=World.Environment.THE_END||!EndRegions.outer(c.getX()*16,c.getZ()*16))return;
        // ChunkPopulateEvent is only emitted during initial population, never on an ordinary reload.
        fresh.put(key(c),age+160);
        decorate(c);
    }
    private static Key key(Chunk c){return new Key(c.getWorld().getUID(),c.getX(),c.getZ());}
    static boolean natural(Material m){return m.isAir()||m==Material.END_STONE||m==Material.CHORUS_PLANT||m==Material.CHORUS_FLOWER;}
    private void decorate(Chunk c) {
        // Reserve the nine-chunk landmark footprint for the authored plan.
        if(Math.abs(Math.floorMod(c.getX(),16)-8)<=1&&Math.abs(Math.floorMod(c.getZ(),16)-8)<=1)return;
        int r=EndRegions.region(c.getX()*16,c.getZ()*16);
        // Eight small hand-shaped outcrops maximum per new chunk, wholly inside that chunk.
        for(int i=0;i<3;i++) {
            int x=3+Math.floorMod(c.getX()*31+c.getZ()*17+i*7,10),z=3+Math.floorMod(c.getZ()*23+i*3,10);
            int y=c.getWorld().getHighestBlockYAt((c.getX()<<4)+x,(c.getZ()<<4)+z);
            if(y<45||y>100||c.getBlock(x,y,z).getType()!=Material.END_STONE)continue;
            int height=2+Math.floorMod(c.getX()+c.getZ()+i,5);
            for(int dy=1;dy<=height;dy++) {
                Block b=c.getBlock(x,y+dy,z);if(!b.getType().isAir())break;
                b.setType(r==0?(dy==height?Material.SEA_LANTERN:Material.CYAN_STAINED_GLASS):r==1?(dy==height?Material.SHROOMLIGHT:Material.CUT_COPPER):Material.PURPUR_PILLAR,false);
            }
            if(r==2&&c.getBlock(x+1,y+height,z).getType().isAir())c.getBlock(x+1,y+height,z).setType(Material.END_ROD,false);
        }
    }
    void tick() {
        age++;
        if(age%20==0) {
            fresh.entrySet().removeIf(e->e.getValue()<age);
            for(Key k:List.copyOf(fresh.keySet()))if(EndRegions.site(k.x,k.z))plan(k);
        }
        journal.tick(192,new LandmarkAccess() {
            @Override public int finishCost(PlacementJournal.Job j,PlacementJournal.ChunkPos c){return c.x()==num(j,"cx")&&c.z()==num(j,"cz")?1:0;}
            @Override public void rolledBack(PlacementJournal.Job j,PlacementJournal.ChunkPos c) {
                if(c.x()!=num(j,"cx")||c.z()!=num(j,"cz"))return;
                var data=world(j).getChunkAt(c.x(),c.z()).getPersistentDataContainer();
                if(Objects.equals(data.get(HEIGHT,PersistentDataType.INTEGER),num(j,"y"))) {
                    data.remove(SITE);data.remove(HEIGHT);
                }
            }
            @Override public void finish(PlacementJournal.Job j,PlacementJournal.ChunkPos c) {
                if(c.x()!=num(j,"cx")||c.z()!=num(j,"cz"))return;
                World w=world(j);int y=num(j,"y"),r=num(j,"region");
                Block marker=w.getBlockAt(c.x()*16+8,y+1,c.z()*16+5);
                if(marker.getState() instanceof org.bukkit.block.Sign sign) {
                    var side=sign.getSide(org.bukkit.block.sign.Side.FRONT);
                    side.line(0,net.kyori.adventure.text.Component.text(new String[]{"Tuning Garden","Observatory","Silent Nave"}[r]));
                    side.line(1,net.kyori.adventure.text.Component.text("Touch the lodestone"));
                    side.line(2,net.kyori.adventure.text.Component.text(r==0?"Play the score":"Claim the sigil"));
                    side.line(3,net.kyori.adventure.text.Component.text("/endjourney"));sign.setWaxed(true);sign.update(false,false);
                }
                Chunk center=w.getChunkAt(c.x(),c.z());
                center.getPersistentDataContainer().set(SITE,PersistentDataType.INTEGER,r);
                center.getPersistentDataContainer().set(HEIGHT,PersistentDataType.INTEGER,y);
            }
        });
    }
    private static int num(PlacementJournal.Job j,String key){return Integer.parseInt(j.meta.get(key));}
    private void plan(Key k) {
        World w=Bukkit.getWorld(k.world);if(w==null||journal.jobs().size()>=2)return;
        List<Key> keys=new ArrayList<>();
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++) {
            Key p=new Key(k.world,k.x+dx,k.z+dz);
            if(!fresh.containsKey(p)||!w.isChunkLoaded(p.x,p.z))return;
            Chunk c=w.getChunkAt(p.x,p.z);
            if(c.getInhabitedTime()>200||c.getTileEntities().length>0)return;
            keys.add(p);
        }
        int x=k.x*16+8,z=k.z*16+8,y=60;
        for(int dx=-20;dx<=20;dx+=4)for(int dz=-20;dz<=20;dz+=4)y=Math.max(y,w.getHighestBlockYAt(x+dx,z+dz)+1);
        if(y>102)return;
        int r=EndRegions.region(x,z);List<PlacementJournal.Cell> writes=new ArrayList<>();
        for(Voxel v:plans.get(r)) {
            Block b=w.getBlockAt(x+v.x,y+v.y,z+v.z);
            if(!natural(b.getType())&&b.getType()!=v.material) {keys.forEach(fresh::remove);return;}
            writes.add(new PlacementJournal.Cell(b.getX(),b.getY(),b.getZ(),b.getBlockData().getAsString(),v.material.createBlockData().getAsString()));
        }
        keys.forEach(fresh::remove);
        List<PlacementJournal.ChunkPos> footprint=new ArrayList<>();
        for(Key key:keys)if(!key.equals(k))footprint.add(new PlacementJournal.ChunkPos(key.x,key.z));
        footprint.add(new PlacementJournal.ChunkPos(k.x,k.z));
        journal.submit(new PlacementJournal.Job(k.world,Map.of("cx",""+k.x,"cz",""+k.z,"y",""+y,"region",""+r),writes,footprint));
    }
    private void touched(Block b) {
        Key k=new Key(b.getWorld().getUID(),b.getX()>>4,b.getZ()>>4);fresh.remove(k);
        journal.cancel(k.world,k.x,k.z,receipts);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void place(BlockPlaceEvent e){touched(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void breakBlock(BlockBreakEvent e){touched(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void explode(org.bukkit.event.entity.EntityExplodeEvent e){e.blockList().forEach(this::touched);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void explodeBlock(BlockExplodeEvent e){e.blockList().forEach(this::touched);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void piston(BlockPistonExtendEvent e){touched(e.getBlock());e.getBlocks().forEach(b->{touched(b);touched(b.getRelative(e.getDirection()));});}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void retract(BlockPistonRetractEvent e){touched(e.getBlock());e.getBlocks().forEach(b->{touched(b);touched(b.getRelative(e.getDirection()));});}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void flow(BlockFromToEvent e){touched(e.getBlock());touched(e.getToBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void change(org.bukkit.event.entity.EntityChangeBlockEvent e){touched(e.getBlock());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void bucket(org.bukkit.event.player.PlayerBucketEmptyEvent e){touched(e.getBlock());touched(e.getBlockClicked());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void bucketFill(org.bukkit.event.player.PlayerBucketFillEvent e){touched(e.getBlock());touched(e.getBlockClicked());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void preparing(org.bukkit.event.player.PlayerInteractEvent e){
        if(e.getClickedBlock()!=null){Block b=e.getClickedBlock();if(journal.busy(b.getWorld().getUID(),b.getX()>>4,b.getZ()>>4,receipts))e.setCancelled(true);}
    }
    @EventHandler public void unload(ChunkUnloadEvent e){fresh.remove(key(e.getChunk()));}
    void clear(){fresh.clear(); /* Durable jobs resume on enable; never drain beyond the tick budget on disable. */}
}
