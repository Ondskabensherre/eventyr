package dk.ondskabensherre.eventyr.pantheon;

final class GodRoadPlan {
   private GodRoadPlan() {
   }

   static void build(PantheonPlan.Builder b) {
      hel(b);
      poseidon(b);
      duat(b);
   }

   static void bridge(PantheonPlan.Builder b, int x, int z, int xx, int zz, int y, int yy, String m) {
      int steps = Math.max(Math.abs(xx - x), Math.abs(zz - z));

      for (int i = 0; i <= steps; i++) {
         int ax = x + (xx - x) * i / steps;
         int az = z + (zz - z) * i / steps;
         int ay = y + (yy - y) * i / steps;
         b.box(ax - 3, ay - 2, az - 3, ax + 3, ay, az + 3, m);
         b.box(ax - 2, ay + 1, az - 2, ax + 2, ay + 4, az + 2, "AIR");
         boolean outer = true;

         for (PantheonGod god : PantheonGod.values()) {
            if (Math.hypot(ax - god.x, az - god.z) < 40.0) {
               outer = false;
            }
         }

         if (outer && i % 12 == 0) {
            for (int s : new int[]{-1, 1}) {
               b.box(ax + s * 4, ay + 1, az, ax + s * 4, ay + 3, az, "SEA_LANTERN");
            }
         }
      }
   }

   static void clear(PantheonPlan.Builder b, int x, int z, int r, int y) {
      for (int dx = -r; dx <= r; dx++) {
         int dz = (int)Math.sqrt(r * r - dx * dx);
         b.box(x + dx, y, z - dz, x + dx, y + 17, z + dz, "AIR");
      }
   }

   static void pillar(PantheonPlan.Builder b, int x, int z, int y, int h, String shaft, String trim) {
      b.box(x - 3, y, z - 3, x + 3, y + 2, z + 3, trim);
      b.box(x - 2, y + 3, z - 2, x + 2, y + h, z + 2, shaft);

      for (int k : new int[]{6, h - 3}) {
         b.box(x - 3, y + k, z - 3, x + 3, y + k + 1, z + 3, trim);
      }
   }

   static void hel(PantheonPlan.Builder b) {
      int x = -128;
      int z = -365;
      b.island(x, z, 58, true);
      b.disk(x, z, 44, 97, "POLISHED_DEEPSLATE");
      b.disk(x, z, 39, 98, "SMOOTH_BASALT");

      for (int r : new int[]{34, 38, 42}) {
         b.ring(x, z, r, 98, "BLUE_ICE");
      }

      for (int s : new int[]{-1, 1}) {
         for (int k = -2; k <= 2; k++) {
            int ax = x + s * 41;
            int az = z + k * 15;
            pillar(b, ax, az, 99, 34, "DEEPSLATE_TILE_WALL", "CHISELED_DEEPSLATE");

            for (int t = 0; t < 22; t++) {
               int bx = x + s * (41 - t);
               int y = 133 + (int)(15.0 * Math.sin(t * Math.PI / 44.0));
               if (k != 1 || s != 1 || t <= 9) {
                  b.box(bx - 1, y, az - 1, bx + 1, y + 2, az + 1, t % 5 == 0 ? "PACKED_ICE" : "DEEPSLATE_TILES");
               }
            }

            if (k % 2 == 0) {
               b.box(ax, 107, az - 4, ax, 126, az + 4, s < 0 ? "CYAN_STAINED_GLASS" : "PINK_STAINED_GLASS");
            }
         }
      }

      for (int s : new int[]{-1, 1}) {
         b.box(x + s * 9 - 5, 99, z - 45, x + s * 9 + 5, 104, z - 38, "POLISHED_BLACKSTONE");
         b.box(x + s * 9 - 5, 105, z - 45, x + s * 9 + 5, 126, z - 43, s < 0 ? "BONE_BLOCK" : "QUARTZ_BRICKS");

         for (int k = 0; k < 6; k++) {
            int ax = x + s * (37 + k * 2);
            int az = z + 38;
            b.box(ax, 99, az, ax, 112 + k, az, "STRIPPED_DARK_OAK_LOG");
            b.box(ax - 2, 111 + k, az, ax + 2, 111 + k, az, "BLUE_ICE");
         }
      }

      for (int k = 0; k < 8; k++) {
         int ax = x + (k < 4 ? -47 : 47);
         int az = z - 30 + k % 4 * 20;
         b.box(ax - 2, 99, az - 4, ax + 2, 101, az + 4, "DEEPSLATE_BRICKS");
         b.box(ax - 1, 102, az - 3, ax + 1, 102, az + 3, "BONE_BLOCK");
      }

      for (int side : new int[]{-1, 1}) {
         int ax = x + side * 44;
         b.box(ax - 2, 99, z - 40, ax + 2, 109, z + 40, "DEEPSLATE_BRICKS");

         for (int bay = -2; bay <= 2; bay++) {
            int az = z + bay * 15;

            for (int y = 110; y <= 136; y++) {
               int half = y > 128 ? Math.max(0, 5 - (y - 128) / 2) : 5;
               b.box(ax - 1, y, az - half, ax + 1, y, az + half, side < 0 ? "CYAN_STAINED_GLASS" : "PINK_STAINED_GLASS");
               b.point(ax - side * 2, y, az - half - 1, "CHISELED_DEEPSLATE");
               b.point(ax - side * 2, y, az + half + 1, "CHISELED_DEEPSLATE");
               if (y % 4 == 0) {
                  b.box(ax - side * 2, y, az - half, ax - side * 2, y, az + half, "IRON_BARS");
               }
            }

            for (int tx = 0; tx < 35; tx++) {
               int bx = x + side * (43 - tx);
               int yx = 134 + (int)(21.0 * Math.sin(tx * Math.PI / 70.0));
               if (bay != 1 || side <= 0 || tx <= 18) {
                  b.box(bx - 1, yx, az - 1, bx + 1, yx + 1, az + 1, tx % 7 == 0 ? "BLUE_ICE" : "DEEPSLATE_TILES");
               }
            }
         }

         int txx = x + side * 42;
         int tz = z + 44;
         pillar(b, txx, tz, 99, 44, "DEEPSLATE_BRICKS", "CHISELED_DEEPSLATE");

         for (int h = 0; h < 12; h++) {
            b.box(txx - 4 + h / 3, 144 + h, tz - 4 + h / 3, txx + 4 - h / 3, 144 + h, tz + 4 - h / 3, "DEEPSLATE_TILES");
         }

         b.box(txx, 156, tz, txx, 160, tz, "BLUE_ICE");
         int th = x + side * 9;
         b.box(th - 5, 99, z - 44, th + 5, 102, z - 35, "POLISHED_BLACKSTONE");
         b.box(th - 4, 103, z - 42, th + 4, 106, z - 36, "GILDED_BLACKSTONE");

         for (int arm : new int[]{-1, 1}) {
            b.box(th + arm * 5, 103, z - 42, th + arm * 5, 110, z - 34, "BONE_BLOCK");
         }

         for (int yx = 113; yx < 124; yx++) {
            b.point(th, yx, z - 42, side < 0 ? "SEA_LANTERN" : "AMETHYST_BLOCK");
         }
      }

      for (int k = 0; k < 52; k++) {
         double a = Math.PI + k * Math.PI / 51.0;
         int ax = x + (int)(Math.cos(a) * 48.0);
         int az = z + (int)(Math.sin(a) * 48.0);
         b.box(ax - 1, 99, az - 1, ax + 1, 117 + k % 3, az + 1, "DEEPSLATE_BRICKS");
         if (k % 5 == 0) {
            b.box(ax, 118, az, ax, 134, az, "PACKED_ICE");
         }
      }

      clear(b, x, z, 35, 99);
      bridge(b, -56, -350, -89, -350, 97, 98, "POLISHED_DEEPSLATE");
   }

   static void poseidon(PantheonPlan.Builder b) {
      int x = 455;
      int z = -52;
      b.island(x, z, 60, false);
      b.disk(x, z, 46, 97, "DARK_PRISMARINE");
      b.disk(x, z, 40, 98, "PRISMARINE_BRICKS");

      for (int r : new int[]{34, 39, 44}) {
         b.ring(x, z, r, 98, "SEA_LANTERN");
      }

      for (int k = 0; k < 14; k++) {
         double a = k * Math.PI / 7.0;
         int ax = x + (int)(Math.cos(a) * 44.0);
         int az = z + (int)(Math.sin(a) * 44.0);
         int h = k != 3 && k != 4 ? 30 : 13;
         pillar(b, ax, az, 99, h, "PRISMARINE_BRICKS", "OXIDIZED_COPPER");

         for (int j = 0; j < 7; j++) {
            int bx = ax + (int)(Math.cos(a + (Math.PI / 2)) * j);
            int bz = az + (int)(Math.sin(a + (Math.PI / 2)) * j);
            b.box(bx, 129 - j / 3, bz, bx + 1, 130 - j / 3, bz + 1, "DARK_PRISMARINE");
         }

         if (k % 2 == 0) {
            b.box(ax - 2, 104, az - 2, ax + 2, 112, az + 2, "TUBE_CORAL_BLOCK");
            b.box(ax, 113, az, ax, 117, az, "BUBBLE_CORAL_BLOCK");
         }
      }

      for (int t = 0; t < 42; t++) {
         double a = t * Math.PI / 21.0;
         int ax = x + (int)(Math.cos(a) * 51.0);
         int az = z + (int)(Math.sin(a) * 51.0);
         if (t <= 10 || t >= 17) {
            b.box(ax, 101, az, ax + 1, 120 + t % 3, az + 1, "CYAN_STAINED_GLASS");
            if (t % 3 == 0) {
               b.box(ax, 121, az, ax + 1, 122, az + 1, "SEA_LANTERN");
            }
         }
      }

      b.box(x - 2, 99, z - 48, x + 2, 145, z - 46, "OXIDIZED_COPPER");
      b.box(x - 15, 131, z - 48, x + 15, 134, z - 46, "GOLD_BLOCK");

      for (int s : new int[]{-1, 0, 1}) {
         b.box(x + s * 14 - 1, 132, z - 48, x + s * 14 + 1, 151 + (s == 0 ? 4 : 0), z - 46, "PRISMARINE_BRICKS");
      }

      for (int k = 0; k < 180; k++) {
         double a = k * Math.PI / 90.0;
         int ax = x + (int)(Math.cos(a) * 49.0);
         int az = z + (int)(Math.sin(a) * 49.0);
         b.box(ax - 1, 99, az - 1, ax + 1, 108, az + 1, "DARK_PRISMARINE");
         if (k % 12 < 9) {
            b.box(ax, 109, az, ax, 123, az, "CYAN_STAINED_GLASS");
         }

         if (k % 12 == 0) {
            for (int y = 109; y <= 131; y++) {
               b.box(ax - 1, y, az - 1, ax + 1, y, az + 1, y % 6 == 0 ? "SEA_LANTERN" : "OXIDIZED_COPPER");
            }
         }

         if (k % 25 < 20) {
            b.box(ax - 1, 132, az - 1, ax + 1, 134, az + 1, "PRISMARINE_BRICKS");
         }
      }

      for (int bay = -1; bay <= 1; bay++) {
         for (int step = -44; step <= 44; step++) {
            int y = 128 + (int)(22.0 * Math.sqrt(Math.max(0.0, 1.0 - step * step / 2025.0)));
            if ((bay != 0 || step <= 5) && (bay != -1 || step >= -15)) {
               b.box(x + step, y, z + bay * 24 - 2, x + step, y + 2, z + bay * 24 + 2, step % 9 == 0 ? "GOLD_BLOCK" : "PRISMARINE_BRICKS");
               if (step % 7 == 0) {
                  b.box(x + step, y + 3, z + bay * 24 - 3, x + step, y + 3, z + bay * 24 + 3, "SEA_LANTERN");
               }
            }
         }
      }

      for (int side : new int[]{-1, 1}) {
         int axx = x + side * 36;
         int azx = z + 37;
         b.box(axx - 4, 99, azx - 4, axx + 4, 104, azx + 4, "DARK_PRISMARINE");
         b.box(axx - 3, 105, azx - 2, axx + 3, 119, azx + 2, "PRISMARINE_BRICKS");
         b.box(axx - 4, 118, azx - 2, axx + 4, 125, azx + 4, "OXIDIZED_COPPER");
         b.box(axx - 2, 119, azx + 4, axx + 2, 122, azx + 9, "PRISMARINE_BRICKS");

         for (int j = 0; j < 5; j++) {
            b.box(axx + side * (2 + j), 125 + j, azx, axx + side * (2 + j), 127 + j, azx + 1, "TUBE_CORAL_BLOCK");
         }

         b.point(axx - 2, 123, azx + 5, "SEA_LANTERN");
         b.point(axx + 2, 123, azx + 5, "SEA_LANTERN");
      }

      clear(b, x, z, 35, 99);

      for (int k = 0; k < 4; k++) {
         double axx = k * Math.PI / 2.0;
         int axxx = x + (int)(Math.cos(axx) * 21.0);
         int azx = z + (int)(Math.sin(axx) * 21.0);

         for (int h = 0; h < 3; h++) {
            b.box(axxx - 5 + h, 99 + h, azx - 5 + h, axxx + 5 - h, 99 + h, azx + 5 - h, "PRISMARINE_BRICKS");
         }

         b.box(axxx - 2, 101, azx - 2, axxx + 2, 101, azx + 2, "SEA_LANTERN");
      }

      bridge(b, 403, -72, 410, -95, 121, 121, "PRISMARINE_BRICKS");
      bridge(b, 410, -95, 410, -72, 121, 98, "PRISMARINE_BRICKS");
      bridge(b, 410, -72, 423, -60, 98, 98, "PRISMARINE_BRICKS");
   }

   static void pyramid(PantheonPlan.Builder b, int x, int z, int r) {
      for (int h = 0; h < r; h += 2) {
         b.box(x - r + h, 97 + h, z - r + h, x + r - h, 98 + h, z + r - h, h % 8 == 0 ? "CHISELED_SANDSTONE" : "CUT_SANDSTONE");
      }

      b.box(x - 3, 97 + r, z - 3, x + 3, 100 + r, z + 3, "GOLD_BLOCK");
   }

   static void duat(PantheonPlan.Builder b) {
      int x = 212;
      int z = 284;
      b.island(x, z, 84, false);
      b.island(279, 396, 73, false);
      b.disk(x, z, 80, 97, "BLACK_CONCRETE_POWDER");
      b.disk(279, 396, 70, 97, "SANDSTONE");
      pyramid(b, 151, 315, 32);
      pyramid(b, 255, 235, 36);
      pyramid(b, 343, 343, 27);

      for (int t = 0; t < 145; t++) {
         int ax = 178 + t / 2 + (int)(Math.sin(t * 0.08) * 4.0);
         int az = 277 + t;
         b.box(ax - 4, 98, az, ax + 4, 98, az, "BLUE_STAINED_GLASS");
         if (t % 9 == 0) {
            b.point(ax, 97, az, "SEA_LANTERN");
         }
      }

      b.disk(x, z, 41, 98, "SMOOTH_SANDSTONE");

      for (int r : new int[]{34, 39, 41}) {
         b.ring(x, z, r, 98, "GOLD_BLOCK");
      }

      for (int s : new int[]{-1, 1}) {
         for (int k = -2; k <= 2; k++) {
            pillar(b, x + s * 43, z + k * 17, 99, 26 + (k % 2 == 0 ? 5 : 0), "CUT_SANDSTONE", "GOLD_BLOCK");
         }
      }

      b.box(x - 3, 99, z - 45, x + 3, 143, z - 42, "GOLD_BLOCK");
      b.box(x - 34, 138, z - 45, x + 34, 141, z - 42, "GOLD_BLOCK");

      for (int s : new int[]{-1, 1}) {
         int ax = x + s * 29;

         for (int dz : new int[]{-3, 3}) {
            b.box(ax, 114, z - 44 + dz, ax, 138, z - 44 + dz, "IRON_CHAIN");
         }

         for (int j = 0; j < 5; j++) {
            b.box(ax - 7 + j, 112 - j / 2, z - 50 + j, ax + 7 - j, 112 - j / 2, z - 38 - j, "GOLD_BLOCK");
         }

         int sx = x + s * 43;
         int sz = z - 27;
         b.box(sx - 5, 99, sz - 5, sx + 5, 107, sz + 5, "POLISHED_BLACKSTONE");
         b.box(sx - 3, 108, sz - 3, sx + 3, 122, sz + 2, "POLISHED_BLACKSTONE");
         b.box(sx - 4, 122, sz - 3, sx + 4, 130, sz + 3, "BLACK_CONCRETE");
         b.box(sx - 2, 123, sz + 3, sx + 2, 126, sz + 10, "BLACK_CONCRETE");

         for (int ear : new int[]{-1, 1}) {
            b.box(sx + ear * 3, 130, sz - 1, sx + ear * 3, 139, sz, "GILDED_BLACKSTONE");
         }

         b.box(sx - 3, 127, sz + 4, sx - 2, 127, sz + 4, "GOLD_BLOCK");
         b.box(sx + 2, 127, sz + 4, sx + 3, 127, sz + 4, "GOLD_BLOCK");
      }

      for (int side : new int[]{-1, 1}) {
         int ax = x + side * 45;
         b.box(ax - 2, 99, z - 39, ax + 2, 112, z + 39, "CUT_SANDSTONE");

         for (int k = -2; k <= 2; k++) {
            int az = z + k * 17;
            b.box(ax - 3, 113, az - 5, ax + 3, 132, az + 5, "CHISELED_SANDSTONE");

            for (int row = 0; row < 6; row++) {
               for (int col = -3; col <= 3; col++) {
                  if (Math.floorMod(col * col + row + k, 4) == 0) {
                     b.point(ax - side * 4, 116 + row * 2, az + col, "BLUE_TERRACOTTA");
                  }
               }
            }

            for (int tx = 0; tx < 14; tx++) {
               b.box(x + side * (44 - tx), 133 + tx / 3, az - 2, x + side * (44 - tx), 135 + tx / 3, az + 2, "CUT_SANDSTONE");
            }
         }

         for (int h = 0; h < 32; h++) {
            b.box(x + side * 25 - 11 + h / 8, 99 + h, z + 42, x + side * 25 + 11 - h / 8, 99 + h, z + 49, h % 8 == 0 ? "CHISELED_SANDSTONE" : "CUT_SANDSTONE");
         }

         b.box(x + side * 25 - 8, 132, z + 42, x + side * 25 + 8, 134, z + 49, "GOLD_BLOCK");
      }

      b.box(x - 13, 128, z + 43, x + 13, 132, z + 46, "GOLD_BLOCK");
      clear(b, x, z, 35, 99);

      for (int side : new int[]{-1, 1}) {
         b.box(x + side * 25 - 1, 98, z - 1, x + side * 25 + 1, 98, z + 1, "WHITE_CONCRETE");
         b.point(x + side * 25, 98, z, "SEA_LANTERN");
      }

      int rx = 279;
      int rz = 396;

      for (int h = 0; h < 6; h++) {
         for (int dz = -47; dz <= 47; dz++) {
            int w = (int)(Math.sqrt(Math.max(0.0, 1.0 - dz * dz / 2401.0)) * (36 + h));
            b.box(rx - w, 92 + h, rz + dz, rx + w, 92 + h, rz + dz, h % 2 == 0 ? "DARK_OAK_PLANKS" : "GOLD_BLOCK");
         }
      }

      for (int dz = -57; dz <= 57; dz++) {
         int w = (int)(41.0 * Math.sqrt(Math.max(0.0, 1.0 - dz * dz / 3364.0)));
         b.box(rx - w, 98, rz + dz, rx + w, 98, rz + dz, "DARK_OAK_PLANKS");
      }

      b.disk(rx, rz, 39, 98, "SMOOTH_SANDSTONE");
      b.ring(rx, rz, 34, 98, "GOLD_BLOCK");
      clear(b, rx, rz, 35, 99);

      for (int k = 0; k < 180; k++) {
         double a = k * Math.PI / 90.0;
         int ax = rx + (int)(Math.cos(a) * 42.0);
         int az = rz + (int)(Math.sin(a) * 59.0);
         b.box(ax - 1, 99, az - 1, ax + 1, 102, az + 1, k % 9 == 0 ? "GOLD_BLOCK" : "DARK_OAK_PLANKS");
         if (k % 9 == 0) {
            b.box(ax, 103, az, ax, 106, az, "GOLD_BLOCK");
         }
      }

      for (int side : new int[]{-1, 1}) {
         for (int tx = 0; tx < 18; tx++) {
            b.box(rx - 3, 101 + tx, rz + side * (56 + tx / 3), rx + 3, 103 + tx, rz + side * (56 + tx / 3), "GOLD_BLOCK");
         }

         int bz = rz + side * 63;
         b.box(rx - 5, 117, bz - 3, rx + 5, 124, bz + 3, "CHISELED_SANDSTONE");
         b.box(rx - 2, 119, bz + side * 3, rx + 2, 121, bz + side * 9, "GOLD_BLOCK");

         for (int s : new int[]{-1, 1}) {
            b.point(rx + s * 4, 122, bz + side * 4, "OCHRE_FROGLIGHT");
         }
      }

      for (int yy = 119; yy < 150; yy++) {
         for (int xx = -18; xx <= 18; xx++) {
            if (xx * xx + (yy - 133) * (yy - 133) < 330 && Math.floorMod(xx + yy, 13) > 2) {
               b.point(rx + xx, yy, rz - 42, Math.floorMod(xx * 3 + yy, 11) == 0 ? "OCHRE_FROGLIGHT" : "ORANGE_STAINED_GLASS");
            }
         }
      }

      for (int s : new int[]{-1, 1}) {
         for (int tx = 0; tx < 20; tx++) {
            b.box(rx - 2, 98 + tx, rz + s * (46 + tx / 3), rx + 2, 100 + tx, rz + s * (46 + tx / 3), "GOLD_BLOCK");
         }
      }

      for (int kx = 0; kx < 4; kx++) {
         double a = kx * Math.PI / 2.0;
         int ax = rx + (int)(Math.cos(a) * 25.0);
         int az = rz + (int)(Math.sin(a) * 25.0);
         b.box(ax - 2, 98, az - 2, ax + 2, 98, az + 2, "GOLD_BLOCK");
         b.box(ax, 99, az, ax, 100, az, "GOLD_BLOCK");
         int bx = rx + (int)(Math.cos(a) * 43.0);
         int bz = rz + (int)(Math.sin(a) * 43.0);
         pillar(b, bx, bz, 99, 22, "CHISELED_SANDSTONE", "GOLD_BLOCK");
         b.box(bx, 122, bz, bx, 125, bz, "OCHRE_FROGLIGHT");
      }

      for (int kx = 0; kx < 120; kx++) {
         double a = kx * Math.PI / 60.0;
         int ax = rx + (int)(Math.cos(a) * 25.0);
         int y = 131 + (int)(Math.sin(a) * 25.0);
         b.box(ax - 1, y, rz - 43, ax + 1, y + 1, rz - 41, kx % 5 == 0 ? "OCHRE_FROGLIGHT" : "GOLD_BLOCK");
      }

      bridge(b, 212, 322, 279, 358, 98, 98, "CHISELED_SANDSTONE");
      bridge(b, 170, 235, 200, 252, 96, 98, "CUT_SANDSTONE");
   }
}
