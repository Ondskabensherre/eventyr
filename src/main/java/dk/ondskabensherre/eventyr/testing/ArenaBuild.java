package dk.ondskabensherre.eventyr.testing;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;

public final class ArenaBuild {
   public static final List<ArenaBuild.Label> LABELS = List.of(
      new ArenaBuild.Label(0, -12, "PRACTICE ARENA\nKeep items & XP on death\n/testing leave returns you home"),
      new ArenaBuild.Label(-10, 0, "DUMMIES ←\nT0 / T5 / T8 + Ward\nDamage & personal 10-second DPS"),
      new ArenaBuild.Label(10, 0, "BOSS PITS →\nRight-click the lectern\nOnly bosses you personally defeated"),
      new ArenaBuild.Label(0, 12, "FFA RING ↑\nEveryone inside can fight\nThe rest of the arena is PvP-safe"),
      new ArenaBuild.Label(0, -5, "ULTIMATE - step here"),
      new ArenaBuild.Label(-128, -18, "TRAINING GALLERY\nLeft: T0 · Middle: T5 · Right: T8\n/testing lobby"),
      new ArenaBuild.Label(0, 109, "FREE FOR ALL\nCross the gold ring to fight\n/testing lobby"),
      new ArenaBuild.Label(128, -50, "BOSS PIT 1\n/testing bosses · /testing pit 1\nNo loot or progression"),
      new ArenaBuild.Label(128, 206, "BOSS PIT 2\n/testing bosses · /testing pit 2\nNo loot or progression")
   );
   public static final List<ArenaBuild.Inscription> INSCRIPTIONS = List.of(
      new ArenaBuild.Inscription(0, 107, -23, "THE HALL OF TRIALS"),
      new ArenaBuild.Inscription(-128, 107, -23, "THE PROVING YARD"),
      new ArenaBuild.Inscription(0, 107, 104, "THE IRON CIRCLE"),
      new ArenaBuild.Inscription(128, 110, -48, "CINDER / SURTALDR"),
      new ArenaBuild.Inscription(128, 110, 208, "RIME / GLACIES"),
      new ArenaBuild.Inscription(-128, 104, 13, "PERSONAL DPS / LAST 10 SECONDS"),
      new ArenaBuild.Inscription(-12, 101, -12, "SURTALDR / EMBER"),
      new ArenaBuild.Inscription(12, 101, -12, "GLACIES / RIME"),
      new ArenaBuild.Inscription(-12, 101, 12, "THOR / STORM"),
      new ArenaBuild.Inscription(12, 101, 12, "VAELITH / VOID")
   );
   private final Map<ArenaBuild.Pos, Material> blocks = new LinkedHashMap<>();
   private final int f = 96;

   private void put(int x, int y, int z, Material m) {
      this.blocks.put(new ArenaBuild.Pos(x, y, z), m);
   }

   private void box(int x, int y, int z, int w, int h, int d, Material m) {
      for (int i = 0; i < w; i++) {
         for (int j = 0; j < h; j++) {
            for (int k = 0; k < d; k++) {
               this.put(x + i, y + j, z + k, m);
            }
         }
      }
   }

   private void base(int cx, int cz, int radius, Material stone) {
      for (int x = -radius; x <= radius; x++) {
         for (int z = -radius; z <= radius; z++) {
            if (Math.hypot(x, z) <= radius) {
               this.put(cx + x, 95, cz + z, Material.BEDROCK);
               this.put(cx + x, 96, cz + z, stone);
               double r = Math.hypot(x, z);

               for (int y = 1; y <= 7; y++) {
                  if (r > radius - 4 && r < radius - y / 2.0) {
                     this.put(cx + x, 95 - y, cz + z, Material.DEEPSLATE_BRICKS);
                  }
               }
            }
         }
      }
   }

   private void brazier(int x, int y, int z, boolean frost) {
      this.box(x - 1, y, z - 1, 3, 1, 3, Material.CHISELED_POLISHED_BLACKSTONE);
      this.put(x, y + 1, z, Material.IRON_CHAIN);
      this.put(x, y + 2, z, frost ? Material.SOUL_LANTERN : Material.LANTERN);

      for (int dx : new int[]{-1, 1}) {
         this.put(x + dx, y + 1, z, Material.IRON_BARS);
      }
   }

   private void gate(int x, int z, boolean alongZ, Material trim) {
      for (int u = -6; u <= 6; u++) {
         for (int y = 1; y <= 12; y++) {
            int ax = alongZ ? x + u : x;
            int az = alongZ ? z : z + u;
            boolean pier = Math.abs(u) >= 5 && y <= 9;
            boolean arch = y >= 8 + (4 - Math.min(4, Math.abs(u))) / 2 && y <= 11;
            if (pier || arch) {
               for (int t = -1; t <= 1; t++) {
                  this.put(ax + (alongZ ? 0 : t), 96 + y, az + (alongZ ? t : 0), y == 11 ? trim : Material.STONE_BRICKS);
               }
            }
         }
      }

      this.put(x, 108, z, Material.CHISELED_STONE_BRICKS);

      for (int u : new int[]{-7, 7}) {
         this.brazier(x + (alongZ ? u : 0), 96, z + (alongZ ? 0 : u), trim == Material.QUARTZ_PILLAR);
      }
   }

   private void colonnade(int cx, int cz, int inner, int outer, int height, Material wall, Material trim, int bays) {
      for (int x = -outer; x <= outer; x++) {
         for (int z = -outer; z <= outer; z++) {
            double r = Math.hypot(x, z);
            if (!(r < inner) && !(r > outer)) {
               double a = (Math.atan2(z, x) + (Math.PI * 2)) % (Math.PI * 2);
               double bay = a * bays / (Math.PI * 2);
               double offset = Math.abs(bay - Math.rint(bay));
               boolean aisle = Math.abs(x) <= 3 || Math.abs(z) <= 3;

               for (int y = 1; y <= height; y++) {
                  int level = (y - 1) % 8;
                  boolean arch = offset > 0.34 || level >= 6 || level == 5 && offset > 0.22;
                  if ((!aisle || y >= 7) && (arch || y == height)) {
                     this.put(cx + x, 96 + y, cz + z, y % 8 != 0 && y != height ? wall : trim);
                  }
               }
            }
         }
      }
   }

   private void stands(int cx, int cz, int from, int to, Material seat) {
      for (int x = -to; x <= to; x++) {
         for (int z = -to; z <= to; z++) {
            double r = Math.hypot(x, z);
            if (!(r < from) && !(r > to)) {
               int height = 1 + ((int)r - from) * 2;
               if (Math.abs(x) > 3 && Math.abs(z) > 3) {
                  for (int y = 1; y <= height; y++) {
                     this.put(cx + x, 96 + y, cz + z, y == height ? seat : Material.STONE_BRICKS);
                  }
               }
            }
         }
      }
   }

   private void stairs(int cx, int cz, int from, int to) {
      int rise = 1 + (to - from) * 2;

      for (int dir : new int[]{-1, 1}) {
         for (int i = 0; i <= rise; i++) {
            for (int side : new int[]{-6, -5, 5, 6}) {
               int z = cz + dir * (to - rise + i);

               for (int y = 1; y <= i; y++) {
                  this.put(cx + side, 96 + y, z, Material.STONE_BRICKS);
               }

               for (int y = i + 1; y <= i + 3; y++) {
                  this.blocks.remove(new ArenaBuild.Pos(cx + side, 96 + y, z));
               }
            }
         }
      }
   }

   private void statue(int x, int z, int kind) {
      this.box(x - 2, 97, z - 2, 5, 2, 5, Material.CHISELED_STONE_BRICKS);
      this.box(x - 1, 99, z - 1, 1, 3, 2, Material.POLISHED_ANDESITE);
      this.box(x + 1, 99, z - 1, 1, 2, 2, Material.POLISHED_ANDESITE);
      this.box(x - 2, 102, z - 1, 4, 3, 3, Material.STONE_BRICKS);
      this.box(x - 1, 105, z, 2, 2, 2, Material.CHISELED_STONE_BRICKS);
      this.box(x - 3, 103, z, 1, 2, 2, Material.CRACKED_STONE_BRICKS);
      this.put(x + 3, 97, z + 2, Material.COBBLESTONE);
      if (kind == 0) {
         this.box(x + 3, 99, z, 1, 7, 1, Material.OBSIDIAN);
         this.put(x + 3, 106, z, Material.SHROOMLIGHT);
      }

      if (kind == 1) {
         for (int dx : new int[]{-2, 2}) {
            this.box(x + dx, 106, z, 1, 3, 1, Material.PACKED_ICE);
            this.put(x + dx * 2, 108, z, Material.BLUE_ICE);
         }
      }

      if (kind == 2) {
         this.box(x + 3, 99, z, 1, 6, 1, Material.POLISHED_BASALT);
         this.box(x + 2, 105, z - 1, 4, 2, 3, Material.IRON_BLOCK);
      }

      if (kind == 3) {
         for (int dx : new int[]{-1, 1}) {
            this.box(x + dx * 3, 103, z + 1, 1, 4, 1, Material.OBSIDIAN);
            this.put(x + dx * 4, 106, z + 1, Material.CRYING_OBSIDIAN);
         }
      }
   }

   private void hub() {
      this.base(0, 0, 27, Material.SMOOTH_SANDSTONE);
      this.stands(0, 0, 18, 22, Material.SMOOTH_SANDSTONE);
      this.colonnade(0, 0, 24, 27, 19, Material.STONE_BRICKS, Material.CUT_SANDSTONE, 16);

      for (int k = 0; k < 4; k++) {
         int x = k % 2 == 0 ? -12 : 12;
         int z = k < 2 ? -12 : 12;
         this.statue(x, z, k);
         Material flag = new Material[]{Material.RED_BANNER, Material.LIGHT_BLUE_BANNER, Material.YELLOW_BANNER, Material.PURPLE_BANNER}[k];
         this.box(x - 3, 109, z, 1, 5, 1, Material.POLISHED_BASALT);
         this.put(x - 2, 112, z, flag);
         this.brazier(x + 4, 96, z + 4, k == 1);
      }

      this.gate(0, -23, true, Material.GOLD_BLOCK);
      this.gate(-23, 0, false, Material.GOLD_BLOCK);
      this.gate(23, 0, false, Material.GOLD_BLOCK);
      this.gate(0, 23, true, Material.GOLD_BLOCK);
   }

   private void pit(int cx, int cz, boolean frost) {
      Material floor = frost ? Material.SMOOTH_QUARTZ : Material.POLISHED_BLACKSTONE;
      Material wall = frost ? Material.QUARTZ_BRICKS : Material.POLISHED_BLACKSTONE_BRICKS;
      Material accent = frost ? Material.BLUE_ICE : Material.OBSIDIAN;
      Material glow = frost ? Material.SEA_LANTERN : Material.SHROOMLIGHT;
      this.base(cx, cz, 55, floor);

      for (int x = -39; x <= 39; x++) {
         for (int z = -39; z <= 39; z++) {
            int ax = Math.abs(x);
            int az = Math.abs(z);
            int r = Math.max(ax, az);
            boolean seal = ax == az && r < 24
               || ax <= 1 && az < 28
               || az <= 1 && ax < 28
               || Math.abs(ax + az - 35) <= 1 && r < 28
               || r >= 31 && r <= 33 && (ax + az) % 9 < 5
               || r < 5 && (ax + az) % 3 == 0;
            if (seal) {
               this.put(cx + x, 96, cz + z, (ax + az) % 11 == 0 ? glow : accent);
            }
         }
      }

      this.stands(cx, cz, 49, 54, frost ? Material.QUARTZ_SLAB : Material.POLISHED_BLACKSTONE_BRICK_SLAB);
      this.colonnade(cx, cz, 54, 55, 17, wall, frost ? Material.QUARTZ_PILLAR : Material.GILDED_BLACKSTONE, 24);

      for (int x = -49; x <= 49; x++) {
         for (int zx = -49; zx <= 49; zx++) {
            if (Math.hypot(x, zx) > 47.0 && Math.hypot(x, zx) <= 49.0 && Math.abs(x) > 4 && Math.abs(zx) > 4) {
               for (int y = 1; y <= 5; y++) {
                  this.put(cx + x, 96 + y, cz + zx, (x + zx) % 7 == 0 ? accent : wall);
               }

               this.put(cx + x, 102, cz + zx, frost ? Material.QUARTZ_SLAB : Material.POLISHED_BLACKSTONE_BRICK_SLAB);
            }
         }
      }

      for (int dx : new int[]{-1, 1}) {
         for (int dz : new int[]{-1, 1}) {
            int x = cx + dx * 33;
            int zxx = cz + dz * 33;
            this.box(x - 3, 103, zxx - 3, 7, 1, 7, wall);

            for (int i = 0; i <= 8; i++) {
               for (int w = -1; w <= 1; w++) {
                  this.put(x + dx * i, 103, zxx + w, wall);
                  if (w != 0) {
                     this.put(x + dx * i, 104, zxx + w, Material.IRON_BARS);
                  }
               }
            }

            for (int u = -3; u <= 3; u++) {
               this.put(x + u, 104, zxx + 3, Material.IRON_BARS);
               this.put(x + 3, 104, zxx + u, Material.IRON_BARS);
            }

            for (int y = 8; y <= 17; y++) {
               this.put(x - 3, 96 + y, zxx - 3, Material.IRON_CHAIN);
            }

            this.put(x - 3, 102, zxx - 3, frost ? Material.SOUL_LANTERN : Material.LANTERN);
            this.box(x + dx * 2, 97, zxx + dz * 2, 1, 5, 1, glow);
            this.put(x, 109, zxx, frost ? Material.LIGHT_BLUE_BANNER : Material.RED_BANNER);
            this.brazier(cx + dx * 40, 96, cz + dz * 18, frost);
         }
      }

      this.gate(cx, cz - 48, true, frost ? Material.QUARTZ_PILLAR : Material.GILDED_BLACKSTONE);
   }

   private void yard() {
      this.base(-128, 0, 28, Material.COARSE_DIRT);
      this.colonnade(-128, 0, 26, 28, 9, Material.STONE_BRICKS, Material.STRIPPED_SPRUCE_LOG, 16);
      this.gate(-128, -23, true, Material.GOLD_BLOCK);

      for (int tier = 0; tier < 3; tier++) {
         int x = -140 + tier * 12;
         this.box(x - 3, 96, 2, 7, 1, 7, Material.SPRUCE_PLANKS);
         this.box(x - 1, 96, 4, 3, 1, 3, Material.GILDED_BLACKSTONE);
         Material dummy = tier == 0 ? Material.OAK_LOG : Material.IRON_BLOCK;
         this.box(x, 97, 7, 1, 3, 1, dummy);
         this.box(x - 1, 99, 7, 3, 1, 1, dummy);
         this.put(x, 100, 7, tier == 0 ? Material.CARVED_PUMPKIN : Material.CHISELED_POLISHED_BLACKSTONE);
         this.box(x - 1, 98, 16, 3, 3, 1, Material.WHITE_TERRACOTTA);
         this.put(x, 99, 15, Material.RED_TERRACOTTA);
         this.box(x - 1, 97, 17, 3, 1, 1, Material.STRIPPED_SPRUCE_LOG);
      }

      for (int x : new int[]{-150, -106}) {
         this.box(x, 97, -10, 1, 4, 1, Material.SPRUCE_LOG);
         this.box(x, 97, -3, 1, 4, 1, Material.SPRUCE_LOG);
         this.box(x, 99, -9, 1, 1, 6, Material.STRIPPED_SPRUCE_LOG);

         for (int z = -8; z <= -4; z += 2) {
            this.box(x, 97, z, 1, 2, 1, Material.IRON_BARS);
            this.put(x, 100, z, Material.IRON_BLOCK);
         }
      }

      this.box(-135, 101, 14, 15, 4, 1, Material.DARK_OAK_PLANKS);

      for (int x : new int[]{-135, -121}) {
         this.box(x, 97, 14, 1, 11, 1, Material.SPRUCE_LOG);
         this.box(x, 105, 14, 1, 3, 1, Material.IRON_CHAIN);
      }

      this.box(-135, 108, 14, 15, 1, 1, Material.STRIPPED_SPRUCE_LOG);
      this.brazier(-147, 96, -16, false);
      this.brazier(-109, 96, -16, false);
   }

   private void ffa() {
      this.base(0, 128, 32, Material.PACKED_MUD);

      for (int x = -27; x <= 27; x++) {
         for (int z = -27; z <= 27; z++) {
            if (Math.abs(Math.hypot(x, z) - 27.0) < 0.65) {
               this.put(x, 96, z + 128, Material.GOLD_BLOCK);
            }
         }
      }

      this.colonnade(0, 128, 30, 32, 10, Material.DEEPSLATE_BRICKS, Material.CHISELED_STONE_BRICKS, 16);

      for (int[] p : new int[][]{{-13, -10}, {13, 10}, {-13, 10}, {13, -10}}) {
         this.box(p[0] - 1, 97, 128 + p[1] - 1, 3, 4, 3, Material.POLISHED_BASALT);
         this.put(p[0], 101, 128 + p[1], Material.POINTED_DRIPSTONE);
      }

      this.box(-6, 97, 151, 13, 6, 6, Material.STONE_BRICKS);
      this.box(-6, 103, 151, 13, 1, 6, Material.DARK_OAK_PLANKS);
      this.box(-6, 104, 151, 13, 1, 1, Material.IRON_BARS);

      for (int x : new int[]{-6, 6}) {
         this.box(x, 104, 152, 1, 5, 1, Material.QUARTZ_PILLAR);
      }

      this.box(-7, 109, 150, 15, 1, 7, Material.RED_TERRACOTTA);

      for (int i = 0; i < 6; i++) {
         this.box(7, 97, 151 + i, 2, i + 1, 1, Material.STONE_BRICKS);
      }

      this.gate(0, 104, true, Material.GOLD_BLOCK);
   }

   private void bridge(int x1, int z1, int x2, int z2) {
      int n = Math.max(Math.abs(x2 - x1), Math.abs(z2 - z1));
      boolean east = x1 != x2;

      for (int i = 0; i <= n; i++) {
         int x = x1 + (x2 - x1) * i / n;
         int z = z1 + (z2 - z1) * i / n;
         boolean island = false;

         for (int[] c : new int[][]{{0, 0, 27}, {-128, 0, 28}, {0, 128, 32}, {128, 0, 55}, {128, 256, 55}}) {
            if (Math.hypot(x - c[0], z - c[1]) < c[2] - 1) {
               island = true;
               break;
            }
         }

         if (!island) {
            for (int s = -3; s <= 3; s++) {
               int bx = x + (east ? 0 : s);
               int bz = z + (east ? s : 0);
               this.put(bx, 96, bz, Math.abs(s) == 3 ? Material.POLISHED_DEEPSLATE : Material.SMOOTH_STONE);
               int depth = 2 + (int)(5.0 * Math.pow(Math.abs(i % 24 - 12) / 12.0, 2.0));

               for (int y = 1; y <= depth; y++) {
                  this.put(bx, 96 - y, bz, Material.STONE_BRICKS);
               }

               if (Math.abs(s) == 3) {
                  this.put(bx, 97, bz, Material.STONE_BRICK_WALL);
                  if (i % 12 == 0) {
                     this.box(bx, 97, bz, 1, 3, 1, Material.CHISELED_STONE_BRICKS);
                     this.put(bx, 100, bz, Material.LANTERN);
                  }
               }
            }
         }
      }
   }

   public static Map<ArenaBuild.Pos, Material> geometry() {
      ArenaBuild a = new ArenaBuild();
      a.bridge(0, 0, -128, 0);
      a.bridge(0, 0, 128, 0);
      a.bridge(0, 0, 0, 128);
      a.bridge(128, 0, 128, 256);
      a.hub();
      a.yard();
      a.ffa();
      a.pit(128, 0, false);
      a.pit(128, 256, true);
      a.stairs(0, 0, 18, 22);
      a.stairs(128, 0, 49, 54);
      a.stairs(128, 256, 49, 54);

      for (int[] line : new int[][]{{-128, 0, 128, 0}, {0, 0, 0, 128}, {128, 0, 128, 256}}) {
         int n = Math.max(Math.abs(line[2] - line[0]), Math.abs(line[3] - line[1]));

         for (int i = 0; i <= n; i++) {
            for (int w = -2; w <= 2; w++) {
               for (int y = 1; y <= 5; y++) {
                  int x = line[0] + (line[2] - line[0]) * i / n + (line[0] == line[2] ? w : 0);
                  int z = line[1] + (line[3] - line[1]) * i / n + (line[1] == line[3] ? w : 0);
                  a.blocks.remove(new ArenaBuild.Pos(x, 96 + y, z));
               }
            }
         }
      }

      a.put(0, 96 + 1, -5, Material.HEAVY_WEIGHTED_PRESSURE_PLATE);
      a.put(10, 96 + 1, 0, Material.LECTERN);
      return Collections.unmodifiableMap(a.blocks);
   }

   public record Inscription(int x, int y, int z, String text) {
   }

   public record Label(int x, int z, String text) {
   }

   public record Pos(int x, int y, int z) {
   }
}
