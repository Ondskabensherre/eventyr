package dk.ondskabensherre.eventyr.enchant;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Tool enchantments: Magnetism (drops and experience go straight to the inventory), Prospector (bonus Eventyr
 * materials from ores) and Vein Seeker (ores glow through walls for the miner only).
 */
final class GatherEnchants {

    private static final TextColor AMBER = TextColor.color(0xF2C66D);
    private static final int SEEK_TICKS = 100;
    private static final int SEEK_COOLDOWN = 300;
    private static final int SEEK_MAX = 20; // display entities per reveal (<= 24 per effect)

    /** Ore family: the Eventyr material Prospector may unearth and the glow color Vein Seeker uses. */
    private record Vein(String material, Color glow) {}

    private final EnchantModule mod;
    private final Later later;
    private final Map<UUID, Long> seekReady = new HashMap<>();

    GatherEnchants(EnchantModule mod, Later later) {
        this.mod = mod;
        this.later = later;
    }

    void forget(UUID id) {
        seekReady.remove(id);
    }

    private static Vein vein(Material m) {
        if (Tag.COAL_ORES.isTagged(m)) return new Vein("rustbound_cog", Color.fromRGB(0x3A3A3A));
        if (Tag.COPPER_ORES.isTagged(m)) return new Vein("rustbound_cog", Color.fromRGB(0xE07A4F));
        if (Tag.IRON_ORES.isTagged(m)) return new Vein("raw_magnetite", Color.fromRGB(0xD8B48C));
        if (m == Material.NETHER_GOLD_ORE) return new Vein("infernal_cinder", Color.fromRGB(0xFFC83D));
        if (Tag.GOLD_ORES.isTagged(m)) return new Vein("arcane_dust", Color.fromRGB(0xFFD83D));
        if (Tag.REDSTONE_ORES.isTagged(m)) return new Vein("scrap_circuit", Color.fromRGB(0xFF3030));
        if (Tag.LAPIS_ORES.isTagged(m)) return new Vein("arcane_dust", Color.fromRGB(0x3060FF));
        if (Tag.DIAMOND_ORES.isTagged(m)) return new Vein("geode_core", Color.fromRGB(0x5FF5F0));
        if (Tag.EMERALD_ORES.isTagged(m)) return new Vein("geode_core", Color.fromRGB(0x30E060));
        if (m == Material.NETHER_QUARTZ_ORE) return new Vein("infernal_cinder", Color.fromRGB(0xF0E8E0));
        if (m == Material.ANCIENT_DEBRIS) return new Vein("hellforged_ingot", Color.fromRGB(0xA0522D));
        return null;
    }

    // ------------------------------------------------------------------ magnetism + prospector

    void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (e.getExpToDrop() <= 0 || mod.held(p, Ench.MAGNETISM) <= 0) return;
        p.giveExp(e.getExpToDrop(), true); // applies Mending like picking up the orbs would
        e.setExpToDrop(0);
    }

    void onDrops(BlockDropItemEvent e) {
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        boolean magnet = mod.held(p, Ench.MAGNETISM) > 0;
        int prospector = mod.held(p, Ench.PROSPECTOR);
        if (prospector > 0 && !e.getItems().isEmpty()) prospect(p, e.getBlock(), e.getBlockState().getType(), prospector, magnet);
        if (!magnet || e.getItems().isEmpty()) return;
        for (Iterator<Item> it = e.getItems().iterator(); it.hasNext(); ) {
            Item item = it.next();
            Map<Integer, ItemStack> left = p.getInventory().addItem(item.getItemStack());
            if (left.isEmpty()) it.remove();
            else item.setItemStack(left.values().iterator().next());
        }
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.25f, 1.6f + ThreadLocalRandom.current().nextFloat() * 0.3f);
    }

    private void prospect(Player p, Block block, Material ore, int level, boolean magnet) {
        Vein v = vein(ore);
        if (v == null || ThreadLocalRandom.current().nextDouble() >= 0.01 + 0.02 * level) return;
        ItemModule items = ItemModule.get();
        ItemStack bonus = items == null ? null : items.create(v.material, 1);
        if (bonus == null) return;
        Location at = block.getLocation().add(0.5, 0.5, 0.5);
        World w = block.getWorld();
        w.spawnParticle(Particle.WAX_ON, at, 14, 0.4, 0.4, 0.4, 0.5);
        w.playSound(at, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.9f, 1.3f);
        p.sendActionBar(Component.text("Prospector: ", AMBER).append(bonus.effectiveName()));
        if (magnet) {
            for (ItemStack rest : p.getInventory().addItem(bonus).values()) w.dropItemNaturally(at, rest);
        } else {
            w.dropItemNaturally(at, bonus);
        }
    }

    // ------------------------------------------------------------------ vein seeker

    void onSneak(Player p) {
        int level = mod.held(p, Ench.VEIN_SEEKER);
        if (level <= 0 || p.getGameMode() == GameMode.SPECTATOR) return;
        long now = Bukkit.getCurrentTick();
        if (seekReady.getOrDefault(p.getUniqueId(), 0L) > now) return;
        int r = 4 + 2 * level;
        Block center = p.getLocation().getBlock();
        World w = p.getWorld();
        int minY = Math.max(w.getMinHeight(), center.getY() - r), maxY = Math.min(w.getMaxHeight() - 1, center.getY() + r);
        List<Block> found = new ArrayList<>();
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                for (int y = minY; y <= maxY; y++) {
                    Block b = w.getBlockAt(center.getX() + x, y, center.getZ() + z);
                    if (vein(b.getType()) != null) found.add(b);
                }
            }
        }
        Location eye = p.getLocation();
        found.sort(Comparator.comparingDouble(b -> b.getLocation().add(0.5, 0.5, 0.5).distanceSquared(eye)));
        seekReady.put(p.getUniqueId(), now + (found.isEmpty() ? 60 : SEEK_COOLDOWN));
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.8f, found.isEmpty() ? 0.6f : 1.2f);
        w.spawnParticle(Particle.WAX_OFF, p.getLocation().add(0, 0.2, 0), 12, 0.6, 0.05, 0.6, 0.4);
        if (found.isEmpty()) {
            p.sendActionBar(Component.text("Vein Seeker: no ore nearby", AMBER));
            return;
        }
        p.sendActionBar(Component.text("Vein Seeker: " + found.size() + (found.size() == 1 ? " ore" : " ores") + " nearby", AMBER));
        Transformation inset = new Transformation(new Vector3f(0.1f, 0.1f, 0.1f), new Quaternionf(),
                new Vector3f(0.8f, 0.8f, 0.8f), new Quaternionf());
        for (Block b : found.subList(0, Math.min(SEEK_MAX, found.size()))) {
            Color glow = vein(b.getType()).glow();
            BlockDisplay d = w.spawn(b.getLocation(), BlockDisplay.class, bd -> {
                bd.setVisibleByDefault(false);
                bd.setPersistent(false);
                bd.setBlock(b.getBlockData());
                bd.setTransformation(inset);
                bd.setBrightness(new Display.Brightness(15, 15));
                bd.setGlowing(true);
                bd.setGlowColorOverride(glow);
            });
            p.showEntity(Eventyr.get(), d);
            later.own(d, SEEK_TICKS);
        }
    }
}
