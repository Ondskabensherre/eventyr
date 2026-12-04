package dk.ondskabensherre.eventyr.gadget;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.ore.OreModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Machine drills. Bore (signature, on_break): each mined block takes a face of (2*width+1)^2 blocks, depth blocks into
 * the wall, broken as the player a few per tick, and heats the engine (see {@link Engine}). Vent (right-click): dumps
 * the heat as a steam cone that hurts and knocks back. Starcore Lance (sneak + right-click, Starcore Excavator only,
 * hot core): a charged drilling beam that bores a 3x3 tunnel far ahead. Sneaking mines a single block.
 */
final class Drills {
    private Drills() {}

    /** True while this package breaks blocks itself (those breaks must not bore again). */
    private static boolean breaking;

    static void shutdown() {
        breaking = false;
    }

    // ------------------------------------------------------------------ bore

    static boolean bore(AbilityContext ctx) {
        Player p = ctx.player();
        if (breaking || p == null || ctx.def() == null || !(ctx.event() instanceof BlockBreakEvent e) || e.isCancelled()) return false;
        if (p.isSneaking()) return false;
        String item = ctx.def().id;
        if (Engine.jammed(p, item) > 0) return false;
        Block origin = e.getBlock();
        ItemStack tool = p.getInventory().getItemInMainHand();
        if (origin.getType().getHardness() <= 0 || !diggable(origin.getType()) || !origin.isPreferredTool(tool)) return false;
        int w =(int) Math.max(0, Math.min(3, ctx.num("width", 1)));
        int depth = (int) Math.max(1, Math.min(6, ctx.num("depth", 1)));
        BlockFace face = face(p, origin);
        BlockFace in = face.getOppositeFace();
        float hard = Math.max(0.5f, origin.getType().getHardness());
        List<Block> blocks = new ArrayList<>();
        for (int d = 0; d < depth; d++) {
            Block c = origin.getRelative(in, d);
            for (int a = -w; a <= w; a++) for (int b = -w; b <= w; b++) {
                if (d == 0 && a == 0 && b == 0) continue;
                Block x = switch (face) {
                    case UP, DOWN -> c.getRelative(a, 0, b);
                    case EAST, WEST -> c.getRelative(0, b, a);
                    default -> c.getRelative(a, b, 0);
                };
                if (mineable(x, tool, hard + 3f)) blocks.add(x);
            }
        }
        Location c = origin.getLocation().add(0.5, 0.5, 0.5).add(face.getDirection().multiply(0.5));
        double heat = Engine.get(p, item);
        float rev = (float) (0.7 + heat * 0.008);
        GFx.sound(c, Sound.BLOCK_GRINDSTONE_USE, 0.7f, rev + 0.3f);
        GFx.sound(c, Sound.UI_STONECUTTER_TAKE_RESULT, 0.55f, rev);
        c.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, c, 10, 0.3, 0.3, 0.3, 0.15);
        c.getWorld().spawnParticle(Particle.CRIT, c, 6, 0.2, 0.2, 0.2, 0.3);
        if (heat > 60) c.getWorld().spawnParticle(Particle.LAVA, c, 1, 0.1, 0.1, 0.1, 0);
        if (blocks.isEmpty()) {
            Engine.add(p, item, ctx.num("heat_per_block", 1), ctx.num("cool_per_second", 12), (int) ctx.num("jam_ticks", 80), true);
            return true;
        }
        boolean jam = Engine.add(p, item, (blocks.size() + 1) * ctx.num("heat_per_block", 1),
                ctx.num("cool_per_second", 12), (int) ctx.num("jam_ticks", 80), true);
        breakAll(p, item, blocks, Math.max(6, (blocks.size() + 2) / 3), jam);
        GFx.sound(c, Sound.BLOCK_DEEPSLATE_BREAK, 0.7f, 0.75f);
        return true;
    }

    /** Stone, ores, dirt, sand and the like: what a drill is made for (never wood, plants or builds of wool). */
    static boolean diggable(Material m) {
        return Tag.MINEABLE_PICKAXE.isTagged(m) || Tag.MINEABLE_SHOVEL.isTagged(m) || OreModule.Ore.of(m) != null;
    }

    private static boolean mineable(Block x, ItemStack tool, float maxHardness) {
        Material m = x.getType();
        if (m.isAir() || x.isLiquid() || !m.isBlock() || !diggable(m)) return false;
        float h = m.getHardness();
        return h >= 0 && h <= maxHardness && x.isPreferredTool(tool) && !(x.getState() instanceof TileState);
    }

    static BlockFace face(Player p, Block origin) {
        RayTraceResult r = p.rayTraceBlocks(7);
        if (r != null && origin.equals(r.getHitBlock()) && r.getHitBlockFace() != null) return r.getHitBlockFace();
        float pitch = p.getLocation().getPitch();
        if (pitch > 50) return BlockFace.UP;
        if (pitch < -50) return BlockFace.DOWN;
        return p.getFacing().getOppositeFace();
    }

    /**
     * Breaks {@code blocks} as the player, {@code perTick} per tick, while they still hold the same item and each
     * block still has the type it had when chosen. {@code fast} = the engine just jammed: finish this cut at once.
     */
    private static void breakAll(Player p, String item, List<Block> blocks, int perTick, boolean fast) {
        List<Material> types = new ArrayList<>(blocks.size());
        for (Block b : blocks) types.add(b.getType());
        int[] next = {0};
        int per = fast ? blocks.size() : perTick;
        GFx.loop(1, 1, t -> {
            if (!p.isOnline() || p.isDead() || !GFx.holds(p, item)) return false;
            int particles = 0;
            for (int n = 0; n < per && next[0] < blocks.size(); n++, next[0]++) {
                Block b = blocks.get(next[0]);
                if (b.getType() != types.get(next[0]) || !b.getWorld().equals(p.getWorld())
                        || b.getLocation().distanceSquared(p.getLocation()) > 40 * 40) continue;
                if (particles < 90) {
                    b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 5, 0.3, 0.3, 0.3, 0, b.getBlockData());
                    particles += 5;
                }
                breakAs(p, b);
            }
            return next[0] < blocks.size();
        }, null);
    }

    private static void breakAs(Player p, Block b) {
        breaking = true;
        try {
            p.breakBlock(b);
        } finally {
            breaking = false;
        }
    }

    // ------------------------------------------------------------------ vent

    /** Right-click with a drill: vent the heat as a steam cone (6-tick pressure telegraph first). */
    static void vent(Player p, ItemDef def, String sig) {
        String item = def.id;
        if (Engine.jammed(p, item) > 0) {
            GFx.bar(p, "Jammed: let it cool", 0xFF8A5A);
            return;
        }
        long cd = GFx.cooldown(p, item + ":vent");
        if (cd > 0) {
            GFx.bar(p, "Vent · " + GFx.secs(cd), 0xFF9A7A);
            return;
        }
        double heat = Engine.get(p, item);
        if (heat < GFx.param(sig, "vent_min", 25)) {
            GFx.bar(p, "Not hot enough to vent (" + (int) heat + "°)", 0xC8C8C8);
            return;
        }
        Engine.dump(p, item);
        GFx.setCooldown(p, item + ":vent", (int) GFx.param(sig, "vent_cooldown", 160));
        double power = Math.max(0.3, heat / 100.0);
        double range = GFx.param(sig, "vent_range", 5);
        double damage = GFx.param(sig, "vent_damage", 7) * power;
        int ignite = (int) (GFx.param(sig, "ignite_seconds", 0) * 20);
        GFx.loop(0, 1, t -> {
            if (!p.isOnline() || p.isDead()) return false;
            Location tip = GFx.hand(p, 0.9);
            if (t < 6) {                                   // telegraph: pressure builds, valves whistle
                GFx.sound(tip, Sound.BLOCK_FIRE_EXTINGUISH, 0.35f, 0.6f + t * 0.2f);
                tip.getWorld().spawnParticle(Particle.CLOUD, tip, 2, 0.05, 0.05, 0.05, 0.02);
                if (t == 0) GFx.sound(tip, Sound.BLOCK_PISTON_EXTEND, 0.7f, 0.5f);
                return true;
            }
            blast(p, tip, range, damage, power, ignite);
            return false;
        }, null);
    }

    private static void blast(Player p, Location tip, double range, double damage, double power, int ignite) {
        Vector dir = p.getEyeLocation().getDirection().normalize();
        GFx.sound(tip, Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, 1.2f, 0.6f);
        GFx.sound(tip, Sound.ENTITY_BREEZE_WIND_BURST, 0.9f, 0.8f);
        if (ignite > 0) GFx.sound(tip, Sound.ITEM_FIRECHARGE_USE, 0.9f, 0.7f);
        Particle puff = ignite > 0 ? Particle.FLAME : Particle.CLOUD;
        int budget = 110;
        for (double d = 0.5; d <= range && budget > 0; d += 0.5) {
            double spread = 0.15 + d * 0.22;
            Location at = tip.clone().add(dir.clone().multiply(d));
            int n = Math.min(budget, 4 + (int) d);
            at.getWorld().spawnParticle(Particle.CLOUD, at, n / 2 + 1, spread, spread, spread, 0.04);
            at.getWorld().spawnParticle(puff == Particle.FLAME ? Particle.FLAME : Particle.WHITE_SMOKE, at, n / 2, spread, spread, spread, 0.03);
            budget -= n + 1;
        }
        int hits = 0;
        for (LivingEntity e : Targets.cone(p, range, 75)) {
            if (!GFx.foe(p, e)) continue;
            Damage.deal(p, e, damage);
            Damage.knock(e, p.getLocation(), 0.6 + power * 0.9, 0.3 + power * 0.25);
            if (ignite > 0) e.setFireTicks(Math.max(e.getFireTicks(), ignite));
            e.getWorld().spawnParticle(Particle.CLOUD, e.getLocation().add(0, e.getHeight() / 2, 0), 8, 0.3, 0.4, 0.3, 0.05);
            hits++;
        }
        if (hits > 0) GFx.sound(tip, Sound.ENTITY_PLAYER_HURT_ON_FIRE, 0.8f, 0.7f);
        p.setVelocity(p.getVelocity().add(dir.clone().multiply(-0.25 * power)));   // recoil
    }

    // ------------------------------------------------------------------ starcore lance

    /** Sneak + right-click with the Starcore Excavator: charge 20 ticks, then a drilling beam. */
    static void lance(Player p, ItemDef def, String sig) {
        String item = def.id;
        if (Engine.jammed(p, item) > 0) {
            GFx.bar(p, "Jammed: let it cool", 0xFF8A5A);
            return;
        }
        long cd = GFx.cooldown(p, item + ":lance");
        if (cd > 0) {
            GFx.bar(p, "Starcore Lance · " + GFx.secs(cd), 0xFF9A7A);
            return;
        }
        double heat = Engine.get(p, item);
        double min = GFx.param(sig, "lance_min_heat", 50);
        if (heat < min) {
            GFx.bar(p, "The core is too cold: " + (int) heat + "° of " + (int) min + "°. Dig to heat it up.", 0xFFD27A);
            return;
        }
        GFx.setCooldown(p, item + ":lance", (int) GFx.param(sig, "lance_cooldown", 400));
        double range = Math.max(4, Math.min(32, GFx.param(sig, "lance_range", 24)));
        double damage = GFx.param(sig, "lance_damage", 32);
        GFx.effect(p, PotionEffectType.SLOWNESS, 22, 3);
        GFx.sound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.9f, 1.4f);
        Color gold = Color.fromRGB(0xFFF2B0), core = Color.fromRGB(0xFFFFFF);
        GFx.loop(0, 1, t -> {
            if (!p.isOnline() || p.isDead() || !GFx.holds(p, item)) return false;
            Location tip = GFx.hand(p, 1.1);
            if (t < 20) {                                  // telegraph: starlight is pulled into the bit
                double r = 1.6 - t * 0.07;
                for (int k = 0; k < 4; k++) {
                    double a = t * 0.5 + k * Math.PI / 2;
                    Location pt = tip.clone().add(Math.cos(a) * r, Math.sin(a) * r * 0.7, Math.sin(a + 1) * r * 0.5);
                    pt.getWorld().spawnParticle(Particle.END_ROD, pt, 1, 0, 0, 0, 0);
                }
                GFx.dust(tip, gold, 0.8f + t * 0.04f, 2, 0.05);
                if (t % 4 == 0) GFx.sound(tip, Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 0.6f + t * 0.06f);
                if (t % 2 == 0) GFx.sound(tip, Sound.BLOCK_GRINDSTONE_USE, 0.4f, 1.2f + t * 0.04f);
                return true;
            }
            fire(p, item, tip, range, damage, gold, core);
            return false;
        }, null);
    }

    private static void fire(Player p, String item, Location tip, double range, double damage, Color gold, Color core) {
        Engine.dump(p, item);
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Vector u = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (u.lengthSquared() < 1e-4) u = new Vector(1, 0, 0);
        u.normalize();
        Vector v = u.clone().crossProduct(dir).normalize();
        // the bored path stops at the first block the drill cannot cut
        List<List<Block>> slices = new ArrayList<>();
        Set<Block> seen = new HashSet<>();
        ItemStack tool = p.getInventory().getItemInMainHand();
        double reach = range;
        for (double d = 1.0; d <= range; d += 1.0) {
            Location c = eye.clone().add(dir.clone().multiply(d));
            List<Block> slice = new ArrayList<>();
            boolean wall = false;
            for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) {
                Block x = c.clone().add(u.clone().multiply(a)).add(v.clone().multiply(b)).getBlock();
                if (!seen.add(x)) continue;
                Material m = x.getType();
                if (m.isAir() || x.isLiquid()) continue;
                if (mineable(x, tool, 50f)) slice.add(x);
                else if (a == 0 && b == 0) wall = true;   // the beam stops at anything it cannot cut (no hits through walls)
            }
            if (wall) { reach = d; break; }
            slices.add(slice);
        }
        Location end = eye.clone().add(dir.clone().multiply(reach));
        // beam
        GFx.sound(tip, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.8f, 1.6f);
        GFx.sound(tip, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.4f);
        GFx.sound(end, Sound.BLOCK_BEACON_DEACTIVATE, 1f, 1.5f);
        int budget = 120;
        for (double d = 0.5; d <= reach && budget > 0; d += 0.5) {
            Location at = tip.clone().add(dir.clone().multiply(d));
            GFx.dust(at, core, 1.6f, 1, 0.02);
            at.getWorld().spawnParticle(Particle.END_ROD, at, 1, 0.12, 0.12, 0.12, 0.01);
            budget -= 2;
            if (d % 2 == 0) { GFx.dust(at, gold, 2.2f, 1, 0.25); budget--; }
        }
        end.getWorld().spawnParticle(Particle.EXPLOSION, end, 1, 0, 0, 0, 0);
        end.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, end, 24, 0.6, 0.6, 0.6, 0.3);
        // everything along the beam is burned
        for (LivingEntity e : Targets.line(p, reach, 1.6)) {
            if (!GFx.foe(p, e)) continue;
            Damage.deal(p, e, damage);
            e.setFireTicks(Math.max(e.getFireTicks(), 80));
            Damage.knock(e, p.getLocation(), 0.8, 0.35);
            e.getWorld().spawnParticle(Particle.END_ROD, e.getLocation().add(0, e.getHeight() / 2, 0), 12, 0.3, 0.4, 0.3, 0.15);
        }
        p.setVelocity(p.getVelocity().add(dir.clone().multiply(-0.45)));
        // bore the tunnel, two slices per tick, as the player
        int[] next = {0};
        GFx.loop(1, 1, t -> {
            if (!p.isOnline() || p.isDead() || !GFx.holds(p, item)) return false;
            int parts = 0;
            for (int k = 0; k < 2 && next[0] < slices.size(); k++, next[0]++) {
                List<Block> slice = slices.get(next[0]);
                for (Block b : slice) {
                    if (b.getType().isAir() || !b.getWorld().equals(p.getWorld())) continue;
                    if (parts < 60) {
                        b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 4, 0.3, 0.3, 0.3, 0, b.getBlockData());
                        parts += 4;
                    }
                    breakAs(p, b);
                }
                if (!slice.isEmpty() && next[0] % 3 == 0) {
                    Location c = slice.get(0).getLocation().add(0.5, 0.5, 0.5);
                    GFx.sound(c, Sound.BLOCK_DEEPSLATE_BREAK, 0.8f, 0.6f);
                    c.getWorld().spawnParticle(Particle.LAVA, c, 1, 0.3, 0.3, 0.3, 0);
                }
            }
            return next[0] < slices.size();
        }, null);
    }
}
