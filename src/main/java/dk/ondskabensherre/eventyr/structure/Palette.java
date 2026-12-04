package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;

import java.util.HashMap;
import java.util.Map;

import static org.bukkit.Material.*;

/**
 * Block roles for one palette, the way a builder would pick them: one main wall block with a base course and a trim
 * block for edges, contrasting pillars, a floor with an inlay and an accent for patterns, and a short list of aged
 * variants that the {@link Builder} applies in clusters (never as per-block noise). {@code age} is the share of wall
 * blocks that may be weathered (more near the ground), {@code patchRate} the share of floor covered by patches.
 */
final class Palette {

    final String id;
    Material wall = STONE_BRICKS, base = COBBLESTONE, trim = POLISHED_ANDESITE, pillar = CHISELED_STONE_BRICKS,
            accent = CHISELED_STONE_BRICKS;
    Material[] aged = {CRACKED_STONE_BRICKS, MOSSY_STONE_BRICKS};
    double age = 0.08;
    Material floor = STONE_BRICKS, inlay = POLISHED_ANDESITE, floorAccent = CHISELED_STONE_BRICKS;
    Material[] patch = {GRAVEL, COBBLESTONE, MOSSY_COBBLESTONE};
    double patchRate = 0.05;
    Material[] decor = {COBWEB, CANDLE};
    Material roof = STONE_BRICKS, roofStairs = STONE_BRICK_STAIRS, roofSlab = STONE_BRICK_SLAB;
    Material stairs = STONE_BRICK_STAIRS, slab = STONE_BRICK_SLAB, fence = STONE_BRICK_WALL;
    Material light = LANTERN, brazier = CAMPFIRE, foundation = COBBLESTONE, window = IRON_BARS, cloth = GRAY_WOOL,
            carpet = GRAY_CARPET, banner = GRAY_WALL_BANNER, treasure = IRON_BLOCK, chain = IRON_CHAIN;

    private Palette(String id) {
        this.id = id;
    }

    private Palette walls(Material wall, Material base, Material trim, Material pillar, Material accent) {
        this.wall = wall; this.base = base; this.trim = trim; this.pillar = pillar; this.accent = accent;
        return this;
    }

    private Palette aged(double age, Material... aged) {
        this.age = age; this.aged = aged;
        return this;
    }

    private Palette floors(Material floor, Material inlay, Material floorAccent) {
        this.floor = floor; this.inlay = inlay; this.floorAccent = floorAccent;
        return this;
    }

    private Palette patch(double rate, Material... patch) {
        this.patchRate = rate; this.patch = patch;
        return this;
    }

    private Palette decor(Material... decor) {
        this.decor = decor;
        return this;
    }

    private Palette roof(Material roof, Material roofStairs, Material roofSlab) {
        this.roof = roof; this.roofStairs = roofStairs; this.roofSlab = roofSlab;
        return this;
    }

    private Palette shapes(Material stairs, Material slab, Material fence) {
        this.stairs = stairs; this.slab = slab; this.fence = fence;
        return this;
    }

    private Palette props(Material light, Material brazier, Material foundation, Material window, Material treasure) {
        this.light = light; this.brazier = brazier; this.foundation = foundation; this.window = window; this.treasure = treasure;
        return this;
    }

    private Palette cloth(Material wool, Material carpet, Material banner) {
        this.cloth = wool; this.carpet = carpet; this.banner = banner;
        return this;
    }

    private Palette chain(Material chain) {
        this.chain = chain;
        return this;
    }

    private static final Map<String, Palette> ALL = new HashMap<>();

    private static Palette add(String id) {
        Palette p = new Palette(id);
        ALL.put(id, p);
        return p;
    }

    static {
        add("stone");
        add("mossy").walls(STONE_BRICKS, MOSSY_COBBLESTONE, POLISHED_ANDESITE, CHISELED_STONE_BRICKS, CHISELED_STONE_BRICKS)
                .aged(0.26, MOSSY_STONE_BRICKS, MOSSY_STONE_BRICKS, CRACKED_STONE_BRICKS)
                .floors(STONE_BRICKS, POLISHED_ANDESITE, CHISELED_STONE_BRICKS)
                .patch(0.16, MOSS_BLOCK, COARSE_DIRT, MOSSY_COBBLESTONE, ROOTED_DIRT)
                .decor(MOSS_CARPET, FERN, SHORT_GRASS, MOSS_CARPET)
                .roof(MOSSY_STONE_BRICKS, MOSSY_STONE_BRICK_STAIRS, MOSSY_STONE_BRICK_SLAB)
                .shapes(STONE_BRICK_STAIRS, STONE_BRICK_SLAB, MOSSY_STONE_BRICK_WALL)
                .props(LANTERN, CAMPFIRE, MOSSY_COBBLESTONE, IRON_BARS, MOSS_BLOCK)
                .cloth(GREEN_WOOL, GREEN_CARPET, GREEN_WALL_BANNER);
        add("sandstone").walls(CUT_SANDSTONE, SANDSTONE, SMOOTH_SANDSTONE, CHISELED_SANDSTONE, CHISELED_SANDSTONE)
                .aged(0.06, SANDSTONE)
                .floors(SMOOTH_SANDSTONE, ORANGE_TERRACOTTA, BLUE_TERRACOTTA)
                .patch(0.07, SAND)
                .decor(DEAD_BUSH, CANDLE, DECORATED_POT)
                .roof(SMOOTH_SANDSTONE, SMOOTH_SANDSTONE_STAIRS, SMOOTH_SANDSTONE_SLAB)
                .shapes(SANDSTONE_STAIRS, CUT_SANDSTONE_SLAB, SANDSTONE_WALL)
                .props(LANTERN, CAMPFIRE, SANDSTONE, IRON_BARS, GOLD_BLOCK)
                .cloth(ORANGE_WOOL, ORANGE_CARPET, ORANGE_WALL_BANNER);
        add("ice").walls(PACKED_ICE, POLISHED_DIORITE, POLISHED_DIORITE, BLUE_ICE, BLUE_ICE)
                .aged(0.05, SNOW_BLOCK)
                .floors(POLISHED_DIORITE, PACKED_ICE, BLUE_ICE)
                .patch(0.12, SNOW_BLOCK, POWDER_SNOW)
                .decor(SNOW, SNOW, SNOW)
                .roof(BLUE_ICE, POLISHED_DIORITE_STAIRS, POLISHED_DIORITE_SLAB)
                .shapes(POLISHED_DIORITE_STAIRS, POLISHED_DIORITE_SLAB, DIORITE_WALL)
                .props(SOUL_LANTERN, SOUL_CAMPFIRE, PACKED_ICE, IRON_BARS, BLUE_ICE)
                .cloth(LIGHT_BLUE_WOOL, LIGHT_BLUE_CARPET, LIGHT_BLUE_WALL_BANNER);
        add("deepslate").walls(DEEPSLATE_BRICKS, POLISHED_DEEPSLATE, DEEPSLATE_TILES, POLISHED_DEEPSLATE, CHISELED_DEEPSLATE)
                .aged(0.08, CRACKED_DEEPSLATE_BRICKS, CRACKED_DEEPSLATE_TILES)
                .floors(DEEPSLATE_TILES, POLISHED_DEEPSLATE, CHISELED_DEEPSLATE)
                .patch(0.07, SCULK, SCULK, COBBLED_DEEPSLATE)
                .decor(COBWEB, CANDLE, SCULK_VEIN)
                .roof(DEEPSLATE_TILES, DEEPSLATE_TILE_STAIRS, DEEPSLATE_TILE_SLAB)
                .shapes(DEEPSLATE_BRICK_STAIRS, DEEPSLATE_BRICK_SLAB, DEEPSLATE_BRICK_WALL)
                .props(SOUL_LANTERN, SOUL_CAMPFIRE, COBBLED_DEEPSLATE, IRON_BARS, SCULK_CATALYST)
                .cloth(CYAN_WOOL, CYAN_CARPET, CYAN_WALL_BANNER);
        add("nether").walls(NETHER_BRICKS, POLISHED_BLACKSTONE, RED_NETHER_BRICKS, RED_NETHER_BRICKS, CHISELED_NETHER_BRICKS)
                .aged(0.10, CRACKED_NETHER_BRICKS)
                .floors(NETHER_BRICKS, RED_NETHER_BRICKS, CHISELED_NETHER_BRICKS)
                .patch(0.06, SOUL_SOIL, NETHERRACK, SOUL_SAND)
                .decor(CANDLE, COBWEB)
                .roof(NETHER_BRICKS, NETHER_BRICK_STAIRS, NETHER_BRICK_SLAB)
                .shapes(NETHER_BRICK_STAIRS, NETHER_BRICK_SLAB, NETHER_BRICK_FENCE)
                .props(SOUL_LANTERN, SOUL_CAMPFIRE, NETHER_BRICKS, IRON_BARS, GOLD_BLOCK)
                .cloth(RED_WOOL, RED_CARPET, RED_WALL_BANNER);
        add("blackstone").walls(POLISHED_BLACKSTONE_BRICKS, BLACKSTONE, POLISHED_BLACKSTONE, POLISHED_BASALT, GILDED_BLACKSTONE)
                .aged(0.08, CRACKED_POLISHED_BLACKSTONE_BRICKS)
                .floors(POLISHED_BLACKSTONE, POLISHED_BLACKSTONE_BRICKS, CHISELED_POLISHED_BLACKSTONE)
                .patch(0.05, BLACKSTONE, BASALT, MAGMA_BLOCK)
                .decor(CANDLE, IRON_CHAIN)
                .roof(POLISHED_BLACKSTONE_BRICKS, POLISHED_BLACKSTONE_BRICK_STAIRS, POLISHED_BLACKSTONE_BRICK_SLAB)
                .shapes(POLISHED_BLACKSTONE_BRICK_STAIRS, POLISHED_BLACKSTONE_BRICK_SLAB, POLISHED_BLACKSTONE_BRICK_WALL)
                .props(LANTERN, CAMPFIRE, BLACKSTONE, IRON_BARS, GOLD_BLOCK)
                .cloth(BLACK_WOOL, BLACK_CARPET, ORANGE_WALL_BANNER);
        add("prismarine").walls(PRISMARINE_BRICKS, DARK_PRISMARINE, DARK_PRISMARINE, PRISMARINE, SEA_LANTERN)
                .aged(0.12, PRISMARINE)
                .floors(PRISMARINE_BRICKS, DARK_PRISMARINE, SEA_LANTERN)
                .patch(0.10, SAND, GRAVEL, CLAY)
                .decor(SEA_PICKLE, SEAGRASS, SEAGRASS)
                .roof(DARK_PRISMARINE, DARK_PRISMARINE_STAIRS, DARK_PRISMARINE_SLAB)
                .shapes(PRISMARINE_BRICK_STAIRS, PRISMARINE_BRICK_SLAB, PRISMARINE_WALL)
                .props(SEA_LANTERN, SEA_LANTERN, PRISMARINE, IRON_BARS, GOLD_BLOCK)
                .cloth(CYAN_WOOL, CYAN_CARPET, CYAN_WALL_BANNER);
        add("end").walls(END_STONE_BRICKS, PURPUR_BLOCK, PURPUR_BLOCK, PURPUR_PILLAR, PURPUR_PILLAR)
                .aged(0.07, END_STONE)
                .floors(END_STONE_BRICKS, PURPUR_BLOCK, OBSIDIAN)
                .patch(0.04, END_STONE, OBSIDIAN)
                .decor(END_ROD, CANDLE)
                .roof(PURPUR_BLOCK, PURPUR_STAIRS, PURPUR_SLAB)
                .shapes(END_STONE_BRICK_STAIRS, END_STONE_BRICK_SLAB, END_STONE_BRICK_WALL)
                .props(END_ROD, SOUL_CAMPFIRE, END_STONE, IRON_BARS, CRYING_OBSIDIAN)
                .cloth(MAGENTA_WOOL, MAGENTA_CARPET, MAGENTA_WALL_BANNER);
        add("amethyst").walls(TUFF_BRICKS, POLISHED_TUFF, POLISHED_TUFF, CALCITE, AMETHYST_BLOCK)
                .aged(0.05, TUFF)
                .floors(POLISHED_TUFF, CALCITE, AMETHYST_BLOCK)
                .patch(0.05, AMETHYST_BLOCK, CALCITE)
                .decor(AMETHYST_CLUSTER, MEDIUM_AMETHYST_BUD, SMALL_AMETHYST_BUD)
                .roof(TUFF_BRICKS, TUFF_BRICK_STAIRS, TUFF_BRICK_SLAB)
                .shapes(TUFF_BRICK_STAIRS, TUFF_BRICK_SLAB, TUFF_BRICK_WALL)
                .props(LANTERN, SOUL_CAMPFIRE, SMOOTH_BASALT, IRON_BARS, AMETHYST_BLOCK)
                .cloth(PURPLE_WOOL, PURPLE_CARPET, PURPLE_WALL_BANNER);
        add("wood").walls(SPRUCE_PLANKS, COBBLESTONE, STRIPPED_SPRUCE_LOG, SPRUCE_LOG, STRIPPED_OAK_LOG)
                .aged(0.0)
                .floors(SPRUCE_PLANKS, DARK_OAK_PLANKS, STRIPPED_SPRUCE_LOG)
                .patch(0.12, COARSE_DIRT, DIRT_PATH, GRAVEL)
                .decor(SHORT_GRASS, FERN, SHORT_GRASS)
                .roof(DARK_OAK_PLANKS, DARK_OAK_STAIRS, DARK_OAK_SLAB)
                .shapes(SPRUCE_STAIRS, SPRUCE_SLAB, SPRUCE_FENCE)
                .props(LANTERN, CAMPFIRE, COBBLESTONE, SPRUCE_FENCE, HAY_BLOCK)
                .cloth(BROWN_WOOL, BROWN_CARPET, BROWN_WALL_BANNER);
        add("mud").walls(MUD_BRICKS, PACKED_MUD, MANGROVE_PLANKS, MANGROVE_LOG, MANGROVE_PLANKS)
                .aged(0.12, PACKED_MUD)
                .floors(PACKED_MUD, MUD_BRICKS, MANGROVE_PLANKS)
                .patch(0.18, MUD, MUDDY_MANGROVE_ROOTS, MOSS_BLOCK)
                .decor(MOSS_CARPET, FERN, CANDLE)
                .roof(MANGROVE_PLANKS, MANGROVE_STAIRS, MANGROVE_SLAB)
                .shapes(MUD_BRICK_STAIRS, MUD_BRICK_SLAB, MUD_BRICK_WALL)
                .props(LANTERN, CAMPFIRE, PACKED_MUD, MANGROVE_FENCE, MOSS_BLOCK)
                .cloth(LIME_WOOL, LIME_CARPET, LIME_WALL_BANNER);
        add("crimson").walls(CRIMSON_PLANKS, RED_NETHER_BRICKS, STRIPPED_CRIMSON_HYPHAE, CRIMSON_STEM, SHROOMLIGHT)
                .aged(0.10, NETHER_WART_BLOCK)
                .floors(CRIMSON_PLANKS, RED_NETHER_BRICKS, SHROOMLIGHT)
                .patch(0.12, CRIMSON_NYLIUM, NETHER_WART_BLOCK)
                .decor(CRIMSON_ROOTS, CRIMSON_FUNGUS)
                .roof(NETHER_WART_BLOCK, CRIMSON_STAIRS, CRIMSON_SLAB)
                .shapes(CRIMSON_STAIRS, CRIMSON_SLAB, CRIMSON_FENCE)
                .props(SHROOMLIGHT, CAMPFIRE, NETHERRACK, CRIMSON_FENCE, GOLD_BLOCK)
                .cloth(RED_WOOL, RED_CARPET, RED_WALL_BANNER);
        add("warped").walls(WARPED_PLANKS, NETHER_BRICKS, STRIPPED_WARPED_HYPHAE, WARPED_STEM, SHROOMLIGHT)
                .aged(0.14, WARPED_WART_BLOCK, NETHER_WART_BLOCK)
                .floors(NETHER_BRICKS, WARPED_PLANKS, SHROOMLIGHT)
                .patch(0.16, WARPED_NYLIUM, CRIMSON_NYLIUM)
                .decor(WARPED_ROOTS, CRIMSON_ROOTS, WARPED_FUNGUS)
                .roof(WARPED_WART_BLOCK, WARPED_STAIRS, WARPED_SLAB)
                .shapes(WARPED_STAIRS, WARPED_SLAB, WARPED_FENCE)
                .props(SOUL_LANTERN, SOUL_CAMPFIRE, NETHERRACK, WARPED_FENCE, GOLD_BLOCK)
                .cloth(CYAN_WOOL, CYAN_CARPET, CYAN_WALL_BANNER);
        add("quartz").walls(QUARTZ_BRICKS, POLISHED_DIORITE, SMOOTH_QUARTZ, QUARTZ_PILLAR, CHISELED_QUARTZ_BLOCK)
                .aged(0.03, CALCITE)
                .floors(SMOOTH_QUARTZ, POLISHED_DIORITE, LAPIS_BLOCK)
                .patch(0.02, CALCITE)
                .decor(CANDLE, BOOKSHELF)
                .roof(DEEPSLATE_TILES, DEEPSLATE_TILE_STAIRS, DEEPSLATE_TILE_SLAB)
                .shapes(QUARTZ_STAIRS, SMOOTH_QUARTZ_SLAB, DIORITE_WALL)
                .props(LANTERN, SOUL_CAMPFIRE, POLISHED_DIORITE, GLASS_PANE, LAPIS_BLOCK)
                .cloth(BLUE_WOOL, BLUE_CARPET, BLUE_WALL_BANNER);
        add("gilded").walls(QUARTZ_BRICKS, POLISHED_BLACKSTONE_BRICKS, SMOOTH_QUARTZ, QUARTZ_PILLAR, GOLD_BLOCK)
                .aged(0.0)
                .floors(SMOOTH_QUARTZ, QUARTZ_BRICKS, GOLD_BLOCK)
                .patch(0.0, SMOOTH_QUARTZ)
                .decor(CANDLE, END_ROD)
                .roof(SMOOTH_QUARTZ, QUARTZ_STAIRS, SMOOTH_QUARTZ_SLAB)
                .shapes(QUARTZ_STAIRS, SMOOTH_QUARTZ_SLAB, POLISHED_BLACKSTONE_WALL)
                .props(END_ROD, SOUL_CAMPFIRE, POLISHED_BLACKSTONE, GLASS_PANE, GOLD_BLOCK)
                .cloth(YELLOW_WOOL, YELLOW_CARPET, YELLOW_WALL_BANNER);
        // per-structure variants (same content palette id, a better fit for one building)
        add("foundry").walls(DEEPSLATE_TILES, POLISHED_DEEPSLATE, WAXED_EXPOSED_CUT_COPPER, POLISHED_BASALT, WAXED_EXPOSED_COPPER)
                .aged(0.07, CRACKED_DEEPSLATE_TILES)
                .floors(POLISHED_DEEPSLATE, DEEPSLATE_TILES, WAXED_EXPOSED_COPPER_GRATE)
                .patch(0.04, COBBLED_DEEPSLATE, GRAVEL)
                .decor(IRON_CHAIN, CANDLE)
                .roof(DEEPSLATE_TILES, DEEPSLATE_TILE_STAIRS, DEEPSLATE_TILE_SLAB)
                .shapes(DEEPSLATE_TILE_STAIRS, DEEPSLATE_TILE_SLAB, DEEPSLATE_TILE_WALL)
                .props(WAXED_EXPOSED_COPPER_LANTERN, CAMPFIRE, COBBLED_DEEPSLATE, IRON_BARS, IRON_BLOCK)
                .cloth(ORANGE_WOOL, ORANGE_CARPET, ORANGE_WALL_BANNER);
        add("lab").walls(SMOOTH_QUARTZ, LIGHT_GRAY_CONCRETE, QUARTZ_BRICKS, QUARTZ_PILLAR, SEA_LANTERN)
                .aged(0.0)
                .floors(WHITE_CONCRETE, LIGHT_GRAY_CONCRETE, LIGHT_BLUE_CONCRETE)
                .patch(0.0, WHITE_CONCRETE)
                .decor(CANDLE)
                .roof(SMOOTH_QUARTZ, QUARTZ_STAIRS, SMOOTH_QUARTZ_SLAB)
                .shapes(QUARTZ_STAIRS, SMOOTH_QUARTZ_SLAB, IRON_BARS)
                .props(SEA_LANTERN, SOUL_CAMPFIRE, POLISHED_DIORITE, LIGHT_BLUE_STAINED_GLASS_PANE, DIAMOND_BLOCK)
                .cloth(LIGHT_BLUE_WOOL, LIGHT_BLUE_CARPET, LIGHT_BLUE_WALL_BANNER);
        add("relay").walls(SMOOTH_QUARTZ, IRON_BLOCK, GOLD_BLOCK, QUARTZ_PILLAR, GOLD_BLOCK)
                .aged(0.0)
                .floors(SMOOTH_QUARTZ, LIGHT_GRAY_CONCRETE, GOLD_BLOCK)
                .patch(0.0, SMOOTH_QUARTZ)
                .decor(LIGHTNING_ROD)
                .roof(WHITE_CONCRETE, QUARTZ_STAIRS, SMOOTH_QUARTZ_SLAB)
                .shapes(QUARTZ_STAIRS, SMOOTH_QUARTZ_SLAB, IRON_BARS)
                .props(SEA_LANTERN, SOUL_CAMPFIRE, IRON_BLOCK, GLASS_PANE, GOLD_BLOCK)
                .cloth(WHITE_WOOL, WHITE_CARPET, YELLOW_WALL_BANNER);
    }

    /** Structures that keep their content palette id but are drawn with a better-fitting variant. */
    private static final Map<String, String> VARIANT = Map.of(
            "derelict_foundry", "foundry", "silent_assembly", "foundry",
            "buried_data_vault", "lab", "orbital_relay_station", "relay");

    static Palette of(String id) {
        Palette p = ALL.get(id);
        return p == null ? ALL.get("stone") : p;
    }

    static Palette forDef(StructureDef def) {
        String v = def.id == null ? null : VARIANT.get(def.id);
        return of(v != null ? v : def.palette);
    }
}
