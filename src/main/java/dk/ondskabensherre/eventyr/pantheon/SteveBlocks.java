package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Eventyr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

/**
 * Every block feral Steve changes is temporary. The first time a position is touched its original BlockData is
 * recorded (in memory and in a crash journal on disk); restore() / restoreAll() put it back exactly. Changes are
 * applied through a queue with a per-tick budget so a floor collapse never lands as one huge tick. If the server dies
 * mid-fight, recover(world) replays the journal the next time the Pantheon world is prepared.
 */
final class SteveBlocks {
   static final int BUDGET = 260;
   final World world;
   final Map<SteveBlocks.Pos, String> originals = new LinkedHashMap<>();
   final Deque<SteveBlocks.Op> queue = new ArrayDeque<>();
   boolean dirty;
   int age;

   SteveBlocks(World world) {
      this.world = world;
   }

   static Path journal() {
      return Eventyr.get().getDataFolder().toPath().resolve("steve_blocks.journal");
   }

   /** Queue a temporary change. Returns false when the block is outside loaded chunks. */
   boolean set(Block b, Material m) {
      return this.set(b, m.createBlockData());
   }

   boolean set(Block b, BlockData data) {
      if (b.getWorld() != this.world || !this.world.isChunkLoaded(b.getX() >> 4, b.getZ() >> 4)) {
         return false;
      } else {
         SteveBlocks.Pos pos = new SteveBlocks.Pos(b.getX(), b.getY(), b.getZ());
         if (!this.originals.containsKey(pos)) {
            this.originals.put(pos, b.getBlockData().getAsString());
            this.dirty = true;
         }

         this.queue.add(new SteveBlocks.Op(pos, data));
         return true;
      }
   }

   /** True when Steve may build here: only air, never the Hall's own blocks. */
   static boolean free(Block b) {
      return b.getType().isAir();
   }

   boolean touched(Block b) {
      return this.originals.containsKey(new SteveBlocks.Pos(b.getX(), b.getY(), b.getZ()));
   }

   void restore(Block b) {
      SteveBlocks.Pos pos = new SteveBlocks.Pos(b.getX(), b.getY(), b.getZ());
      // Keep the receipt until fight cleanup: a queued restore may be interrupted by stop/unload.
      String original = this.originals.get(pos);
      if (original != null) {
         this.dirty = true;
         this.queue.add(new SteveBlocks.Op(pos, Bukkit.createBlockData(original)));
      }
   }

   void restore(List<Block> blocks) {
      for (Block b : blocks) {
         this.restore(b);
      }
   }

   void tick() {
      this.age++;
      // Journal before changing the world, including the first tick of a new block batch.
      if (this.dirty && !this.save()) return;

      for (int i = 0; i < BUDGET && !this.queue.isEmpty(); i++) {
         SteveBlocks.Op op = this.queue.poll();
         if (this.world.isChunkLoaded(op.pos.x >> 4, op.pos.z >> 4)) {
            this.world.getBlockAt(op.pos.x, op.pos.y, op.pos.z).setBlockData(op.data, false);
         }
      }
   }

   /** Puts every touched block back at once (fight end, stop, disable, unload). */
   void restoreAll() {
      this.queue.clear();

      for (var it = this.originals.entrySet().iterator(); it.hasNext();) {
         Entry<SteveBlocks.Pos, String> e = it.next();
         try {
            SteveBlocks.Pos p = e.getKey();
            this.world.getBlockAt(p.x, p.y, p.z).setBlockData(Bukkit.createBlockData(e.getValue()), false);
            it.remove();
         } catch (RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Steve block restore failed at " + e.getKey(), (Throwable)ex);
         }
      }

      this.dirty = true;
      this.save(); // Failed restores remain in the journal for recovery.
   }

   boolean save() {
      try {
         if (this.originals.isEmpty()) {
            Files.deleteIfExists(journal());
         } else {
            List<String> lines = new ArrayList<>(this.originals.size() + 1);
            lines.add(this.world.getName());
            this.originals.forEach((p, d) -> lines.add(p.x + " " + p.y + " " + p.z + " " + d));
            Files.createDirectories(journal().getParent());
            Path temp = journal().resolveSibling("steve_blocks.journal.tmp");
            Files.write(temp, lines, StandardCharsets.UTF_8);
            Files.move(temp, journal(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         }
         this.dirty = false;
         return true;
      } catch (IOException ex) {
         Eventyr.get().getLogger().log(Level.WARNING, "Steve block journal could not be written", (Throwable)ex);
         return false;
      }
   }

   /** Replays a journal left by a crash. Safe to call any time no Steve fight is running. */
   static void recover(World world) {
      Path f = journal();
      if (world != null && Files.exists(f)) {
         try {
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            if (!lines.isEmpty() && lines.getFirst().equals(world.getName())) {
               int n = 0;

               for (String line : lines.subList(1, lines.size())) {
                  String[] bits = line.split(" ", 4);
                  if (bits.length == 4) {
                     world.getBlockAt(Integer.parseInt(bits[0]), Integer.parseInt(bits[1]), Integer.parseInt(bits[2]))
                        .setBlockData(Bukkit.createBlockData(bits[3]), false);
                     n++;
                  }
               }

               Files.deleteIfExists(f);
               Eventyr.get().getLogger().info("Restored " + n + " Hall blocks left by an interrupted Steve fight.");
            }
         } catch (IOException | RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Steve block journal recovery failed; journal kept", (Throwable)ex);
         }
      }
   }

   record Pos(int x, int y, int z) {
   }

   record Op(SteveBlocks.Pos pos, BlockData data) {
   }
}
