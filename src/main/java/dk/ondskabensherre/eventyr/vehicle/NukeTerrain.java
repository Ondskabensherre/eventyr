package dk.ondskabensherre.eventyr.vehicle;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.structure.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import java.util.*;

/** Incremental read/plan phase followed by the shared fsynced write-ahead journal. */
final class NukeTerrain {
    final PlacementJournal journal;
    private Plan plan;
    private static final int R=NukeRules.CRATER, SIDE=R*2+1, HEIGHT=38;
    private final LandmarkAccess access=new LandmarkAccess() {
        @Override public int inspectionCost(){return 1;}
        @Override public boolean mutable(UUID world,PlacementJournal.Cell c) {
            Block b=Bukkit.getWorld(world).getBlockAt(c.x(),c.y(),c.z());
            return NukeSafety.safeBlock(b);
        }
        @Override public void finish(PlacementJournal.Job j,PlacementJournal.ChunkPos c) {}
    };
    private static final class Plan {
        final Location at;final String pilot;int cursor;
        final List<PlacementJournal.Cell> cells=new ArrayList<>();
        final Set<PlacementJournal.ChunkPos> chunks=new LinkedHashSet<>();
        Plan(Location at,String pilot){this.at=at.clone();this.pilot=pilot;}
    }
    NukeTerrain() {
        journal=new PlacementJournal(Eventyr.get().getDataPath().resolve("placement_journal/nuke"),
                e->Eventyr.get().getLogger().log(java.util.logging.Level.SEVERE,"Nuke journal",e),true);
    }
    boolean busy(){return !journal.healthy()||plan!=null||journal.pending();}
    void start(Location at,UUID pilot){if(!busy())plan=new Plan(at,pilot.toString());}
    void tick() {
        if(plan!=null)advance();
        // Recheck protection at every batch, including recovery after a config or structure change.
        for(var j:journal.pendingJobs())if(!journal.status(j).startsWith("undo")) {
            World w=Bukkit.getWorld(j.world);
            if(w!=null&&NukeSafety.refusal(new Location(w,Double.parseDouble(j.meta.get("x")),Double.parseDouble(j.meta.get("y")),Double.parseDouble(j.meta.get("z"))),90)!=null)journal.undo(j.id);
        }
        journal.tick(Math.clamp(Eventyr.get().getConfig().getInt("nuke.blocks_per_tick",128),16,256),access);
    }
    private void advance() {
        Plan p=plan;World w=p.at.getWorld();
        if(NukeSafety.refusal(p.at,90)!=null){plan=null;return;}
        long end=System.nanoTime()+2_000_000;
        for(int inspected=0;p.cursor<SIDE*SIDE*HEIGHT&&inspected<512&&System.nanoTime()<end;inspected++) {
            int i=p.cursor++,column=i/HEIGHT,dy=i%HEIGHT-24,dx=column%SIDE-R,dz=column/SIDE-R;
            double distance=Math.hypot(dx,dz);
            if(distance>R||dy<NukeRules.floor(distance)-1||dy>12*(1-distance*distance/(R*R)))continue;
            int x=p.at.getBlockX()+dx,y=p.at.getBlockY()+dy,z=p.at.getBlockZ()+dz;
            if(y<=w.getMinHeight()||y>=w.getMaxHeight())continue;
            if(!w.isChunkLoaded(x>>4,z>>4)){plan=null;return;}
            Block b=w.getBlockAt(x,y,z);
            if(b.getType().isAir()||!NukeSafety.safeBlock(b))continue;
            Material replacement=Material.AIR;
            if(dy==NukeRules.floor(distance)-1) {
                int hash=Math.floorMod(x*7349+z*9151,29);
                replacement=hash<2?Material.MAGMA_BLOCK:hash<6?Material.BLACK_STAINED_GLASS:distance>29?Material.BLACKSTONE:Material.BASALT;
            }
            String before=b.getBlockData().getAsString(),after=replacement.createBlockData().getAsString();
            if(!before.equals(after)) {
                p.cells.add(new PlacementJournal.Cell(x,y,z,before,after));
                p.chunks.add(new PlacementJournal.ChunkPos(x>>4,z>>4));
            }
        }
        if(p.cursor<SIDE*SIDE*HEIGHT)return;
        plan=null;
        if(p.cells.isEmpty())return;
        var job=new PlacementJournal.Job(w.getUID(),Map.of("type","nuke","pilot",p.pilot,"x",Double.toString(p.at.getX()),
                "y",Double.toString(p.at.getY()),"z",Double.toString(p.at.getZ())),p.cells,new ArrayList<>(p.chunks));
        if(journal.submit(job)) {
            Eventyr.get().getLogger().info("Nuke crater journal "+job.id+" ("+p.cells.size()+" blocks)");
            var owner=Bukkit.getPlayer(dk.ondskabensherre.eventyr.admin.OwnerControl.OWNER);
            if(owner!=null)VFx.tell(owner,"Crater recorded: /nuke undo "+job.id,0xFFCC88);
        }
    }
}
