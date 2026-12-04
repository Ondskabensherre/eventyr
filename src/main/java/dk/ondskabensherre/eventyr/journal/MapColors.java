package dk.ondskabensherre.eventyr.journal;

import org.bukkit.Material;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Top-block colours for the journal map: an explicit table for common terrain plus name rules for the rest.
 * Pure data, safe to call from the map worker thread.
 */
final class MapColors {

    private MapColors() {}

    static final int WATER = 0x3F6FD8;
    static final int LAVA = 0xD9591E;
    static final int VOID = 0x0E0B16;
    static final int UNEXPLORED = 0x9C9686;
    static final int OUTSIDE = 0x3A3434;
    static final int BORDER = 0xC8302C;
    private static final int FALLBACK = 0x8A8A8A;

    private static final Map<Material, Integer> TABLE = new EnumMap<>(Material.class);
    private static final String[][] DYES = {
            {"LIGHT_BLUE", "6CA8DC"}, {"LIGHT_GRAY", "9D9D97"}, {"WHITE", "E9ECEC"}, {"ORANGE", "F07613"},
            {"MAGENTA", "BD44B3"}, {"YELLOW", "F8C527"}, {"LIME", "70B919"}, {"PINK", "ED8DAC"}, {"GRAY", "3E4447"},
            {"CYAN", "158991"}, {"PURPLE", "792AAC"}, {"BLUE", "35399D"}, {"BROWN", "724728"}, {"GREEN", "546D1B"},
            {"RED", "A12722"}, {"BLACK", "141519"}};
    private static final String[][] WOODS = {
            {"PALE_OAK", "D8CFCB"}, {"DARK_OAK", "4F3218"}, {"OAK", "A2834F"}, {"SPRUCE", "735531"}, {"BIRCH", "C8B77A"},
            {"JUNGLE", "A07351"}, {"ACACIA", "A85A32"}, {"MANGROVE", "773636"}, {"CHERRY", "E2B0A5"}, {"BAMBOO", "C9B85A"},
            {"CRIMSON", "6A344B"}, {"WARPED", "2B6963"}};
    private static final String[][] LEAVES = {
            {"PALE_OAK", "8E978B"}, {"DARK_OAK", "3C6A1E"}, {"OAK", "4C8C27"}, {"SPRUCE", "3D6A44"}, {"BIRCH", "6C9A47"},
            {"JUNGLE", "3E9A1E"}, {"ACACIA", "5F8E22"}, {"MANGROVE", "4D7A1F"}, {"CHERRY", "E9AFCB"},
            {"FLOWERING_AZALEA", "7C9A45"}, {"AZALEA", "5E8A30"}};

    static {
        put(0x7D7D7D, "STONE", "STONE_BRICKS", "SMOOTH_STONE", "STONE_SLAB", "STONE_STAIRS", "INFESTED_STONE");
        put(0x787878, "COBBLESTONE", "MOSSY_COBBLESTONE", "COBBLESTONE_WALL", "COBBLESTONE_SLAB", "COBBLESTONE_STAIRS");
        put(0x888888, "ANDESITE", "POLISHED_ANDESITE");
        put(0xBDBDBD, "DIORITE", "POLISHED_DIORITE");
        put(0x9A6B57, "GRANITE", "POLISHED_GRANITE");
        put(0x6C6D66, "TUFF", "TUFF_BRICKS", "POLISHED_TUFF");
        put(0xDCDDD8, "CALCITE");
        put(0x575A60, "DEEPSLATE", "COBBLED_DEEPSLATE", "POLISHED_DEEPSLATE", "DEEPSLATE_BRICKS", "DEEPSLATE_TILES");
        put(0x8B6340, "DIRT", "ROOTED_DIRT", "FARMLAND");
        put(0x77553B, "COARSE_DIRT");
        put(0x5E4120, "PODZOL");
        put(0x9C8150, "DIRT_PATH");
        put(0x3C3837, "MUD", "MUDDY_MANGROVE_ROOTS");
        put(0x8D7A63, "PACKED_MUD", "MUD_BRICKS");
        put(0xA2A6B6, "CLAY");
        put(0x857F7C, "GRAVEL", "SUSPICIOUS_GRAVEL");
        put(0xDBD3A0, "SAND", "SUSPICIOUS_SAND");
        put(0xD5C690, "SANDSTONE", "SMOOTH_SANDSTONE", "CUT_SANDSTONE", "CHISELED_SANDSTONE");
        put(0xBE6621, "RED_SAND");
        put(0xB65E27, "RED_SANDSTONE", "SMOOTH_RED_SANDSTONE", "CUT_RED_SANDSTONE");
        put(0xF4FAFA, "SNOW", "SNOW_BLOCK", "POWDER_SNOW");
        put(0x93B6F0, "ICE", "FROSTED_ICE");
        put(0x8BB0EC, "PACKED_ICE");
        put(0x74A5F2, "BLUE_ICE");
        put(0x985E43, "TERRACOTTA");
        put(0x6F6265, "MYCELIUM");
        put(0x5A7030, "MOSS_BLOCK", "MOSS_CARPET");
        put(0x8F9A8A, "PALE_MOSS_BLOCK", "PALE_MOSS_CARPET");
        put(0x6F3533, "NETHERRACK", "NETHER_BRICKS", "NETHER_QUARTZ_ORE", "NETHER_GOLD_ORE");
        put(0x51402F, "SOUL_SAND", "SOUL_SOIL");
        put(0x8B2020, "CRIMSON_NYLIUM", "NETHER_WART_BLOCK");
        put(0x2B7265, "WARPED_NYLIUM", "WARPED_WART_BLOCK");
        put(0x4E4D52, "BASALT", "POLISHED_BASALT", "SMOOTH_BASALT");
        put(0x2C252B, "BLACKSTONE", "POLISHED_BLACKSTONE", "POLISHED_BLACKSTONE_BRICKS", "GILDED_BLACKSTONE");
        put(0x8E3F1F, "MAGMA_BLOCK");
        put(0xE2C26E, "GLOWSTONE", "SHROOMLIGHT");
        put(0xDBDE9E, "END_STONE", "END_STONE_BRICKS");
        put(0x16121F, "OBSIDIAN", "CRYING_OBSIDIAN");
        put(0x4F4F4F, "BEDROCK");
        put(0xA77BA7, "PURPUR_BLOCK", "PURPUR_PILLAR", "PURPUR_SLAB", "PURPUR_STAIRS");
        put(0x5F3E5F, "CHORUS_PLANT", "CHORUS_FLOWER");
        put(0x8A63C4, "AMETHYST_BLOCK", "BUDDING_AMETHYST", "AMETHYST_CLUSTER");
        put(0x5DA295, "PRISMARINE", "PRISMARINE_BRICKS");
        put(0x3B5C57, "DARK_PRISMARINE");
        put(0x8CC3B4, "SEA_LANTERN");
        put(0x10303A, "SCULK", "SCULK_VEIN", "SCULK_CATALYST", "SCULK_SHRIEKER", "SCULK_SENSOR");
        put(0xC16E52, "COPPER_BLOCK", "CUT_COPPER");
        put(0x5DA888, "OXIDIZED_COPPER", "OXIDIZED_CUT_COPPER");
        put(0xD8D8D8, "IRON_BLOCK", "QUARTZ_BLOCK", "SMOOTH_QUARTZ", "QUARTZ_BRICKS", "QUARTZ_PILLAR");
        put(0xF6D23C, "GOLD_BLOCK", "HAY_BLOCK");
        put(0x4AEDD9, "DIAMOND_BLOCK");
        put(0x41F384, "EMERALD_BLOCK");
        put(0xD87F24, "PUMPKIN", "CARVED_PUMPKIN", "JACK_O_LANTERN");
        put(0x7A9A23, "MELON");
        put(0x5C9A3A, "CACTUS");
        put(0x8FBF4F, "SUGAR_CANE", "BAMBOO");
        put(0x3F6A2A, "LILY_PAD", "BIG_DRIPLEAF", "SMALL_DRIPLEAF");
        put(0x96612F, "BROWN_MUSHROOM_BLOCK");
        put(0xB02B28, "RED_MUSHROOM_BLOCK");
        put(0xCFC9B8, "MUSHROOM_STEM", "BONE_BLOCK");
        put(0x7FB238, "GRASS_BLOCK");
        put(0x5A7A30, "KELP_PLANT", "KELP", "SEAGRASS", "TALL_SEAGRASS");
        put(0x6E8E2E, "VINE", "CAVE_VINES", "CAVE_VINES_PLANT");
        put(0xB8452E, "BRICKS", "BRICK_SLAB", "BRICK_STAIRS");
        put(0x5A4A3A, "CHEST", "BARREL", "CRAFTING_TABLE", "BOOKSHELF", "LECTERN");
        put(0x47464A, "FURNACE", "BLAST_FURNACE", "SMOKER", "LODESTONE", "ANVIL");
        put(0xFFB548, "TORCH", "WALL_TORCH", "LANTERN", "CAMPFIRE");
        put(0x3D7BCE, "SOUL_TORCH", "SOUL_LANTERN", "SOUL_CAMPFIRE");
    }

    private static void put(int rgb, String... names) {
        for (String n : names) {
            Material m = Material.getMaterial(n);
            if (m != null) TABLE.put(m, rgb);
        }
    }

    /** Base colour of a top block, or -1 if the block should be looked through (plants, air, glass). */
    static int of(Material m) {
        Integer c = TABLE.get(m);
        if (c != null) return c;
        if (m.isAir() || m == Material.BARRIER || m == Material.LIGHT) return -1;
        String n = m.name();
        if (n.endsWith("GLASS") || n.endsWith("GLASS_PANE")) return -1;
        if (n.endsWith("_LEAVES")) return pick(LEAVES, n, 0x4C8C27);
        if (n.endsWith("_CARPET") || n.endsWith("_WOOL") || n.endsWith("_CONCRETE") || n.endsWith("_CONCRETE_POWDER"))
            return pick(DYES, n, 0xE9ECEC);
        if (n.endsWith("_TERRACOTTA")) return shade(pick(DYES, n, 0x985E43), 0.72);
        if (n.endsWith("_STAINED_GLASS")) return -1;
        if (n.contains("COPPER")) return n.contains("OXIDIZED") || n.contains("WEATHERED") ? 0x5DA888 : 0xC16E52;
        if (n.contains("DEEPSLATE")) return 0x575A60;
        if (n.contains("BLACKSTONE")) return 0x2C252B;
        if (n.endsWith("_ORE")) return 0x7D7D7D;
        if (n.contains("STONE") || n.contains("BRICK")) return 0x7D7D7D;
        if (n.contains("SANDSTONE")) return 0xD5C690;
        if (n.contains("QUARTZ")) return 0xD8D8D8;
        if (n.contains("PRISMARINE")) return 0x5DA295;
        if (n.contains("PURPUR")) return 0xA77BA7;
        if (n.endsWith("_LOG") || n.endsWith("_WOOD") || n.endsWith("_STEM") || n.endsWith("_HYPHAE")
                || n.contains("PLANKS") || n.endsWith("_FENCE") || n.endsWith("_SLAB") || n.endsWith("_STAIRS")
                || n.endsWith("_DOOR") || n.endsWith("_TRAPDOOR")) return pick(WOODS, n, 0x8F7748);
        if (n.contains("CORAL")) return 0xD45A8C;
        if (n.contains("AMETHYST")) return 0x8A63C4;
        if (!m.isSolid()) return -1; // flowers, grass, crops, rails, signs: look at the block below
        return FALLBACK;
    }

    /** Grass and foliage tint by biome key (vanilla grass colours, slightly calmer). */
    static int grass(String biome) {
        String b = biome.toLowerCase(Locale.ROOT);
        if (b.contains("badlands")) return 0x90814D;
        if (b.contains("desert") || b.contains("savanna")) return 0xAFA751;
        if (b.contains("mangrove") || b.contains("swamp")) return 0x6A7039;
        if (b.contains("jungle")) return 0x59C93C;
        if (b.contains("cherry")) return 0xA9D466;
        if (b.contains("pale_garden")) return 0x7C8676;
        if (b.contains("dark_forest")) return 0x507A32;
        if (b.contains("taiga") || b.contains("grove")) return 0x7FA66E;
        if (b.contains("snowy") || b.contains("frozen") || b.contains("ice")) return 0x80B497;
        if (b.contains("windswept") || b.contains("stony")) return 0x8AB689;
        if (b.contains("meadow")) return 0x83BB6D;
        if (b.contains("mushroom")) return 0x55C93F;
        if (b.contains("forest") || b.contains("birch")) return 0x79C05A;
        return 0x7FB238;
    }

    static int shade(int rgb, double f) {
        int r = (int) Math.min(255, ((rgb >> 16) & 0xFF) * f);
        int g = (int) Math.min(255, ((rgb >> 8) & 0xFF) * f);
        int b = (int) Math.min(255, (rgb & 0xFF) * f);
        return (r << 16) | (g << 8) | b;
    }

    /** Squared distance between two colours (weighted RGB). */
    static int distance(int a, int b) {
        int dr = ((a >> 16) & 0xFF) - ((b >> 16) & 0xFF);
        int dg = ((a >> 8) & 0xFF) - ((b >> 8) & 0xFF);
        int db = (a & 0xFF) - (b & 0xFF);
        return 2 * dr * dr + 4 * dg * dg + 3 * db * db;
    }

    private static int pick(String[][] table, String name, int fallback) {
        for (String[] e : table) if (name.startsWith(e[0]) || name.contains("_" + e[0])) return Integer.parseInt(e[1], 16);
        return fallback;
    }
}
