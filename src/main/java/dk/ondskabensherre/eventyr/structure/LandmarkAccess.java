package dk.ondskabensherre.eventyr.structure;

import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.*;
import org.bukkit.persistence.PersistentDataType;

/** All block/chunk access is guarded. No chunk loads or tickets, including during crash recovery. */
public class LandmarkAccess implements PlacementJournal.Access {
    protected World world(PlacementJournal.Job j){return Bukkit.getWorld(j.world);}
    @Override public boolean loaded(java.util.UUID id,PlacementJournal.ChunkPos c) {
        World w=Bukkit.getWorld(id);return w!=null&&w.isChunkLoaded(c.x(),c.z());
    }
    @Override public String read(java.util.UUID id,PlacementJournal.Cell c){return Bukkit.getWorld(id).getBlockAt(c.x(),c.y(),c.z()).getBlockData().getAsString();}
    @Override public void write(java.util.UUID id,PlacementJournal.Cell c,String data){Bukkit.getWorld(id).getBlockAt(c.x(),c.y(),c.z()).setBlockData(Bukkit.createBlockData(data),false);}
    private NamespacedKey key(PlacementJournal.Job j){return Keys.key("placement_"+j.id);}
    @Override public boolean acknowledged(PlacementJournal.Job j,PlacementJournal.ChunkPos c,boolean rollback) {
        return (rollback?"rollback":"placed").equals(world(j).getChunkAt(c.x(),c.z()).getPersistentDataContainer().get(key(j),PersistentDataType.STRING));
    }
    @Override public void acknowledge(PlacementJournal.Job j,PlacementJournal.ChunkPos c,boolean rollback) {
        world(j).getChunkAt(c.x(),c.z()).getPersistentDataContainer().set(key(j),PersistentDataType.STRING,rollback?"rollback":"placed");
    }
    @Override public int finishCost(PlacementJournal.Job j,PlacementJournal.ChunkPos c){return 0;}
    @Override public void finish(PlacementJournal.Job j,PlacementJournal.ChunkPos c){throw new UnsupportedOperationException("Use the builder's completion adapter");}
}
