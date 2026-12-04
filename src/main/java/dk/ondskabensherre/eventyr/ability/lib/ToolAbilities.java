package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.util.RayTraceResult;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Tool abilities fired by on_break: vein_mine (the rest of an ore vein), area_mine (a 3x3 / 5x5 face), treecap
 * (the whole tree, felled top-down over a few ticks, drops gathered at the stump; the chainsaw also takes the leaves) and auto_smelt (ore, raw metal and sand drops come out smelted).
 * Extra blocks are broken with {@link Player#breakBlock}, so protection, drops, fortune and durability behave as if
 * the player mined them; a guard stops those breaks from triggering the area abilities again (auto_smelt still
 * applies to them). Sneaking mines a single block.
 */
final class ToolAbilities implements Listener {

    private static boolean breaking;
    private static int falling;
    private static final Set<Block> SMELT = new HashSet<>();
    private static final Map<Block, Fell> FELLING = new HashMap<>();
    private static Map<Material, Smelt> smelts;

    private record Smelt(ItemStack result, float xp) {}

    static void register(AbilityModule m) {
        m.register("vein_mine", ToolAbilities::veinMine);
        m.register("area_mine", ToolAbilities::areaMine);
        m.register("treecap", ToolAbilities::treecap);
        m.register("auto_smelt", ToolAbilities::autoSmelt);
        m.register("tool_haste", ctx -> {
            if (event(ctx) == null || !ctx.def().isTool()) return false;
            if ("woodaxe".equals(ctx.def().type) && !Tag.LOGS.isTagged(event(ctx).getBlock().getType())) return false;
            ctx.player().addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.HASTE,
                    (int) ctx.num("ticks", 40), 0, true, false, true));
            return true;
        });
        m.register("tool_xp", ctx -> {
            BlockBreakEvent e = event(ctx);
            if (e == null || e.getExpToDrop() <= 0) return false;
            double xp = e.getExpToDrop() * Math.max(1, Math.min(1.5, ctx.num("mult", 1.2)));
            int whole = (int) xp;
            e.setExpToDrop(whole + (Fx.rnd().nextDouble() < xp - whole ? 1 : 0));
            return true;
        });
    }

    /** Recipes may change (datapacks, recipe module): the smelting table is rebuilt on the next use. */
    static void reload() {
        smelts = null;
    }

    static void shutdown() {
        SMELT.clear();
        FELLING.clear();
        breaking = false;
        falling = 0;
    }

    private static BlockBreakEvent event(AbilityContext ctx) {
        return ctx.event() instanceof BlockBreakEvent e && !e.isCancelled() && ctx.player() != null ? e : null;
    }

    private static boolean area(AbilityContext ctx) {
        return !breaking && event(ctx) != null && !ctx.player().isSneaking();
    }

    /** A lens/wedge also gives a modest connected break to tools without an innate vein/felling ability. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onUpgradeBreak(BlockBreakEvent e) {
        ItemStack tool = e.getPlayer().getInventory().getItemInMainHand();
        var def = ItemModule.defOf(tool);
        if (def == null || !def.isTool() || breaking || e.getPlayer().isSneaking()) return;
        for (String family : List.of("vein", "fell")) {
            if (dk.ondskabensherre.eventyr.reforge.ToolUpgrades.level(tool, family) == 0) continue;
            String id = family.equals("vein") ? "vein_mine" : "treecap";
            if (def.abilities.stream().anyMatch(a -> id.equals(a.id))) continue;
            var ref = new dk.ondskabensherre.eventyr.content.AbilityRef();
            ref.id = id;
            ref.params = new com.google.gson.JsonObject();
            ref.params.addProperty("max", 1);
            var ctx = new AbilityContext(e.getPlayer(), ref, "on_break", tool, def, null, e, null);
            if (family.equals("vein")) veinMine(ctx); else treecap(ctx);
        }
    }

    // ------------------------------------------------------------------ breaking

    /**
     * Breaks {@code blocks} as the player, {@code perTick} per tick, while they still hold the same tool and each
     * block still has the type it had when it was chosen.
     */
    private static void breakAll(Player p, ItemStack tool, List<Block> blocks, int perTick, Consumer<Block> fx) {
        String toolId = ItemModule.idOf(tool);
        List<Material> types = new ArrayList<>(blocks.size());
        for (Block b : blocks) types.add(b.getType());
        int[] next = {0};
        Fx.loop(1, 1, t -> {
            if (!p.isOnline() || p.isDead() || !Objects.equals(toolId, ItemModule.idOf(p.getInventory().getItemInMainHand()))) return false;
            for (int n = 0; n < perTick && next[0] < blocks.size(); n++, next[0]++) {
                Block b = blocks.get(next[0]);
                if (!b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4) || b.getType() != types.get(next[0]) || !b.getWorld().equals(p.getWorld())
                        || b.getLocation().distanceSquared(p.getLocation()) > 48 * 48) continue;
                fx.accept(b);
                breaking = true;
                try {
                    p.breakBlock(b);
                } finally {
                    breaking = false;
                }
            }
            return next[0] < blocks.size();
        }, null);
    }

    /** Connected blocks matching {@code match} (26-neighbourhood), nearest first, excluding {@code origin}. */
    private static List<Block> connected(Block origin, Predicate<Block> match, int max, Predicate<Block> sink) {
        List<Block> out = new ArrayList<>();
        Set<Block> seen = new HashSet<>();
        Deque<Block> queue = new ArrayDeque<>();
        seen.add(origin);
        queue.add(origin);
        while (!queue.isEmpty() && out.size() < max) {
            Block b = queue.poll();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dy == 0 && dz == 0) continue;
                Block n = b.getRelative(dx, dy, dz);
                if (!seen.add(n) || !n.getWorld().isChunkLoaded(n.getX() >> 4, n.getZ() >> 4)) continue;
                if (match.test(n)) {
                    if (out.size() < max) {
                        out.add(n);
                        queue.add(n);
                    }
                } else if (sink != null) sink.test(n);
            }
        }
        return out;
    }

    private static void crumble(Block b, float volume) {
        Location c = b.getLocation().add(0.5, 0.5, 0.5);
        b.getWorld().spawnParticle(Particle.BLOCK, c, 10, 0.3, 0.3, 0.3, 0, b.getBlockData());
        if (volume > 0) Fx.sound(c, b.getBlockSoundGroup().getBreakSound(), volume, 0.9f);
    }

    // ------------------------------------------------------------------ vein mine

    private static boolean isOre(Material m) {
        return m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS;
    }

    private static String vein(Material m) {
        return m.name().replace("DEEPSLATE_", "");
    }

    private static boolean veinMine(AbilityContext ctx) {
        if (!area(ctx)) return false;
        BlockBreakEvent e = event(ctx);
        Block origin = e.getBlock();
        if (!isOre(origin.getType())) return false;
        String kind = vein(origin.getType());
        int max = Math.max(1, Math.min(64, (int) ctx.num("max", 16) + 4 * dk.ondskabensherre.eventyr.reforge.ToolUpgrades.level(ctx.item(), "vein")));
        List<Block> blocks = connected(origin, b -> isOre(b.getType()) && vein(b.getType()).equals(kind), max - 1, null);
        if (blocks.isEmpty()) return false;
        Player p = ctx.player();
        Fx.sound(origin.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.7f, 1.6f);
        p.sendActionBar(Component.text("Vein · " + (blocks.size() + 1) + " " + ItemModule.cap(kind.toLowerCase(java.util.Locale.ROOT).replace('_', ' ')),
                TextColor.color(0xC8E6FF)));
        int[] i = {0};
        breakAll(p, p.getInventory().getItemInMainHand(), blocks, 2, b -> {
            crumble(b, i[0]++ % 3 == 0 ? 0.7f : 0);
            Fx.p(b.getLocation().add(0.5, 0.5, 0.5), Particle.ELECTRIC_SPARK, 4, 0.3, 0.02);
        });
        return true;
    }

    // ------------------------------------------------------------------ area mine

    private static BlockFace face(Player p, Block origin) {
        RayTraceResult r = p.rayTraceBlocks(7);
        if (r != null && origin.equals(r.getHitBlock()) && r.getHitBlockFace() != null) return r.getHitBlockFace();
        float pitch = p.getLocation().getPitch();
        if (pitch > 50 || pitch < -50) return BlockFace.UP;
        return p.getFacing();
    }

    private static boolean areaMine(AbilityContext ctx) {
        if (!area(ctx)) return false;
        Player p = ctx.player();
        Block origin = event(ctx).getBlock();
        ItemStack tool = p.getInventory().getItemInMainHand();
        int r = Math.max(1, Math.min(3, (int) ctx.num("radius", 1)));
        BlockFace f = face(p, origin);
        float hard = Math.max(0.5f, origin.getType().getHardness());
        List<Block> blocks = new ArrayList<>();
        for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) {
            if (a == 0 && b == 0) continue;
            Block x = switch (f) {
                case UP, DOWN -> origin.getRelative(a, 0, b);
                case EAST, WEST -> origin.getRelative(0, b, a);
                default -> origin.getRelative(a, b, 0);
            };
            if (!x.getWorld().isChunkLoaded(x.getX() >> 4, x.getZ() >> 4)) continue;
            Material m = x.getType();
            if (m.isAir() || x.isLiquid() || !m.isBlock()) continue;
            float h = m.getHardness();
            if (h < 0 || h > hard + 2.0f || !x.isPreferredTool(tool) || x.getState() instanceof TileState) continue;
            blocks.add(x);
        }
        if (blocks.isEmpty()) return false;
        breakAll(p, tool, blocks, blocks.size(), b -> crumble(b, 0));
        Fx.sound(origin.getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_DEEPSLATE_BREAK, 0.6f, 0.8f);
        return true;
    }

    // ------------------------------------------------------------------ treecap

    private static boolean foliage(Block b) {
        Material m = b.getType();
        if (m == Material.NETHER_WART_BLOCK || m == Material.WARPED_WART_BLOCK || m == Material.SHROOMLIGHT) return true;
        return b.getBlockData() instanceof Leaves l && !l.isPersistent();
    }

    /** Natural leaves reachable through leaves from {@code logs}, at most {@code depth} steps out, capped. */
    private static Set<Block> canopy(Block origin, List<Block> logs, int depth, int cap) {
        Set<Block> out = new HashSet<>();
        Set<Block> seen = new HashSet<>(logs);
        seen.add(origin);
        Deque<Block> queue = new ArrayDeque<>(seen);
        Map<Block, Integer> dist = new HashMap<>();
        while (!queue.isEmpty() && out.size() < cap) {
            Block b = queue.poll();
            int d = dist.getOrDefault(b, 0);
            if (d >= depth) continue;
            for (BlockFace f : FACES) {
                Block n = b.getRelative(f);
                if (!seen.add(n) || !n.getWorld().isChunkLoaded(n.getX() >> 4, n.getZ() >> 4) || !foliage(n)) continue;
                out.add(n);
                dist.put(n, d + 1);
                queue.add(n);
            }
        }
        return out;
    }

    private static final BlockFace[] FACES = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private static boolean leafNear(Block b, Set<Block> leaves, int r) {
        for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) {
            if (leaves.contains(b.getRelative(dx, dy, dz))) return true;
        }
        return false;
    }

    /** One tree coming down: its drops are gathered and dropped in a few stacks at the stump. */
    private static final class Fell {
        final Location base;
        final List<ItemStack> drops = new ArrayList<>();

        Fell(Location base) { this.base = base; }

        void add(ItemStack s) {
            ItemStack in = s.clone();
            for (ItemStack d : drops) {
                if (!d.isSimilar(in) || d.getAmount() >= d.getMaxStackSize()) continue;
                int move = Math.min(in.getAmount(), d.getMaxStackSize() - d.getAmount());
                d.setAmount(d.getAmount() + move);
                in.setAmount(in.getAmount() - move);
                if (in.getAmount() <= 0) return;
            }
            drops.add(in);
        }

        void flush() {
            for (ItemStack d : drops) base.getWorld().dropItem(base, d, it -> it.setVelocity(new org.bukkit.util.Vector(0, 0.1, 0)));
            drops.clear();
        }
    }

    /**
     * Fells the tree the broken log belongs to. Only trees count: there must be natural (non-persistent) leaves, and
     * logs off the trunk column are only taken with natural leaves within 3 blocks, so log builds are left alone.
     * The tree comes down top-down over a few ticks (budgeted per tick for huge trees), logs through
     * {@link Player#breakBlock} (protection, durability per log), and all drops gather at the stump. The chainsaw
     * (or params {"style": "chainsaw"}) also cuts the tree's leaves, revs and sprays sawdust; {"leaves": bool}
     * overrides the leaf cutting.
     */
    private static boolean treecap(AbilityContext ctx) {
        if (!area(ctx)) return false;
        Player p = ctx.player();
        Block origin = event(ctx).getBlock();
        if (!Tag.LOGS.isTagged(origin.getType())) return false;
        boolean saw = "chainsaw".equals(ctx.str("style", ctx.def() != null ? ctx.def().id : ""));
        boolean cutLeaves = ctx.ability().bool("leaves", saw);
        int max = Math.max(1, Math.min(256, (int) ctx.num("max", 64) + 16 * dk.ondskabensherre.eventyr.reforge.ToolUpgrades.level(ctx.item(), "fell")));
        int floor = origin.getY();
        List<Block> raw = connected(origin, b -> b.getY() >= floor && Tag.LOGS.isTagged(b.getType()), max - 1, null);
        Set<Block> around = canopy(origin, raw, 3, max * 4);
        if (around.size() < 3) return false; // no natural canopy: a build, not a tree
        Set<Block> keep = new HashSet<>();
        for (Block b : raw) {
            boolean trunk = Math.abs(b.getX() - origin.getX()) <= 1 && Math.abs(b.getZ() - origin.getZ()) <= 1;
            if (trunk || leafNear(b, around, 3)) keep.add(b);
        }
        List<Block> logs = connected(origin, keep::contains, max - 1, null);
        List<Block> all = new ArrayList<>(logs);
        Set<Block> leafSet = cutLeaves ? canopy(origin, logs, 4, Math.min(768, max * 4)) : Set.of();
        all.addAll(leafSet);
        if (all.isEmpty()) return false;
        all.sort(Comparator.comparingInt(Block::getY).reversed());
        List<Material> types = new ArrayList<>(all.size());
        for (Block b : all) types.add(b.getType());

        ItemStack tool = p.getInventory().getItemInMainHand();
        String toolId = ItemModule.idOf(tool);
        Location stump = origin.getLocation().add(0.5, 0.3, 0.5);
        Fell fell = new Fell(stump);
        int perTick = Math.max(6, Math.min(32, (int) Math.ceil(all.size() / 10.0)));
        org.bukkit.block.data.BlockData dust = origin.getBlockData();
        if (saw) {
            Fx.sound(stump, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 1f, 2f);
            Fx.sound(stump, Sound.UI_STONECUTTER_TAKE_RESULT, 1f, 0.7f);
        } else Fx.sound(stump, Sound.ITEM_AXE_STRIP, 1f, 0.8f);
        int[] next = {0}, felled = {1};
        org.bukkit.util.Vector push = stump.toVector().subtract(p.getLocation().toVector()).setY(0);
        if (push.lengthSquared() < 1e-4) push = p.getLocation().getDirection().setY(0);
        if (push.lengthSquared() < 1e-4) push = new org.bukkit.util.Vector(1, 0, 0);
        org.bukkit.util.Vector away = push.normalize();
        Fx.loop(1, 1, t -> {
            if (!p.isOnline() || p.isDead() || !Objects.equals(toolId, ItemModule.idOf(p.getInventory().getItemInMainHand()))) return false;
            int particles = 0;
            Location cut = null;
            for (int n = 0; n < perTick && next[0] < all.size(); n++, next[0]++) {
                Block b = all.get(next[0]);
                if (!b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4) || b.getType() != types.get(next[0]) || !b.getWorld().equals(p.getWorld())
                        || b.getLocation().distanceSquared(p.getLocation()) > 64 * 64) continue;
                Location c = b.getLocation().add(0.5, 0.5, 0.5);
                if (leafSet.contains(b)) {
                    for (ItemStack d : b.getDrops(p.getInventory().getItemInMainHand(), p)) fell.add(d);
                    if (particles < 110) { b.getWorld().spawnParticle(Particle.BLOCK, c, 2, 0.3, 0.3, 0.3, 0, b.getBlockData()); particles += 2; }
                    b.setType(Material.AIR, false);
                    continue;
                }
                if (particles < 110) { b.getWorld().spawnParticle(Particle.BLOCK, c, 8, 0.3, 0.3, 0.3, 0, b.getBlockData()); particles += 8; }
                cut = c;
                felled[0]++;
                topple(b, stump, away);
                FELLING.put(b, fell);
                breaking = true;
                try {
                    p.breakBlock(b);
                } finally {
                    breaking = false;
                    FELLING.remove(b);
                }
            }
            if (saw) {
                stump.getWorld().spawnParticle(Particle.BLOCK, stump.clone().add(0, 0.4, 0), 8, 0.25, 0.15, 0.25, 0.05, dust);
                if (t % 2 == 0) Fx.sound(cut != null ? cut : stump, Sound.UI_STONECUTTER_TAKE_RESULT, 0.7f, 0.55f + Fx.rnd().nextFloat() * 0.35f);
            }
            if (cut != null && t % (saw ? 3 : 2) == 0) Fx.sound(cut, Sound.BLOCK_WOOD_BREAK, 0.8f, 0.8f);
            if (t % 5 == 4) fell.flush();
            return next[0] < all.size();
        }, () -> {
            fell.flush();
            if (p.isOnline()) p.sendActionBar(Component.text((saw ? "Timber! " : "Felled ") + felled[0] + " logs", TextColor.color(0xD9B38C)));
            if (saw) {
                for (Player near : stump.getWorld().getPlayers()) {
                    if (near.getLocation().distanceSquared(stump) < 48 * 48) near.stopSound(Sound.ENTITY_BEE_LOOP_AGGRESSIVE, SoundCategory.PLAYERS);
                }
                Fx.sound(stump, Sound.ITEM_SHIELD_BLOCK, 0.6f, 0.6f);
            }
            Fx.sound(stump, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 0.6f, 0.6f);
            Fx.sound(stump, Sound.BLOCK_GRASS_BREAK, 1f, 0.7f);
        });
        return true;
    }

    /** A falling copy of a felled log: it tips away from the player and drops toward the stump, then crumbles. */
    private static void topple(Block b, Location stump, org.bukkit.util.Vector away) {
        if (falling >= 12) return;
        falling++;
        org.bukkit.block.data.BlockData data = b.getBlockData();
        BlockDisplay d = Fx.blockDisplay(b.getLocation().add(0.5, 0.5, 0.5), data, 0.95f);
        Vector3f axis = new Vector3f((float) away.getZ(), 0, (float) -away.getX()).normalize();
        Quaternionf q = new Quaternionf().rotationAxis((float) Math.toRadians(75 + Fx.rnd().nextDouble() * 20), axis);
        float drop = (float) Math.max(0.5, b.getY() - stump.getY());
        Vector3f scale = new Vector3f(0.95f);
        Vector3f move = Fx.pivot(q, scale).add((float) away.getX() * drop * 0.45f, -drop * 0.85f, (float) away.getZ() * drop * 0.45f);
        Fx.later(1, () -> { if (d.isValid()) Fx.morph(d, move, q, scale, 10); });
        Fx.loop(12, 1, i -> false, () -> {
            falling--;
            if (d.isValid()) {
                Location at = d.getLocation().add(move.x() + away.getX() * 0.4, move.y() + 0.4, move.z() + away.getZ() * 0.4);
                d.getWorld().spawnParticle(Particle.BLOCK, at, 6, 0.3, 0.2, 0.3, 0, data);
            }
            Fx.kill(d);
        });
    }

    /** Drops of a log being felled go to its tree's stump pile instead of the spot it fell from. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFellDrop(BlockDropItemEvent e) {
        Fell f = FELLING.get(e.getBlock());
        if (f == null) return;
        for (Item it : e.getItems()) f.add(it.getItemStack());
        e.getItems().clear();
    }

    // ------------------------------------------------------------------ auto smelt

    private static boolean smeltable(Material in, ItemStack out) {
        String n = in.name();
        return n.startsWith("RAW_") || n.endsWith("_ORE") || in == Material.ANCIENT_DEBRIS
                || out.getType() == Material.GLASS || in == Material.CLAY_BALL;
    }

    private static Map<Material, Smelt> table() {
        if (smelts != null) return smelts;
        Map<Material, Smelt> m = new EnumMap<>(Material.class);
        for (Iterator<Recipe> it = Bukkit.recipeIterator(); it.hasNext(); ) {
            if (!(it.next() instanceof FurnaceRecipe r) || !(r.getInputChoice() instanceof RecipeChoice.MaterialChoice mc)) continue;
            for (Material in : mc.getChoices()) {
                if (smeltable(in, r.getResult())) m.putIfAbsent(in, new Smelt(r.getResult(), r.getExperience()));
            }
        }
        smelts = m;
        return m;
    }

    private static boolean autoSmelt(AbilityContext ctx) {
        BlockBreakEvent e = event(ctx);
        if (e == null || !e.isDropItems()) return false;
        boolean any = false;
        for (ItemStack d : e.getBlock().getDrops(ctx.player().getInventory().getItemInMainHand(), ctx.player())) {
            if (table().containsKey(d.getType())) any = true;
        }
        if (!any) return false;
        if (SMELT.isEmpty()) Fx.later(1, SMELT::clear);
        SMELT.add(e.getBlock());
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent e) {
        if (!SMELT.remove(e.getBlock())) return;
        Map<Material, Smelt> table = table();
        double xp = 0;
        boolean any = false;
        for (Item item : e.getItems()) {
            ItemStack s = item.getItemStack();
            if (ItemModule.isCustom(s)) continue;
            Smelt sm = table.get(s.getType());
            if (sm == null) continue;
            ItemStack out = sm.result().clone();
            out.setAmount(Math.min(out.getMaxStackSize(), out.getAmount() * s.getAmount()));
            item.setItemStack(out);
            xp += sm.xp() * s.getAmount();
            any = true;
        }
        if (!any) return;
        Location c = e.getBlock().getLocation().add(0.5, 0.5, 0.5);
        Fx.p(c, Particle.FLAME, 6, 0.25, 0.02);
        Fx.p(c, Particle.SMOKE, 3, 0.2, 0.01);
        Fx.sound(c, Sound.BLOCK_FIRE_EXTINGUISH, 0.25f, 1.8f);
        int orbs = (int) xp + (Fx.rnd().nextDouble() < xp - Math.floor(xp) ? 1 : 0);
        if (orbs > 0) c.getWorld().spawn(c, ExperienceOrb.class, o -> o.setExperience(orbs));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreakDone(BlockBreakEvent e) {
        if (e.isCancelled() || !e.isDropItems()) SMELT.remove(e.getBlock());
    }
}
