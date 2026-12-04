package dk.ondskabensherre.eventyr.mole;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Map.Entry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

final class MoleTerrain implements BorePath.Terrain {
   static final NamespacedKey BUILT = Keys.key("mole_player_blocks");
   static final Set<Material> ROCK = Set.of(Material.NETHERRACK, Material.BLACKSTONE, Material.BASALT, Material.SMOOTH_BASALT);
   private final MoleModule module;
   final Player player;
   final World world;
   private final Set<Long> held = new HashSet<>();
   private final Set<Long> requested = new HashSet<>();
   private final Map<BorePath.Cell, Boolean> cache = new HashMap<>();
   private final Set<BorePath.Cell> rejected = new HashSet<>();
   private final Set<Long> failed = new HashSet<>();
   private final Map<BorePath.Cell, Boolean> natural = new LinkedHashMap<BorePath.Cell, Boolean>(65536, 0.75F, true) {
      {
         Objects.requireNonNull(MoleTerrain.this);
      }

      @Override
      protected boolean removeEldestEntry(Entry<BorePath.Cell, Boolean> entry) {
         return this.size() > 65536;
      }
   };
   private final Map<Long, Set<String>> placements = new HashMap<>();
   private final Map<BorePath.Cell, Integer> scans = new HashMap<>();
   private final Set<BorePath.Cell> surveyed = new HashSet<>();
   private long revision = -1L;
   boolean active = true;
   private int cutIndex;
   private BorePath.Cell cutting;
   String failure;
   private MoleModule.Stop own;
   private final List<BorePath.Cell> exempt = new ArrayList<>();

   MoleTerrain(MoleModule module, Player player) {
      this.module = module;
      this.player = player;
      this.world = player.getWorld();
   }

   void endpoints(MoleModule.Stop station, BorePath.Cell... cells) {
      this.own = station;
      this.exempt.clear();
      if (station != null) {
         this.exempt.add(new BorePath.Cell(station.x(), station.y(), station.z()));
      }

      for (BorePath.Cell c : cells) {
         if (c != null) {
            this.exempt.add(c);
         }
      }

      this.cache.clear();
   }

   private boolean nearEndpoint(BorePath.Cell c) {
      for (BorePath.Cell e : this.exempt) {
         if (Math.abs(c.x() - e.x()) <= 16 && Math.abs(c.z() - e.z()) <= 16 && Math.abs(c.y() - e.y()) <= 12) {
            return true;
         }
      }

      return false;
   }

   static long key(int x, int z) {
      return (long)x << 32 | z & 4294967295L;
   }

   static String mark(Block b) {
      return (b.getX() & 15) + "," + b.getY() + "," + (b.getZ() & 15);
   }

   static boolean natural(Material m) {
      if (!m.isAir() && !ROCK.contains(m)) {
         switch (m) {
            case LAVA:
            case BEDROCK:
            case GRAVEL:
            case SOUL_SAND:
            case SOUL_SOIL:
            case MAGMA_BLOCK:
            case NETHER_GOLD_ORE:
            case NETHER_QUARTZ_ORE:
            case ANCIENT_DEBRIS:
            case GLOWSTONE:
            case CRIMSON_NYLIUM:
            case WARPED_NYLIUM:
            case CRIMSON_STEM:
            case WARPED_STEM:
            case NETHER_WART_BLOCK:
            case WARPED_WART_BLOCK:
            case SHROOMLIGHT:
            case CRIMSON_ROOTS:
            case WARPED_ROOTS:
            case CRIMSON_FUNGUS:
            case WARPED_FUNGUS:
            case NETHER_SPROUTS:
            case WEEPING_VINES:
            case WEEPING_VINES_PLANT:
            case TWISTING_VINES:
            case TWISTING_VINES_PLANT:
            case BROWN_MUSHROOM:
            case RED_MUSHROOM:
            case FIRE:
            case SOUL_FIRE:
            case BONE_BLOCK:
               break;
            default:
               return false;
         }
      }

      return true;
   }

   static boolean diggable(Material m) {
      return natural(m) && !m.isAir() && m != Material.LAVA && m != Material.BEDROCK && m != Material.ANCIENT_DEBRIS;
   }

   private static boolean ore(Material m) {
      return m == Material.NETHER_GOLD_ORE || m == Material.NETHER_QUARTZ_ORE || m == Material.GLOWSTONE;
   }

   private void refresh() {
      if (this.revision != this.module.terrainRevision) {
         this.revision = this.module.terrainRevision;
         this.cache.clear();
         this.natural.clear();
         this.placements.clear();
         this.scans.clear();
         this.surveyed.clear();
         this.rejected.clear();
         this.cutIndex = 0;
      }
   }

   private boolean build(Block b) {
      long k = key(b.getX() >> 4, b.getZ() >> 4);
      Set<String> marks = this.placements.computeIfAbsent(k, unused -> {
         String raw = b.getChunk().getPersistentDataContainer().getOrDefault(BUILT, PersistentDataType.STRING, "");
         return new HashSet<>(Arrays.asList(raw.split(";")));
      });
      return marks.contains(mark(b)) || !natural(b.getType());
   }

   private Boolean buffer(BorePath.Cell c) {
      return true;
   }

   static boolean placed(Block b) {
      String raw = b.getChunk().getPersistentDataContainer().get(BUILT, PersistentDataType.STRING);
      return raw != null && raw.contains(";" + mark(b) + ";");
   }

   private Boolean ready(BorePath.Cell c) {
      for (int x = c.x() - 12 >> 4; x <= c.x() + 12 >> 4; x++) {
         for (int z = c.z() - 12 >> 4; z <= c.z() + 12 >> 4; z++) {
            long k = key(x, z);
            if (this.failed.contains(k)) {
               return false;
            }

            if (!this.held.contains(k)) {
               if (this.held.size() >= 96) {
                  this.failure = "The route needs too many chunks. Choose a nearer destination.";
                  return false;
               }

               if (!this.world.isChunkLoaded(x, z)) {
                  if (this.requested.isEmpty()) {
                     this.requested.add(k);
                     int cx = x;
                     int cz = z;
                     this.world.getChunkAtAsync(x, z).whenComplete((chunk, error) -> {
                        if (this.active && this.module.running()) {
                           dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mole.MoleTerrain").runTask(Eventyr.get(), () -> {
                              this.requested.remove(k);
                              if (this.active) {
                                 if (error != null) {
                                    this.failed.add(k);
                                 } else {
                                    this.module.ticket(this.world, cx, cz);
                                    this.held.add(k);
                                 }
                              }
                           });
                        }
                     });
                  }

                  return null;
               }

               this.module.ticket(this.world, x, z);
               this.held.add(k);
            }
         }
      }

      return true;
   }

   @Override
   public Boolean open(BorePath.Cell c) {
      this.refresh();
      if (this.rejected.contains(c)) {
         return false;
      } else {
         Boolean old = this.cache.get(c);
         if (old != null) {
            return old;
         } else {
            Boolean ready = this.ready(c);
            if (ready != null && ready) {
               boolean ok = this.check(c, true);
               if (ok && this.changes(c)) {
                  Boolean safe = this.buffer(c);
                  if (safe == null) {
                     return null;
                  }

                  ok = safe;
               }

               this.cache.put(c, ok);
               return ok;
            } else {
               return ready;
            }
         }
      }
   }

   private boolean changes(BorePath.Cell c) {
      for (int x = -2; x <= 2; x++) {
         for (int z = -2; z <= 2; z++) {
            for (int y = -1; y <= 4; y++) {
               Material t = this.world.getBlockAt(c.x() + x, c.y() + y, c.z() + z).getType();
               boolean inside = Math.abs(x) <= 1 && Math.abs(z) <= 1 && y >= 0 && y <= 3;
               boolean floor = Math.abs(x) <= 1 && Math.abs(z) <= 1 && y == -1;
               if (inside && !t.isAir() || floor && (t.isAir() || t == Material.LAVA) || !inside && t == Material.LAVA) {
                  return true;
               }
            }
         }
      }

      return false;
   }

   private boolean check(BorePath.Cell c, boolean events) {
      return c.y() >= this.world.getMinHeight() + 6 && c.y() <= Math.min(118, this.world.getMaxHeight() - 8)
         ? this.world.getWorldBorder().isInside(new Location(this.world, c.x() + 2.5, c.y(), c.z() + 2.5))
            && this.world.getWorldBorder().isInside(new Location(this.world, c.x() - 2, c.y(), c.z() - 2))
         : false;
   }

   boolean cut(BorePath.Cell c, int[] budget, long deadline) {
      this.refresh();
      if (!c.equals(this.cutting)) {
         this.cutting = c;
         this.cutIndex = 0;
      }

      if (this.cutIndex == 0 && !this.check(c, true)) {
         this.rejected.add(c);
         this.failure = "The tunnel meets protected terrain or a build. Replotting around it.";
         return false;
      } else {
         if (this.changes(c)) {
            Boolean safe = this.buffer(c);
            if (safe == null) {
               return false;
            }

            if (!safe) {
               this.rejected.add(c);
               this.failure = "The tunnel comes within ten blocks of a build or station. Replotting.";
               return false;
            }
         }

         while (this.cutIndex < 300 && budget[0] > 0 && System.nanoTime() < deadline) {
            int pass = this.cutIndex / 150;
            int i = this.cutIndex++ % 150;
            int x = i % 5 - 2;
            int z = i / 5 % 5 - 2;
            int y = i / 25 - 1;
            Block b = this.world.getBlockAt(c.x() + x, c.y() + y, c.z() + z);
            Material type = b.getType();
            boolean inside = Math.abs(x) <= 1 && Math.abs(z) <= 1 && y >= 0 && y <= 3;
            boolean floor = Math.abs(x) <= 1 && Math.abs(z) <= 1 && y == -1;
            if ((pass != 0 || !inside) && (pass != 1 || inside)) {
               Material to = inside ? Material.AIR : Material.BASALT;
               boolean change = inside && !type.isAir() || floor && (type.isAir() || type == Material.LAVA) || !inside && type == Material.LAVA;
               if (change
                  && !(b.getState() instanceof TileState)
                  && type != Material.BEDROCK
                  && type != Material.END_PORTAL_FRAME
                  && type != Material.END_PORTAL
                  && type != Material.NETHER_PORTAL
                  && type != Material.BARRIER) {
                  if (inside && ore(type)) {
                     for (ItemStack drop : b.getDrops()) {
                        this.world.dropItemNaturally(this.player.getLocation(), drop);
                     }
                  }

                  b.setType(to, false);
                  budget[0]--;
               }
            }
         }

         return this.cutIndex == 300;
      }
   }

   void trim(BorePath.Cell at) {
      for (long k : new ArrayList<>(this.held)) {
         if (Math.abs((int)(k >> 32) - (at.x() >> 4)) > 3 || Math.abs((int)k - (at.z() >> 4)) > 3) {
            this.module.unticket(this.world, (int)(k >> 32), (int)k);
            this.held.remove(k);
         }
      }
   }

   void invalidate() {
      this.cache.clear();
      this.natural.clear();
      this.placements.clear();
      this.scans.clear();
      this.surveyed.clear();
      this.cutting = null;
      this.cutIndex = 0;
   }

   boolean stillOpen(BorePath.Cell cell) {
      this.refresh();
      boolean ok = this.check(cell, true) && (!this.changes(cell) || this.surveyed.contains(cell));
      if (!ok) {
         this.rejected.add(cell);
      }

      return ok;
   }

   void close() {
      this.active = false;

      for (long k : this.held) {
         this.module.unticket(this.world, (int)(k >> 32), (int)k);
      }

      this.held.clear();
   }
}
