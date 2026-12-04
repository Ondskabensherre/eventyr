package dk.ondskabensherre.eventyr.ore;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Silverfish;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * Custom ores for vanilla clients: the three infested blocks are re-skinned by the resource pack as Magnetite, Blood
 * Ruby and Star Ore. Veins are placed once per chunk on load (PDC-marked), mining is handled here so a silverfish never
 * spawns, and the drop needs an Eventyr pickaxe or drill of the ore's tier.
 */
public final class OreModule implements Module, Listener {

    /** One custom ore, keyed by its carrier block. */
    public enum Ore {
        MAGNETITE("Magnetite Ore", Material.INFESTED_STONE, Material.STONE, -8, 96, 7, 3, 7, 1f,
                "raw_magnetite", 1, 2, 2, 1, 3, TextColor.color(0x8FA3B8)),
        BLOOD_RUBY("Blood Ruby Ore", Material.INFESTED_DEEPSLATE, Material.DEEPSLATE, -60, 0, 3, 2, 5, 1f,
                "blood_ruby", 1, 1, 4, 3, 7, TextColor.color(0xD0213A)),
        STAR("Star Ore", Material.INFESTED_COBBLESTONE, Material.DEEPSLATE, -64, -38, 1, 1, 3, 1f / 3f,
                "astral_dust", 1, 3, 6, 8, 15, TextColor.color(0xF3E9B0));

        public final String display;
        public final Material carrier, host;
        final int minY, maxY, veins, minSize, maxSize, minDrop, maxDrop, minXp, maxXp;
        final float chance;
        public final String drop;
        public final int tier;
        public final TextColor color;

        Ore(String display, Material carrier, Material host, int minY, int maxY, int veins, int minSize, int maxSize,
            float chance, String drop, int minDrop, int maxDrop, int tier, int minXp, int maxXp, TextColor color) {
            this.display = display; this.carrier = carrier; this.host = host; this.minY = minY; this.maxY = maxY;
            this.veins = veins; this.minSize = minSize; this.maxSize = maxSize; this.chance = chance; this.drop = drop;
            this.minDrop = minDrop; this.maxDrop = maxDrop; this.tier = tier; this.minXp = minXp; this.maxXp = maxXp;
            this.color = color;
        }

        public static Ore of(Material m) {
            for (Ore o : values()) if (o.carrier == m) return o;
            return null;
        }
    }

    private static final double STAR_FRAGMENT_CHANCE = 0.03;
    private static final int TEST_CHUNK = 6250; // block 100000: far from spawn and from players
    private static final int TEST_CHUNKS = 3;   // 3x3 chunks

    private final NamespacedKey genKey = Keys.key("ores_v1");
    private final Random dropRandom = new Random();
    private long genNanos;
    private int genChunks;

    @Override
    public void enable() {
        CommandHub.register(Commands.literal("ores")
                .requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .then(Commands.literal("test").executes(ctx -> { test(ctx.getSource()); return 1; }))
                .then(Commands.literal("give").executes(ctx -> {
                    if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
                    give(p);
                    return 1;
                })), "Eventyr custom ores (admin)");
    }

    // ------------------------------------------------------------------ generation

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        Chunk c = e.getChunk();
        if (c.getWorld().getEnvironment() != World.Environment.NORMAL) return;
        if (c.getPersistentDataContainer().has(genKey)) return;
        long t0 = System.nanoTime();
        generate(c);
        genNanos += System.nanoTime() - t0;
        genChunks++;
    }

    /** Places this chunk's veins (deterministic per world seed and chunk) and marks it; returns counts per ore. */
    int[] generate(Chunk c) {
        int[] placed = new int[Ore.values().length];
        World w = c.getWorld();
        if (dk.ondskabensherre.eventyr.pantheon.PantheonModule.owns(w)) return placed;
        Random r = new Random(w.getSeed() ^ c.getChunkKey());
        int lo = w.getMinHeight(), hi = w.getMaxHeight() - 1;
        for (Ore o : Ore.values()) {
            if (o.chance < 1f && r.nextFloat() >= o.chance) continue;
            int minY = Math.max(lo, o.minY), maxY = Math.min(hi, o.maxY);
            if (minY > maxY) continue;
            for (int v = 0; v < o.veins; v++) {
                int size = o.minSize + r.nextInt(o.maxSize - o.minSize + 1);
                placed[o.ordinal()] += vein(c, r, o, r.nextInt(16), minY + r.nextInt(maxY - minY + 1), r.nextInt(16), size, minY, maxY);
            }
        }
        c.getPersistentDataContainer().set(genKey, PersistentDataType.BYTE, (byte) 1);
        return placed;
    }

    /** Random walk inside the chunk, replacing only the ore's exact host block. */
    private static int vein(Chunk c, Random r, Ore o, int x, int y, int z, int size, int minY, int maxY) {
        int placed = 0;
        for (int step = 0; step < size * 2 && placed < size; step++) {
            Block b = c.getBlock(x, y, z);
            if (b.getType() == o.host) {
                b.setType(o.carrier, false);
                placed++;
            }
            switch (r.nextInt(3)) {
                case 0 -> x = clamp(x + (r.nextBoolean() ? 1 : -1), 0, 15);
                case 1 -> y = clamp(y + (r.nextBoolean() ? 1 : -1), minY, maxY);
                default -> z = clamp(z + (r.nextBoolean() ? 1 : -1), 0, 15);
            }
        }
        return placed;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : Math.min(v, hi);
    }

    // ------------------------------------------------------------------ mining

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        Ore o = Ore.of(b.getType());
        if (o == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE) {
            breakOre(b, false);
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        boolean ok = canMine(ItemModule.defOf(hand), o);
        breakOre(b, ok);
        if (!hand.getType().isAir() && hand.getType().getMaxDurability() > 0) hand.damage(1, p);
        if (!ok) p.sendActionBar(Component.text("Needs " + pickaxe(o.tier) + " or better", NamedTextColor.RED));
    }

    /** True if the item is an Eventyr pickaxe or drill of at least the ore's tier. */
    public static boolean canMine(ItemDef d, Ore o) {
        return d != null && d.type != null && (d.type.equals("pickaxe") || d.type.equals("drill")) && d.tier + 1 >= o.tier;   // one tier of slack, like vanilla ores
    }

    /** Breaks a carrier without a silverfish: air, effect and (optionally) materials and XP. Returns the drops. */
    List<ItemStack> breakOre(Block b, boolean drop) {
        Ore o = Ore.of(b.getType());
        List<ItemStack> out = new ArrayList<>();
        if (o == null) return out;
        World w = b.getWorld();
        Location center = b.getLocation().add(0.5, 0.5, 0.5);
        var data = b.getBlockData();
        b.setType(Material.AIR, true);
        w.spawnParticle(Particle.BLOCK, center, 24, 0.3, 0.3, 0.3, 0, data);
        w.playSound(center, o.host == Material.STONE ? Sound.BLOCK_STONE_BREAK : Sound.BLOCK_DEEPSLATE_BREAK, 1f, 0.9f);
        if (!drop) return out;
        for (ItemStack s : drops(o, dropRandom)) {
            w.dropItemNaturally(center, s);
            out.add(s);
        }
        int xp = o.minXp + dropRandom.nextInt(o.maxXp - o.minXp + 1);
        w.spawn(center, ExperienceOrb.class, orb -> orb.setExperience(xp));
        if (o == Ore.STAR) w.playSound(center, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.6f);
        return out;
    }

    /** The materials one ore drops. */
    static List<ItemStack> drops(Ore o, Random r) {
        List<ItemStack> out = new ArrayList<>();
        ItemModule items = ItemModule.get();
        ItemStack main = items.create(o.drop, o.minDrop + r.nextInt(o.maxDrop - o.minDrop + 1));
        if (main != null) out.add(main);
        if (o == Ore.STAR && r.nextDouble() < STAR_FRAGMENT_CHANCE) {
            ItemStack frag = items.create("star_fragment", 1);
            if (frag != null) out.add(frag);
        }
        return out;
    }

    // ------------------------------------------------------------------ explosions and silverfish

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        explode(e.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        explode(e.blockList());
    }

    private void explode(List<Block> blocks) {
        for (Iterator<Block> it = blocks.iterator(); it.hasNext(); ) {
            Block b = it.next();
            if (Ore.of(b.getType()) == null) continue;
            it.remove();
            breakOre(b, true);
        }
    }

    /** A silverfish "calling friends" would turn our ores into silverfish: never. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChangeBlock(EntityChangeBlockEvent e) {
        if (e.getEntity() instanceof Silverfish && Ore.of(e.getBlock().getType()) != null) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.SILVERFISH_BLOCK) return;
        Block b = e.getLocation().getBlock();
        if (Ore.of(b.getType()) != null) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ look HUD hook

    /** Look-at text for one of our ores, or null if the block is not one. Called by LookHudModule. */
    public static Component lookText(Material m, ItemStack hand) {
        Ore o = Ore.of(m);
        if (o == null) return null;
        boolean works = canMine(ItemModule.defOf(hand), o);
        return Component.text(o.display, o.color)
                .append(Component.text(" · ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Needs " + pickaxe(o.tier) + " or better", works ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    /** "an Iron pickaxe": the Eventyr pickaxe line that opens an ore of this tier (no tier numbers for players). */
    private static String pickaxe(int oreTier) {
        String n = dk.ondskabensherre.eventyr.item.ItemModule.tierName(Math.max(0, oreTier - 1));
        return ("AEIOU".indexOf(n.charAt(0)) >= 0 ? "an " : "a ") + n + " pickaxe";
    }

    // ------------------------------------------------------------------ admin

    private void give(Player p) {
        for (Ore o : Ore.values()) {
            ItemStack s = new ItemStack(o.carrier, 16);
            ItemMeta meta = s.getItemMeta();
            meta.itemName(Component.text(o.display, o.color));
            s.setItemMeta(meta);
            p.getInventory().addItem(s).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
        }
        p.sendMessage(Component.text("Gave 16 of each ore block (decorative, they drop materials when mined).", NamedTextColor.GRAY));
    }

    /** Self-test in a fixed far-away area: generation counts, the drop path and that no silverfish appeared. */
    private void test(CommandSourceStack src) {
        var log = Eventyr.get().getLogger();
        World w = src.getLocation().getWorld();
        if (w == null || w.getEnvironment() != World.Environment.NORMAL) {
            w = Eventyr.get().getServer().getWorlds().stream()
                    .filter(x -> x.getEnvironment() == World.Environment.NORMAL).findFirst().orElse(null);
        }
        if (w == null) { src.getSender().sendMessage(Component.text("No overworld.", NamedTextColor.RED)); return; }
        int ok = 0, total = 0;
        int[] counts = new int[Ore.values().length];
        List<Chunk> chunks = new ArrayList<>();
        boolean marked = true;
        for (int dx = 0; dx < TEST_CHUNKS; dx++) for (int dz = 0; dz < TEST_CHUNKS; dz++) {
            Chunk c = w.getChunkAt(TEST_CHUNK + dx, TEST_CHUNK + dz); // loads/generates; onChunkLoad places veins
            if (!c.getPersistentDataContainer().has(genKey)) generate(c);
            marked &= c.getPersistentDataContainer().has(genKey);
            chunks.add(c);
            ChunkSnapshot snap = c.getChunkSnapshot(false, false, false);
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = w.getMinHeight(); y < 97; y++) {
                Ore o = Ore.of(snap.getBlockType(x, y, z));
                if (o != null) counts[o.ordinal()]++;
            }
        }
        log.info("EVENTYR-ORETEST counts in " + chunks.size() + " chunks: magnetite=" + counts[0] + " blood_ruby=" + counts[1]
                + " star=" + counts[2] + " avg_gen_ms=" + (genChunks == 0 ? "n/a" : String.format("%.3f", genNanos / 1e6 / genChunks))
                + " over " + genChunks + " chunks since enable");

        total++; if (marked) ok++; else log.warning("EVENTYR-ORETEST FAIL: chunk not marked ores_v1");
        total++; if (counts[0] > 0) ok++; else log.warning("EVENTYR-ORETEST FAIL: no magnetite");
        total++; if (counts[1] > 0) ok++; else log.warning("EVENTYR-ORETEST FAIL: no blood ruby");

        // tier gate
        ItemDef low = new ItemDef(); low.type = "pickaxe"; low.tier = 2;   // tier 2 reaches magnetite (2) but not blood ruby (4) even with one tier of slack
        ItemDef drill = new ItemDef(); drill.type = "drill"; drill.tier = 6;
        ItemDef sword = new ItemDef(); sword.type = "sword"; sword.tier = 9;
        total++;
        if (canMine(low, Ore.MAGNETITE) && !canMine(low, Ore.BLOOD_RUBY) && canMine(drill, Ore.STAR) && !canMine(sword, Ore.MAGNETITE)) ok++;
        else log.warning("EVENTYR-ORETEST FAIL: tier gate");

        // drop path: place each carrier in the test area and break it through breakOre
        Block base = w.getBlockAt(TEST_CHUNK * 16 + 8, Math.max(w.getMinHeight() + 5, 0), TEST_CHUNK * 16 + 8);
        for (Ore o : Ore.values()) {
            Block b = base.getRelative(o.ordinal() * 2, 0, 0);
            b.setType(o.carrier, false);
            List<ItemStack> got = breakOre(b, true);
            total++;
            boolean good = b.getType() == Material.AIR && !got.isEmpty()
                    && o.drop.equals(ItemModule.idOf(got.get(0)))
                    && got.get(0).getAmount() >= o.minDrop && got.get(0).getAmount() <= o.maxDrop;
            if (good) ok++;
            else log.warning("EVENTYR-ORETEST FAIL: drop " + o + " -> " + got.size() + " stacks, block=" + b.getType());
            b.setType(o.carrier, false);
            total++;
            if (breakOre(b, false).isEmpty() && b.getType() == Material.AIR) ok++;
            else log.warning("EVENTYR-ORETEST FAIL: no-drop break " + o);
        }
        // explosion path
        Block ex = base.getRelative(0, 0, 3);
        ex.setType(Ore.BLOOD_RUBY.carrier, false);
        List<Block> list = new ArrayList<>(List.of(ex));
        explode(list);
        total++;
        if (list.isEmpty() && ex.getType() == Material.AIR) ok++; else log.warning("EVENTYR-ORETEST FAIL: explosion");

        // drop chance sanity: star fragment roughly 3%
        Random r = new Random(7);
        int frags = 0;
        for (int i = 0; i < 2000; i++) if (drops(Ore.STAR, r).size() > 1) frags++;
        total++;
        if (frags > 20 && frags < 110) ok++; else log.warning("EVENTYR-ORETEST FAIL: star fragments " + frags + "/2000");

        // no silverfish and clean up the test drops
        int silverfish = 0;
        for (Entity en : base.getWorld().getNearbyEntities(base.getLocation(), 12, 12, 12)) {
            if (en instanceof Silverfish) silverfish++;
            if (en instanceof Item || en instanceof ExperienceOrb) en.remove();
        }
        total++;
        if (silverfish == 0) ok++; else log.warning("EVENTYR-ORETEST FAIL: " + silverfish + " silverfish");

        String summary = "EVENTYR-ORETEST summary: " + ok + "/" + total + " checks ok";
        log.info(summary);
        src.getSender().sendMessage(Component.text(summary + " (magnetite " + counts[0] + ", blood ruby " + counts[1]
                + ", star " + counts[2] + " in " + chunks.size() + " chunks)", ok == total ? NamedTextColor.GREEN : NamedTextColor.RED));
    }
}
