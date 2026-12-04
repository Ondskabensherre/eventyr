package dk.ondskabensherre.eventyr.hud;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.object.ObjectContents;
import org.bukkit.Material;

import java.util.HashMap;
import java.util.Map;

/**
 * Block icons for the look-at bar: a text object component showing the block's own texture from the block atlas.
 * Only full cubes whose texture name is known are used (a wrong name would show the missing texture).
 */
final class BlockIcons {

    private BlockIcons() {}

    private static final Map<String, String> OVERRIDES = new HashMap<>();

    static {
        String[][] pairs = {
                {"grass_block", "grass_block_side"}, {"podzol", "podzol_side"}, {"mycelium", "mycelium_side"},
                {"crimson_nylium", "crimson_nylium_side"}, {"warped_nylium", "warped_nylium_side"}, {"snow_block", "snow"},
                {"crafting_table", "crafting_table_front"}, {"furnace", "furnace_front"}, {"blast_furnace", "blast_furnace_front"},
                {"smoker", "smoker_front"}, {"dispenser", "dispenser_front"}, {"dropper", "dropper_front"},
                {"observer", "observer_front"}, {"tnt", "tnt_side"}, {"pumpkin", "pumpkin_side"}, {"melon", "melon_side"},
                {"hay_block", "hay_block_side"}, {"bone_block", "bone_block_side"}, {"quartz_block", "quartz_block_side"},
                {"smooth_quartz", "quartz_block_bottom"}, {"smooth_sandstone", "sandstone_top"},
                {"smooth_red_sandstone", "red_sandstone_top"}, {"basalt", "basalt_side"}, {"polished_basalt", "polished_basalt_side"},
                {"ancient_debris", "ancient_debris_side"}, {"magma_block", "magma"}, {"barrel", "barrel_side"},
                {"bee_nest", "bee_nest_side"}, {"beehive", "beehive_side"}, {"loom", "loom_front"},
                {"cartography_table", "cartography_table_side1"}, {"fletching_table", "fletching_table_front"},
                {"smithing_table", "smithing_table_front"}, {"jukebox", "jukebox_side"}, {"target", "target_side"},
                {"respawn_anchor", "respawn_anchor_side0"}, {"lodestone", "lodestone_side"}, {"dried_kelp_block", "dried_kelp_side"},
                {"sculk_catalyst", "sculk_catalyst_side"}, {"reinforced_deepslate", "reinforced_deepslate_side"},
                {"muddy_mangrove_roots", "muddy_mangrove_roots_side"}, {"suspicious_sand", "suspicious_sand_0"},
                {"suspicious_gravel", "suspicious_gravel_0"}, {"command_block", "command_block_side"},
                {"chain_command_block", "chain_command_block_side"}, {"repeating_command_block", "repeating_command_block_side"},
                {"chiseled_bookshelf", ""}, {"crafter", ""}, {"creaking_heart", ""}, {"structure_block", ""}, {"jigsaw", ""},
                {"sticky_piston", ""}, {"piston", ""}, {"composter", ""}, {"cauldron", ""}};
        for (String[] p : pairs) OVERRIDES.put(p[0], p[1]);
    }

    /** The icon component, or null if this block has no safe icon. */
    static Component icon(Material m) {
        String tex = texture(m);
        return tex == null ? null : Component.object(ObjectContents.sprite(Key.key("minecraft", "block/" + tex)));
    }

    private static String texture(Material m) {
        String n = m.getKey().getKey();
        String o = OVERRIDES.get(n);
        if (o != null) return o.isEmpty() ? null : o;
        if (!m.isOccluding()) return null;
        if (n.startsWith("waxed_")) n = n.substring(6);
        if (n.startsWith("infested_")) n = n.substring(9);
        if (n.endsWith("_wood")) return n.substring(0, n.length() - 5) + "_log";
        if (n.endsWith("_hyphae")) return n.substring(0, n.length() - 7) + "_stem";
        return n;
    }
}
