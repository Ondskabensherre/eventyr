package dk.ondskabensherre.eventyr.pantheon;

import java.util.ArrayList;
import java.util.List;

public final class PantheonPlan {
   public static final int FLOOR = 96;
   public static final int THOR_Z = -410;
   public static final int ZEUS_X = 352;
   public static final int ZEUS_Z = -112;
   public static final int ZEUS_Y = 133;

   private PantheonPlan() {
   }

   public static List<PantheonPlan.Stroke> build() {
      PantheonPlan.Builder b = new PantheonPlan.Builder();
      b.island(0, 0, 118, false);

      for (int i = 0; i < 5; i++) {
         double a = (-Math.PI / 2) + i * Math.PI * 2.0 / 5.0;
         int x = (int)Math.round(360.0 * Math.cos(a));
         int z = (int)Math.round(360.0 * Math.sin(a));
         b.island(x, z, i == 0 ? 108 : 78, i == 0);
         b.road(a, i == 0);
      }

      b.hall();
      b.asgard();
      OlympusPlan.build(b);
      GodRoadPlan.build(b);
      b.strokes.addAll(PantheonRealmPlan.build());
      return List.copyOf(b.strokes);
   }

   static final class Builder {
      final List<PantheonPlan.Stroke> strokes = new ArrayList<>();

      void box(int x, int y, int z, int xx, int yy, int zz, String m) {
         this.strokes.add(new PantheonPlan.Stroke(Math.min(x, xx), Math.min(y, yy), Math.min(z, zz), Math.max(x, xx), Math.max(y, yy), Math.max(z, zz), m));
      }

      void point(int x, int y, int z, String m) {
         this.box(x, y, z, x, y, z, m);
      }

      void disk(int cx, int cz, int r, int y, String m) {
         for (int x = -r; x <= r; x++) {
            int z = (int)Math.floor(Math.sqrt(r * r - x * x));
            this.box(cx + x, y, cz - z, cx + x, y, cz + z, m);
         }
      }

      void ring(int cx, int cz, int r, int y, String m) {
         for (int d = 0; d < 720; d++) {
            double a = d * Math.PI / 360.0;
            this.point(cx + (int)Math.round(Math.cos(a) * r), y, cz + (int)Math.round(Math.sin(a) * r), m);
         }
      }

      void island(int cx, int cz, int r, boolean frost) {
         for (int y = 42; y <= 95; y += 3) {
            int rr = (int)(r * Math.pow((y - 38) / 57.0, 0.6));

            for (int x = -rr; x <= rr; x++) {
               int dz = (int)Math.sqrt(Math.max(0, rr * rr - x * x));
               int fringe = Math.abs(x * 17 + y * 7) % 5;
               this.box(cx + x, y, cz - dz + fringe, cx + x, y + 2, cz + dz - fringe, y < 70 ? "OBSIDIAN" : "DEEPSLATE");
            }
         }

         this.disk(cx, cz, r, 96, frost ? "SNOW_BLOCK" : "POLISHED_BLACKSTONE_BRICKS");

         for (int k = 0; k < 7; k++) {
            double a = k * 2.399;
            int x = cx + (int)(Math.cos(a) * r * 0.84);
            int z = cz + (int)(Math.sin(a) * r * 0.84);
            this.box(x, 52, z, x + 2, 85, z + 2, "CRYING_OBSIDIAN");
         }
      }

      void road(double a, boolean rainbow) {
         String[] colors = new String[]{
            "RED_STAINED_GLASS",
            "ORANGE_STAINED_GLASS",
            "YELLOW_STAINED_GLASS",
            "LIME_STAINED_GLASS",
            "LIGHT_BLUE_STAINED_GLASS",
            "BLUE_STAINED_GLASS",
            "PURPLE_STAINED_GLASS"
         };

         for (int t = 76; t <= 291; t++) {
            int x = (int)Math.round(Math.cos(a) * t);
            int z = (int)Math.round(Math.sin(a) * t);

            for (int s = -5; s <= 5; s++) {
               int xx = x + (int)Math.round(-Math.sin(a) * s);
               int zz = z + (int)Math.round(Math.cos(a) * s);
               boolean broken = rainbow && (t >= 173 && t <= 181 || t >= 224 && t <= 231);
               if (!broken || Math.abs(s) <= 1) {
                  this.point(
                     xx, 96, zz, Math.abs(s) > 3 ? "GILDED_BLACKSTONE" : (broken ? "OBSIDIAN" : (rainbow ? colors[s + 3] : "CHISELED_POLISHED_BLACKSTONE"))
                  );
                  if (t % 18 == 0 && Math.abs(s) == 5) {
                     this.box(xx, 97, zz, xx, 100, zz, "END_ROD");
                  }
               }
            }
         }
      }

      void hall() {
         this.disk(0, 0, 77, 97, "POLISHED_BLACKSTONE_BRICKS");

         for (int x = -74; x <= 74; x++) {
            for (int z = -74; z <= 74; z++) {
               double radius = Math.hypot(x, z);
               double a = Math.atan2(z, x);
               if (!(radius > 74.0) && !(radius < 20.0)) {
                  if ((int)Math.floor((a + Math.PI) * 10.0 / Math.PI) % 2 == 0) {
                     this.point(x, 97, z, "QUARTZ_BRICKS");
                  }

                  if (Math.abs(Math.sin(a * 5.0)) < 0.025) {
                     this.point(x, 97, z, "GOLD_BLOCK");
                  }
               }
            }
         }

         for (int r : new int[]{18, 19, 38, 61, 75, 76}) {
            this.ring(0, 0, r, 97, r < 20 ? "SEA_LANTERN" : "GOLD_BLOCK");
         }

         this.disk(0, 0, 17, 97, "CHISELED_POLISHED_BLACKSTONE");

         for (int k = 0; k < 5; k++) {
            for (int t = 0; t < 23; t++) {
               double a = k * Math.PI * 2.0 / 5.0;
               int x = (int)(Math.cos(a) * t);
               int zx = (int)(Math.sin(a) * t);
               this.point(x, 97, zx, "SEA_LANTERN");
               if (t % 4 == 0) {
                  this.point(x + 1, 97, zx + 1, "PEARLESCENT_FROGLIGHT");
               }
            }
         }

         for (int i = 0; i < 20; i++) {
            double a = i * Math.PI / 10.0;
            int x = (int)Math.round(Math.cos(a) * 70.0);
            int zx = (int)Math.round(Math.sin(a) * 70.0);
            int h = i != 3 && i != 4 && i != 13 ? 36 : 15;
            this.box(x - 3, 98, zx - 3, x + 3, 100, zx + 3, "CHISELED_QUARTZ_BLOCK");
            this.box(x - 2, 101, zx - 2, x + 2, 98 + h, zx + 2, i % 3 == 0 ? "POLISHED_BLACKSTONE_BRICKS" : "QUARTZ_PILLAR");

            for (int y : new int[]{106, 119, 130}) {
               if (y < 98 + h) {
                  this.box(x - 3, y, zx - 3, x + 3, y, zx + 3, "GOLD_BLOCK");
               }
            }

            this.box(x - 4, 98 + h, zx - 4, x + 4, 100 + h, zx + 4, "GILDED_BLACKSTONE");
         }

         for (int i = 0; i < 32; i++) {
            for (int tx = 0; tx <= 52; tx++) {
               if ((i < 4 || i > 8) && (i < 19 || i > 22) && (tx <= 35 || i % 3 == 0)) {
                  double a = i * Math.PI / 16.0;
                  double p = tx * Math.PI / 104.0;
                  int x = (int)Math.round(70.0 * Math.cos(p) * Math.cos(a));
                  int zx = (int)Math.round(70.0 * Math.cos(p) * Math.sin(a));
                  int yx = 135 + (int)Math.round(47.0 * Math.sin(p));
                  this.box(x - 1, yx, zx - 1, x + 1, yx + 1, zx + 1, i % 4 == 0 ? "GILDED_BLACKSTONE" : "SMOOTH_QUARTZ");
               }
            }
         }

         for (int yx : new int[]{140, 149, 158}) {
            int r = (int)(70.0 * Math.sqrt(1.0 - Math.pow((yx - 135) / 47.0, 2.0)));

            for (int d = 0; d < 360; d++) {
               if ((d <= 40 || d >= 95) && (d <= 210 || d >= 265)) {
                  double a = Math.toRadians(d);
                  this.point((int)(r * Math.cos(a)), yx, (int)(r * Math.sin(a)), "CHISELED_QUARTZ_BLOCK");
               }
            }
         }

         for (int i = 0; i < 5; i++) {
            double a = (-Math.PI / 2) + i * Math.PI * 2.0 / 5.0;
            int x = (int)(76.0 * Math.cos(a));
            int zx = (int)(76.0 * Math.sin(a));
            this.gate(x, zx, a, i);
            int txx = (int)(53.0 * Math.cos(a + 0.37));
            int tz = (int)(53.0 * Math.sin(a + 0.37));
            this.box(txx - 4, 98, tz - 4, txx + 4, 101, tz + 4, "POLISHED_BLACKSTONE");
            this.box(txx - 5, 102, tz - 4, txx + 5, 116, tz - 2, "QUARTZ_BRICKS");
            this.box(txx - 3, 106, tz - 1, txx + 3, 115, tz - 1, "POLISHED_BLACKSTONE");
            this.box(txx - 5, 117, tz - 4, txx + 5, 117, tz - 2, "GOLD_BLOCK");
            this.box(txx - 3, 118, tz - 4, txx + 3, 118, tz - 2, "GOLD_BLOCK");

            for (int s : new int[]{-1, 1}) {
               this.box(txx + s * 4, 102, tz - 1, txx + s * 4, 105, tz + 3, "GOLD_BLOCK");
            }

            String[][] glyphs = new String[][]{
               {"..#..", "..##.", "..#.#", "..##.", "..#..", "..#..", "..#.."},
               {"#.#.#", "#.#.#", "#####", "..#..", "..#..", "..#..", ".###."},
               {".###.", ".#.#.", ".###.", "..#..", "#####", "..#..", "..#.."},
               {"#####", ".....", "#####", ".#.#.", ".#.#.", ".#.#.", ".#.#."},
               {"#.#.#", ".###.", "##.##", ".###.", "#.#.#", "..#..", "....."}
            };

            for (int gy = 0; gy < 7; gy++) {
               for (int gx = 0; gx < 5; gx++) {
                  if (glyphs[i][gy].charAt(gx) == '#') {
                     this.point(txx + gx - 2, 114 - gy, tz - 1, "SEA_LANTERN");
                  }
               }
            }
         }

         for (int k = 0; k < 11; k++) {
            this.box(27 + k * 2, 98, 26 + k % 3, 29 + k * 2, 99 + k % 4, 29 + k % 3, "SMOOTH_QUARTZ");
         }

         for (int i = 0; i < 20; i++) {
            double a = i * Math.PI / 10.0;
            int x = (int)Math.round(Math.cos(a) * 70.0);
            int zx = (int)Math.round(Math.sin(a) * 70.0);

            for (int yx : new int[]{104, 125}) {
               if (yx < (i != 3 && i != 4 && i != 13 ? 134 : 113)) {
                  this.box(x - 3, yx, zx - 3, x + 3, yx + 1, zx + 3, "CHISELED_QUARTZ_BLOCK");
               }
            }

            if (i % 4 == 0 && i != 4) {
               for (int txx = 0; txx < 12; txx++) {
                  int xx = (int)Math.round(Math.cos(a) * (72 + txx));
                  int zz = (int)Math.round(Math.sin(a) * (72 + txx));
                  this.box(xx - 1, 124 - txx, zz - 1, xx + 1, 126 - txx, zz + 1, "QUARTZ_BRICKS");
               }
            }
         }

         for (int txx = 0; txx < 19; txx++) {
            this.point(8 + txx, 97, -6 - txx / 3, "CRYING_OBSIDIAN");
            if (txx % 3 == 0) {
               this.point(9 + txx, 97, -7 - txx / 3, "AMETHYST_BLOCK");
            }
         }
      }

      void gate(int x, int z, double a, int style) {
         boolean open = style == 0;
         String[] frame = new String[]{"GOLD_BLOCK", "QUARTZ_BRICKS", "CUT_SANDSTONE", "RED_NETHER_BRICKS", "MOSSY_STONE_BRICKS"};
         String[] veil = new String[]{"LIGHT_BLUE_STAINED_GLASS", "BLUE_STAINED_GLASS", "ORANGE_STAINED_GLASS", "RED_STAINED_GLASS", "LIME_STAINED_GLASS"};
         String[] rune = new String[]{"SEA_LANTERN", "SEA_LANTERN", "OCHRE_FROGLIGHT", "SHROOMLIGHT", "VERDANT_FROGLIGHT"};

         for (int side : new int[]{-1, 1}) {
            int xx = x + (int)Math.round(-Math.sin(a) * side * 9.0);
            int zz = z + (int)Math.round(Math.cos(a) * side * 9.0);
            this.box(xx - 2, 98, zz - 2, xx + 2, 123, zz + 2, frame[style]);
            this.box(xx - 1, 100, zz - 1, xx + 1, 120, zz + 1, "CHISELED_POLISHED_BLACKSTONE");

            for (int y = 102; y < 123; y += 5) {
               this.point(xx, y, zz + 3, rune[style]);
            }
         }

         for (int s = -10; s <= 10; s++) {
            int xx = x + (int)Math.round(-Math.sin(a) * s);
            int zz = z + (int)Math.round(Math.cos(a) * s);
            this.box(xx - 1, 123, zz - 1, xx + 1, 126, zz + 1, "GILDED_BLACKSTONE");
            if (!open && Math.abs(s) < 7) {
               for (int y = 98; y < 123; y++) {
                  this.point(xx, y, zz, (style == 1 ? Math.abs(s) : (style == 2 ? y : (style == 3 ? s + y : s * s + y))) % 7 == 0 ? rune[style] : veil[style]);
               }
            }

            if (open && Math.abs(s) < 7) {
               this.point(xx, 122 - Math.abs(s) / 2, zz, "SEA_LANTERN");
            }
         }
      }

      void asgard() {
         this.box(-7, 97, -446, 7, 97, -276, "POLISHED_DEEPSLATE");

         for (int z = -290; z >= -360; z -= 22) {
            for (int s : new int[]{-1, 1}) {
               this.box(s * 17 - 2, 97, z - 2, s * 17 + 2, 107, z + 2, "CHISELED_POLISHED_BLACKSTONE");

               for (int j = 0; j < 4; j++) {
                  this.box(s * 17 - 1, 100 + j * 2, z + 3, s * 17 + 1, 100 + j * 2, z + 3, j % 2 == 0 ? "AMETHYST_BLOCK" : "SEA_LANTERN");
               }
            }
         }

         for (int side : new int[]{-1, 1}) {
            for (int j = 0; j < 2; j++) {
               int x = side * 57;
               int z = -320 - j * 56;
               this.box(x - 16, 97, z - 19, x + 16, 98, z + 19, "GOLD_BLOCK");
               this.box(x - 14, 99, z - 17, x + 14, 99, z + 17, "DARK_OAK_PLANKS");

               for (int dx : new int[]{-14, 14}) {
                  for (int dz : new int[]{-17, 0, 17}) {
                     this.box(x + dx, 100, z + dz, x + dx + 1, 114 - (dx + dz + j + 60) % 5, z + dz + 1, "GILDED_BLACKSTONE");
                  }
               }

               for (int yy = 0; yy < 9; yy++) {
                  if (j != 1 || yy <= 5) {
                     this.box(x - 16 + yy, 115 + yy, z - 20, x - 16 + yy, 115 + yy, z + 20, "GOLD_BLOCK");
                     this.box(x + 16 - yy, 115 + yy, z - 20, x + 16 - yy, 115 + yy, z + 5, "GOLD_BLOCK");
                     this.box(x - 16 + yy, 116 + yy, z - 20, x - 16 + yy, 116 + yy, z + 20, "SNOW_BLOCK");
                  }
               }

               this.box(x - 7, 100, z + 4, x - 1, 104, z + 8, "BLUE_ICE");

               for (int yyx = 9; yyx <= 16; yyx++) {
                  if (j != 1 || yyx <= 12) {
                     this.box(x - 16 + yyx, 115 + yyx, z - 20, x - 16 + yyx, 115 + yyx, z + (yyx > 12 ? 5 : 20), "GOLD_BLOCK");
                     if (yyx % 3 != 0) {
                        this.box(x - 16 + yyx, 116 + yyx, z - 20, x - 16 + yyx, 116 + yyx, z + 2, "SNOW_BLOCK");
                     }
                  }
               }

               for (int dz : new int[]{-22, 22}) {
                  for (int k = 0; k < 7; k++) {
                     this.box(x - 2, 126 + k / 2, z + dz + (dz < 0 ? -k : k), x + 2, 127 + k / 2, z + dz + (dz < 0 ? -k : k), "GILDED_BLACKSTONE");
                     if (k == 6) {
                        this.point(x + 2, 129, z + dz + (dz < 0 ? -k : k), "SEA_LANTERN");
                     }
                  }
               }

               for (int dx : new int[]{-14, 14}) {
                  for (int dz : new int[]{-17, 0, 17}) {
                     for (int y : new int[]{103, 110}) {
                        this.box(x + dx - 1, y, z + dz - 1, x + dx + 2, y, z + dz + 2, "GOLD_BLOCK");
                     }
                  }
               }

               for (int kx = 0; kx < 10; kx++) {
                  this.box(x - 14 + kx, 101 + kx / 2, z - 17, x - 14 + kx, 102 + kx / 2, z - 16, "DARK_OAK_LOG");
               }

               this.box(x - 5, 100, z + 17, x - 4, 110, z + 18, "GILDED_BLACKSTONE");
               this.box(x + 4, 100, z + 17, x + 5, 107, z + 18, "GILDED_BLACKSTONE");
               this.box(Math.min(8, x), 97, z - 2, Math.max(-8, x), 97, z + 2, "POLISHED_DEEPSLATE");
            }
         }

         this.thunderHall();

         for (int kx = 0; kx < 30; kx++) {
            double a = kx * 2.399;
            int x = (int)(Math.cos(a) * (88 + kx % 8));
            int z = -360 + (int)(Math.sin(a) * (83 + kx % 12));
            if (Math.abs(x) >= 55 || z < -475 || z > -345) {
               int h = 3 + kx % 6;
               this.box(x - 2, 97, z - 2, x + 2, 97 + kx % 2, z + 2, "SNOW_BLOCK");
               this.box(x, 98, z, x + 1, 98 + h, z + 1, kx % 3 == 0 ? "PACKED_ICE" : "BLUE_ICE");
            }
         }
      }

      void thunderHall() {
         int cz = -410;
         this.box(-51, 95, -471, 51, 97, -349, "STONE_BRICKS");
         this.box(-48, 98, -468, 48, 98, -352, "POLISHED_DEEPSLATE");

         for (int x : new int[]{-47, 47}) {
            this.box(x, 98, -467, x, 98, -353, "GOLD_BLOCK");
         }

         for (int side : new int[]{-1, 1}) {
            int x = side * 48;
            this.box(x - 2, 99, -468, x + 2, 111, -352, "DEEPSLATE_BRICKS");

            for (int z = -464; z <= -356; z += 18) {
               int h = side == 1 && z == -392 ? 21 : 42;
               this.box(x - 2, 112, z - 8, x + 2, 99 + h, z + 8, "DARK_OAK_PLANKS");
               this.box(x - 3, 99, z - 2, x + 3, 143, z + 2, "DARK_OAK_LOG");

               for (int y : new int[]{106, 122, 139}) {
                  this.box(x - 4, y, z - 3, x + 4, y + 2, z + 3, "GILDED_BLACKSTONE");
               }

               for (int j = 0; j < 7; j++) {
                  int zz = z - 7 + j * 2;
                  this.point(x - side * 3, 133, zz, "GOLD_BLOCK");
                  this.point(x - side * 3, 134 + j % 3, zz, "SEA_LANTERN");
                  this.point(x - side * 3, 135 + j % 3, zz + 1, "GOLD_BLOCK");
               }

               for (int yy = -3; yy <= 3; yy++) {
                  for (int zz = -3; zz <= 3; zz++) {
                     if (yy * yy + zz * zz <= 11) {
                        this.point(
                           x - side * 4, 119 + yy, z + zz, yy * yy + zz * zz >= 7 ? "IRON_BLOCK" : (z / 18 % 2 == 0 ? "RED_TERRACOTTA" : "BLUE_TERRACOTTA")
                        );
                     }
                  }
               }

               this.point(x - side * 5, 119, z, "GOLD_BLOCK");
               int end = side < 0 ? 30 + z / 18 % 4 : 27 + z / 18 % 5;

               for (int t = 0; t < end; t++) {
                  int xx = side * (48 - t);
                  int y = 143 + t * 2 / 3;
                  this.box(xx - 2, y, z - 2, xx + 2, y + 3, z + 2, "DARK_OAK_LOG");
                  if (t % 7 == 0) {
                     this.box(xx - 2, y + 4, z - 3, xx + 2, y + 4, z + 3, "GOLD_BLOCK");
                  }
               }
            }

            for (int tx = 0; tx < 38; tx++) {
               int xx = side * (48 - tx);
               int y = 147 + tx * 2 / 3;

               for (int z = -468; z <= -352; z++) {
                  if ((tx <= 25 || Math.floorMod(z + tx * 3, 29) >= 11) && (side != 1 || z <= -390 || z >= -367 || tx <= 12)) {
                     this.box(xx, y, z, xx, y + 1, z, tx % 9 == 0 ? "GILDED_BLACKSTONE" : "DARK_OAK_PLANKS");
                     if (tx % 4 == 0 && Math.floorMod(z, 19) > 4) {
                        this.point(xx, y + 2, z, "SNOW_BLOCK");
                     }
                  }
               }
            }
         }

         this.box(-48, 99, -468, 48, 140, -465, "DEEPSLATE_BRICKS");

         for (int side : new int[]{-1, 1}) {
            this.box(side < 0 ? -48 : 10, 99, -355, side < 0 ? -10 : 48, 140, -352, "DARK_OAK_PLANKS");
            this.box(side * 11 - 2, 99, -356, side * 11 + 2, 145, -351, "DARK_OAK_LOG");
         }

         this.box(-14, 141, -356, 14, 145, -351, "GILDED_BLACKSTONE");

         for (int side : new int[]{-1, 1}) {
            for (int end : new int[]{-1, 1}) {
               for (int tx = 0; tx < 11; tx++) {
                  this.box(
                     side * (13 + tx / 3) - 1,
                     166 + tx,
                     -410 + end * (54 + tx / 2),
                     side * (13 + tx / 3) + 1,
                     168 + tx,
                     -410 + end * (54 + tx / 2),
                     "GILDED_BLACKSTONE"
                  );
               }
            }
         }

         for (int zx = -461; zx <= -359; zx += 17) {
            for (int side : new int[]{-1, 1}) {
               this.box(side * 14 - 1, 169, zx - 1, side * 14 + 1, 173, zx + 1, "IRON_BLOCK");
               this.box(side * 14, 174, zx, side * 14, 180, zx, "LIGHTNING_ROD");
            }
         }

         for (int side : new int[]{-1, 1}) {
            for (int tx = 0; tx < 16; tx++) {
               int x = side * (23 - tx / 2);
               int zx = -410 + (side < 0 ? -15 : 25) + tx / 2;
               this.box(x - 2, 163 - tx, zx - 2, x + 2, 166 - tx, zx + 2, "DARK_OAK_LOG");
            }
         }

         for (int step = 0; step < 5; step++) {
            this.box(-13, 99, -452 - step * 2, 13, 99 + step, -451 - step * 2, "GILDED_BLACKSTONE");
         }

         this.box(-15, 99, -465, 15, 104, -460, "GILDED_BLACKSTONE");
         this.box(-7, 105, -464, 7, 108, -460, "POLISHED_BLACKSTONE");
         this.box(-8, 105, -465, 8, 126, -464, "CHISELED_POLISHED_BLACKSTONE");

         for (int side : new int[]{-1, 1}) {
            this.box(side * 8 - 1, 105, -464, side * 8 + 1, 112, -458, "GOLD_BLOCK");
         }

         for (int y = 115; y < 125; y++) {
            this.point(0, y, -463, "SEA_LANTERN");
         }

         this.box(-5, 123, -463, 5, 125, -463, "GOLD_BLOCK");

         for (int side : new int[]{-1, 1}) {
            for (int zx : new int[]{-448, -410, -372}) {
               int x = side * 41;
               this.box(x - 2, 99, zx - 2, x + 2, 101, zx + 2, "CHISELED_POLISHED_BLACKSTONE");
               this.box(x - 1, 102, zx - 1, x + 1, 105, zx + 1, "GOLD_BLOCK");
               this.box(x - 2, 106, zx - 2, x + 2, 106, zx + 2, "IRON_BLOCK");
               this.box(x - 1, 107, zx - 1, x + 1, 107, zx + 1, "CAMPFIRE");
            }
         }

         for (int k = 0; k < 36; k++) {
            int x = (k % 2 == 0 ? -1 : 1) * (38 + k % 6);
            int zx = -459 + k * 3;
            this.box(x, 99, zx, x + 1 + k % 3, 99 + k % 4, zx + 2, k % 3 == 0 ? "DARK_OAK_LOG" : "CRACKED_DEEPSLATE_BRICKS");
         }

         for (int radius : new int[]{34, 35}) {
            this.ring(0, -410, radius, 98, "GILDED_BLACKSTONE");
         }

         for (int tx = -9; tx <= 9; tx++) {
            this.point(tx, 98, -410, "GOLD_BLOCK");
            this.point(tx, 98, -410 + tx, "AMETHYST_BLOCK");
         }
      }
   }

   public record Stroke(int x, int y, int z, int xx, int yy, int zz, String material) {
      public boolean contains(int a, int b, int c) {
         return a >= this.x && a <= this.xx && b >= this.y && b <= this.yy && c >= this.z && c <= this.zz;
      }
   }
}
