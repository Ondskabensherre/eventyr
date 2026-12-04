package dk.ondskabensherre.eventyr.structure;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

/** Write-ahead landmark plans. Chunk-local receipts are saved with the blocks they acknowledge.
 * Terminal plans are deliberately retained: a journal fsync does not imply a Minecraft chunk save.
 * Recovery rechecks unacknowledged chunks, even when a previous process reached the end of the plan. */
public final class PlacementJournal {
    public record Cell(int x,int y,int z,String before,String after) {}
    public record ChunkPos(int x,int z) {}
    public static final class Job {
        public String id=UUID.randomUUID().toString();
        public UUID world;
        public Map<String,String> meta;
        public List<Cell> cells;
        public List<ChunkPos> chunks;
        private transient State state;
        private transient int cursor;
        private transient boolean dirty;
        public Job(UUID world,Map<String,String> meta,List<Cell> cells,List<ChunkPos> chunks) {
            this.world=world;this.meta=Map.copyOf(meta);this.cells=List.copyOf(cells);this.chunks=List.copyOf(chunks);
            state=new State();
        }
    }
    private static final class State { boolean rollback, finished; int attempted, failures; }
    public interface Access {
        boolean loaded(UUID world,ChunkPos chunk);
        default int inspectionCost(){return 0;}
        default boolean mutable(UUID world,Cell cell){return true;}
        String read(UUID world,Cell cell);
        void write(UUID world,Cell cell,String data);
        boolean acknowledged(Job job,ChunkPos chunk,boolean rollback);
        void acknowledge(Job job,ChunkPos chunk,boolean rollback);
        /** Number of block-entity writes in finish, charged to the same tick budget. */
        int finishCost(Job job,ChunkPos chunk);
        void finish(Job job,ChunkPos chunk);
        default void rolledBack(Job job,ChunkPos chunk) {}
    }
    private static final Gson JSON=new Gson();
    private final Path dir;
    private final Consumer<Exception> errors;
    private final List<Job> jobs=new ArrayList<>();
    private final Map<String,Job> history=new LinkedHashMap<>();
    private boolean healthy=true;
    private final boolean retainHistory;
    public PlacementJournal(Path dir,Consumer<Exception> errors) {this(dir,errors,false);}
    /** Only explicit undo ledgers retain completed plans in memory; ordinary landmark builders release them. */
    public PlacementJournal(Path dir,Consumer<Exception> errors,boolean retainHistory) {
        this.dir=dir;this.errors=errors;this.retainHistory=retainHistory;
        try {
            if(!Files.exists(dir))return;
            try(var paths=Files.list(dir)) {
                for(Path p:paths.filter(p->p.toString().endsWith(".plan.json")).sorted().toList()) {
                    Job j=JSON.fromJson(Files.readString(p),Job.class);
                    if(j==null||j.id==null||!p.getFileName().toString().equals(j.id+".plan.json")||j.world==null||j.meta==null||j.cells==null||j.chunks==null||j.chunks.isEmpty())throw new IOException("Invalid placement plan: "+p);
                    UUID.fromString(j.id);
                    Set<String> positions=new HashSet<>();
                    for(Cell c:j.cells)if(c.before==null||c.after==null||!j.chunks.contains(new ChunkPos(c.x>>4,c.z>>4))||!positions.add(c.x+":"+c.y+":"+c.z))throw new IOException("Invalid placement cell: "+p);
                    Path s=statePath(j);
                    j.state=Files.exists(s)?JSON.fromJson(Files.readString(s),State.class):new State();
                    if(j.state==null||j.state.attempted<0||j.state.attempted>j.cells.size())throw new IOException("Invalid placement progress: "+s);
                    jobs.add(j);if(retainHistory)history.put(j.id,j);
                }
            }
        }catch(Exception e){healthy=false;errors.accept(e);}
    }
    /** Includes terminal plans retained for owner undo and chunk-save recovery. */
    public boolean healthy(){return healthy;}
    /** Includes terminal plans still checking chunk-save receipts after restart. */
    public boolean pending(){return !jobs.isEmpty();}
    public List<Job> pendingJobs(){return List.copyOf(jobs);}
    public List<Job> history(){return List.copyOf(history.values());}
    public String status(Job j){return j.state.rollback?(j.state.finished?"undone":"undoing"):(j.state.finished?"complete":"placing");}
    public boolean undo(String id) {
        Job j=history.get(id);
        if(!healthy||j==null||j.state.rollback)return false;
        j.state.finished=false;j.state.rollback=true;j.cursor=0;j.dirty=true;
        if(!jobs.contains(j))jobs.add(j);
        return persist(j);
    }
    public List<Job> jobs(){return jobs.stream().filter(j->!j.state.finished).toList();}
    public boolean submit(Job j) {
        if(!healthy)return false;
        try {
            // All original BlockData and authored replacements are durable before the first batch.
            atomic(dir.resolve(j.id+".plan.json"),JSON.toJson(j));
            save(j);jobs.add(j);if(retainHistory)history.put(j.id,j);return true;
        }catch(Exception e){healthy=false;errors.accept(e);return false;}
    }
    public void cancel(UUID world,int x,int z) {
        cancel(world,x,z,null);
    }
    public void cancel(UUID world,int x,int z,Access access) {
        ChunkPos chunk=new ChunkPos(x,z);
        for(Job j:jobs)if(j.world.equals(world)&&j.chunks.contains(chunk)&&pending(j,chunk,access)&&!j.state.rollback) {
            j.state.finished=false;j.state.rollback=true;j.cursor=0;j.dirty=true;
            persist(j); // A failed cancellation is retried before any more block writes.
        }
    }
    public boolean busy(UUID world,int x,int z) {
        return busy(world,x,z,null);
    }
    public boolean busy(UUID world,int x,int z,Access access) {
        ChunkPos chunk=new ChunkPos(x,z);
        return jobs.stream().anyMatch(j->j.world.equals(world)&&j.chunks.contains(chunk)&&pending(j,chunk,access));
    }
    private boolean pending(Job j,ChunkPos chunk,Access access) {
        // A terminal file may be ahead of the saved chunk. Protect that recovery window too,
        // including mutation events arriving before the first scheduled recovery tick.
        return !j.state.finished||access!=null&&access.loaded(j.world,chunk)&&!access.acknowledged(j,chunk,j.state.rollback);
    }
    private Path statePath(Job j){return dir.resolve(j.id+".state.json");}
    private void save(Job j)throws IOException {atomic(statePath(j),JSON.toJson(j.state));j.dirty=false;}
    private boolean persist(Job j){try{save(j);return true;}catch(Exception e){errors.accept(e);return false;}}
    public void tick(int budget,Access access) {
        if(!healthy)return;
        for(var it=jobs.iterator();it.hasNext()&&budget>0;) {
            Job j=it.next();
            try {
                if(j.dirty&&!persist(j))continue;
                boolean rollback=j.state.rollback;
                // Placement waits for its entire footprint. Rollback can drain one loaded chunk at a time.
                if(!rollback&&!j.state.finished&&j.chunks.stream().anyMatch(c->!access.loaded(j.world,c)))continue;
                int limit=rollback?j.state.attempted:j.cells.size();
                int end=Math.min(limit,j.cursor+budget);
                if(!rollback&&end>j.state.attempted){j.state.attempted=end;j.dirty=true;if(!persist(j))continue;}
                boolean conflict=false;
                while(j.cursor<end) {
                    Cell c=j.cells.get(j.cursor++);ChunkPos chunk=new ChunkPos(c.x>>4,c.z>>4);
                    if(!access.loaded(j.world,chunk)||access.acknowledged(j,chunk,rollback))continue;
                    budget-=access.inspectionCost();
                    if(!access.mutable(j.world,c))continue;
                    String current=access.read(j.world,c);
                    if(rollback) {
                        if(!c.before.equals(c.after)&&current.equals(c.after)){budget-=1-access.inspectionCost();access.write(j.world,c,c.before);}
                    }else if(current.equals(c.before)) {
                        if(!c.before.equals(c.after)){budget-=1-access.inspectionCost();access.write(j.world,c,c.after);}
                    }else if(!current.equals(c.after)&&!j.state.finished) {
                        j.state.rollback=true;j.cursor=0;j.dirty=true;persist(j);conflict=true;break;
                    }
                }
                if(conflict||j.cursor<limit)continue;
                // Finalize each chunk once. The caller orders the activation/centre chunk last.
                boolean done=true;
                for(ChunkPos c:j.chunks) {
                    if(!access.loaded(j.world,c)){done=false;continue;}
                    if(access.acknowledged(j,c,rollback))continue;
                    int cost=rollback?0:access.finishCost(j,c);
                    if(cost>budget){done=false;break;}
                    budget-=cost;
                    if(!rollback)access.finish(j,c);else access.rolledBack(j,c);
                    access.acknowledge(j,c,rollback);
                }
                if(done){j.state.finished=true;j.dirty=true;if(persist(j))it.remove();}
                else j.cursor=0; // Revisit chunks skipped during rollback; acknowledged chunks stay untouched.
            }catch(Exception e){
                j.cursor=0;
                // Repeated placement/finalization failure is a failed job, not a permanent partial landmark.
                // Rollback failures keep their receipt and retry as chunks/storage become available.
                if(!j.state.rollback) {
                    if(++j.state.failures>=3){j.state.finished=false;j.state.rollback=true;}
                    j.dirty=true;persist(j);
                }
                errors.accept(e);
            }
        }
    }
    private static void atomic(Path target,String json)throws IOException {
        long started = System.nanoTime();
        try {
            Files.createDirectories(target.getParent());
            Path temp=target.resolveSibling(target.getFileName()+".tmp");
            try(FileChannel ch=FileChannel.open(temp,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE)) {
                ByteBuffer data=StandardCharsets.UTF_8.encode(json);while(data.hasRemaining())ch.write(data);ch.force(true);
            }
            Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { dk.ondskabensherre.eventyr.Perf.counter("io/Landmark/journal").add(System.nanoTime() - started); }
    }
}
