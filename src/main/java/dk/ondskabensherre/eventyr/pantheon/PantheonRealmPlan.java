package dk.ondskabensherre.eventyr.pantheon;

import java.util.List;

/** Presentation overlay. All vertical dressing is above the walking envelope; foundations never expand. */
final class PantheonRealmPlan {
    static List<PantheonPlan.Stroke> build() {
        PantheonPlan.Builder b = new PantheonPlan.Builder();
        hel(b); thor(b); poseidon(b); anubis(b); zeus(b); ra(b);
        return List.copyOf(b.strokes);
    }

    static void inlay(PantheonPlan.Builder b, int x, int z, int y, int style) {
        String[][] palettes = {
            {"SMOOTH_BASALT", "POLISHED_DEEPSLATE", "CALCITE"},
            {"POLISHED_DEEPSLATE", "CHISELED_POLISHED_BLACKSTONE", "WAXED_WEATHERED_COPPER"},
            {"PRISMARINE_BRICKS", "DARK_PRISMARINE", "WAXED_OXIDIZED_COPPER"},
            {"SMOOTH_SANDSTONE", "CUT_SANDSTONE", "BLACK_TERRACOTTA"},
            {"SMOOTH_QUARTZ", "CALCITE", "QUARTZ_BRICKS"},
            {"SMOOTH_SANDSTONE", "CUT_RED_SANDSTONE", "YELLOW_TERRACOTTA"}
        };
        for (int dx = -31; dx <= 31; dx++) for (int dz = -31; dz <= 31; dz++) {
            double r = Math.hypot(dx, dz);
            if (r > 31 || r < 5) continue;
            // Preserve Poseidon's climbable platforms, Anubis's feathers and Ra's rekindling posts.
            if ((style == 2 || style == 3 || style == 5)
                    && (Math.abs(Math.abs(dx) - (style == 2 ? 21 : 25)) < 7 && Math.abs(dz) < 7
                    || Math.abs(Math.abs(dz) - (style == 2 ? 21 : 25)) < 7 && Math.abs(dx) < 7)) continue;
            if (style == 4 && (Math.abs(r - 12) < 1 || Math.abs(r - 26) < 1)) continue;
            boolean seam = Math.floorMod(dx, 9) == 0 || Math.floorMod(dz, 9) == 0;
            boolean motif = switch (style) {
                case 0 -> Math.abs(dx - dz / 2) % 13 == 0;
                case 1 -> Math.abs(dx + (dz / 6 % 2 == 0 ? 3 : -3)) < 2;
                case 2 -> Math.floorMod((int) (r + Math.sin(Math.atan2(dz, dx) * 3) * 2), 9) == 0;
                case 3 -> Math.abs(dx) == Math.abs(dz);
                case 4 -> Math.floorMod(dx + dz, 17) == 0;
                default -> Math.abs(Math.sin(Math.atan2(dz, dx) * 6)) < .05;
            };
            if (seam || motif) b.point(x + dx, y, z + dz, palettes[style][motif ? 2 : 1]);
        }
        // Warm/cool floor lights give the corners a bearing without drawing false attack circles.
        for (int dx : new int[]{-21, 21}) for (int dz : new int[]{-21, 21})
            b.point(x + dx, y, z + dz, style >= 3 && style != 4 ? "OCHRE_FROGLIGHT" : "SEA_LANTERN");
    }

    static void hel(PantheonPlan.Builder b) {
        int x = -128, z = -365;
        inlay(b, x, z, 98, 0);
        // Frost teeth beneath the existing broken ribs, paired with suspended soul reliquaries.
        for (int side : new int[]{-1, 1}) for (int bay = -2; bay <= 2; bay++) {
            int ax = x + side * 38, az = z + bay * 15;
            for (int h = 0; h < 10; h++)
                b.box(ax - (9 - h) / 4, 137 - h, az - (9 - h) / 4,
                        ax + (9 - h) / 4, 137 - h, az + (9 - h) / 4, h % 3 == 0 ? "BLUE_ICE" : "PACKED_ICE");
            b.box(ax, 118, az, ax, 127, az, "IRON_CHAIN");
            b.box(ax - 1, 117, az - 1, ax + 1, 119, az + 1, "CHISELED_DEEPSLATE");
            b.point(ax, 116, az, "SOUL_LANTERN");
            b.point(ax - side, 118, az, "SEA_LANTERN");
            for (int h = 0; h < 9; h++)
                b.point(x + side * 42, 121 + h, az + h % 3 - 1, h % 3 == 0 ? "BONE_BLOCK" : "CALCITE");
        }
        // A bifurcated funerary crown over the north throne, visible through the broken roof.
        for (int dx = -21; dx <= 21; dx++) {
            int y = 144 + (int) (8 * Math.cos(dx * Math.PI / 44));
            b.box(x + dx, y, z - 41, x + dx, y + 1, z - 40, dx < 0 ? "BLUE_ICE" : "BONE_BLOCK");
            if (dx % 7 == 0) b.box(x + dx, y + 2, z - 41, x + dx, y + 8, z - 40, "AMETHYST_BLOCK");
        }
    }

    static void thor(PantheonPlan.Builder b) {
        int z = -410;
        inlay(b, 0, z, 98, 1);
        // Basalt storm teeth and copper conductors emerge through the rear roof line.
        for (int side : new int[]{-1, 1}) for (int bay = -2; bay <= 2; bay++) {
            int x = side * 43, az = z + bay * 20;
            for (int h = 0; h < 20; h++) {
                int w = Math.max(0, 4 - h / 5);
                b.box(x - w, 136 + h, az - w, x + w, 136 + h, az + w,
                        h % 5 == 0 ? "POLISHED_BASALT" : "BASALT");
            }
            b.box(x, 156, az, x, 163 + Math.abs(bay), az, "WAXED_WEATHERED_COPPER");
            b.point(x, 164 + Math.abs(bay), az, "LIGHTNING_ROD");
            b.box(x - side * 2, 124, az, x - side * 2, 134, az, "IRON_CHAIN");
            b.point(x - side * 2, 123, az, "SOUL_LANTERN");
        }
        // Mjolnir's silhouette replaces a featureless patch of the high rear gable.
        b.box(-2, 163, z - 56, 2, 179, z - 54, "STRIPPED_SPRUCE_LOG");
        b.box(-12, 177, z - 57, 12, 185, z - 53, "CHISELED_TUFF_BRICKS");
        for (int side : new int[]{-1, 1}) b.box(side * 11 - 1, 177, z - 58, side * 11 + 1, 185, z - 52, "IRON_BLOCK");
        b.box(-4, 180, z - 52, 4, 182, z - 52, "SEA_LANTERN");
    }

    static void poseidon(PantheonPlan.Builder b) {
        int x = 455, z = -52;
        inlay(b, x, z, 98, 2);
        // Pearl vault: a luminous broken oculus, suspended over the dry fighting floor.
        for (int i = 0; i < 180; i++) {
            if (i > 42 && i < 67) continue;
            double a = i * Math.PI / 90;
            int ax = x + (int) Math.round(Math.cos(a) * 25), az = z + (int) Math.round(Math.sin(a) * 25);
            b.box(ax, 148, az, ax, 150, az, i % 9 == 0 ? "SEA_LANTERN" : "WAXED_OXIDIZED_COPPER");
        }
        for (int side : new int[]{-1, 1}) for (int bay = -1; bay <= 1; bay++) {
            int ax = x + side * 42, az = z + bay * 24;
            // Crystalline kelp fronds and coral only occupy existing colonnade heights.
            for (int h = 0; h < 17; h++) {
                int bend = (int) (Math.sin(h * .23 + bay) * 3);
                b.box(ax + bend, 116 + h, az, ax + bend, 117 + h, az + 1,
                        h % 4 == 0 ? "WARPED_WART_BLOCK" : "CYAN_STAINED_GLASS");
                if (h % 4 == 0) b.box(ax + bend - 3, 118 + h, az, ax + bend + 3, 118 + h, az, "TUBE_CORAL_BLOCK");
            }
            b.box(ax - 2, 135, az - 2, ax + 2, 138, az + 2, "PEARLESCENT_FROGLIGHT");
            b.point(ax, 139, az, "BUBBLE_CORAL_BLOCK");
        }
    }

    static void anubis(PantheonPlan.Builder b) {
        int x = 212, z = 284;
        inlay(b, x, z, 98, 3);
        // Obsidian/lapis scripture panels and hanging censers divide the judgement hall into bays.
        for (int side : new int[]{-1, 1}) for (int bay = -2; bay <= 2; bay++) {
            int ax = x + side * 40, az = z + bay * 17;
            b.box(ax, 116, az - 4, ax, 129, az + 4, "POLISHED_BLACKSTONE_BRICKS");
            for (int row = 0; row < 6; row++) for (int col = -3; col <= 3; col++)
                if (Math.floorMod(row * 3 + col * col + bay, 5) < 2)
                    b.point(ax - side, 117 + row * 2, az + col, row % 2 == 0 ? "GOLD_BLOCK" : "LAPIS_BLOCK");
            b.box(ax - side * 2, 130, az, ax - side * 2, 136, az, "IRON_CHAIN");
            b.box(ax - side * 2 - 1, 128, az - 1, ax - side * 2 + 1, 129, az + 1, "GILDED_BLACKSTONE");
            b.point(ax - side * 2, 127, az, "OCHRE_FROGLIGHT");
        }
        // Two oversized white feathers frame the scales, leaving the actual cleansing marks untouched.
        for (int side : new int[]{-1, 1}) for (int h = 0; h < 20; h++) {
            int ax = x + side * (16 + h / 4), az = z - 41;
            b.point(ax, 130 + h, az, "GOLD_BLOCK");
            int w = Math.max(1, 5 - Math.abs(h - 9) / 3);
            b.box(ax - w, 130 + h, az + 1, ax + w, 130 + h, az + 1, h % 3 == 0 ? "BONE_BLOCK" : "QUARTZ_BRICKS");
        }
    }

    static void zeus(PantheonPlan.Builder b) {
        int x = 352, z = -112;
        inlay(b, x, z, 132, 4);
        // Clouds under the permanent terrace; no new collision above the floor or across temple stairs.
        for (int i = 0; i < 24; i++) {
            double a = i * Math.PI / 12;
            int ax = x + (int) (Math.cos(a) * 31), az = z + (int) (Math.sin(a) * 31);
            b.box(ax - 3, 126 - i % 3, az - 3, ax + 3, 128 - i % 3, az + 3, i % 3 == 0 ? "WHITE_STAINED_GLASS" : "CALCITE");
        }
        // Lightning split and a gold laurel crown over the throne, within its original apse.
        for (int h = 0; h < 30; h++) {
            int ax = x + 42 + (h / 6 % 2 == 0 ? h % 6 : 5 - h % 6);
            b.box(ax, 157 + h, z - 1, ax + 1, 158 + h, z, h % 4 == 0 ? "SEA_LANTERN" : "QUARTZ_PILLAR");
        }
        for (int side : new int[]{-1, 1}) for (int h = 0; h < 11; h++) {
            int az = z + side * (10 - h / 2);
            b.box(x + 43, 158 + h, az - 1, x + 44, 159 + h, az + 1, h % 2 == 0 ? "GOLD_BLOCK" : "YELLOW_STAINED_GLASS");
        }
    }

    static void ra(PantheonPlan.Builder b) {
        int x = 279, z = 396;
        inlay(b, x, z, 98, 5);
        // Sun-temple pylons above the barque deck. Four interactive posts remain exactly as built.
        for (int side : new int[]{-1, 1}) for (int bay : new int[]{-1, 1}) {
            int ax = x + side * 35, az = z + bay * 32;
            for (int h = 0; h < 29; h++) {
                int w = Math.max(1, 4 - h / 9);
                b.box(ax - w, 116 + h, az - 2, ax + w, 116 + h, az + 2,
                        h % 7 == 0 ? "CUT_RED_SANDSTONE" : "CHISELED_SANDSTONE");
                if (h % 4 == 0) b.point(ax, 116 + h, az + 3, "GOLD_BLOCK");
            }
            b.box(ax - 1, 145, az - 1, ax + 1, 147, az + 1, "OCHRE_FROGLIGHT");
            b.point(ax, 148, az, "GOLD_BLOCK");
        }
        // Solar rays around the old disk; dark red stone gives its gold a readable silhouette.
        for (int i = 0; i < 16; i++) {
            double a = i * Math.PI / 8;
            for (int r = 26; r <= 31; r++) {
                int ax = x + (int) Math.round(Math.cos(a) * r), y = 133 + (int) Math.round(Math.sin(a) * r);
                if (y < 116) continue; // Keep the existing north approach's full walking/jumping envelope.
                b.box(ax, y, z - 43, ax + 1, y + 1, z - 41, r == 31 ? "OCHRE_FROGLIGHT" : "CUT_RED_SANDSTONE");
            }
        }
    }
}
